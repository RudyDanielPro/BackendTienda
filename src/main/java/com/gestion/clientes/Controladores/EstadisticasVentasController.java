package com.gestion.clientes.Controladores;

import com.gestion.clientes.Servicios.EstadisticasVentasService;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/estadisticas")
public class EstadisticasVentasController {

    private final EstadisticasVentasService estadisticasVentasService;

    public EstadisticasVentasController(

            EstadisticasVentasService estadisticasVentasService

    ) {

        this.estadisticasVentasService = estadisticasVentasService;

    }

    // ============================================
    // CONSULTAR ESTADISTICAS DE VENTAS
    // ============================================

    @GetMapping("/ventas")
    public ResponseEntity<EstadisticasVentasService.EstadisticasVentasDTO>
            consultarEstadisticas(

                    @RequestParam(
                            name = "anio",
                            required = false
                    )
                    Integer anio,

                    @RequestParam(
                            name = "mes",
                            required = false
                    )
                    Integer mes

            ) {

        EstadisticasVentasService.EstadisticasVentasDTO resultado =

                estadisticasVentasService.consultar(

                        anio,

                        mes

                );

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(resultado);

    }

    // ============================================
    // CONSULTAR TODOS LOS PRODUCTOS VENDIDOS
    // ============================================

    @GetMapping("/ventas/productos")
    public ResponseEntity<EstadisticasVentasService.ProductosVendidosDTO>
            consultarProductosVendidos(

                    @RequestParam(
                            name = "anio",
                            required = false
                    )
                    Integer anio,

                    @RequestParam(
                            name = "mes",
                            required = false
                    )
                    Integer mes

            ) {

        EstadisticasVentasService.ProductosVendidosDTO resultado =

                estadisticasVentasService.consultarProductosVendidos(

                        anio,

                        mes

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

                ? "No se pudieron consultar las estadísticas."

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