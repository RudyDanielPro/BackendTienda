package com.gestion.clientes.Servicios;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class LimpiezaCloudinaryService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(LimpiezaCloudinaryService.class);

    private static final int TAMANO_LOTE = 20;

    private final CloudinaryService cloudinaryService;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaccion;
    private final boolean habilitada;

    private record Pendiente(
            long id,
            String ruta,
            int intentos
    ) {}

    private enum Resultado {
        SIN_PENDIENTES,
        PROCESADA,
        APLAZADA,
        ERROR_CLOUDINARY
    }

    public LimpiezaCloudinaryService(

            CloudinaryService cloudinaryService,

            JdbcTemplate jdbc,

            PlatformTransactionManager transactionManager,

            @Value("${CLOUDINARY_LIMPIEZA_HABILITADA:true}")
            boolean habilitada

    ) {

        this.cloudinaryService = cloudinaryService;
        this.jdbc = jdbc;
        this.habilitada = habilitada;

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
    // LIMPIEZA AUTOMATICA
    // ============================================

    @Scheduled(

            initialDelayString =
                    "${CLOUDINARY_LIMPIEZA_INICIO_MS:30000}",

            fixedDelayString =
                    "${CLOUDINARY_LIMPIEZA_INTERVALO_MS:300000}"
    )
    public void procesarPendientes() {

        if (!habilitada) {

            return;
        }

        try {

            // No bloquear la tabla si no hay
            // fotografias pendientes.

            Boolean hayPendientes = jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1
                        FROM public.cloudinary_eliminaciones
                        WHERE proximo_intento <= NOW()
                    )
                    """, Boolean.class);

            if (!Boolean.TRUE.equals(hayPendientes)) {

                return;
            }

            // Una transaccion independiente por imagen.

            for (int i = 0; i < TAMANO_LOTE; i++) {

                Resultado resultado = transaccion.execute(
                        estado -> procesarUnaImagen()
                );

                if (resultado == null

                        || resultado == Resultado.SIN_PENDIENTES

                        || resultado == Resultado.ERROR_CLOUDINARY) {

                    return;
                }
            }

        } catch (RuntimeException e) {

            // Conservar la cola si Neon no responde.

            LOGGER.warn(
                    "No se pudo completar el ciclo de limpieza: {}.",
                    e.getClass().getSimpleName()
            );
        }
    }

    // ============================================
    // PROCESAR UNA IMAGEN
    // ============================================

    private Resultado procesarUnaImagen() {

        // Evitar que cambien las referencias mientras
        // comprobamos y eliminamos una fotografia.

        jdbc.execute("SET LOCAL lock_timeout = '3s'");

        jdbc.execute("""
                LOCK TABLE public.producto_fotos
                IN SHARE ROW EXCLUSIVE MODE
                """);

        List<Pendiente> pendientes = jdbc.query("""
                SELECT id, ruta, intentos
                FROM public.cloudinary_eliminaciones
                WHERE proximo_intento <= NOW()
                ORDER BY proximo_intento, id
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """, (rs, fila) -> new Pendiente(

                rs.getLong("id"),

                rs.getString("ruta"),

                rs.getInt("intentos")
        ));

        if (pendientes.isEmpty()) {

            return Resultado.SIN_PENDIENTES;
        }

        Pendiente pendiente = pendientes.get(0);

        Optional<String> identificador =
                cloudinaryService.obtenerPublicId(pendiente.ruta());

        if (identificador.isEmpty()) {

            programarReintento(

                    pendiente,

                    "Ruta ajena o no identificable; no se eliminó."
            );

            return Resultado.APLAZADA;
        }

        String publicId = identificador.get();

        // Comprobar todas las referencias actuales.

        Set<String> activos;

        try {

            activos = obtenerIdentificadoresVigentes();

        } catch (IllegalStateException e) {

            programarReintento(

                    pendiente,

                    "Existen referencias Cloudinary no identificables."
            );

            return Resultado.APLAZADA;
        }

        // Si la imagen se utiliza en otro producto,
        // no eliminarla.

        if (activos.contains(publicId)) {

            retirarDeCola(pendiente.id());

            LOGGER.info(

                    "Fotografía conservada porque sigue en uso. Tarea {}.",

                    pendiente.id()
            );

            return Resultado.PROCESADA;
        }

        // ========================================
        // ELIMINAR EN CLOUDINARY
        // ========================================

        try {

            CloudinaryService.ResultadoEliminacion resultado =

                    cloudinaryService.eliminarImagen(publicId);

            if (resultado != CloudinaryService.ResultadoEliminacion.ELIMINADA

                    && resultado != CloudinaryService.ResultadoEliminacion.NO_EXISTIA) {

                throw new IllegalStateException(
                        "Eliminación no confirmada."
                );
            }

        } catch (Exception e) {

            programarReintento(

                    pendiente,

                    "Cloudinary no confirmó la eliminación: "
                            + e.getClass().getSimpleName()
            );

            return Resultado.ERROR_CLOUDINARY;
        }

        // Solo retirar de la cola cuando Cloudinary
        // confirme la eliminacion o que ya no existe.

        retirarDeCola(pendiente.id());

        LOGGER.info(

                "Limpieza de Cloudinary completada. Tarea {}.",

                pendiente.id()
        );

        return Resultado.PROCESADA;
    }

    // ============================================
    // OBTENER REFERENCIAS VIGENTES
    // ============================================

    private Set<String> obtenerIdentificadoresVigentes() {

        List<String> rutas = jdbc.queryForList("""
                SELECT DISTINCT ruta
                FROM public.producto_fotos
                WHERE ruta IS NOT NULL
                """, String.class);

        Set<String> publicIds = new HashSet<>();

        for (String ruta : rutas) {

            Optional<String> publicId =

                    cloudinaryService.obtenerPublicId(ruta);

            if (publicId.isPresent()) {

                publicIds.add(publicId.get());

            } else if (cloudinaryService.esRutaPropia(ruta)) {

                // No eliminar si existe una referencia
                // propia que no podemos identificar.

                throw new IllegalStateException(

                        "Referencia Cloudinary no identificable."
                );
            }
        }

        return publicIds;
    }

    // ============================================
    // RETIRAR TAREA COMPLETADA
    // ============================================

    private void retirarDeCola(long id) {

        jdbc.update("""
                DELETE FROM public.cloudinary_eliminaciones
                WHERE id = ?
                """, id);
    }

    // ============================================
    // PROGRAMAR REINTENTO AUTOMATICO
    // ============================================

    private void programarReintento(

            Pendiente pendiente,

            String motivo

    ) {

        // 5 minutos, 10 minutos, 20 minutos...
        // hasta un maximo de 6 horas.

        int exponente = Math.min(

                Math.max(pendiente.intentos(), 0),

                7
        );

        long segundos = Math.min(

                21600L,

                300L * (1L << exponente)
        );

        jdbc.update("""
                UPDATE public.cloudinary_eliminaciones
                SET intentos = LEAST(intentos, 1000000) + 1,
                    proximo_intento = NOW()
                        + CAST(? AS BIGINT) * INTERVAL '1 second',
                    ultimo_error = ?
                WHERE id = ?
                """, segundos, motivo, pendiente.id());

        LOGGER.warn(

                "Limpieza Cloudinary aplazada. Tarea {}. Motivo: {}",

                pendiente.id(),

                motivo
        );
    }
}