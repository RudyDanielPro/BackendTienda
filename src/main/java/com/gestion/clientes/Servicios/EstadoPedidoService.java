package com.gestion.clientes.Servicios;

import com.gestion.clientes.DTO.PedidoResponseDTO;

import com.gestion.clientes.Entidades.EstadoPedido;
import com.gestion.clientes.Entidades.Pedido;
import com.gestion.clientes.Entidades.PedidoDetalle;
import com.gestion.clientes.Entidades.Producto;
import com.gestion.clientes.Entidades.ProductoTalla;

import com.gestion.clientes.Repositorios.PedidoRepository;
import com.gestion.clientes.Repositorios.ProductoRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

@Service
public class EstadoPedidoService {

    private final PedidoRepository pedidoRepository;
    private final ProductoRepository productoRepository;
    private final PedidoService pedidoService;

    public EstadoPedidoService(

            PedidoRepository pedidoRepository,

            ProductoRepository productoRepository,

            PedidoService pedidoService
    ) {

        this.pedidoRepository = pedidoRepository;
        this.productoRepository = productoRepository;
        this.pedidoService = pedidoService;
    }

    // Representa un cambio de existencias.

    private record AjusteInventario(

            ProductoTalla talla,

            int nuevoStock

    ) {}

    // ============================================
    // CAMBIAR ESTADO DEL PEDIDO
    // ============================================

    @Transactional
    public PedidoResponseDTO cambiarEstado(

            Long pedidoId,

            EstadoPedido nuevoEstado
    ) {

        if (pedidoId == null || pedidoId <= 0) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Identificador de pedido inválido."
            );
        }

        if (nuevoEstado == null) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Debes indicar un estado válido."
            );
        }

        // Bloquear el pedido hasta finalizar la operación.

        Pedido pedido = pedidoRepository
                .buscarParaActualizar(pedidoId)

                .orElseThrow(() ->

                        new ResponseStatusException(

                                HttpStatus.NOT_FOUND,

                                "Pedido no encontrado."
                        )
                );

        EstadoPedido estadoAnterior;

        try {

            estadoAnterior = EstadoPedido.valueOf(
                    pedido.getEstado()
            );

        } catch (IllegalArgumentException
                 | NullPointerException e) {

            throw new ResponseStatusException(

                    HttpStatus.CONFLICT,

                    "El pedido tiene un estado inválido."
            );
        }

        // ============================================
        // EVITAR REPETIR LA MISMA OPERACION
        // ============================================

        if (estadoAnterior == nuevoEstado) {

            return pedidoService.obtenerAdmin(pedidoId);
        }

        // No se puede aprobar una entrega sin conocer su importe.
        // Un costo de 0.00 CUP representa una entrega gratuita.
        if ((nuevoEstado == EstadoPedido.APROBADO
                || nuevoEstado == EstadoPedido.APROBADO_SIN_REBAJAR)
                && pedido.isPagaMensajeria()
                && (pedido.getCostoMensajeria() == null
                    || pedido.getCostoMensajeria().signum() < 0)) {

            throw conflicto(
                    "Debes cotizar la mensajería antes de aprobar el vale."
            );
        }

        boolean descuentoAnterior =
                estadoAnterior.isDescuentaInventario();

        boolean descuentoNuevo =
                nuevoEstado.isDescuentaInventario();

        // ============================================
        // DESCONTAR INVENTARIO
        // ============================================

        if (!descuentoAnterior && descuentoNuevo) {

            modificarInventario(pedido, true);
        }

        // ============================================
        // DEVOLVER INVENTARIO
        // ============================================

        else if (descuentoAnterior && !descuentoNuevo) {

            modificarInventario(pedido, false);
        }

        // ============================================
        // GUARDAR NUEVO ESTADO
        // ============================================

        // Guardar la fecha junto con el estado y el inventario,
        // en la misma transaccion. Los estados repetidos ya
        // retornaron sin modificar la venta.
        if (nuevoEstado == EstadoPedido.APROBADO) {

            pedido.setFechaAprobacion(Instant.now());

        } else {

            // Si se anula la aprobacion, deja de contar como venta.
            // Una nueva aprobacion tendra su propia fecha.
            pedido.setFechaAprobacion(null);
        }

        pedido.setEstado(nuevoEstado.name());

        pedidoRepository.saveAndFlush(pedido);

        return pedidoService.obtenerAdmin(pedidoId);
    }

    // ============================================
    // COTIZAR MENSAJERIA MANUALMENTE EN CUP
    // ============================================

    @Transactional
    public PedidoResponseDTO cotizarMensajeria(
            Long pedidoId,
            BigDecimal costoCup
    ) {
        if (pedidoId == null || pedidoId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Identificador de pedido inválido."
            );
        }

        // costo_mensajeria es NUMERIC(15, 2).
        // Cero es válido; null no equivale a cero.
        if (costoCup == null
                || costoCup.signum() < 0
                || costoCup.compareTo(new BigDecimal("9999999999999.99")) > 0
                || costoCup.stripTrailingZeros().scale() > 2) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Indica un costo en CUP no negativo con hasta dos decimales."
            );
        }

        Pedido pedido = pedidoRepository.buscarParaActualizar(pedidoId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Pedido no encontrado."
                ));

        if (!pedido.isPagaMensajeria()) {
            throw conflicto("Este vale corresponde a una recogida en tienda.");
        }

        // Evita cambiar un importe que el cliente ya recibió aprobado.
        if (!EstadoPedido.PENDIENTE.name().equals(pedido.getEstado())) {
            throw conflicto("Solo puedes cotizar un vale pendiente.");
        }

        // No reemplazar las coordenadas ni la dirección original.
        // Una cotización manual no se basa en kilómetros facturables.
        pedido.setCostoMensajeria(costoCup.setScale(2, RoundingMode.UNNECESSARY));
        pedido.setDistanciaRealKm(null);
        pedido.setKilometrosFacturables(null);
        pedido.setProveedorRuta(null);

        // El importe total se obtiene de subtotalProductosCup +
        // costoMensajeria, con la tasa histórica del vale.
        // No descontar inventario, cambiar estado ni enviar otro correo.
        pedidoRepository.saveAndFlush(pedido);

        return pedidoService.obtenerAdmin(pedidoId);
    }

    // ============================================
    // MODIFICAR INVENTARIO
    // ============================================

    private void modificarInventario(

            Pedido pedido,

            boolean descontar
    ) {

        if (pedido.getDetalles() == null
                || pedido.getDetalles().isEmpty()) {

            throw conflicto(
                    "El pedido no contiene productos."
            );
        }

        // Agrupar las cantidades por producto y talla.
        // TreeMap mantiene los productos ordenados por ID
        // para adquirir los bloqueos en un orden consistente.

        Map<Long, Map<String, Integer>> cantidades =
                new TreeMap<>();

        for (PedidoDetalle detalle : pedido.getDetalles()) {

            if (detalle.getProductoId() == null

                    || detalle.getTalla() == null

                    || detalle.getTalla().isBlank()

                    || detalle.getCantidad() == null

                    || detalle.getCantidad() <= 0) {

                throw conflicto(
                        "El pedido contiene detalles inválidos."
                );
            }

            Map<String, Integer> tallasProducto =
                    cantidades.computeIfAbsent(

                            detalle.getProductoId(),

                            id -> new TreeMap<>()
                    );

            String tallaNormalizada =
                    normalizarTalla(detalle.getTalla());

            tallasProducto.merge(

                    tallaNormalizada,

                    detalle.getCantidad(),

                    Integer::sum
            );
        }

        List<AjusteInventario> ajustes =
                new ArrayList<>();

        // ============================================
        // VERIFICAR Y BLOQUEAR TODOS LOS PRODUCTOS
        // ============================================

        for (Map.Entry<Long, Map<String, Integer>> entrada
                : cantidades.entrySet()) {

            Long productoId = entrada.getKey();

            Producto producto = productoRepository
                    .buscarParaActualizar(productoId)

                    .orElseThrow(() -> conflicto(

                            "El producto con ID "
                            + productoId
                            + " ya no existe."
                    ));

            Map<String, Integer> tallasSolicitadas =
                    entrada.getValue();

            for (Map.Entry<String, Integer> item
                    : tallasSolicitadas.entrySet()) {

                String tallaBuscada = item.getKey();

                int cantidad = item.getValue();

                List<ProductoTalla> coincidencias =
                        producto.getTallas()

                                .stream()

                                .filter(talla ->

                                        talla.getTalla() != null

                                        && normalizarTalla(
                                                talla.getTalla()
                                        ).equals(tallaBuscada)
                                )

                                .toList();

                if (coincidencias.size() != 1) {

                    throw conflicto(

                            "No se puede identificar la talla "
                            + tallaBuscada
                            + " del producto "
                            + producto.getNombre()
                    );
                }

                ProductoTalla talla = coincidencias.get(0);

                Integer stockActual = talla.getStock();

                if (stockActual == null || stockActual < 0) {

                    throw conflicto(

                            "Inventario inválido para "
                            + producto.getNombre()
                    );
                }

                int nuevoStock;

                // ============================================
                // DESCONTAR EXISTENCIAS
                // ============================================

                if (descontar) {

                    if (stockActual < cantidad) {

                        throw conflicto(

                                "No hay existencias suficientes de "
                                + producto.getNombre()

                                + ", talla "
                                + talla.getTalla()

                                + ". Disponibles: "
                                + stockActual

                                + ". Solicitadas: "
                                + cantidad
                        );
                    }

                    nuevoStock = stockActual - cantidad;

                } else {

                    // ========================================
                    // DEVOLVER EXISTENCIAS
                    // ========================================

                    long stockRestaurado =
                            (long) stockActual + cantidad;

                    if (stockRestaurado > Integer.MAX_VALUE) {

                        throw conflicto(

                                "La devolución supera el límite "
                                + "permitido de existencias."
                        );
                    }

                    nuevoStock = (int) stockRestaurado;
                }

                ajustes.add(

                        new AjusteInventario(

                                talla,

                                nuevoStock
                        )
                );
            }
        }

        // ============================================
        // APLICAR TODOS LOS AJUSTES
        // ============================================

        // Solo modificamos existencias después de
        // verificar todos los productos del pedido.

        for (AjusteInventario ajuste : ajustes) {

            ajuste.talla().setStock(
                    ajuste.nuevoStock()
            );
        }

        // Hibernate guardará los cambios al completar
        // la transacción junto con el estado del pedido.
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
    // GENERAR ERROR DE CONFLICTO
    // ============================================

    private static ResponseStatusException conflicto(

            String mensaje
    ) {

        return new ResponseStatusException(

                HttpStatus.CONFLICT,

                mensaje
        );
    }
}
