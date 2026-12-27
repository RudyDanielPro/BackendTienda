package com.gestion.clientes.Controladores;

import com.gestion.clientes.Servicios.ReinicioTiendaService;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/tienda/reinicio")
public class ReinicioTiendaController {

    private final ReinicioTiendaService servicio;

    public ReinicioTiendaController(

            ReinicioTiendaService servicio

    ) {

        this.servicio = servicio;
    }

    // ============================================
    // SOLICITUD DE BORRADO
    // ============================================

    public record SolicitudReinicio(

            String confirmacion,

            UUID tokenConfirmacion

    ) {}

    // ============================================
    // CONSULTAR RESUMEN ANTES DEL BORRADO
    // ============================================

    @GetMapping
    public ResponseEntity<ReinicioTiendaService.VistaPrevia>
            consultar() {

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(servicio.consultar());
    }

    // ============================================
    // EJECUTAR BORRADO TOTAL
    // ============================================

    @PostMapping
    public ResponseEntity<ReinicioTiendaService.ResultadoReinicio>
            borrarTodo(

                    @RequestBody(required = false)
                    SolicitudReinicio solicitud

            ) {

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(servicio.borrarTodo(

                        solicitud == null
                                ? null
                                : solicitud.confirmacion(),

                        solicitud == null
                                ? null
                                : solicitud.tokenConfirmacion()
                ));
    }

    // ============================================
    // GESTIONAR ERRORES
    // ============================================

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> gestionarError(

            ResponseStatusException exception

    ) {

        String mensaje = exception.getReason() == null

                ? "No se pudo procesar el reinicio de la tienda."

                : exception.getReason();

        return ResponseEntity

                .status(exception.getStatusCode())

                .cacheControl(CacheControl.noStore())

                .body(Map.of(

                        "mensaje",

                        mensaje
                ));
    }
}