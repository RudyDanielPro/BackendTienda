package com.gestion.clientes.Entidades;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Embeddable
public class PedidoDetalle {

    // ============================================
    // DATOS ORIGINALES DEL PRODUCTO
    // ============================================

    @Column(
            name = "producto_id_original",
            nullable = false
    )
    private Long productoId;

    @Column(nullable = false, length = 100)
    private String nombre;

    @Column(length = 100)
    private String color;

    @Column(nullable = false, length = 20)
    private String talla;

    @Column(nullable = false)
    private Integer cantidad;

    // ============================================
    // IMPORTES EN USD
    // ============================================

    @Column(
            name = "precio_unitario",
            nullable = false,
            precision = 10,
            scale = 2
    )
    private BigDecimal precioUnitario;

    @Column(
            nullable = false,
            precision = 15,
            scale = 2
    )
    private BigDecimal subtotal;

    // ============================================
    // IMPORTES HISTORICOS EN CUP
    // ============================================

    @Column(
            name = "precio_unitario_cup",
            precision = 30,
            scale = 2
    )
    private BigDecimal precioUnitarioCup;

    @Column(
            name = "subtotal_cup",
            precision = 30,
            scale = 2
    )
    private BigDecimal subtotalCup;

    // ============================================
    // FOTOGRAFIAS
    // ============================================

    @Column(name = "foto_url", length = 500)
    private String fotoUrl;

    @Column(name = "foto2_url", length = 500)
    private String foto2Url;

    // ============================================
    // CONSTRUCTOR PARA HIBERNATE
    // ============================================

    protected PedidoDetalle() {}

    // ============================================
    // CONSTRUCTOR ORIGINAL
    // ============================================

    public PedidoDetalle(

            Producto producto,

            String talla,

            Integer cantidad
    ) {

        if (producto == null

                || cantidad == null

                || cantidad <= 0

                || talla == null

                || talla.isBlank()) {

            throw new IllegalArgumentException(
                    "Detalle de pedido inválido."
            );
        }

        if (producto.getPrecio() == null

                || producto.getPrecio().signum() < 0) {

            throw new IllegalArgumentException(
                    "El producto no tiene un precio válido."
            );
        }

        this.productoId = producto.getId();

        this.nombre = producto.getNombre();

        this.color = producto.getColor();

        this.talla = talla;

        this.cantidad = cantidad;

        this.precioUnitario = producto.getPrecio();

        this.subtotal = precioUnitario.multiply(

                BigDecimal.valueOf(cantidad)
        );

        this.fotoUrl = producto.getFoto() == null

                ? null

                : producto.getFoto().getRuta();

        this.foto2Url = producto.getFoto2() == null

                ? null

                : producto.getFoto2().getRuta();
    }

    // ============================================
    // CONSTRUCTOR CON PRECIO EN CUP
    // ============================================

    public PedidoDetalle(

            Producto producto,

            String talla,

            Integer cantidad,

            BigDecimal precioUnitarioCup
    ) {

        this(producto, talla, cantidad);

        if (precioUnitarioCup == null

                || precioUnitarioCup.signum() < 0) {

            throw new IllegalArgumentException(
                    "Precio en CUP inválido."
            );
        }

        this.precioUnitarioCup =
                precioUnitarioCup.setScale(

                        2,

                        RoundingMode.HALF_UP
                );

        this.subtotalCup = this.precioUnitarioCup

                .multiply(

                        BigDecimal.valueOf(cantidad)
                );
    }

    // ============================================
    // GETTERS
    // ============================================

    public Long getProductoId() {
        return productoId;
    }

    public String getNombre() {
        return nombre;
    }

    public String getColor() {
        return color;
    }

    public String getTalla() {
        return talla;
    }

    public Integer getCantidad() {
        return cantidad;
    }

    public BigDecimal getPrecioUnitario() {
        return precioUnitario;
    }

    public BigDecimal getSubtotal() {
        return subtotal;
    }

    public BigDecimal getPrecioUnitarioCup() {
        return precioUnitarioCup;
    }

    public BigDecimal getSubtotalCup() {
        return subtotalCup;
    }

    public String getFotoUrl() {
        return fotoUrl;
    }

    public String getFoto2Url() {
        return foto2Url;
    }
}