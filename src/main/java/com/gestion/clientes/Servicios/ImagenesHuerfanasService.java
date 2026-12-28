package com.gestion.clientes.Servicios;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class ImagenesHuerfanasService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(ImagenesHuerfanasService.class);

    // Evitar confundir una subida en curso con una imagen huérfana.
    private static final int HORAS_PROTECCION = 24;

    // CloudinaryService devuelve como máximo 100 imágenes por página.
    private static final int MAX_PAGINAS = 200;
    private static final int MAX_SELECCION = 20000;

    private static final String CONFIRMACION = "LIMPIAR IMAGENES";

    private final CloudinaryService cloudinaryService;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaccion;

    public ImagenesHuerfanasService(
            CloudinaryService cloudinaryService,
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager
    ) {

        this.cloudinaryService = cloudinaryService;
        this.jdbc = jdbc;

        this.transaccion = new TransactionTemplate(transactionManager);

        this.transaccion.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW
        );
        this.transaccion.setIsolationLevel(
                TransactionDefinition.ISOLATION_READ_COMMITTED
        );
    }

    // ============================================
    // RESPUESTAS PARA EL PANEL ADMINISTRATIVO
    // ============================================

    public record VistaPrevia(
            int totalImagenes,
            int imagenesEnUso,
            int imagenesRecientes,
            int imagenesEnCola,
            int imagenesProtegidas,
            int totalCandidatas,
            int minimoHorasAntiguedad,
            Instant generadaEn,
            List<CloudinaryService.ImagenCloudinary> candidatas,
            List<ImagenPanel> imagenes,
            int totalSinClasificar,
            int totalProtegidasExplicitas,
            int totalTienda
    ) {}

    public record ImagenPanel(
            String publicId,
            String ruta,
            Instant fechaCreacion,
            boolean perteneceTienda,
            boolean proteccionExplicita,
            boolean enUso,
            boolean reciente,
            boolean enCola,
            boolean candidata
    ) {}

    public enum AccionClasificacion {
        TIENDA, PROTEGER
    }

    public record ResultadoClasificacion(
            int seleccionadas,
            int confirmadas,
            int omitidas,
            int bloqueadasPorCola,
            int tareasCanceladas
    ) {}

    public record ResultadoLimpieza(
            int seleccionadas,
            int encoladas,
            int yaEnCola,
            int omitidas
    ) {}

    // ============================================
    // GENERAR VISTA PREVIA: NO BORRA NADA
    // ============================================

    public VistaPrevia consultar() {

        List<CloudinaryService.ImagenCloudinary> imagenes =
                listarCuentaCompleta();

        Set<String> activas = obtenerIdentificadoresVigentes();
        Set<String> enCola = obtenerIdentificadoresEnCola();

        Instant ahora = Instant.now();
        Instant limite = ahora.minus(Duration.ofHours(HORAS_PROTECCION));

        int enUso = 0;
        int recientes = 0;
        int pendientes = 0;
        int protegidas = 0;

        List<CloudinaryService.ImagenCloudinary> candidatas =
                new ArrayList<>();

        List<ImagenPanel> todas = new ArrayList<>();
        int sinClasificar = 0;
        int proteccionExplicita = 0;
        int tienda = 0;

        for (CloudinaryService.ImagenCloudinary imagen : imagenes) {

            boolean enUsoAhora = activas.contains(imagen.publicId());
            boolean reciente = imagen.fechaCreacion().isAfter(limite);
            boolean enColaAhora = enCola.contains(imagen.publicId());
            boolean candidata = imagen.perteneceTienda()
                    && !enUsoAhora && !reciente && !enColaAhora;

            if (imagen.proteccionExplicita()) {
                proteccionExplicita++;
            } else if (imagen.perteneceTienda()) {
                tienda++;
            } else {
                sinClasificar++;
            }

            todas.add(new ImagenPanel(
                    imagen.publicId(), imagen.ruta(), imagen.fechaCreacion(),
                    imagen.perteneceTienda(), imagen.proteccionExplicita(),
                    enUsoAhora, reciente, enColaAhora, candidata
            ));

            if (enUsoAhora) {
                enUso++;
            } else if (!imagen.perteneceTienda()) {
                // No es posible demostrar que pertenece exclusivamente a la tienda.
                protegidas++;
            } else if (enCola.contains(imagen.publicId())) {
                pendientes++;
            } else if (imagen.fechaCreacion().isAfter(limite)) {
                recientes++;
            } else {
                candidatas.add(imagen);
            }
        }

        return new VistaPrevia(
                imagenes.size(),
                enUso,
                recientes,
                pendientes,
                protegidas,
                candidatas.size(),
                HORAS_PROTECCION,
                ahora,
                List.copyOf(candidatas),
                List.copyOf(todas),
                sinClasificar,
                proteccionExplicita,
                tienda
        );
    }

    // ============================================
    // CLASIFICACION MANUAL: NUNCA BORRA FOTOGRAFIAS
    // ============================================

    public ResultadoClasificacion clasificar(
            AccionClasificacion accion, String confirmacion,
            List<String> seleccion
    ) {
        if (accion == null
                || !(accion == AccionClasificacion.TIENDA
                        ? "MARCAR TIENDA"
                        : "PROTEGER IMAGENES").equals(confirmacion)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Confirma el cambio de clasificación."
            );
        }

        Set<String> ids = validarSeleccion(seleccion);
        if (ids.size() > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Clasifica hasta 100 imágenes por solicitud."
            );
        }

        try {
            return transaccion.execute(estado -> {
                jdbc.execute("SET LOCAL lock_timeout = '3s'");
                // Mismo orden de bloqueo que la cola: impedir que una
                // clasificación y un borrado se ejecuten simultáneamente.
                jdbc.execute("""
                        LOCK TABLE public.producto_fotos, public.pedido_detalles
                        IN SHARE ROW EXCLUSIVE MODE
                        """);

                List<String> rutasEnCola = jdbc.queryForList("""
                        SELECT ruta FROM public.cloudinary_eliminaciones
                        """, String.class);
                Set<String> idsEnCola = new HashSet<>();

                for (String ruta : rutasEnCola) {
                    // No desbloquear una imagen como tienda si existe alguna
                    // tarea cuya identidad no se pueda verificar.
                    Optional<String> id = cloudinaryService.obtenerPublicId(ruta);
                    if (id.isPresent()) {
                        idsEnCola.add(id.get());
                    } else if (accion == AccionClasificacion.TIENDA
                            && cloudinaryService.esRutaPropia(ruta)) {
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "Hay tareas de borrado no identificables. Revisa la cola antes de marcar imágenes como tienda."
                        );
                    }
                }

                Set<String> elegibles = new LinkedHashSet<>(ids);
                if (accion == AccionClasificacion.TIENDA) {
                    // No reactivar tareas antiguas al quitar una protección.
                    elegibles.removeAll(idsEnCola);
                }
                int bloqueadas = ids.size() - elegibles.size();

                Set<String> confirmadas;
                try {
                    confirmadas = cloudinaryService.clasificarImagenes(
                            elegibles, accion == AccionClasificacion.PROTEGER
                    );
                } catch (IOException e) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_GATEWAY,
                            "No se pudo confirmar la clasificación en Cloudinary. Actualiza la consulta antes de repetir."
                    );
                }

                int canceladas = 0;
                if (accion == AccionClasificacion.PROTEGER) {
                    // Eliminar solo tareas, nunca archivos, y solo tras
                    // confirmar que Cloudinary conserva la protección.
                    for (String ruta : rutasEnCola) {
                        if (cloudinaryService.obtenerPublicId(ruta)
                                .filter(confirmadas::contains).isPresent()) {
                            canceladas += jdbc.update("""
                                    DELETE FROM public.cloudinary_eliminaciones
                                    WHERE ruta = ?
                                    """, ruta);
                        }
                    }
                }

                return new ResultadoClasificacion(
                        ids.size(), confirmadas.size(),
                        ids.size() - confirmadas.size(), bloqueadas, canceladas
                );
            });
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RuntimeException e) {
            LOGGER.warn("No se confirmó la clasificación: {}.", e.getClass().getSimpleName());
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo confirmar la clasificación. Actualiza la consulta."
            );
        }
    }

    // ============================================
    // ENCOLAR SOLAMENTE LAS IMAGENES SELECCIONADAS
    // ============================================

    public ResultadoLimpieza encolar(
            String confirmacion,
            List<String> seleccion
    ) {

        if (!CONFIRMACION.equals(confirmacion)) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Escribe LIMPIAR IMAGENES para confirmar."
            );
        }

        Set<String> ids = validarSeleccion(seleccion);

        // Obtener nuevamente el listado real de Cloudinary.
        // No confiar en rutas enviadas desde el navegador.
        List<CloudinaryService.ImagenCloudinary> imagenes =
                listarCuentaCompleta();

        Map<String, CloudinaryService.ImagenCloudinary> porId =
                new LinkedHashMap<>();

        for (CloudinaryService.ImagenCloudinary imagen : imagenes) {
            porId.put(imagen.publicId(), imagen);
        }

        // La llamada al proveedor se realiza antes del bloqueo.
        // Solo la comprobación final y la escritura se hacen
        // dentro de la transacción.
        return transaccion.execute(estado -> {

            jdbc.execute("SET LOCAL lock_timeout = '3s'");

            jdbc.execute("""
                    LOCK TABLE public.producto_fotos, public.pedido_detalles
                    IN SHARE ROW EXCLUSIVE MODE
                    """);

            Set<String> activas =
                    obtenerIdentificadoresVigentes();

            Set<String> pendientes =
                    obtenerIdentificadoresEnCola();

            Instant limite = Instant.now().minus(
                    Duration.ofHours(HORAS_PROTECCION)
            );

            int encoladas = 0;
            int yaEnCola = 0;
            int omitidas = 0;

            for (String publicId : ids) {

                CloudinaryService.ImagenCloudinary imagen =
                        porId.get(publicId);

                // Puede haber desaparecido o vuelto a estar en uso
                // desde que el administrador vio la vista previa.
                if (imagen == null
                        || !imagen.perteneceTienda()
                        || activas.contains(publicId)
                        || imagen.fechaCreacion().isAfter(limite)) {

                    omitidas++;
                    continue;
                }

                if (pendientes.contains(publicId)) {

                    yaEnCola++;
                    continue;
                }

                int insertadas = jdbc.update("""
                        INSERT INTO public.cloudinary_eliminaciones (ruta)
                        VALUES (?)
                        ON CONFLICT (ruta) DO NOTHING
                        """, imagen.ruta());

                if (insertadas == 1) {
                    encoladas++;
                } else {
                    yaEnCola++;
                }

                pendientes.add(publicId);
            }

            return new ResultadoLimpieza(
                    ids.size(),
                    encoladas,
                    yaEnCola,
                    omitidas
            );
        });
    }

    // ============================================
    // VALIDAR IDENTIFICADORES SELECCIONADOS
    // ============================================

    private static Set<String> validarSeleccion(List<String> seleccion) {

        if (seleccion == null || seleccion.isEmpty()
                || seleccion.size() > MAX_SELECCION) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Selecciona las imágenes que deseas limpiar."
            );
        }

        Set<String> ids = new LinkedHashSet<>();

        for (String id : seleccion) {

            if (id == null || id.isBlank()
                    || id.length() > 255
                    || !id.equals(id.strip())) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "La selección contiene un identificador inválido."
                );
            }

            ids.add(id);
        }

        return ids;
    }

    // ============================================
    // LISTAR TODA LA CUENTA CON PAGINACION
    // ============================================

    private List<CloudinaryService.ImagenCloudinary> listarCuentaCompleta() {

        Map<String, CloudinaryService.ImagenCloudinary> imagenes =
                new LinkedHashMap<>();

        Set<String> cursores = new HashSet<>();
        String cursor = null;

        try {

            for (int pagina = 0; pagina < MAX_PAGINAS; pagina++) {

                CloudinaryService.PaginaImagenes resultado =
                        cloudinaryService.listarImagenes(cursor);

                if (resultado == null || resultado.imagenes() == null) {
                    throw new IllegalStateException("Página inválida.");
                }

                for (CloudinaryService.ImagenCloudinary imagen :
                        resultado.imagenes()) {

                    if (imagen == null
                            || imagen.publicId() == null
                            || imagen.fechaCreacion() == null
                            || !cloudinaryService.obtenerPublicId(imagen.ruta())
                                    .filter(imagen.publicId()::equals)
                                    .isPresent()) {

                        throw new IllegalStateException(
                                "Imagen no verificable."
                        );
                    }

                    CloudinaryService.ImagenCloudinary anterior =
                            imagenes.putIfAbsent(imagen.publicId(), imagen);

                    if (anterior != null && !anterior.equals(imagen)) {

                        throw new IllegalStateException(
                                "El listado cambió durante la consulta."
                        );
                    }
                }

                cursor = resultado.siguienteCursor();

                if (cursor == null || cursor.isBlank()) {

                    return List.copyOf(imagenes.values());
                }

                if (!cursores.add(cursor)) {

                    throw new IllegalStateException(
                            "Cursor de Cloudinary repetido."
                    );
                }
            }

        } catch (Exception e) {

            LOGGER.warn(
                    "No se completó el listado de Cloudinary: {}.",
                    e.getClass().getSimpleName()
            );

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "No se pudo verificar el listado completo de Cloudinary. No se encolaron imágenes."
            );
        }

        throw new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "El listado supera el límite de seguridad. No se encolaron imágenes."
        );
    }

    // ============================================
    // IDENTIFICADORES REFERENCIADOS EN NEON
    // ============================================

    private Set<String> obtenerIdentificadoresVigentes() {

        List<String> rutas = jdbc.queryForList("""
                SELECT DISTINCT ruta
                FROM (
                    SELECT ruta FROM public.producto_fotos
                    UNION ALL
                    SELECT foto_url AS ruta FROM public.pedido_detalles
                    UNION ALL
                    SELECT foto2_url AS ruta FROM public.pedido_detalles
                ) AS referencias
                WHERE ruta IS NOT NULL
                """, String.class);

        Set<String> activos = new HashSet<>();

        for (String ruta : rutas) {

            Optional<String> id =
                    cloudinaryService.obtenerPublicId(ruta);

            if (id.isPresent()) {

                activos.add(id.get());

            } else if (cloudinaryService.esRutaPropia(ruta)) {

                // Si alguna de las referencias propias no es
                // identificable, detener la limpieza completa.
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Hay una fotografía de Cloudinary cuya referencia no se puede verificar. No se permite limpiar."
                );
            }
        }

        return activos;
    }

    // ============================================
    // IDENTIFICADORES YA PENDIENTES DE ELIMINACION
    // ============================================

    private Set<String> obtenerIdentificadoresEnCola() {

        List<String> rutas = jdbc.queryForList("""
                SELECT ruta
                FROM public.cloudinary_eliminaciones
                """, String.class);

        Set<String> pendientes = new HashSet<>();

        for (String ruta : rutas) {
            cloudinaryService.obtenerPublicId(ruta)
                    .ifPresent(pendientes::add);
        }

        return pendientes;
    }
}
