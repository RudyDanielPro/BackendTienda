package com.gestion.clientes.Controladores;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

@RestController
@RequestMapping("/api/admin/productos")
public class QrRedireccionController {

    // ============================================
    // DIRECCION DEL ESCANER EN EL FRONTEND
    // ============================================

    private static final String URL_ESCANER =
            "https://canastilla-de-anyi-fashion.carshop.cu/scanner";

    // ============================================
    // COMPATIBILIDAD CON LOS QR ANTIGUOS
    // ============================================

    @GetMapping("/descontar-stock")
    public ResponseEntity<Void> redireccionarQr(

            @RequestParam("productoId")
            Long productoId,

            @RequestParam("talla")
            String talla,

            @RequestParam(
                    name = "cantidad",
                    defaultValue = "1"
            )
            Integer cantidad

    ) {

        // ============================================
        // VALIDAR LOS DATOS DEL QR
        // ============================================

        if (productoId == null || productoId <= 0) {

            return ResponseEntity.badRequest().build();
        }

        if (
                talla == null ||
                talla.isBlank() ||
                talla.length() > 100
        ) {

            return ResponseEntity.badRequest().build();
        }

        if (cantidad == null || cantidad <= 0) {

            return ResponseEntity.badRequest().build();
        }

        // ============================================
        // CONSTRUIR LA DIRECCION DEL FRONTEND
        // ============================================

        URI destino = UriComponentsBuilder

                .fromUriString(URL_ESCANER)

                .queryParam(
                        "productoId",
                        "{productoId}"
                )

                .queryParam(
                        "talla",
                        "{talla}"
                )

                .queryParam(
                        "cantidad",
                        "{cantidad}"
                )

                .encode()

                .buildAndExpand(
                        productoId,
                        talla.trim(),
                        cantidad
                )

                .toUri();

        // ============================================
        // REDIRECCIONAR SIN MODIFICAR INVENTARIO
        // ============================================

        return ResponseEntity

                .status(HttpStatus.SEE_OTHER)

                .cacheControl(CacheControl.noStore())

                .location(destino)

                .build();
    }
}