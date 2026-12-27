package com.gestion.clientes.Servicios;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;

import java.math.BigDecimal;

import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.List;

@Service
public class ZonaMensajeriaService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(ZonaMensajeriaService.class);

    private static final String RECURSO =
            "/limite-habana.tsv";

    private static final double EPSILON = 1e-9;

    private final List<Punto> limite;

    private record Punto(
            double latitud,
            double longitud
    ) {}

    // ============================================
    // CARGAR LIMITE PROVINCIAL
    // ============================================

    public ZonaMensajeriaService() {

        List<Punto> puntos = List.of();

        try (InputStream recurso = ZonaMensajeriaService.class
                .getResourceAsStream(RECURSO)) {

            if (recurso == null) {

                throw new IOException(
                        "No se encontró " + RECURSO
                );
            }

            puntos = cargar(recurso);

            LOGGER.info(
                    "Límite de La Habana cargado: {} puntos.",
                    puntos.size()
            );

        } catch (IOException | RuntimeException e) {

            LOGGER.error(
                    "No se pudo cargar el límite de La Habana.",
                    e
            );
        }

        limite = puntos;
    }

    // ============================================
    // LEER ARCHIVO DE COORDENADAS
    // ============================================

    private static List<Punto> cargar(
            InputStream recurso
    ) throws IOException {

        List<Punto> puntos = new ArrayList<>();

        try (BufferedReader reader = new BufferedReader(

                new InputStreamReader(
                        recurso,
                        StandardCharsets.UTF_8
                )

        )) {

            if (!"# LIMITE_HABANA_V1".equals(
                    reader.readLine()
            )) {

                throw new IOException(
                        "Formato de límite inválido."
                );
            }

            String linea;

            while ((linea = reader.readLine()) != null) {

                if (linea.isBlank()
                        || linea.startsWith("#")) {

                    continue;
                }

                String[] campos = linea.split("\t", -1);

                if (campos.length != 2) {

                    throw new IOException(
                            "Coordenada de límite inválida."
                    );
                }

                double lat =
                        Double.parseDouble(campos[0]);

                double lon =
                        Double.parseDouble(campos[1]);

                if (!coordenadasValidas(lat, lon)) {

                    throw new IOException(
                            "Coordenada fuera de rango."
                    );
                }

                puntos.add(
                        new Punto(lat, lon)
                );
            }
        }

        if (

                puntos.size() < 4

                || !puntos.get(0).equals(
                        puntos.get(puntos.size() - 1)
                )

        ) {

            throw new IOException(
                    "El polígono no está cerrado."
            );
        }

        return List.copyOf(puntos);
    }

    // ============================================
    // VALIDAR FORMATO DE COORDENADAS
    // ============================================

    private static boolean coordenadasValidas(
            double lat,
            double lon
    ) {

        return Double.isFinite(lat)

                && Double.isFinite(lon)

                && lat >= -90

                && lat <= 90

                && lon >= -180

                && lon <= 180;
    }

    // ============================================
    // CONSULTAR COORDENADAS BIGDECIMAL
    // ============================================

    public boolean contiene(
            BigDecimal latitud,
            BigDecimal longitud
    ) {

        if (latitud == null || longitud == null) {

            return false;
        }

        return contiene(
                latitud.doubleValue(),
                longitud.doubleValue()
        );
    }

    // ============================================
    // COMPROBAR SI EL PUNTO ESTA EN LA HABANA
    // ============================================

    public boolean contiene(
            double latitud,
            double longitud
    ) {

        if (!coordenadasValidas(
                latitud,
                longitud
        )) {

            return false;
        }

        // No aceptar coordenadas verificadas
        // si el archivo del limite no esta disponible.

        if (limite.isEmpty()) {

            throw new ResponseStatusException(

                    HttpStatus.SERVICE_UNAVAILABLE,

                    "No podemos verificar la zona de mensajería en este momento."
            );
        }

        boolean dentro = false;

        for (int i = 1; i < limite.size(); i++) {

            Punto a = limite.get(i - 1);

            Punto b = limite.get(i);

            // Aceptar puntos situados sobre
            // el propio limite provincial.

            if (estaEnSegmento(
                    latitud,
                    longitud,
                    a,
                    b
            )) {

                return true;
            }

            if (
                    (a.latitud() > latitud)
                    !=
                    (b.latitud() > latitud)
            ) {

                double cruce = a.longitud()

                        + (b.longitud() - a.longitud())

                        * (latitud - a.latitud())

                        / (b.latitud() - a.latitud());

                if (longitud < cruce) {

                    dentro = !dentro;
                }
            }
        }

        return dentro;
    }

    // ============================================
    // COMPROBAR PUNTOS SOBRE LA FRONTERA
    // ============================================

    private static boolean estaEnSegmento(

            double lat,

            double lon,

            Punto a,

            Punto b

    ) {

        double dx =
                b.longitud() - a.longitud();

        double dy =
                b.latitud() - a.latitud();

        double longitudSegmento =
                Math.hypot(dx, dy);

        if (longitudSegmento <= EPSILON) {

            return Math.hypot(

                    lon - a.longitud(),

                    lat - a.latitud()

            ) <= EPSILON;
        }

        double px =
                lon - a.longitud();

        double py =
                lat - a.latitud();

        double distancia =

                Math.abs(px * dy - py * dx)

                / longitudSegmento;

        if (distancia > EPSILON) {

            return false;
        }

        double proyeccion =

                (px * dx + py * dy)

                / longitudSegmento;

        return proyeccion >= -EPSILON

                && proyeccion
                <= longitudSegmento + EPSILON;
    }

    // ============================================
    // VALIDAR ENTREGA ANTES DE CREAR EL VALE
    // ============================================

    public void validarEntrega(

            BigDecimal latitud,

            BigDecimal longitud

    ) {

        // ========================================
        // DIRECCION NO LOCALIZADA
        // ========================================

        // Permitir crear el vale sin coordenadas.
        // La mensajeria quedara pendiente de
        // cotizacion por el administrador.

        if (latitud == null && longitud == null) {

            return;
        }

        // ========================================
        // COORDENADAS INCOMPLETAS
        // ========================================

        if (latitud == null || longitud == null) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Las coordenadas de entrega están incompletas."
            );
        }

        // ========================================
        // VALIDAR COORDENADAS
        // ========================================

        if (!coordenadasValidas(

                latitud.doubleValue(),

                longitud.doubleValue()

        )) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Las coordenadas de entrega no son válidas."
            );
        }

        // ========================================
        // VALIDAR LIMITE DE LA HABANA
        // ========================================

        if (!contiene(

                latitud,

                longitud

        )) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Solo realizamos entregas en la provincia de La Habana."
            );
        }
    }
}