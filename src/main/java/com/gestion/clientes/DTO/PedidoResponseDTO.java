package com.gestion.clientes.DTO;

import com.gestion.clientes.Entidades.ModalidadEntrega;
import com.gestion.clientes.Entidades.PedidoDetalle;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PedidoResponseDTO(

        // Identificacion del pedido.

        Long id,
        String numero,
        UUID tokenConsulta,
        Instant fechaCreacion,
        String estado,

        // Datos del cliente.

        String nombre,
        String apellido,
        String telefono,

        // Informacion de entrega.

        ModalidadEntrega modalidadEntrega,
        boolean pagaMensajeria,

        String direccionEntrega,
        String referenciaEntrega,
        String direccionRecogida,

        BigDecimal latitudDestino,
        BigDecimal longitudDestino,

        // Informacion de mensajeria.

        BigDecimal distanciaRealKm,
        BigDecimal kilometrosFacturables,
        String proveedorRuta,

        BigDecimal costoMensajeria,
        String monedaMensajeria,

        // Importes originales en USD.

        BigDecimal subtotalProductos,
        String monedaProductos,

        // Importes historicos en CUP.

        BigDecimal tasaCambioUsdCup,
        BigDecimal subtotalProductosCup,
        BigDecimal totalCup,

        // Informacion adicional.

        String observaciones,

        List<DetalleProductoDTO> productos,

        String mensajeWhatsApp,
        String urlConsulta

) {

    // ============================================
    // DETALLE INDIVIDUAL DE CADA PRODUCTO
    // ============================================

    public record DetalleProductoDTO(

            Long productoId,

            String nombre,

            String color,

            String talla,

            Integer cantidad,

            // Precios en USD.

            BigDecimal precioUnitario,

            BigDecimal subtotal,

            // Precios en CUP.

            BigDecimal precioUnitarioCup,

            BigDecimal subtotalCup,

            // Fotografias.

            String fotoUrl,

            String foto2Url

    ) {

        public static DetalleProductoDTO desde(

                PedidoDetalle detalle
        ) {

            return new DetalleProductoDTO(

                    detalle.getProductoId(),

                    detalle.getNombre(),

                    detalle.getColor(),

                    detalle.getTalla(),

                    detalle.getCantidad(),

                    detalle.getPrecioUnitario(),

                    detalle.getSubtotal(),

                    detalle.getPrecioUnitarioCup(),

                    detalle.getSubtotalCup(),

                    detalle.getFotoUrl(),

                    detalle.getFoto2Url()
            );
        }
    }

    // ============================================
    // RESUMEN PARA EL ENLACE DEL CLIENTE
    // ============================================

    public record ResumenPublico(

            String numero,

            Instant fechaCreacion,

            String estado,

            ModalidadEntrega modalidadEntrega,

            boolean pagaMensajeria,

            String direccionRecogida,

            // Informacion de mensajeria.

            BigDecimal distanciaRealKm,

            BigDecimal kilometrosFacturables,

            BigDecimal costoMensajeria,

            String monedaMensajeria,

            // Importes originales en USD.

            BigDecimal subtotalProductos,

            String monedaProductos,

            // Importes historicos en CUP.

            BigDecimal tasaCambioUsdCup,

            BigDecimal subtotalProductosCup,

            BigDecimal totalCup,

            // Productos del vale.

            List<DetalleProductoDTO> productos

    ) {}
}