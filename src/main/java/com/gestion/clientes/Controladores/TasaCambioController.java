package com.gestion.clientes.Controladores;

import com.gestion.clientes.Servicios.TasaCambioService;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class TasaCambioController {

    private final TasaCambioService tasaCambioService;

    public TasaCambioController(

            TasaCambioService tasaCambioService
    ) {

        this.tasaCambioService = tasaCambioService;
    }

    // ============================================
    // DTO PARA ACTUALIZAR LA TASA
    // ============================================

    public record ActualizarTasaDTO(

            BigDecimal cupPorUsd

    ) {}

    // ============================================
    // CONSULTAR TASA - ACCESO PUBLICO
    // ============================================

    @GetMapping("/admin/tasa-cambio")
    public ResponseEntity<TasaCambioService.TasaCambioDTO>
            consultarTasa() {

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(tasaCambioService.consultar());
    }

    // ============================================
    // ACTUALIZAR TASA
    // EXCLUSIVO DEL ADMINISTRADOR
    // ============================================

    @PutMapping("/admin/tasa-cambio")
    public ResponseEntity<TasaCambioService.TasaCambioDTO>
            actualizarTasa(

                    @RequestBody ActualizarTasaDTO solicitud
            ) {

        if (solicitud == null

                || solicitud.cupPorUsd() == null) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Debes indicar la nueva tasa de cambio."
            );
        }

        TasaCambioService.TasaCambioDTO resultado =

                tasaCambioService.actualizar(

                        solicitud.cupPorUsd()
                );

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(resultado);
    }

    // ============================================
    // GESTIONAR ERRORES
    // ============================================

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>>
            gestionarError(ResponseStatusException exception) {

        String mensaje = exception.getReason() == null

                ? "No se pudo procesar la tasa de cambio."

                : exception.getReason();

        return ResponseEntity

                .status(exception.getStatusCode())

                .cacheControl(CacheControl.noStore())

                .body(Map.of("mensaje", mensaje));
    }
}