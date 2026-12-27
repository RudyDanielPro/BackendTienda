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
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class ReinicioTiendaService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(ReinicioTiendaService.class);

    private static final String CONFIRMACION = "BORRAR TODO";

    private static final Duration VIGENCIA =
            Duration.ofMinutes(5);

    // Siete tablas de negocio y una tabla
    // auxiliar para limpiar Cloudinary.

    private static final Set<String> TABLAS_ESPERADAS = Set.of(

            "movimientos_inventario_qr",

            "pedido_detalles",

            "pedidos",

            "producto_fotos",

            "producto_tallas",

            "productos",

            "tasa_cambio",

            "cloudinary_eliminaciones"
    );

    private final JdbcTemplate jdbc;

    private final TransactionTemplate transaccion;

    private final AtomicReference<VistaPrevia> autorizacion =
            new AtomicReference<>();

    public ReinicioTiendaService(

            JdbcTemplate jdbc,

            PlatformTransactionManager transactionManager

    ) {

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
    // RESUMEN DE DATOS DE LA TIENDA
    // ============================================

    public record DatosTienda(

            long productos,

            long tallas,

            long fotografias,

            long pedidos,

            long detallesPedidos,

            long movimientosInventario,

            long tasasCambio

    ) {}

    // ============================================
    // VISTA PREVIA DEL BORRADO
    // ============================================

    public record VistaPrevia(

            UUID tokenConfirmacion,

            Instant expiraEn,

            DatosTienda datos

    ) {}

    // ============================================
    // RESULTADO DEL BORRADO
    // ============================================

    public record ResultadoReinicio(

            DatosTienda eliminados,

            int imagenesEncoladas,

            long imagenesPendientes,

            boolean tasaConfigurada,

            String mensaje

    ) {}

    // ============================================
    // CONSULTAR DATOS ANTES DE ELIMINAR
    // ============================================

    public VistaPrevia consultar() {

        verificarTablas();

        VistaPrevia vista = new VistaPrevia(

                UUID.randomUUID(),

                Instant.now().plus(VIGENCIA),

                consultarDatos()
        );

        autorizacion.set(vista);

        return vista;
    }

    // ============================================
    // BORRAR TODOS LOS DATOS DE LA TIENDA
    // ============================================

    public ResultadoReinicio borrarTodo(

            String confirmacion,

            UUID tokenConfirmacion

    ) {

        if (!CONFIRMACION.equals(confirmacion)

                || tokenConfirmacion == null) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Escribe BORRAR TODO para confirmar."
            );
        }

        VistaPrevia vista = autorizacion.get();

        // La confirmacion solo se puede usar una vez.

        if (vista == null

                || !vista.tokenConfirmacion()
                        .equals(tokenConfirmacion)

                || !Instant.now().isBefore(vista.expiraEn())

                || !autorizacion.compareAndSet(vista, null)) {

            throw new ResponseStatusException(

                    HttpStatus.CONFLICT,

                    "La confirmación caducó o ya se utilizó. Consulta nuevamente el resumen."
            );
        }

        try {

            return transaccion.execute(estado -> {

                jdbc.execute("SET LOCAL lock_timeout = '3s'");

                // Evitar modificaciones simultaneas
                // durante el borrado total.

                jdbc.execute("""
                        LOCK TABLE public.pedidos,
                                   public.productos,
                                   public.producto_tallas,
                                   public.producto_fotos,
                                   public.pedido_detalles,
                                   public.movimientos_inventario_qr,
                                   public.tasa_cambio
                        IN ACCESS EXCLUSIVE MODE NOWAIT
                        """);

                verificarTablas();

                DatosTienda datosActuales = consultarDatos();

                if (!datosActuales.equals(vista.datos())) {

                    throw new ResponseStatusException(

                            HttpStatus.CONFLICT,

                            "Los datos cambiaron desde la vista previa. Revisa el resumen actualizado antes de confirmar."
                    );
                }

                // ====================================
                // REGISTRAR IMAGENES PARA ELIMINAR
                // ====================================

                // Incluir fotografias del inventario
                // y de los detalles historicos de vales.

                int imagenesEncoladas = jdbc.update("""
                        INSERT INTO public.cloudinary_eliminaciones (ruta)
                        SELECT DISTINCT ruta
                        FROM (
                            SELECT ruta
                            FROM public.producto_fotos

                            UNION ALL

                            SELECT foto_url AS ruta
                            FROM public.pedido_detalles

                            UNION ALL

                            SELECT foto2_url AS ruta
                            FROM public.pedido_detalles
                        ) AS referencias
                        WHERE ruta IS NOT NULL
                          AND ruta ~* '^https?://res[.]cloudinary[.]com/'
                        ON CONFLICT (ruta) DO NOTHING
                        """);

                // ====================================
                // VACIAR TODAS LAS TABLAS DE NEGOCIO
                // ====================================

                jdbc.execute("""
                        TRUNCATE TABLE public.movimientos_inventario_qr,
                                       public.pedido_detalles,
                                       public.pedidos,
                                       public.producto_fotos,
                                       public.producto_tallas,
                                       public.productos,
                                       public.tasa_cambio
                        CONTINUE IDENTITY RESTRICT
                        """);

                // Comprobar que las siete tablas
                // quedaron vacias antes de confirmar.

                if (!consultarDatos().equals(

                        new DatosTienda(0, 0, 0, 0, 0, 0, 0))) {

                    throw new IllegalStateException(

                            "No se pudo verificar el vaciado completo."
                    );
                }

                // Conservar la cola hasta que Cloudinary
                // confirme la eliminacion.

                Long pendientes = jdbc.queryForObject("""
                        SELECT COUNT(*)
                        FROM public.cloudinary_eliminaciones
                        """, Long.class);

                if (pendientes == null) {

                    throw new IllegalStateException(

                            "No se pudo verificar la cola de imágenes."
                    );
                }

                return new ResultadoReinicio(

                        datosActuales,

                        imagenesEncoladas,

                        pendientes,

                        false,

                        "Datos de la tienda eliminados. Las fotografías pendientes se procesarán automáticamente."
                );
            });

        } catch (ResponseStatusException e) {

            throw e;

        } catch (RuntimeException e) {

            LOGGER.warn(

                    "No se pudo confirmar el reinicio de tienda: {}.",

                    e.getClass().getSimpleName()
            );

            throw new ResponseStatusException(

                    HttpStatus.SERVICE_UNAVAILABLE,

                    "No se pudo confirmar el reinicio. Consulta el resumen de la tienda antes de intentar nuevamente."
            );
        }
    }

    // ============================================
    // COMPROBAR ESTRUCTURA DE LA BASE DE DATOS
    // ============================================

    private void verificarTablas() {

        Set<String> actuales = new HashSet<>(

                jdbc.queryForList("""
                        SELECT table_name
                        FROM information_schema.tables
                        WHERE table_schema = 'public'
                          AND table_type = 'BASE TABLE'
                        """, String.class)
        );

        if (!actuales.equals(TABLAS_ESPERADAS)) {

            throw new ResponseStatusException(

                    HttpStatus.CONFLICT,

                    "La estructura de Neon cambió. Revisa las tablas antes de permitir el borrado total."
            );
        }
    }

    // ============================================
    // CONTABILIZAR LOS REGISTROS
    // ============================================

    private DatosTienda consultarDatos() {

        DatosTienda datos = jdbc.queryForObject("""
                SELECT
                    (SELECT COUNT(*) FROM public.productos)
                        AS productos,

                    (SELECT COUNT(*) FROM public.producto_tallas)
                        AS tallas,

                    (SELECT COUNT(*) FROM public.producto_fotos)
                        AS fotografias,

                    (SELECT COUNT(*) FROM public.pedidos)
                        AS pedidos,

                    (SELECT COUNT(*) FROM public.pedido_detalles)
                        AS detalles_pedidos,

                    (SELECT COUNT(*) FROM public.movimientos_inventario_qr)
                        AS movimientos_inventario,

                    (SELECT COUNT(*) FROM public.tasa_cambio)
                        AS tasas_cambio

                """, (rs, fila) -> new DatosTienda(

                rs.getLong("productos"),

                rs.getLong("tallas"),

                rs.getLong("fotografias"),

                rs.getLong("pedidos"),

                rs.getLong("detalles_pedidos"),

                rs.getLong("movimientos_inventario"),

                rs.getLong("tasas_cambio")
        ));

        if (datos == null) {

            throw new ResponseStatusException(

                    HttpStatus.SERVICE_UNAVAILABLE,

                    "No se pudo consultar el resumen de la tienda."
            );
        }

        return datos;
    }
}