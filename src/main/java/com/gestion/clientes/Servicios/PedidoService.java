package com.gestion.clientes.Servicios;

import com.gestion.clientes.DTO.CrearPedidoDTO;
import com.gestion.clientes.DTO.PedidoResponseDTO;

import com.gestion.clientes.Entidades.*;

import com.gestion.clientes.Repositorios.PedidoRepository;
import com.gestion.clientes.Repositorios.ProductoRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class PedidoService {

    private final PedidoRepository pedidoRepository;
    private final ProductoRepository productoRepository;

    private final TarifaMensajeriaService tarifaMensajeriaService;
    private final RutaMensajeriaService rutaMensajeriaService;
    private final ZonaMensajeriaService zonaMensajeria;
    private final TasaCambioService tasaCambioService;

    private final ApplicationEventPublisher eventPublisher;

    private final String direccionTienda;
    private final String urlVales;

    public PedidoService(

            PedidoRepository pedidoRepository,

            ProductoRepository productoRepository,

            TarifaMensajeriaService tarifaMensajeriaService,

            RutaMensajeriaService rutaMensajeriaService,

            ZonaMensajeriaService zonaMensajeria,

            TasaCambioService tasaCambioService,

            ApplicationEventPublisher eventPublisher,

            @Value("${TIENDA_DIRECCION_RECOGIDA:Municipio Cerro, Zequeira #262 entre Consejero Arango y Cruz del Padre, La Habana, Cuba}")
            String direccionTienda,

            @Value("${TIENDA_URL_VALES:}")
            String urlVales

    ) {

        this.pedidoRepository = pedidoRepository;
        this.productoRepository = productoRepository;

        this.tarifaMensajeriaService =
                tarifaMensajeriaService;

        this.rutaMensajeriaService =
                rutaMensajeriaService;

        this.zonaMensajeria = zonaMensajeria;

        this.tasaCambioService = tasaCambioService;

        this.eventPublisher = eventPublisher;

        this.direccionTienda = direccionTienda;

        this.urlVales = urlVales == null

                ? ""

                : urlVales.strip().replaceAll("/+$", "");
    }

    private record ClaveProducto(

            Long productoId,

            String talla

    ) {}

    // ============================================
    // CREAR NUEVO PEDIDO
    // ============================================

    @Transactional
    public PedidoResponseDTO crear(
            CrearPedidoDTO solicitud
    ) {

        if (solicitud == null
                || solicitud.idSolicitud() == null) {

            throw invalido(
                    "Falta el identificador de la solicitud."
            );
        }

        String nombre = requerido(
                solicitud.nombre(),
                "nombre",
                100
        );

        String apellido = requerido(
                solicitud.apellido(),
                "apellido",
                100
        );

        String telefono = normalizarTelefono(
                solicitud.telefono()
        );

        ModalidadEntrega modalidad =
                solicitud.modalidadEntrega();

        if (modalidad == null) {

            throw invalido(
                    "Debes seleccionar una modalidad de entrega."
            );
        }

        boolean mensajeria =
                modalidad == ModalidadEntrega.MENSAJERIA;

        String direccionEntrega = mensajeria

                ? requerido(
                        solicitud.direccionEntrega(),
                        "dirección de entrega",
                        500
                )

                : null;

        String referenciaEntrega = mensajeria

                ? opcional(
                        solicitud.referenciaEntrega(),
                        "referencia",
                        500
                )

                : null;

        String observaciones = opcional(
                solicitud.observaciones(),
                "observaciones",
                500
        );

        BigDecimal latitud = mensajeria

                ? solicitud.latitudDestino()

                : null;

        BigDecimal longitud = mensajeria

                ? solicitud.longitudDestino()

                : null;

        validarCoordenadas(latitud, longitud);

        if (latitud != null) {

            latitud = latitud.setScale(
                    7,
                    RoundingMode.HALF_UP
            );

            longitud = longitud.setScale(
                    7,
                    RoundingMode.HALF_UP
            );
        }

        Map<ClaveProducto, Integer> cantidades =

                agruparProductos(solicitud.productos());

        // ============================================
        // EVITAR PEDIDOS DUPLICADOS
        // ============================================

        Optional<Pedido> anterior =

                pedidoRepository.findByIdSolicitud(
                        solicitud.idSolicitud()
                );

        if (anterior.isPresent()) {

            Pedido pedidoAnterior = anterior.get();

            Map<ClaveProducto, Integer> productosAnteriores =

                    new HashMap<>();

            for (PedidoDetalle detalle
                    : pedidoAnterior.getDetalles()) {

                productosAnteriores.merge(

                        new ClaveProducto(

                                detalle.getProductoId(),

                                normalizarTalla(
                                        detalle.getTalla()
                                )
                        ),

                        detalle.getCantidad(),

                        Integer::sum
                );
            }

            boolean mismaSolicitud =

                    Objects.equals(
                            pedidoAnterior.getNombreCliente(),
                            nombre
                    )

                    && Objects.equals(
                            pedidoAnterior.getApellidoCliente(),
                            apellido
                    )

                    && Objects.equals(
                            pedidoAnterior.getTelefono(),
                            telefono
                    )

                    && pedidoAnterior.getModalidadEntrega()
                            == modalidad

                    && Objects.equals(
                            pedidoAnterior.getDireccionEntrega(),
                            direccionEntrega
                    )

                    && Objects.equals(
                            pedidoAnterior.getReferenciaEntrega(),
                            referenciaEntrega
                    )

                    && Objects.equals(
                            pedidoAnterior.getObservaciones(),
                            observaciones
                    )

                    && decimalesIguales(
                            pedidoAnterior.getLatitudDestino(),
                            latitud
                    )

                    && decimalesIguales(
                            pedidoAnterior.getLongitudDestino(),
                            longitud
                    )

                    && productosAnteriores.equals(cantidades);

            if (!mismaSolicitud) {

                throw conflicto(

                        "El identificador ya pertenece "
                                + "a otro pedido."
                );
            }

            // Devolver el vale original sin crear otro correo.

            return generarRespuesta(pedidoAnterior);
        }

        // ============================================
        // VALIDAR ZONA DE ENTREGA PARA PEDIDOS NUEVOS
        // ============================================

        // Solo se permite mensajeria dentro de
        // la provincia de La Habana.
        //
        // Esta comprobacion es independiente del
        // frontend, del mapa y de Geoapify.

        if (mensajeria) {

            zonaMensajeria.validarEntrega(

                    latitud,

                    longitud
            );
        }

        // ============================================
        // OBTENER TASA DE CAMBIO ACTUAL
        // ============================================

        BigDecimal tasaCambio =

                tasaCambioService.obtenerTasaObligatoria();

        // ============================================
        // CONSULTAR PRODUCTOS REALES
        // ============================================

        Set<Long> ids = cantidades.keySet()

                .stream()

                .map(ClaveProducto::productoId)

                .collect(Collectors.toSet());

        Map<Long, Producto> productosEncontrados =

                productoRepository.findAllById(ids)

                        .stream()

                        .collect(
                                Collectors.toMap(
                                        Producto::getId,
                                        producto -> producto
                                )
                        );

        List<PedidoDetalle> detalles =
                new ArrayList<>();

        BigDecimal subtotalUsd =
                new BigDecimal("0.00");

        BigDecimal subtotalCup =
                new BigDecimal("0.00");

        // ============================================
        // PROCESAR PRODUCTOS Y PRECIOS
        // ============================================

        for (Map.Entry<ClaveProducto, Integer> item
                : cantidades.entrySet()) {

            ClaveProducto clave = item.getKey();

            Producto producto =

                    productosEncontrados.get(
                            clave.productoId()
                    );

            if (producto == null) {

                throw conflicto(

                        "Uno de los productos "
                                + "ya no está disponible."
                );
            }

            if (producto.getPrecio() == null
                    || producto.getPrecio().signum() < 0) {

                throw conflicto(
                        "El producto no tiene un precio válido."
                );
            }

            List<ProductoTalla> tallasEncontradas =

                    producto.getTallas()

                            .stream()

                            .filter(talla ->

                                    talla.getTalla() != null

                                    && normalizarTalla(
                                            talla.getTalla()
                                    ).equals(clave.talla())
                            )

                            .toList();

            if (tallasEncontradas.size() != 1) {

                throw conflicto(

                        "La talla de "
                                + producto.getNombre()
                                + " no está disponible."
                );
            }

            ProductoTalla talla =
                    tallasEncontradas.get(0);

            int cantidad = item.getValue();

            // Comprobar existencias sin descontar inventario.

            if (talla.getStock() == null
                    || talla.getStock() < cantidad) {

                throw conflicto(

                        "No hay existencias suficientes de "
                                + producto.getNombre()
                                + ", talla "
                                + talla.getTalla()
                );
            }

            // Convertir el precio unitario a CUP.

            BigDecimal precioUnitarioCup =

                    tasaCambioService.convertirUsdACup(

                            producto.getPrecio(),

                            tasaCambio
                    );

            PedidoDetalle detalle = new PedidoDetalle(

                    producto,

                    talla.getTalla(),

                    cantidad,

                    precioUnitarioCup
            );

            detalles.add(detalle);

            subtotalUsd = subtotalUsd.add(
                    detalle.getSubtotal()
            );

            subtotalCup = subtotalCup.add(
                    detalle.getSubtotalCup()
            );
        }

        // ============================================
        // CONSTRUIR PEDIDO
        // ============================================

        Pedido pedido = new Pedido();

        pedido.setIdSolicitud(solicitud.idSolicitud());

        pedido.setNombreCliente(nombre);
        pedido.setApellidoCliente(apellido);
        pedido.setTelefono(telefono);
        pedido.setModalidadEntrega(modalidad);
        pedido.setObservaciones(observaciones);

        pedido.setEstado("PENDIENTE");

        pedido.setDetalles(detalles);

        // Guardar importes historicos.

        pedido.setSubtotalProductos(subtotalUsd);

        pedido.setTasaCambioUsdCup(tasaCambio);

        pedido.setSubtotalProductosCup(subtotalCup);

        // ============================================
        // ENTREGA A DOMICILIO
        // ============================================

        if (mensajeria) {

            pedido.setDireccionEntrega(direccionEntrega);

            pedido.setReferenciaEntrega(referenciaEntrega);

            pedido.setLatitudDestino(latitud);

            pedido.setLongitudDestino(longitud);

            pedido.setCostoMensajeria(null);

            Optional<RutaMensajeriaService.ResultadoRuta> ruta =

                    rutaMensajeriaService.calcularRuta(

                            latitud,

                            longitud
                    );

            if (ruta.isPresent()) {

                BigDecimal distancia =
                        ruta.get().distanciaKm();

                pedido.setDistanciaRealKm(distancia);

                pedido.setKilometrosFacturables(

                        tarifaMensajeriaService

                                .calcularKilometrosFacturables(
                                        distancia
                                )
                );

                pedido.setCostoMensajeria(

                        tarifaMensajeriaService

                                .calcularCosto(distancia)
                );

                pedido.setProveedorRuta(

                        ruta.get().proveedor()
                );
            }

        } else {

            // ============================================
            // RECOGIDA EN TIENDA
            // ============================================

            pedido.setDireccionRecogida(

                    requerido(

                            direccionTienda,

                            "dirección de la tienda",

                            500
                    )
            );

            pedido.setCostoMensajeria(
                    new BigDecimal("0.00")
            );
        }

        // ============================================
        // GUARDAR SIN DESCONTAR INVENTARIO
        // ============================================

        Pedido pedidoGuardado =

                pedidoRepository.saveAndFlush(pedido);

        PedidoResponseDTO respuesta =

                generarRespuesta(pedidoGuardado);

        // Notificar unicamente al crear un pedido nuevo.

        eventPublisher.publishEvent(

                new EmailService.PedidoCreado(respuesta)
        );

        return respuesta;
    }

    // ============================================
    // OBTENER PEDIDO COMO ADMINISTRADOR
    // ============================================

    @Transactional(readOnly = true)
    public PedidoResponseDTO obtenerAdmin(Long id) {

        Pedido pedido = pedidoRepository.findById(id)

                .orElseThrow(() ->

                        new ResponseStatusException(

                                HttpStatus.NOT_FOUND,

                                "Pedido no encontrado."
                        )
                );

        return generarRespuesta(pedido);
    }

    // ============================================
    // LISTAR PEDIDOS
    // ============================================

    @Transactional(readOnly = true)
    public Page<PedidoResponseDTO> listarAdmin(
            Pageable pageable
    ) {

        return pedidoRepository

                .findAllByOrderByFechaCreacionDesc(pageable)

                .map(this::generarRespuesta);
    }

    @Transactional(readOnly = true)
    public Page<PedidoResponseDTO> listarAdmin(

            String estado,

            Pageable pageable

    ) {

        if (estado == null || estado.isBlank()) {

            return listarAdmin(pageable);
        }

        return pedidoRepository

                .findByEstadoOrderByFechaCreacionDesc(

                        estado.strip().toUpperCase(Locale.ROOT),

                        pageable
                )

                .map(this::generarRespuesta);
    }

    // ============================================
    // CONSULTAR VALE MEDIANTE TOKEN
    // ============================================

    @Transactional(readOnly = true)
    public PedidoResponseDTO.ResumenPublico consultar(
            UUID token
    ) {

        Pedido pedido = pedidoRepository

                .findByTokenConsulta(token)

                .orElseThrow(() ->

                        new ResponseStatusException(

                                HttpStatus.NOT_FOUND,

                                "Vale no encontrado."
                        )
                );

        return new PedidoResponseDTO.ResumenPublico(

                pedido.getNumero(),

                pedido.getFechaCreacion(),

                estadoParaCliente(pedido),

                pedido.getModalidadEntrega(),

                pedido.isPagaMensajeria(),

                pedido.getDireccionRecogida(),

                pedido.getDistanciaRealKm(),

                pedido.getKilometrosFacturables(),

                pedido.getCostoMensajeria(),

                pedido.getMonedaMensajeria(),

                pedido.getSubtotalProductos(),

                pedido.getMonedaProductos(),

                pedido.getTasaCambioUsdCup(),

                pedido.getSubtotalProductosCup(),

                pedido.getTotalCup(),

                generarDetalles(pedido)
        );
    }

    // ============================================
    // GENERAR RESPUESTA COMPLETA
    // ============================================

    private PedidoResponseDTO generarRespuesta(
            Pedido pedido
    ) {

        String urlConsulta = urlVales.isBlank()

                ? null

                : urlVales + "/" + pedido.getTokenConsulta();

        return new PedidoResponseDTO(

                pedido.getId(),

                pedido.getNumero(),

                pedido.getTokenConsulta(),

                pedido.getFechaCreacion(),

                pedido.getEstado(),

                pedido.getNombreCliente(),

                pedido.getApellidoCliente(),

                pedido.getTelefono(),

                pedido.getModalidadEntrega(),

                pedido.isPagaMensajeria(),

                pedido.getDireccionEntrega(),

                pedido.getReferenciaEntrega(),

                pedido.getDireccionRecogida(),

                pedido.getLatitudDestino(),

                pedido.getLongitudDestino(),

                pedido.getDistanciaRealKm(),

                pedido.getKilometrosFacturables(),

                pedido.getProveedorRuta(),

                pedido.getCostoMensajeria(),

                pedido.getMonedaMensajeria(),

                pedido.getSubtotalProductos(),

                pedido.getMonedaProductos(),

                pedido.getTasaCambioUsdCup(),

                pedido.getSubtotalProductosCup(),

                pedido.getTotalCup(),

                pedido.getObservaciones(),

                generarDetalles(pedido),

                generarMensajeWhatsApp(pedido, urlConsulta),

                urlConsulta
        );
    }

    private List<PedidoResponseDTO.DetalleProductoDTO>
            generarDetalles(Pedido pedido) {

        return pedido.getDetalles()

                .stream()

                .map(
                        PedidoResponseDTO
                                .DetalleProductoDTO::desde
                )

                .toList();
    }

    // ============================================
    // GENERAR MENSAJE PARA WHATSAPP
    // ============================================

    private String generarMensajeWhatsApp(

            Pedido pedido,

            String urlConsulta

    ) {

        StringBuilder mensaje = new StringBuilder();

        mensaje.append(
                "🛍️ *CANASTILLA DE ANYI FASHION*\n\n"
        );

        mensaje.append("📋 *Pedido ")

                .append(pedido.getNumero())

                .append("*\n");

        mensaje.append("Estado: ")

                .append(estadoParaCliente(pedido))

                .append("\n\n");

        // ============================================
        // PRODUCTOS
        // ============================================

        mensaje.append("📦 *PRODUCTOS*\n\n");

        for (PedidoDetalle detalle : pedido.getDetalles()) {

            mensaje.append("▪ *")

                    .append(detalle.getNombre())

                    .append("*\n");

            // Si la talla es Unidad,
            // no mostrar talla ni color.

            boolean esUnidad = detalle.getTalla() != null

                    && "Unidad".equalsIgnoreCase(
                            detalle.getTalla().trim()
                    );

            if (!esUnidad && detalle.getTalla() != null

                    && !detalle.getTalla().isBlank()) {

                mensaje.append("Talla: ")

                        .append(detalle.getTalla())

                        .append("\n");
            }

            if (!esUnidad && detalle.getColor() != null

                    && !detalle.getColor().isBlank()) {

                mensaje.append("Color: ")

                        .append(detalle.getColor())

                        .append("\n");
            }

            mensaje.append("Cantidad: ")

                    .append(detalle.getCantidad())

                    .append("\n");

            mensaje.append("Precio unitario: ")

                    .append(
                            detalle.getPrecioUnitario()
                                    .toPlainString()
                    )

                    .append(" USD");

            if (detalle.getPrecioUnitarioCup() != null) {

                mensaje.append(" / ")

                        .append(
                                detalle.getPrecioUnitarioCup()
                                        .toPlainString()
                        )

                        .append(" CUP");
            }

            mensaje.append("\nSubtotal: ")

                    .append(
                            detalle.getSubtotal()
                                    .toPlainString()
                    )

                    .append(" USD");

            if (detalle.getSubtotalCup() != null) {

                mensaje.append(" / ")

                        .append(
                                detalle.getSubtotalCup()
                                        .toPlainString()
                        )

                        .append(" CUP");
            }

            mensaje.append("\n\n");
        }

        // ============================================
        // TOTAL DE PRODUCTOS
        // ============================================

        mensaje.append("💰 *Total a pagar:*\n")

                .append(
                        pedido.getSubtotalProductos()
                                .toPlainString()
                )

                .append(" USD\n");

        if (pedido.getSubtotalProductosCup() != null) {

            mensaje.append(
                            pedido.getSubtotalProductosCup()
                                    .toPlainString()
                    )

                    .append(" CUP\n");
        }

        mensaje.append("\n");

        // ============================================
        // INFORMACION DE ENTREGA
        // ============================================

        if (pedido.isPagaMensajeria()) {

            mensaje.append(
                    "🚚 *ENTREGA A DOMICILIO*\n"
            );

            if (pedido.getKilometrosFacturables() != null) {

                mensaje.append("Distancia: ")

                        .append(
                                pedido.getKilometrosFacturables()
                                        .toPlainString()
                        )

                        .append(" km\n");
            }

            if (pedido.getCostoMensajeria() != null) {

                mensaje.append("Mensajería: ")

                        .append(
                                pedido.getCostoMensajeria()
                                        .toPlainString()
                        )

                        .append(" CUP\n");

            } else {

                mensaje.append(
                        "Mensajería: pendiente de cotización.\n"
                );
            }

            mensaje.append("📍 Dirección: ")

                    .append(pedido.getDireccionEntrega())

                    .append("\n");

            if (pedido.getReferenciaEntrega() != null) {

                mensaje.append("Referencia: ")

                        .append(pedido.getReferenciaEntrega())

                        .append("\n");
            }

        } else {

            mensaje.append(
                    "🏪 *RECOGIDA EN TIENDA*\n"
            );

            mensaje.append(
                    "Mensajería: No aplica.\n"
            );

            mensaje.append("📍 Dirección: ")

                    .append(pedido.getDireccionRecogida())

                    .append("\n");
        }

        // ============================================
        // TOTAL GENERAL
        // ============================================

        if (pedido.getTotalCup() != null) {

            mensaje.append("\n💵 *Total a pagar en CUP: ")

                    .append(
                            pedido.getTotalCup().toPlainString()
                    )

                    .append(" CUP*\n");

        } else if (

                pedido.getSubtotalProductosCup() != null

                && pedido.isPagaMensajeria()

        ) {

            mensaje.append(

                    "\nTotal en CUP pendiente de mensajería.\n"
            );
        }

        // ============================================
        // DATOS DEL CLIENTE
        // ============================================

        mensaje.append("\n👤 *DATOS DEL CLIENTE*\n");

        mensaje.append("Nombre: ")

                .append(pedido.getNombreCliente())

                .append(" ")

                .append(pedido.getApellidoCliente())

                .append("\n");

        mensaje.append("📱 Teléfono: ")

                .append(pedido.getTelefono())

                .append("\n");

        if (pedido.getObservaciones() != null) {

            mensaje.append("📝 Observaciones: ")

                    .append(pedido.getObservaciones())

                    .append("\n");
        }

        if (urlConsulta != null) {

            mensaje.append("\n🔗 *Consultar vale:*\n")

                    .append(urlConsulta)

                    .append("\n");
        }

        return mensaje.toString();
    }

    // ============================================
    // ESTADO VISIBLE PARA EL CLIENTE
    // ============================================

    private String estadoParaCliente(Pedido pedido) {

        if ("APROBADO_SIN_REBAJAR".equals(
                pedido.getEstado()
        )) {

            return "APROBADO";
        }

        return pedido.getEstado();
    }

    // ============================================
    // AGRUPAR PRODUCTOS REPETIDOS
    // ============================================

    private Map<ClaveProducto, Integer> agruparProductos(
            List<CrearPedidoDTO.ProductoPedidoDTO> productos
    ) {

        if (productos == null

                || productos.isEmpty()

                || productos.size() > 100) {

            throw invalido(

                    "El pedido debe contener "
                            + "entre 1 y 100 líneas."
            );
        }

        Map<ClaveProducto, Integer> resultado =

                new LinkedHashMap<>();

        for (CrearPedidoDTO.ProductoPedidoDTO item
                : productos) {

            if (item == null

                    || item.productoId() == null

                    || item.productoId() <= 0

                    || item.cantidad() == null

                    || item.cantidad() <= 0

                    || item.cantidad() > 1000) {

                throw invalido(
                        "Producto o cantidad inválidos."
                );
            }

            String talla = normalizarTalla(

                    requerido(
                            item.talla(),
                            "talla",
                            20
                    )
            );

            ClaveProducto clave = new ClaveProducto(

                    item.productoId(),

                    talla
            );

            int cantidadTotal = resultado.merge(

                    clave,

                    item.cantidad(),

                    Integer::sum
            );

            if (cantidadTotal > 1000) {

                throw invalido(

                        "La cantidad de una talla "
                                + "supera el límite permitido."
                );
            }
        }

        return resultado;
    }

    // ============================================
    // VALIDAR COORDENADAS
    // ============================================

    private void validarCoordenadas(

            BigDecimal latitud,

            BigDecimal longitud

    ) {

        if (latitud == null && longitud == null) {

            return;
        }

        if (latitud == null || longitud == null) {

            throw invalido(
                    "Las coordenadas están incompletas."
            );
        }

        if (latitud.compareTo(
                    BigDecimal.valueOf(-90)
                ) < 0

                || latitud.compareTo(
                        BigDecimal.valueOf(90)
                ) > 0

                || longitud.compareTo(
                        BigDecimal.valueOf(-180)
                ) < 0

                || longitud.compareTo(
                        BigDecimal.valueOf(180)
                ) > 0) {

            throw invalido(
                    "Las coordenadas no son válidas."
            );
        }
    }

    // ============================================
    // COMPARAR IMPORTES DECIMALES
    // ============================================

    private static boolean decimalesIguales(

            BigDecimal a,

            BigDecimal b

    ) {

        if (a == null || b == null) {

            return a == b;
        }

        return a.compareTo(b) == 0;
    }

    // ============================================
    // NORMALIZAR TALLAS
    // ============================================

    private static String normalizarTalla(String talla) {

        return talla.strip()

                .replaceAll("\\s+", " ")

                .toLowerCase(Locale.ROOT);
    }

    // ============================================
    // VALIDAR TELEFONO
    // ============================================

    private static String normalizarTelefono(
            String telefono
    ) {

        String valor = requerido(

                telefono,

                "teléfono",

                40

        ).replaceAll("[\\s()\\-]", "");

        if (!valor.matches("\\+?[0-9]{7,15}")) {

            throw invalido(
                    "Número de teléfono inválido."
            );
        }

        return valor;
    }

    // ============================================
    // VALIDAR TEXTOS
    // ============================================

    private static String requerido(

            String valor,

            String campo,

            int maximo

    ) {

        String resultado = opcional(

                valor,

                campo,

                maximo
        );

        if (resultado == null) {

            throw invalido(
                    "Debes especificar " + campo + "."
            );
        }

        return resultado;
    }

    private static String opcional(

            String valor,

            String campo,

            int maximo

    ) {

        if (valor == null) {

            return null;
        }

        String resultado = valor.strip()

                .replaceAll("\\s+", " ");

        if (resultado.isEmpty()) {

            return null;
        }

        if (resultado.length() > maximo

                || resultado.indexOf(0) >= 0) {

            throw invalido(
                    "Valor inválido para " + campo + "."
            );
        }

        return resultado;
    }

    // ============================================
    // GESTIONAR ERRORES
    // ============================================

    private static ResponseStatusException invalido(
            String mensaje
    ) {

        return new ResponseStatusException(

                HttpStatus.BAD_REQUEST,

                mensaje
        );
    }

    private static ResponseStatusException conflicto(
            String mensaje
    ) {

        return new ResponseStatusException(

                HttpStatus.CONFLICT,

                mensaje
        );
    }
}