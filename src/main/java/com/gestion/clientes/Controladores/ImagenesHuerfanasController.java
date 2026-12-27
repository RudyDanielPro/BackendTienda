package com.gestion.clientes.Controladores;

import com.gestion.clientes.Servicios.ImagenesHuerfanasService;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/cloudinary/huerfanas")
public class ImagenesHuerfanasController {

    private final ImagenesHuerfanasService servicio;

    public ImagenesHuerfanasController(

            ImagenesHuerfanasService servicio

    ) {

        this.servicio = servicio;
    }

    // ============================================
    // SOLICITUD DE LIMPIEZA
    // ============================================

    public record SolicitudLimpieza(

            String confirmacion,

            List<String> publicIds

    ) {}

    // ============================================
    // CONSULTAR IMAGENES HUERFANAS
    // ============================================

    @GetMapping
    public ResponseEntity<ImagenesHuerfanasService.VistaPrevia>
            consultar() {

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(servicio.consultar());
    }

    // ============================================
    // ENCOLAR IMAGENES PARA ELIMINAR
    // ============================================

    @PostMapping("/encolar")
    public ResponseEntity<ImagenesHuerfanasService.ResultadoLimpieza>
            encolar(

                    @RequestBody(required = false)
                    SolicitudLimpieza solicitud

            ) {

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(servicio.encolar(

                        solicitud == null
                                ? null
                                : solicitud.confirmacion(),

                        solicitud == null
                                ? null
                                : solicitud.publicIds()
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

                ? "No se pudo procesar la limpieza de imágenes."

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