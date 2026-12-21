package com.gestion.clientes.Entidades;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "movimientos_inventario_qr")
public class MovimientoInventarioQr {

    public enum Tipo {
        VENTA,
        ENTRADA
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "id_solicitud", nullable = false, unique = true, updatable = false)
    private UUID idSolicitud;

    @Column(name = "fecha_movimiento", nullable = false, updatable = false)
    private Instant fechaMovimiento;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, updatable = false)
    private Tipo tipo;

    // Sin relacion con Producto: el historial se conserva aunque
    // se elimine el producto del catalogo.
    @Column(name = "producto_id_original", nullable = false, updatable = false)
    private Long productoIdOriginal;

    @Column(name = "nombre_producto", nullable = false, length = 100, updatable = false)
    private String nombreProducto;

    @Column(nullable = false, length = 20, updatable = false)
    private String talla;

    @Column(nullable = false, updatable = false)
    private Integer cantidad;

    @Column(name = "stock_anterior", nullable = false, updatable = false)
    private Integer stockAnterior;

    @Column(name = "stock_resultante", nullable = false, updatable = false)
    private Integer stockResultante;

    @Column(name = "precio_unitario_usd", precision = 10, scale = 2, updatable = false)
    private BigDecimal precioUnitarioUsd;

    @Column(name = "precio_unitario_cup", precision = 30, scale = 2, updatable = false)
    private BigDecimal precioUnitarioCup;

    protected MovimientoInventarioQr() {
    }

    public MovimientoInventarioQr(
            UUID idSolicitud,
            Tipo tipo,
            Long productoIdOriginal,
            String nombreProducto,
            String talla,
            int cantidad,
            int stockAnterior,
            int stockResultante,
            BigDecimal precioUnitarioUsd,
            BigDecimal precioUnitarioCup
    ) {
        this.idSolicitud = idSolicitud;
        this.fechaMovimiento = Instant.now();
        this.tipo = tipo;
        this.productoIdOriginal = productoIdOriginal;
        this.nombreProducto = nombreProducto;
        this.talla = talla;
        this.cantidad = cantidad;
        this.stockAnterior = stockAnterior;
        this.stockResultante = stockResultante;
        this.precioUnitarioUsd = precioUnitarioUsd;
        this.precioUnitarioCup = precioUnitarioCup;
    }

    public Long getId() {
        return id;
    }

    public UUID getIdSolicitud() {
        return idSolicitud;
    }

    public Instant getFechaMovimiento() {
        return fechaMovimiento;
    }

    public Tipo getTipo() {
        return tipo;
    }

    public Long getProductoIdOriginal() {
        return productoIdOriginal;
    }

    public String getNombreProducto() {
        return nombreProducto;
    }

    public String getTalla() {
        return talla;
    }

    public Integer getCantidad() {
        return cantidad;
    }

    public Integer getStockAnterior() {
        return stockAnterior;
    }

    public Integer getStockResultante() {
        return stockResultante;
    }

    public BigDecimal getPrecioUnitarioUsd() {
        return precioUnitarioUsd;
    }

    public BigDecimal getPrecioUnitarioCup() {
        return precioUnitarioCup;
    }
}
