package com.gestion.clientes.Servicios;

import com.gestion.clientes.Entidades.MovimientoInventarioQr;
import com.gestion.clientes.Entidades.Producto;
import com.gestion.clientes.Entidades.ProductoTalla;

import com.gestion.clientes.Repositorios.MovimientoInventarioQrRepository;
import com.gestion.clientes.Repositorios.ProductoRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class MovimientoInventarioQrService {

    private final ProductoRepository productoRepository;

    private final MovimientoInventarioQrRepository movimientoRepository;

    private final TasaCambioService tasaCambioService;

    public MovimientoInventarioQrService(

            ProductoRepository productoRepository,

            MovimientoInventarioQrRepository movimientoRepository,

            TasaCambioService tasaCambioService

    ) {

        this.productoRepository = productoRepository;

        this.movimientoRepository = movimientoRepository;

        this.tasaCambioService = tasaCambioService;
    }

    // ============================================
    // RESULTADO DE LA OPERACION
    // ============================================

    public record ResultadoMovimiento(

            UUID idSolicitud,

            MovimientoInventarioQr.Tipo tipo,

            Long productoId,

            String nombre,

            String talla,

            int cantidad,

            int stockAnterior,

            int stock,

            Instant fechaMovimiento,

            boolean repetido,

            String mensaje

    ) {}

    // ============================================
    // REGISTRAR VENTA O ENTRADA DE MERCANCIA
    // ============================================

    @Transactional
    public ResultadoMovimiento registrar(

            Long productoId,

            String talla,

            Integer cantidad,

            MovimientoInventarioQr.Tipo tipo,

            UUID idSolicitud

    ) {

        validarSolicitud(
                productoId,
                talla,
                cantidad,
                tipo,
                idSolicitud
        );

        // ========================================
        // EVITAR OPERACIONES DUPLICADAS
        // ========================================

        Optional<MovimientoInventarioQr> anterior =

                movimientoRepository.findByIdSolicitud(
                        idSolicitud
                );

        if (anterior.isPresent()) {

            return recuperar(
                    anterior.get(),
                    productoId,
                    talla,
                    cantidad,
                    tipo
            );
        }

        // ========================================
        // BUSCAR Y BLOQUEAR EL PRODUCTO
        // ========================================

        Producto producto = productoRepository

                .buscarParaActualizar(productoId)

                .orElseThrow(() ->
                        new ResponseStatusException(

                                HttpStatus.NOT_FOUND,

                                "Producto no encontrado."
                        )
                );

        // Comprobar nuevamente despues del bloqueo
        // para evitar descuentos simultaneos duplicados.

        anterior = movimientoRepository.findByIdSolicitud(
                idSolicitud
        );

        if (anterior.isPresent()) {

            return recuperar(
                    anterior.get(),
                    productoId,
                    talla,
                    cantidad,
                    tipo
            );
        }

        // ========================================
        // BUSCAR LA TALLA
        // ========================================

        String tallaBuscada = normalizarTalla(talla);

        List<ProductoTalla> coincidencias =

                producto.getTallas()

                        .stream()

                        .filter(t -> t.getTalla() != null

                                && normalizarTalla(
                                        t.getTalla()
                                ).equals(tallaBuscada)
                        )

                        .toList();

        if (coincidencias.isEmpty()) {

            throw new ResponseStatusException(

                    HttpStatus.NOT_FOUND,

                    "Talla no encontrada."
            );
        }

        if (coincidencias.size() != 1) {

            throw conflicto(
                    "La talla está duplicada en el producto."
            );
        }

        ProductoTalla tallaProducto = coincidencias.get(0);

        Integer stockActual = tallaProducto.getStock();

        if (stockActual == null || stockActual < 0) {

            throw conflicto(
                    "Las existencias actuales del producto son inválidas."
            );
        }

        int nuevoStock;

        BigDecimal precioUsd = null;

        BigDecimal precioCup = null;

        // ========================================
        // VENTA FISICA: REBAJAR INVENTARIO
        // ========================================

        if (tipo == MovimientoInventarioQr.Tipo.VENTA) {

            if (cantidad > stockActual) {

                throw conflicto(

                        "No hay existencias suficientes de "

                        + producto.getNombre()

                        + ", talla "

                        + tallaProducto.getTalla()

                        + ". Disponibles: "

                        + stockActual
                );
            }

            nuevoStock = stockActual - cantidad;

            // Guardar el precio que tenia el producto
            // en el momento de realizar la venta.

            precioUsd = producto.getPrecio();

            if (precioUsd == null || precioUsd.signum() < 0) {

                throw conflicto(
                        "El producto tiene un precio inválido."
                );
            }

            // Obtener la tasa de cambio actual.

            TasaCambioService.TasaCambioDTO tasa =

                    tasaCambioService.consultar();

            if (
                    tasa.configurada()

                    && tasa.cupPorUsd() != null
            ) {

                precioCup = tasaCambioService.convertirUsdACup(

                        precioUsd,

                        tasa.cupPorUsd()
                );
            }

        } else {

            // ====================================
            // ENTRADA: AUMENTAR INVENTARIO
            // ====================================

            long suma = (long) stockActual + cantidad;

            if (suma > Integer.MAX_VALUE) {

                throw conflicto(
                        "La cantidad supera el límite de existencias."
                );
            }

            nuevoStock = (int) suma;
        }

        // ========================================
        // CREAR EL REGISTRO DEL MOVIMIENTO
        // ========================================

        MovimientoInventarioQr movimiento =

                new MovimientoInventarioQr(

                        idSolicitud,

                        tipo,

                        producto.getId(),

                        producto.getNombre(),

                        tallaProducto.getTalla(),

                        cantidad,

                        stockActual,

                        nuevoStock,

                        precioUsd,

                        precioCup
                );

        // ========================================
        // ACTUALIZAR INVENTARIO
        // ========================================

        tallaProducto.setStock(nuevoStock);

        productoRepository.saveAndFlush(producto);

        // ========================================
        // GUARDAR HISTORIAL
        // ========================================

        // Si guardar el historial falla, la transaccion
        // tambien revierte la modificacion del inventario.

        MovimientoInventarioQr guardado =

                movimientoRepository.saveAndFlush(
                        movimiento
                );

        return construirResultado(
                guardado,
                false
        );
    }

    // ============================================
    // RECUPERAR OPERACION EXISTENTE
    // ============================================

    private ResultadoMovimiento recuperar(

            MovimientoInventarioQr anterior,

            Long productoId,

            String talla,

            Integer cantidad,

            MovimientoInventarioQr.Tipo tipo

    ) {

        if (

                !Objects.equals(
                        anterior.getProductoIdOriginal(),
                        productoId
                )

                || !normalizarTalla(
                        anterior.getTalla()
                ).equals(normalizarTalla(talla))

                || !Objects.equals(
                        anterior.getCantidad(),
                        cantidad
                )

                || anterior.getTipo() != tipo

        ) {

            throw conflicto(
                    "El identificador de la operación ya está en uso."
            );
        }

        return construirResultado(
                anterior,
                true
        );
    }

    // ============================================
    // CONSTRUIR RESPUESTA
    // ============================================

    private ResultadoMovimiento construirResultado(

            MovimientoInventarioQr movimiento,

            boolean repetido

    ) {

        String mensaje = repetido

                ? "La operación ya estaba registrada. No se modificó el inventario."

                : movimiento.getTipo() == MovimientoInventarioQr.Tipo.VENTA

                    ? "Venta física registrada correctamente."

                    : "Entrada de mercancía registrada correctamente.";

        return new ResultadoMovimiento(

                movimiento.getIdSolicitud(),

                movimiento.getTipo(),

                movimiento.getProductoIdOriginal(),

                movimiento.getNombreProducto(),

                movimiento.getTalla(),

                movimiento.getCantidad(),

                movimiento.getStockAnterior(),

                movimiento.getStockResultante(),

                movimiento.getFechaMovimiento(),

                repetido,

                mensaje
        );
    }

    // ============================================
    // VALIDACIONES
    // ============================================

    private void validarSolicitud(

            Long productoId,

            String talla,

            Integer cantidad,

            MovimientoInventarioQr.Tipo tipo,

            UUID idSolicitud

    ) {

        if (productoId == null || productoId <= 0) {

            throw invalido(
                    "Identificador de producto inválido."
            );
        }

        if (

                talla == null

                || talla.isBlank()

                || talla.trim().length() > 20

        ) {

            throw invalido(
                    "Talla inválida."
            );
        }

        if (cantidad == null || cantidad <= 0) {

            throw invalido(
                    "Cantidad inválida."
            );
        }

        if (tipo == null) {

            throw invalido(
                    "Debes indicar si es una venta o una entrada."
            );
        }

        if (idSolicitud == null) {

            throw invalido(
                    "Falta el identificador único de la operación."
            );
        }
    }

    // ============================================
    // NORMALIZAR TALLA
    // ============================================

    private String normalizarTalla(String talla) {

        return talla.trim().toLowerCase(Locale.ROOT);
    }

    // ============================================
    // MANEJO DE ERRORES
    // ============================================

    private ResponseStatusException invalido(
            String mensaje
    ) {

        return new ResponseStatusException(

                HttpStatus.BAD_REQUEST,

                mensaje
        );
    }

    private ResponseStatusException conflicto(
            String mensaje
    ) {

        return new ResponseStatusException(

                HttpStatus.CONFLICT,

                mensaje
        );
    }
}