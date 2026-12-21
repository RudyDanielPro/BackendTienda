package com.gestion.clientes.Servicios;

import org.springframework.http.HttpStatus;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;

@Service
public class EstadisticasVentasService {

    // ============================================
    // ZONA HORARIA DE LA TIENDA
    // ============================================

    private static final ZoneId ZONA_TIENDA =
            ZoneId.of("America/Havana");

    private final NamedParameterJdbcTemplate jdbc;

    public EstadisticasVentasService(
            NamedParameterJdbcTemplate jdbc
    ) {
        this.jdbc = jdbc;
    }

    // ============================================
    // PRODUCTO MAS VENDIDO
    // ============================================

    public record ProductoMasVendidoDTO(

            Long productoId,
            String nombre,
            long unidadesVendidas,
            long unidadesOnline,
            long unidadesFisicas

    ) {}

    // ============================================
    // PRODUCTO VENDIDO
    // ============================================

    public record ProductoVendidoDTO(

            Long productoId,
            String nombre,
            long unidadesVendidas,
            long unidadesOnline,
            long unidadesFisicas

    ) {}

    // ============================================
    // LISTADO COMPLETO DE PRODUCTOS VENDIDOS
    // ============================================

    public record ProductosVendidosDTO(

            int anio,
            int mes,
            String zonaHoraria,

            long totalProductos,
            long totalUnidades,

            List<ProductoVendidoDTO> productos

    ) {}

    // ============================================
    // RESPUESTA DE ESTADISTICAS MENSUALES
    // ============================================

    public record EstadisticasVentasDTO(

            int anio,
            int mes,
            String zonaHoraria,

            long totalVentas,
            long valesAprobados,
            long ventasFisicas,

            long unidadesVendidas,
            long unidadesOnline,
            long unidadesFisicas,

            BigDecimal valorProductosUsd,
            BigDecimal valorProductosCup,

            long operacionesSinValorCup,
            long valesConFechaEstimada,

            ProductoMasVendidoDTO productoMasVendido

    ) {}

    // ============================================
    // CONSULTA BASE COMPARTIDA
    // ============================================

    private static final String SQL_BASE = """

        WITH vales_mes AS (

            SELECT id,
                   COALESCE(
                       fecha_aprobacion,
                       fecha_creacion
                   ) AS fecha,

                   fecha_aprobacion,
                   subtotal_productos,
                   subtotal_productos_cup

            FROM public.pedidos

            WHERE estado = 'APROBADO'

              AND (

                    (fecha_aprobacion >= :inicio
                     AND fecha_aprobacion < :fin)

                    OR

                    (fecha_aprobacion IS NULL
                     AND fecha_creacion >= :inicio
                     AND fecha_creacion < :fin)
              )
        ),

        ventas_qr AS (

            SELECT id,
                   fecha_movimiento,
                   producto_id_original,
                   nombre_producto,
                   cantidad,
                   precio_unitario_usd,
                   precio_unitario_cup

            FROM public.movimientos_inventario_qr

            WHERE tipo = 'VENTA'

              AND fecha_movimiento >= :inicio

              AND fecha_movimiento < :fin

        ),

        lineas AS (

            SELECT d.producto_id_original AS producto_id,
                   d.nombre AS nombre,
                   d.cantidad AS cantidad,
                   v.fecha AS fecha,
                   v.id AS venta_id,
                   'ONLINE' AS origen

            FROM public.pedido_detalles d

            JOIN vales_mes v
              ON v.id = d.pedido_id

            UNION ALL

            SELECT producto_id_original,
                   nombre_producto,
                   cantidad,
                   fecha_movimiento,
                   id,
                   'QR'

            FROM ventas_qr

        ),

        productos_vendidos AS (

            SELECT producto_id,

                   SUM(cantidad) AS unidades,

                   SUM(

                       CASE WHEN origen = 'ONLINE'
                       THEN cantidad ELSE 0 END

                   ) AS online,

                   SUM(

                       CASE WHEN origen = 'QR'
                       THEN cantidad ELSE 0 END

                   ) AS fisicas

            FROM lineas

            GROUP BY producto_id

        )

        """;

    // ============================================
    // CONSULTA GENERAL DE ESTADISTICAS
    // ============================================

    private static final String SQL_ESTADISTICAS =
            SQL_BASE + """

        ,

        resumen_vales AS (

            SELECT COUNT(*) AS ventas,

                   COALESCE(
                       SUM(subtotal_productos), 0
                   ) AS valor_usd,

                   COALESCE(
                       SUM(subtotal_productos_cup), 0
                   ) AS valor_cup,

                   COUNT(*) - COUNT(
                       subtotal_productos_cup
                   ) AS sin_cup,

                   COUNT(*) - COUNT(
                       fecha_aprobacion
                   ) AS fecha_estimada

            FROM vales_mes

        ),

        resumen_qr AS (

            SELECT COUNT(*) AS ventas,

                   COALESCE(
                       SUM(precio_unitario_usd * cantidad), 0
                   ) AS valor_usd,

                   COALESCE(
                       SUM(precio_unitario_cup * cantidad), 0
                   ) AS valor_cup,

                   COUNT(*) - COUNT(
                       precio_unitario_cup
                   ) AS sin_cup

            FROM ventas_qr

        ),

        resumen_unidades AS (

            SELECT COALESCE(
                       SUM(cantidad), 0
                   ) AS unidades,

                   COALESCE(

                       SUM(

                           CASE WHEN origen = 'ONLINE'
                           THEN cantidad ELSE 0 END

                       ), 0

                   ) AS online,

                   COALESCE(

                       SUM(

                           CASE WHEN origen = 'QR'
                           THEN cantidad ELSE 0 END

                       ), 0

                   ) AS fisicas

            FROM lineas

        ),

        producto_top AS (

            SELECT producto_id,
                   unidades,
                   online,
                   fisicas

            FROM productos_vendidos

            ORDER BY unidades DESC,
                     producto_id ASC

            LIMIT 1

        )

        SELECT v.ventas + q.ventas AS total_ventas,

               v.ventas AS vales_aprobados,

               q.ventas AS ventas_fisicas,

               u.unidades AS unidades_vendidas,

               u.online AS unidades_online,

               u.fisicas AS unidades_fisicas,

               v.valor_usd + q.valor_usd
                   AS valor_productos_usd,

               CASE WHEN v.sin_cup + q.sin_cup = 0

                    THEN v.valor_cup + q.valor_cup

                    ELSE NULL

               END AS valor_productos_cup,

               v.sin_cup + q.sin_cup
                   AS operaciones_sin_cup,

               v.fecha_estimada
                   AS vales_fecha_estimada,

               t.producto_id
                   AS top_producto_id,

               (

                   SELECT l.nombre

                   FROM lineas l

                   WHERE l.producto_id = t.producto_id

                   ORDER BY l.fecha DESC,
                            l.origen ASC,
                            l.venta_id DESC,
                            l.nombre ASC

                   LIMIT 1

               ) AS top_nombre,

               t.unidades AS top_unidades,

               t.online AS top_online,

               t.fisicas AS top_fisicas

        FROM resumen_vales v

        CROSS JOIN resumen_qr q

        CROSS JOIN resumen_unidades u

        LEFT JOIN producto_top t ON 1 = 1

        """;

    // ============================================
    // CONSULTA DE TODOS LOS PRODUCTOS VENDIDOS
    // ============================================

    private static final String SQL_PRODUCTOS_VENDIDOS =
            SQL_BASE + """

        ,

        nombres_recientes AS (

            SELECT DISTINCT ON (producto_id)

                   producto_id,
                   nombre

            FROM lineas

            ORDER BY producto_id ASC,
                     fecha DESC,
                     origen ASC,
                     venta_id DESC,
                     nombre ASC

        )

        SELECT p.producto_id,

               n.nombre,

               p.unidades AS unidades_vendidas,

               p.online AS unidades_online,

               p.fisicas AS unidades_fisicas

        FROM productos_vendidos p

        JOIN nombres_recientes n

          ON n.producto_id = p.producto_id

        ORDER BY p.unidades DESC,

                 p.producto_id ASC

        """;

    // ============================================
    // CONSULTAR ESTADISTICAS MENSUALES
    // ============================================

    public EstadisticasVentasDTO consultar(

            Integer anio,

            Integer mes

    ) {

        YearMonth periodo =
                obtenerPeriodo(anio, mes);

        MapSqlParameterSource parametros =
                obtenerParametros(periodo);

        return jdbc.queryForObject(

                SQL_ESTADISTICAS,

                parametros,

                (rs, rowNum) -> {

                    Long productoId = rs.getObject(

                            "top_producto_id",

                            Long.class

                    );

                    ProductoMasVendidoDTO productoMasVendido =
                            null;

                    // ====================================
                    // PRODUCTO MAS VENDIDO
                    // ====================================

                    if (productoId != null) {

                        productoMasVendido =
                                new ProductoMasVendidoDTO(

                                        productoId,

                                        rs.getString(
                                                "top_nombre"
                                        ),

                                        rs.getLong(
                                                "top_unidades"
                                        ),

                                        rs.getLong(
                                                "top_online"
                                        ),

                                        rs.getLong(
                                                "top_fisicas"
                                        )

                                );
                    }

                    // ====================================
                    // RESPUESTA GENERAL
                    // ====================================

                    return new EstadisticasVentasDTO(

                            periodo.getYear(),

                            periodo.getMonthValue(),

                            ZONA_TIENDA.getId(),

                            rs.getLong(
                                    "total_ventas"
                            ),

                            rs.getLong(
                                    "vales_aprobados"
                            ),

                            rs.getLong(
                                    "ventas_fisicas"
                            ),

                            rs.getLong(
                                    "unidades_vendidas"
                            ),

                            rs.getLong(
                                    "unidades_online"
                            ),

                            rs.getLong(
                                    "unidades_fisicas"
                            ),

                            rs.getBigDecimal(
                                    "valor_productos_usd"
                            ),

                            rs.getBigDecimal(
                                    "valor_productos_cup"
                            ),

                            rs.getLong(
                                    "operaciones_sin_cup"
                            ),

                            rs.getLong(
                                    "vales_fecha_estimada"
                            ),

                            productoMasVendido

                    );

                }

        );

    }

    // ============================================
    // CONSULTAR TODOS LOS PRODUCTOS VENDIDOS
    // ============================================

    public ProductosVendidosDTO consultarProductosVendidos(

            Integer anio,

            Integer mes

    ) {

        YearMonth periodo =
                obtenerPeriodo(anio, mes);

        MapSqlParameterSource parametros =
                obtenerParametros(periodo);

        List<ProductoVendidoDTO> productos =
                jdbc.query(

                        SQL_PRODUCTOS_VENDIDOS,

                        parametros,

                        (rs, rowNum) ->

                                new ProductoVendidoDTO(

                                        rs.getLong(
                                                "producto_id"
                                        ),

                                        rs.getString(
                                                "nombre"
                                        ),

                                        rs.getLong(
                                                "unidades_vendidas"
                                        ),

                                        rs.getLong(
                                                "unidades_online"
                                        ),

                                        rs.getLong(
                                                "unidades_fisicas"
                                        )

                                )

                );

        // ========================================
        // TOTAL DE PRODUCTOS DIFERENTES
        // ========================================

        long totalProductos =
                productos.size();

        // ========================================
        // TOTAL DE UNIDADES VENDIDAS
        // ========================================

        long totalUnidades = productos

                .stream()

                .mapToLong(
                        ProductoVendidoDTO::unidadesVendidas
                )

                .sum();

        // ========================================
        // DEVOLVER LISTADO COMPLETO
        // ========================================

        return new ProductosVendidosDTO(

                periodo.getYear(),

                periodo.getMonthValue(),

                ZONA_TIENDA.getId(),

                totalProductos,

                totalUnidades,

                List.copyOf(productos)

        );

    }

    // ============================================
    // OBTENER PARAMETROS DEL PERIODO
    // ============================================

    private MapSqlParameterSource obtenerParametros(

            YearMonth periodo

    ) {

        OffsetDateTime inicio = periodo

                .atDay(1)

                .atStartOfDay(ZONA_TIENDA)

                .toOffsetDateTime();

        OffsetDateTime fin = periodo

                .plusMonths(1)

                .atDay(1)

                .atStartOfDay(ZONA_TIENDA)

                .toOffsetDateTime();

        return new MapSqlParameterSource()

                .addValue("inicio", inicio)

                .addValue("fin", fin);

    }

    // ============================================
    // VALIDAR MES Y AÑO
    // ============================================

    private YearMonth obtenerPeriodo(

            Integer anio,

            Integer mes

    ) {

        // Si no se indica periodo,
        // consultar el mes actual de Cuba.

        if (anio == null && mes == null) {

            return YearMonth.now(ZONA_TIENDA);

        }

        if (

                anio == null

                || mes == null

                || anio < 2000

                || anio > 9999

                || mes < 1

                || mes > 12

        ) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Debes indicar un año y un mes válidos."

            );

        }

        return YearMonth.of(anio, mes);

    }

}