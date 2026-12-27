package com.gestion.clientes.Controladores;

import com.gestion.clientes.DTO.PedidoResponseDTO;
import com.gestion.clientes.Servicios.EstadoPedidoService;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/pedidos")
public class CotizacionMensajeriaController {

    private final EstadoPedidoService estadoPedidoService;

    public CotizacionMensajeriaController(
            EstadoPedidoService estadoPedidoService
    ) {
        this.estadoPedidoService = estadoPedidoService;
    }

    public record CotizacionMensajeriaDTO(
            BigDecimal costoMensajeria
    ) {}

    @PatchMapping("/{id}/mensajeria")
    public ResponseEntity<PedidoResponseDTO> cotizar(
            @PathVariable("id") Long id,
            @RequestBody CotizacionMensajeriaDTO solicitud
    ) {
        PedidoResponseDTO pedido = estadoPedidoService.cotizarMensajeria(
                id,
                solicitud == null ? null : solicitud.costoMensajeria()
        );

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(pedido);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> gestionarError(
            ResponseStatusException exception
    ) {
        String mensaje = exception.getReason() == null
                ? "No se pudo cotizar la mensajería."
                : exception.getReason();

        return ResponseEntity.status(exception.getStatusCode())
                .cacheControl(CacheControl.noStore())
                .body(Map.of("error", mensaje));
    }
}
