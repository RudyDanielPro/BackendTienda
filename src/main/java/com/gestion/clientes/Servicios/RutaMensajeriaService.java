
package com.gestion.clientes.Servicios;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

@Service
public class RutaMensajeriaService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(
                    RutaMensajeriaService.class
            );

    private static final String GEOAPIFY_URL =
            "https://api.geoapify.com/v1/routing";

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private final String tiendaLatitud;
    private final String tiendaLongitud;
    private final String geoapifyApiKey;
    private final String geoapifyMode;

    public RutaMensajeriaService(
            ObjectMapper objectMapper,

            @Value("${TIENDA_LATITUD:}")
            String tiendaLatitud,

            @Value("${TIENDA_LONGITUD:}")
            String tiendaLongitud,

            @Value("${GEOAPIFY_API_KEY:}")
            String geoapifyApiKey,

            @Value("${GEOAPIFY_MODE:motorcycle}")
            String geoapifyMode
    ) {

        this.objectMapper = objectMapper;
        this.tiendaLatitud = tiendaLatitud;
        this.tiendaLongitud = tiendaLongitud;
        this.geoapifyApiKey = geoapifyApiKey;

        this.geoapifyMode =
                "scooter".equalsIgnoreCase(
                        geoapifyMode.trim()
                )
                        ? "scooter"
                        : "motorcycle";

        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    // ============================================
    // CALCULAR RUTA DE MENSAJERÍA
    // ============================================

    public Optional<ResultadoRuta> calcularRuta(
            BigDecimal latitudDestino,
            BigDecimal longitudDestino
    ) {

        // Validar coordenadas del cliente.
        if (!coordenadasValidas(
                latitudDestino,
                longitudDestino
        )) {
            return Optional.empty();
        }

        // Verificar configuración de Render.
        if (tiendaLatitud.isBlank()
                || tiendaLongitud.isBlank()
                || geoapifyApiKey.isBlank()) {

            LOGGER.warn(
                    "Configuración de Geoapify incompleta."
            );

            return Optional.empty();
        }

        try {

            // Coordenadas de la tienda.
            BigDecimal latitudOrigen =
                    new BigDecimal(tiendaLatitud.trim());

            BigDecimal longitudOrigen =
                    new BigDecimal(tiendaLongitud.trim());

            if (!coordenadasValidas(
                    latitudOrigen,
                    longitudOrigen
            )) {

                LOGGER.warn(
                        "Coordenadas de la tienda inválidas."
                );

                return Optional.empty();
            }

            // Origen: tienda.
            // Destino: cliente.
            String waypoints =
                    latitudOrigen.toPlainString()
                            + ","
                            + longitudOrigen.toPlainString()
                            + "|"
                            + latitudDestino.toPlainString()
                            + ","
                            + longitudDestino.toPlainString();

            String waypointsCodificados =
                    URLEncoder.encode(
                            waypoints,
                            StandardCharsets.UTF_8
                    );

            String apiKeyCodificada =
                    URLEncoder.encode(
                            geoapifyApiKey.trim(),
                            StandardCharsets.UTF_8
                    );

            // Solicitar únicamente la información
            // necesaria para calcular la mensajería.
            String url =
                    GEOAPIFY_URL
                            + "?waypoints="
                            + waypointsCodificados
                            + "&mode="
                            + geoapifyMode
                            + "&type=short"
                            + "&units=metric"
                            + "&format=json"
                            + "&apiKey="
                            + apiKeyCodificada;

            HttpRequest request =
                    HttpRequest.newBuilder()
                            .uri(URI.create(url))
                            .timeout(Duration.ofSeconds(10))
                            .header(
                                    "Accept",
                                    "application/json"
                            )
                            .GET()
                            .build();

            // Una única consulta a Geoapify.
            HttpResponse<String> response =
                    httpClient.send(
                            request,
                            HttpResponse.BodyHandlers
                                    .ofString()
                    );

            // Límite de solicitudes alcanzado.
            if (response.statusCode() == 429) {

                LOGGER.warn(
                        "Límite de solicitudes de Geoapify alcanzado."
                );

                return Optional.empty();
            }

            // Otros errores del servicio.
            if (response.statusCode() != 200) {

                LOGGER.warn(
                        "Geoapify respondió con código HTTP {}.",
                        response.statusCode()
                );

                return Optional.empty();
            }

            // Procesar respuesta JSON.
            JsonNode respuesta = objectMapper.reader()
                    .with(
                            DeserializationFeature
                                    .USE_BIG_DECIMAL_FOR_FLOATS
                    )
                    .readTree(response.body());

            JsonNode rutas = respuesta.path("results");

            if (!rutas.isArray() || rutas.isEmpty()) {

                LOGGER.warn(
                        "Geoapify no encontró una ruta disponible."
                );

                return Optional.empty();
            }

            JsonNode ruta = rutas.get(0);

            // Comprobar las unidades de distancia.
            String unidades =
                    ruta.path("distance_units").asText();

            if (!"meters".equalsIgnoreCase(unidades)) {
                return Optional.empty();
            }

            // Obtener distancia en metros.
            JsonNode distancia = ruta.path("distance");

            if (!distancia.isNumber()) {
                return Optional.empty();
            }

            BigDecimal distanciaMetros =
                    distancia.decimalValue();

            if (distanciaMetros.signum() < 0) {
                return Optional.empty();
            }

            // Convertir metros a kilómetros.
            BigDecimal distanciaKm =
                    distanciaMetros
                            .movePointLeft(3)
                            .setScale(
                                    6,
                                    RoundingMode.CEILING
                            );

            String proveedor =
                    "scooter".equals(geoapifyMode)
                            ? "GEOAPIFY_SCOOTER"
                            : "GEOAPIFY_MOTO";

            return Optional.of(
                    new ResultadoRuta(
                            distanciaKm,
                            proveedor
                    )
            );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            return Optional.empty();

        } catch (Exception e) {

            // No registrar la URL ni la API Key.
            LOGGER.warn(
                    "No se pudo calcular la ruta de mensajería."
            );

            // El pedido continuará, pero la mensajería
            // quedará pendiente de cotización.
            return Optional.empty();
        }
    }

    // ============================================
    // VALIDAR COORDENADAS
    // ============================================

    private boolean coordenadasValidas(
            BigDecimal latitud,
            BigDecimal longitud
    ) {

        if (latitud == null || longitud == null) {
            return false;
        }

        return latitud.compareTo(
                        BigDecimal.valueOf(-90)
                ) >= 0

                && latitud.compareTo(
                        BigDecimal.valueOf(90)
                ) <= 0

                && longitud.compareTo(
                        BigDecimal.valueOf(-180)
                ) >= 0

                && longitud.compareTo(
                        BigDecimal.valueOf(180)
                ) <= 0;
    }

    // ============================================
    // RESULTADO DE LA RUTA
    // ============================================

    public record ResultadoRuta(
            BigDecimal distanciaKm,
            String proveedor
    ) {}
}
