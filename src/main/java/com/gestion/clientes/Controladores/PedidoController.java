package com.gestion.clientes.Controladores;

import com.gestion.clientes.DTO.CrearPedidoDTO;
import com.gestion.clientes.DTO.PedidoResponseDTO;
import com.gestion.clientes.DTO.CambiarEstadoPedidoDTO;

import com.gestion.clientes.Entidades.EstadoPedido;

import com.gestion.clientes.Servicios.PedidoService;
import com.gestion.clientes.Servicios.EstadoPedidoService;

import org.springframework.dao.DataIntegrityViolationException;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class PedidoController {

    private final PedidoService pedidoService;

    private final EstadoPedidoService estadoPedidoService;

    public PedidoController(

            PedidoService pedidoService,

            EstadoPedidoService estadoPedidoService
    ) {

        this.pedidoService = pedidoService;

        this.estadoPedidoService = estadoPedidoService;
    }

    // ============================================
    // 1. CREAR PEDIDO
    // ACCESO PUBLICO
    // ============================================

    @PostMapping("/pedidos")
    public ResponseEntity<PedidoResponseDTO> crearPedido(

            @RequestBody CrearPedidoDTO solicitud
    ) {

        PedidoResponseDTO pedido =
                pedidoService.crear(solicitud);

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(pedido);
    }

    // ============================================
    // 2. CONSULTAR VALE MEDIANTE ENLACE UNICO
    // ============================================

    @GetMapping("/pedidos/{token}")
    public ResponseEntity<PedidoResponseDTO.ResumenPublico>
            consultarVale(

                    @PathVariable("token") UUID token
            ) {

        PedidoResponseDTO.ResumenPublico vale =
                pedidoService.consultar(token);

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .header(
                        "X-Robots-Tag",
                        "noindex, nofollow"
                )

                .body(vale);
    }

    // ============================================
    // 3. LISTAR PEDIDOS
    // EXCLUSIVO DEL ADMINISTRADOR
    // ============================================

    @GetMapping("/admin/pedidos")
    public ResponseEntity<Page<PedidoResponseDTO>>
            listarPedidos(

                    @RequestParam(
                            name = "page",
                            defaultValue = "0"
                    ) int page,

                    @RequestParam(
                            name = "size",
                            defaultValue = "20"
                    ) int size,

                    @RequestParam(
                            name = "estado",
                            required = false
                    ) String estado
            ) {

        if (page < 0 || size < 1 || size > 100) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Parámetros de paginación inválidos."
            );
        }

        Page<PedidoResponseDTO> pedidos =
                pedidoService.listarAdmin(

                        estado,

                        PageRequest.of(page, size)
                );

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(pedidos);
    }

    // ============================================
    // 4. OBTENER PEDIDO COMPLETO
    // EXCLUSIVO DEL ADMINISTRADOR
    // ============================================

    @GetMapping("/admin/pedidos/{id}")
    public ResponseEntity<PedidoResponseDTO> obtenerPedido(

            @PathVariable("id") Long id
    ) {

        if (id == null || id <= 0) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Identificador de pedido inválido."
            );
        }

        PedidoResponseDTO pedido =
                pedidoService.obtenerAdmin(id);

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(pedido);
    }

    // ============================================
    // 5. CAMBIAR ESTADO DEL PEDIDO
    // EXCLUSIVO DEL ADMINISTRADOR
    // ============================================

    @PatchMapping("/admin/pedidos/{id}/estado")
    public ResponseEntity<PedidoResponseDTO> cambiarEstado(

            @PathVariable("id") Long id,

            @RequestBody CambiarEstadoPedidoDTO solicitud
    ) {

        if (solicitud == null

                || solicitud.estado() == null

                || solicitud.estado().isBlank()) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Debes indicar el nuevo estado."
            );
        }

        EstadoPedido nuevoEstado;

        try {

            nuevoEstado = EstadoPedido.valueOf(

                    solicitud.estado()

                            .trim()

                            .toUpperCase(Locale.ROOT)
            );

        } catch (IllegalArgumentException e) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "El estado indicado no es válido."
            );
        }

        PedidoResponseDTO pedidoActualizado =
                estadoPedidoService.cambiarEstado(

                        id,

                        nuevoEstado
                );

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(pedidoActualizado);
    }

    // ============================================
    // 6. GESTIONAR ERRORES
    // ============================================

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>>
            gestionarError(

                    ResponseStatusException exception
            ) {

        String mensaje = exception.getReason() == null

                ? "No se pudo procesar el pedido."

                : exception.getReason();

        return ResponseEntity

                .status(exception.getStatusCode())

                .cacheControl(CacheControl.noStore())

                .body(Map.of("error", mensaje));
    }

    // ============================================
    // 7. GESTIONAR CONFLICTOS DE BASE DE DATOS
    // ============================================

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, String>>
            gestionarConflicto() {

        return ResponseEntity

                .status(HttpStatus.CONFLICT)

                .cacheControl(CacheControl.noStore())

                .body(

                        Map.of(

                                "error",

                                "No se pudo completar la operación. "
                                + "Comprueba el pedido y reintenta."
                        )
                );
    }
}