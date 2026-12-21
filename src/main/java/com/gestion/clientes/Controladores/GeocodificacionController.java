package com.gestion.clientes.Controladores;

import com.gestion.clientes.Servicios.GeocodificacionService;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/public")
public class GeocodificacionController {

    private final GeocodificacionService geocodificacionService;

    public GeocodificacionController(

            GeocodificacionService geocodificacionService

    ) {

        this.geocodificacionService = geocodificacionService;
    }

    // ============================================
    // DATOS DE LA DIRECCION
    // ============================================

    public record BuscarDireccionDTO(

            String direccion

    ) {}

    // ============================================
    // BUSCAR DIRECCION DE ENTREGA
    // ACCESO PUBLICO
    // ============================================

    @PostMapping(

            value = "/geocodificar-direccion",

            consumes = MediaType.APPLICATION_JSON_VALUE,

            produces = MediaType.APPLICATION_JSON_VALUE

    )
    public ResponseEntity<GeocodificacionService.ResultadoGeocodificacion>
            buscarDireccion(

                    @RequestBody(required = false)
                    BuscarDireccionDTO solicitud

            ) {

        if (solicitud == null) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Debes indicar una dirección."
            );
        }

        GeocodificacionService.ResultadoGeocodificacion resultado =

                geocodificacionService.buscar(

                        solicitud.direccion()
                );

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(resultado);
    }

    // ============================================
    // GESTIONAR ERRORES
    // ============================================

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> gestionarError(

            ResponseStatusException exception

    ) {

        String mensaje = exception.getReason() == null

                ? "No se pudo consultar la dirección."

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