package com.gestion.clientes.Servicios;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.time.Duration;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class RutaMensajeriaService {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private final String tiendaLatitud;
    private final String tiendaLongitud;
    private final String valhallaRouteUrl;

    public RutaMensajeriaService(
            ObjectMapper objectMapper,

            @Value("${TIENDA_LATITUD:}")
            String tiendaLatitud,

            @Value("${TIENDA_LONGITUD:}")
            String tiendaLongitud,

            @Value("${VALHALLA_ROUTE_URL:}")
            String valhallaRouteUrl
    ) {
        this.objectMapper = objectMapper;
        this.tiendaLatitud = tiendaLatitud;
        this.tiendaLongitud = tiendaLongitud;
        this.valhallaRouteUrl = valhallaRouteUrl;

        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public Optional<ResultadoRuta> calcularRuta(
            BigDecimal latitudDestino,
            BigDecimal longitudDestino
    ) {

        if (!coordenadasValidas(
                latitudDestino,
                longitudDestino
        )) {
            return Optional.empty();
        }

        if (tiendaLatitud.isBlank()
                || tiendaLongitud.isBlank()
                || valhallaRouteUrl.isBlank()) {

            return Optional.empty();
        }

        try {

            BigDecimal latitudOrigen =
                    new BigDecimal(tiendaLatitud.trim());

            BigDecimal longitudOrigen =
                    new BigDecimal(tiendaLongitud.trim());

            if (!coordenadasValidas(
                    latitudOrigen,
                    longitudOrigen
            )) {
                return Optional.empty();
            }

            URI uri = URI.create(valhallaRouteUrl.trim());

            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || uri.getHost() == null) {

                return Optional.empty();
            }

            // Coordenadas de origen: tienda.
            Map<String, Object> origen = Map.of(
                    "lat", latitudOrigen,
                    "lon", longitudOrigen
            );

            // Coordenadas de destino: cliente.
            Map<String, Object> destino = Map.of(
                    "lat", latitudDestino,
                    "lon", longitudDestino
            );

            // Configuración para motocicletas.
            Map<String, Object> opcionesMoto = Map.of(
                    "use_trails", 0.0
            );

            Map<String, Object> solicitud = Map.of(
                    "locations", List.of(origen, destino),
                    "costing", "motorcycle",
                    "costing_options", Map.of(
                            "motorcycle", opcionesMoto
                    ),
                    "units", "kilometers",
                    "directions_type", "none"
            );

            String json = objectMapper
                    .writeValueAsString(solicitud);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(Duration.ofSeconds(10))
                    .header(
                            "Content-Type",
                            "application/json"
                    )
                    .header(
                            "Accept",
                            "application/json"
                    )
                    .POST(
                            HttpRequest.BodyPublishers
                                    .ofString(json)
                    )
                    .build();

            HttpResponse<String> response =
                    httpClient.send(
                            request,
                            HttpResponse.BodyHandlers
                                    .ofString()
                    );

            if (response.statusCode() != 200) {
                return Optional.empty();
            }

            JsonNode resultado = objectMapper.reader()
                    .with(
                            DeserializationFeature
                                    .USE_BIG_DECIMAL_FOR_FLOATS
                    )
                    .readTree(response.body());

            JsonNode viaje = resultado.path("trip");

            if (viaje.path("status").asInt(-1) != 0) {
                return Optional.empty();
            }

            String unidades = viaje.path("units").asText();

            if (!"kilometers".equalsIgnoreCase(unidades)) {
                return Optional.empty();
            }

            JsonNode longitud = viaje
                    .path("summary")
                    .path("length");

            if (!longitud.isNumber()) {
                return Optional.empty();
            }

            BigDecimal distanciaKm =
                    longitud.decimalValue();

            if (distanciaKm.signum() < 0) {
                return Optional.empty();
            }

            distanciaKm = distanciaKm.setScale(
                    6,
                    RoundingMode.CEILING
            );

            return Optional.of(
                    new ResultadoRuta(
                            distanciaKm,
                            "VALHALLA_MOTO"
                    )
            );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            return Optional.empty();

        } catch (Exception e) {

            // Si no se puede calcular la ruta,
            // la mensajería queda pendiente de cotización.

            return Optional.empty();
        }
    }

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

    public record ResultadoRuta(
            BigDecimal distanciaKm,
            String proveedor
    ) {}
}