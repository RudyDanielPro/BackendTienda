package com.gestion.clientes.DTO;

import com.gestion.clientes.Entidades.ModalidadEntrega;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record CrearPedidoDTO(

    UUID idSolicitud,

    String nombre,

    String apellido,

    String telefono,

    ModalidadEntrega modalidadEntrega,

    String direccionEntrega,

    String referenciaEntrega,

    BigDecimal latitudDestino,

    BigDecimal longitudDestino,

    String observaciones,

    List<ProductoPedidoDTO> productos

) {

    public record ProductoPedidoDTO(

        Long productoId,

        String talla,

        Integer cantidad

    ) {
    }
}