package com.gestion.clientes.Entidades;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

@Entity
@Table(name = "pedidos")
public class Pedido {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(
            name = "id_solicitud",
            nullable = false,
            unique = true,
            updatable = false
    )
    private UUID idSolicitud;

    @Column(
            name = "token_consulta",
            nullable = false,
            unique = true,
            updatable = false
    )
    private UUID tokenConsulta;

    @Column(
            name = "fecha_creacion",
            nullable = false,
            updatable = false
    )
    private Instant fechaCreacion;

    // Fecha real de la aprobacion vigente.
    // Los vales anteriores pueden conservar NULL.
    @Column(name = "fecha_aprobacion")
    private Instant fechaAprobacion;

    // ============================================
    // DATOS DEL CLIENTE
    // ============================================

    @Column(
            name = "nombre_cliente",
            nullable = false,
            length = 100
    )
    private String nombreCliente;

    @Column(
            name = "apellido_cliente",
            nullable = false,
            length = 100
    )
    private String apellidoCliente;

    @Column(nullable = false, length = 20)
    private String telefono;

    // ============================================
    // MODALIDAD DE ENTREGA
    // ============================================

    @Enumerated(EnumType.STRING)
    @Column(
            name = "modalidad_entrega",
            nullable = false,
            length = 20
    )
    private ModalidadEntrega modalidadEntrega;

    @Column(name = "direccion_entrega", length = 500)
    private String direccionEntrega;

    @Column(name = "referencia_entrega", length = 500)
    private String referenciaEntrega;

    @Column(name = "direccion_recogida", length = 500)
    private String direccionRecogida;

    // ============================================
    // UBICACION DEL CLIENTE
    // ============================================

    @Column(
            name = "latitud_destino",
            precision = 10,
            scale = 7
    )
    private BigDecimal latitudDestino;

    @Column(
            name = "longitud_destino",
            precision = 10,
            scale = 7
    )
    private BigDecimal longitudDestino;

    // ============================================
    // INFORMACION DE MENSAJERIA
    // ============================================

    @Column(
            name = "distancia_real_km",
            precision = 12,
            scale = 6
    )
    private BigDecimal distanciaRealKm;

    @Column(
            name = "kilometros_facturables",
            precision = 10,
            scale = 0
    )
    private BigDecimal kilometrosFacturables;

    @Column(name = "proveedor_ruta", length = 50)
    private String proveedorRuta;

    @Column(
            name = "costo_mensajeria",
            precision = 15,
            scale = 2
    )
    private BigDecimal costoMensajeria;

    @Column(
            name = "moneda_mensajeria",
            nullable = false,
            length = 3
    )
    private String monedaMensajeria = "CUP";

    // ============================================
    // ESTADO DEL PEDIDO
    // ============================================

    @Column(length = 500)
    private String observaciones;

    @Column(nullable = false, length = 20)
    private String estado = "PENDIENTE";

    // ============================================
    // IMPORTES ORIGINALES EN USD
    // ============================================

    @Column(
            name = "moneda_productos",
            nullable = false,
            length = 3
    )
    private String monedaProductos = "USD";

    @Column(
            name = "subtotal_productos",
            nullable = false,
            precision = 15,
            scale = 2
    )
    private BigDecimal subtotalProductos =
            new BigDecimal("0.00");

    // ============================================
    // TASA DE CAMBIO HISTORICA DEL PEDIDO
    // ============================================

    @Column(
            name = "tasa_cambio_usd_cup",
            precision = 12,
            scale = 2
    )
    private BigDecimal tasaCambioUsdCup;

    @Column(
            name = "subtotal_productos_cup",
            precision = 30,
            scale = 2
    )
    private BigDecimal subtotalProductosCup;

    // ============================================
    // PRODUCTOS DEL PEDIDO
    // ============================================

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(

            name = "pedido_detalles",

            joinColumns = @JoinColumn(
                    name = "pedido_id"
            )
    )
    @OrderColumn(name = "posicion")
    private List<PedidoDetalle> detalles =
            new ArrayList<>();

    // ============================================
    // CONSTRUCTOR
    // ============================================

    public Pedido() {

        this.tokenConsulta = UUID.randomUUID();

        this.fechaCreacion = Instant.now();
    }

    // ============================================
    // NUMERO DEL PEDIDO
    // ============================================

    public String getNumero() {

        return id == null

                ? null

                : String.format(
                        Locale.ROOT,
                        "#%04d",
                        id
                );
    }

    // ============================================
    // COMPROBAR MENSAJERIA
    // ============================================

    public boolean isPagaMensajeria() {

        return modalidadEntrega
                == ModalidadEntrega.MENSAJERIA;
    }

    // ============================================
    // TOTAL GENERAL EN CUP
    // ============================================

    public BigDecimal getTotalCup() {

        if (subtotalProductosCup == null
                || costoMensajeria == null) {

            return null;
        }

        return subtotalProductosCup.add(
                costoMensajeria
        );
    }

    // ============================================
    // GETTERS Y SETTERS
    // ============================================

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public UUID getIdSolicitud() {
        return idSolicitud;
    }

    public void setIdSolicitud(UUID idSolicitud) {
        this.idSolicitud = idSolicitud;
    }

    public UUID getTokenConsulta() {
        return tokenConsulta;
    }

    public Instant getFechaCreacion() {
        return fechaCreacion;
    }

    public Instant getFechaAprobacion() {
        return fechaAprobacion;
    }

    public void setFechaAprobacion(Instant fechaAprobacion) {
        this.fechaAprobacion = fechaAprobacion;
    }

    public String getNombreCliente() {
        return nombreCliente;
    }

    public void setNombreCliente(String nombreCliente) {
        this.nombreCliente = nombreCliente;
    }

    public String getApellidoCliente() {
        return apellidoCliente;
    }

    public void setApellidoCliente(String apellidoCliente) {
        this.apellidoCliente = apellidoCliente;
    }

    public String getTelefono() {
        return telefono;
    }

    public void setTelefono(String telefono) {
        this.telefono = telefono;
    }

    public ModalidadEntrega getModalidadEntrega() {
        return modalidadEntrega;
    }

    public void setModalidadEntrega(
            ModalidadEntrega modalidadEntrega
    ) {
        this.modalidadEntrega = modalidadEntrega;
    }

    public String getDireccionEntrega() {
        return direccionEntrega;
    }

    public void setDireccionEntrega(String direccionEntrega) {
        this.direccionEntrega = direccionEntrega;
    }

    public String getReferenciaEntrega() {
        return referenciaEntrega;
    }

    public void setReferenciaEntrega(String referenciaEntrega) {
        this.referenciaEntrega = referenciaEntrega;
    }

    public String getDireccionRecogida() {
        return direccionRecogida;
    }

    public void setDireccionRecogida(String direccionRecogida) {
        this.direccionRecogida = direccionRecogida;
    }

    public BigDecimal getLatitudDestino() {
        return latitudDestino;
    }

    public void setLatitudDestino(BigDecimal latitudDestino) {
        this.latitudDestino = latitudDestino;
    }

    public BigDecimal getLongitudDestino() {
        return longitudDestino;
    }

    public void setLongitudDestino(BigDecimal longitudDestino) {
        this.longitudDestino = longitudDestino;
    }

    public BigDecimal getDistanciaRealKm() {
        return distanciaRealKm;
    }

    public void setDistanciaRealKm(BigDecimal distanciaRealKm) {
        this.distanciaRealKm = distanciaRealKm;
    }

    public BigDecimal getKilometrosFacturables() {
        return kilometrosFacturables;
    }

    public void setKilometrosFacturables(
            BigDecimal kilometrosFacturables
    ) {
        this.kilometrosFacturables = kilometrosFacturables;
    }

    public String getProveedorRuta() {
        return proveedorRuta;
    }

    public void setProveedorRuta(String proveedorRuta) {
        this.proveedorRuta = proveedorRuta;
    }

    public BigDecimal getCostoMensajeria() {
        return costoMensajeria;
    }

    public void setCostoMensajeria(BigDecimal costoMensajeria) {
        this.costoMensajeria = costoMensajeria;
    }

    public String getMonedaMensajeria() {
        return monedaMensajeria;
    }

    public String getObservaciones() {
        return observaciones;
    }

    public void setObservaciones(String observaciones) {
        this.observaciones = observaciones;
    }

    public String getEstado() {
        return estado;
    }

    public void setEstado(String estado) {
        this.estado = estado;
    }

    public String getMonedaProductos() {
        return monedaProductos;
    }

    public BigDecimal getSubtotalProductos() {
        return subtotalProductos;
    }

    public void setSubtotalProductos(
            BigDecimal subtotalProductos
    ) {
        this.subtotalProductos = subtotalProductos;
    }

    public BigDecimal getTasaCambioUsdCup() {
        return tasaCambioUsdCup;
    }

    public void setTasaCambioUsdCup(
            BigDecimal tasaCambioUsdCup
    ) {
        this.tasaCambioUsdCup = tasaCambioUsdCup;
    }

    public BigDecimal getSubtotalProductosCup() {
        return subtotalProductosCup;
    }

    public void setSubtotalProductosCup(
            BigDecimal subtotalProductosCup
    ) {
        this.subtotalProductosCup = subtotalProductosCup;
    }

    public List<PedidoDetalle> getDetalles() {

        return Collections.unmodifiableList(detalles);
    }

    public void setDetalles(List<PedidoDetalle> detalles) {

        List<PedidoDetalle> copia = detalles == null

                ? new ArrayList<>()

                : new ArrayList<>(detalles);

        this.detalles.clear();

        this.detalles.addAll(copia);
    }
}
