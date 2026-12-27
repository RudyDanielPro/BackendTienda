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

    // Proteger las fotografias subidas recientemente.

    private static final int HORAS_PROTECCION = 24;

    private static final int MAX_PAGINAS = 200;

    private static final int MAX_SELECCION = 20000;

    private static final String CONFIRMACION =
            "LIMPIAR IMAGENES";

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

        this.transaccion =
                new TransactionTemplate(transactionManager);

        this.transaccion.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW
        );

        this.transaccion.setIsolationLevel(
                TransactionDefinition.ISOLATION_READ_COMMITTED
        );
    }

    // ============================================
    // RESPUESTA DE LA VISTA PREVIA
    // ============================================

    public record VistaPrevia(

            int totalImagenes,

            int imagenesEnUso,

            int imagenesRecientes,

            int imagenesEnCola,

            int totalCandidatas,

            int minimoHorasAntiguedad,

            Instant generadaEn,

            List<CloudinaryService.ImagenCloudinary> candidatas

    ) {}

    // ============================================
    // RESPUESTA DE LA LIMPIEZA
    // ============================================

    public record ResultadoLimpieza(

            int seleccionadas,

            int encoladas,

            int yaEnCola,

            int omitidas

    ) {}

    // ============================================
    // CONSULTAR IMAGENES HUERFANAS
    // SIN ELIMINAR TODAVIA
    // ============================================

    public VistaPrevia consultar() {

        List<CloudinaryService.ImagenCloudinary> imagenes =
                listarCuentaCompleta();

        Set<String> activas =
                obtenerIdentificadoresVigentes();

        Set<String> enCola =
                obtenerIdentificadoresEnCola();

        Instant ahora = Instant.now();

        Instant limite = ahora.minus(
                Duration.ofHours(HORAS_PROTECCION)
        );

        int enUso = 0;
        int recientes = 0;
        int pendientes = 0;

        List<CloudinaryService.ImagenCloudinary> candidatas =
                new ArrayList<>();

        for (CloudinaryService.ImagenCloudinary imagen : imagenes) {

            if (activas.contains(imagen.publicId())) {

                enUso++;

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

                candidatas.size(),

                HORAS_PROTECCION,

                ahora,

                List.copyOf(candidatas)
        );
    }

    // ============================================
    // ENCOLAR IMAGENES PARA ELIMINACION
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

        // Consultar nuevamente Cloudinary.
        // No confiar en las URLs enviadas por el frontend.

        List<CloudinaryService.ImagenCloudinary> imagenes =
                listarCuentaCompleta();

        Map<String, CloudinaryService.ImagenCloudinary> porId =
                new LinkedHashMap<>();

        for (CloudinaryService.ImagenCloudinary imagen : imagenes) {

            porId.put(imagen.publicId(), imagen);
        }

        return transaccion.execute(estado -> {

            jdbc.execute("SET LOCAL lock_timeout = '3s'");

            jdbc.execute("""
                    LOCK TABLE public.producto_fotos
                    IN SHARE ROW EXCLUSIVE MODE
                    """);

            // Volver a comprobar las fotografias
            // justo antes de registrar su eliminacion.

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

                if (imagen == null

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
    // VALIDAR IMAGENES SELECCIONADAS
    // ============================================

    private static Set<String> validarSeleccion(
            List<String> seleccion
    ) {

        if (seleccion == null

                || seleccion.isEmpty()

                || seleccion.size() > MAX_SELECCION) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Selecciona las imágenes que deseas limpiar."
            );
        }

        Set<String> ids = new LinkedHashSet<>();

        for (String id : seleccion) {

            if (id == null

                    || id.isBlank()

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
    // LISTAR TODAS LAS IMAGENES DE CLOUDINARY
    // ============================================

    private List<CloudinaryService.ImagenCloudinary>
            listarCuentaCompleta() {

        Map<String, CloudinaryService.ImagenCloudinary> imagenes =
                new LinkedHashMap<>();

        Set<String> cursores = new HashSet<>();

        String cursor = null;

        try {

            for (int pagina = 0; pagina < MAX_PAGINAS; pagina++) {

                CloudinaryService.PaginaImagenes resultado =
                        cloudinaryService.listarImagenes(cursor);

                if (resultado == null
                        || resultado.imagenes() == null) {

                    throw new IllegalStateException(
                            "Página inválida."
                    );
                }

                for (CloudinaryService.ImagenCloudinary imagen :
                        resultado.imagenes()) {

                    if (imagen == null

                            || imagen.publicId() == null

                            || imagen.fechaCreacion() == null

                            || !cloudinaryService
                                    .obtenerPublicId(imagen.ruta())
                                    .filter(imagen.publicId()::equals)
                                    .isPresent()) {

                        throw new IllegalStateException(
                                "Imagen no verificable."
                        );
                    }

                    CloudinaryService.ImagenCloudinary anterior =

                            imagenes.putIfAbsent(
                                    imagen.publicId(),
                                    imagen
                            );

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
    // CONSULTAR IMAGENES UTILIZADAS EN NEON
    // ============================================

    private Set<String> obtenerIdentificadoresVigentes() {

        List<String> rutas = jdbc.queryForList("""
                SELECT DISTINCT ruta
                FROM public.producto_fotos
                WHERE ruta IS NOT NULL
                """, String.class);

        Set<String> activos = new HashSet<>();

        for (String ruta : rutas) {

            Optional<String> id =
                    cloudinaryService.obtenerPublicId(ruta);

            if (id.isPresent()) {

                activos.add(id.get());

            } else if (cloudinaryService.esRutaPropia(ruta)) {

                // Si hay una referencia propia ambigua,
                // detener la limpieza para evitar errores.

                throw new ResponseStatusException(

                        HttpStatus.CONFLICT,

                        "Hay una fotografía de Cloudinary cuya referencia no se puede verificar. No se permite limpiar."
                );
            }
        }

        return activos;
    }

    // ============================================
    // CONSULTAR IMAGENES PENDIENTES DE ELIMINAR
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