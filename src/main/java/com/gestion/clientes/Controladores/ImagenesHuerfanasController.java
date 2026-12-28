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

    public record SolicitudLimpieza(
            String confirmacion,
            List<String> publicIds
    ) {}

    public record SolicitudClasificacion(
            ImagenesHuerfanasService.AccionClasificacion accion,
            String confirmacion,
            List<String> publicIds
    ) {}

    @PostMapping("/clasificar")
    public ResponseEntity<ImagenesHuerfanasService.ResultadoClasificacion> clasificar(
            @RequestBody(required = false) SolicitudClasificacion solicitud
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(servicio.clasificar(
                        solicitud == null ? null : solicitud.accion(),
                        solicitud == null ? null : solicitud.confirmacion(),
                        solicitud == null ? null : solicitud.publicIds()
                ));
    }

    // Listado y vista previa. No elimina nada.
    @GetMapping
    public ResponseEntity<ImagenesHuerfanasService.VistaPrevia> consultar() {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(servicio.consultar());
    }

    // Solo encola las imágenes seleccionadas y verificadas.
    @PostMapping("/encolar")
    public ResponseEntity<ImagenesHuerfanasService.ResultadoLimpieza> encolar(
            @RequestBody(required = false) SolicitudLimpieza solicitud
    ) {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(servicio.encolar(
                        solicitud == null ? null : solicitud.confirmacion(),
                        solicitud == null ? null : solicitud.publicIds()
                ));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> gestionarError(
            ResponseStatusException exception
    ) {

        String mensaje = exception.getReason() == null
                ? "No se pudo procesar la limpieza de imágenes."
                : exception.getReason();

        return ResponseEntity.status(exception.getStatusCode())
                .cacheControl(CacheControl.noStore())
                .body(Map.of("mensaje", mensaje));
    }
}
