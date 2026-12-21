package com.gestion.clientes.Controladores;

import com.gestion.clientes.Servicios.GeocodificacionService;
import com.gestion.clientes.Servicios.ZonaMensajeriaService;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/api/public")
public class GeocodificacionController {

    private final GeocodificacionService geocodificacionService;

    private final ZonaMensajeriaService zonaMensajeria;

    public GeocodificacionController(

            GeocodificacionService geocodificacionService,

            ZonaMensajeriaService zonaMensajeria

    ) {

        this.geocodificacionService =
                geocodificacionService;

        this.zonaMensajeria =
                zonaMensajeria;
    }

    // ============================================
    // DATOS DE LA DIRECCION
    // ============================================

    public record BuscarDireccionDTO(

            String direccion

    ) {}

    // ============================================
    // COORDENADAS PARA VALIDAR COBERTURA
    // ============================================

    public record ValidarZonaDTO(

            BigDecimal latitud,

            BigDecimal longitud

    ) {}

    // ============================================
    // RESULTADO DE VALIDACION
    // ============================================

    public record ResultadoZonaDTO(

            boolean permitida,

            String mensaje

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
    // VALIDAR ZONA DE MENSAJERIA
    // ACCESO PUBLICO
    // ============================================

    @PostMapping(

            value = "/validar-zona-mensajeria",

            consumes = MediaType.APPLICATION_JSON_VALUE,

            produces = MediaType.APPLICATION_JSON_VALUE

    )
    public ResponseEntity<ResultadoZonaDTO>
            validarZonaMensajeria(

                    @RequestBody(required = false)
                    ValidarZonaDTO solicitud

            ) {

        if (

                solicitud == null

                || solicitud.latitud() == null

                || solicitud.longitud() == null

        ) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Debes indicar las coordenadas de entrega."
            );
        }

        BigDecimal latitud =
                solicitud.latitud();

        BigDecimal longitud =
                solicitud.longitud();

        if (

                latitud.compareTo(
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
                ) > 0

        ) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Las coordenadas no son válidas."
            );
        }

        boolean permitida = zonaMensajeria.contiene(

                latitud,

                longitud
        );

        String mensaje = permitida

                ? "La ubicación está dentro de nuestra zona de mensajería."

                : "Lo sentimos, no realizamos entregas en esta ubicación. "
                        + "Puedes seleccionar recogida en tienda.";

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(

                        new ResultadoZonaDTO(

                                permitida,

                                mensaje
                        )
                );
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