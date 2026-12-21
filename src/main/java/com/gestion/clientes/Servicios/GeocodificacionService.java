package com.gestion.clientes.Servicios;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Service
public class GeocodificacionService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(
                    GeocodificacionService.class
            );

    private static final String URL =
            "https://api.geoapify.com/v1/geocode/search";

    private static final int MAX_POR_MINUTO = 30;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private final InterpretadorDireccionService interpretador;
    private final InterseccionesCallesService intersecciones;
    private final ZonaMensajeriaService zonaMensajeria;
    private final MunicipiosHabanaService municipios;

    private final String apiKey;
    private final String tiendaLatitud;
    private final String tiendaLongitud;

    private final int maxDiario;

    private long minutoActual = -1;
    private int consultasMinuto = 0;

    private LocalDate diaActual;
    private int consultasDia = 0;

    // ============================================
    // CONFIGURACION GENERAL
    // ============================================

    public GeocodificacionService(

            ObjectMapper objectMapper,

            InterpretadorDireccionService interpretador,

            InterseccionesCallesService intersecciones,

            ZonaMensajeriaService zonaMensajeria,
            MunicipiosHabanaService municipios,

            @Value("${GEOAPIFY_API_KEY:}")
            String apiKey,

            @Value("${TIENDA_LATITUD:}")
            String tiendaLatitud,

            @Value("${TIENDA_LONGITUD:}")
            String tiendaLongitud,

            @Value("${GEOAPIFY_GEOCODING_MAX_DIARIO:2500}")
            int maxDiario

    ) {

        this.objectMapper = objectMapper;
        this.interpretador = interpretador;
        this.intersecciones = intersecciones;
        this.zonaMensajeria = zonaMensajeria;
        this.municipios = municipios;

        this.apiKey = apiKey;
        this.tiendaLatitud = tiendaLatitud;
        this.tiendaLongitud = tiendaLongitud;

        this.maxDiario = Math.max(
                0,
                Math.min(maxDiario, 3000)
        );

        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    // ============================================
    // DIRECCION ENCONTRADA
    // ============================================

    public record CandidatoDireccion(

            BigDecimal latitud,
            BigDecimal longitud,
            String direccionEncontrada,
            String calle,
            String numero,
            String tipoResultado,
            boolean aproximada,
            Double confianza,
            String fuente

    ) {}

    // ============================================
    // RESPUESTA GENERAL
    // ============================================

    public record ResultadoGeocodificacion(

            String direccionOriginal,
            List<CandidatoDireccion> resultados,
            String mensaje

    ) {}

    // ============================================
    // BUSCAR DIRECCION DESDE UN UNICO TEXTO
    // ============================================

    public ResultadoGeocodificacion buscar(
            String direccion
    ) {

        var datos =
                interpretador.interpretar(direccion);

        // ========================================
        // BUSCAR CUADRAS DENTRO DE LA HABANA
        // ========================================

        List<InterseccionesCallesService.ResultadoCuadra> cuadras =

                datos.tieneEntreCalles()

                        ? intersecciones.buscar(

                                datos.callePrincipal(),

                                datos.primeraEntrecalle(),

                                datos.segundaEntrecalle(),
                                datos.municipioIndicado()

                        ).stream()

                                .filter(c ->
                                        zonaMensajeria.contiene(
                                                c.latitud(),
                                                c.longitud()
                                        )
                                )

                                .toList()

                        : List.of();

        List<CandidatoDireccion> locales = cuadras.stream()

                .map(c -> new CandidatoDireccion(

                        c.latitud(),

                        c.longitud(),

                        c.direccionEncontrada(),

                        datos.callePrincipal(),

                        "",

                        "cuadra",

                        true,

                        null,

                        "OPENSTREETMAP_LOCAL"

                ))

                .toList();

        // ========================================
        // PRIORIDAD ABSOLUTA A LA CUADRA UNICA
        // ========================================

        // Si solo existe una cuadra dentro
        // de La Habana, devolverla directamente.
        // No consumir creditos de Geoapify.

        if (locales.size() == 1) {

            return respuesta(

                    datos.original(),

                    locales,

                    "Cuadra localizada correctamente."
            );
        }

        // ========================================
        // VARIAS CUADRAS SIN NUMERO DE VIVIENDA
        // ========================================

        if (

                locales.size() > 1

                && !datos.tieneNumero()

        ) {

            return respuesta(

                    datos.original(),

                    locales,

                    "Encontramos varias cuadras diferentes. "
                            + "Añade una referencia adicional "
                            + "o confirma la ubicación correcta."
            );
        }

        // Si el mapa local no reconoce ambas esquinas,
        // permitir una única consulta externa como respaldo.
        // Un resultado de calle nunca verifica la cuadra.

        // ========================================
        // GEOAPIFY COMO ALTERNATIVA
        // ========================================

        List<CandidatoDireccion> externos;

        try {

            List<CandidatoDireccion> encontrados =

                    consultarGeoapify(

                            datos.direccionParaBusqueda(),

                            datos
                    );

            // ====================================
            // FILTRAR RESULTADOS FUERA DE LA HABANA
            // ====================================

            externos = encontrados.stream()

                    .filter(c ->
                            zonaMensajeria.contiene(

                                    c.latitud(),

                                    c.longitud()
                            )
                    )

                    .toList();

            // Si Geoapify encontro ubicaciones,
            // pero todas estan fuera de la provincia.

            if (

                    locales.isEmpty()

                    && !encontrados.isEmpty()

                    && externos.isEmpty()

            ) {

                return respuesta(

                        datos.original(),

                        List.of(),

                        "Las ubicaciones encontradas están fuera de La Habana. "
                                + "Comprueba la dirección "
                                + "o marca un punto dentro de la provincia."
                );
            }

            if (datos.municipioIndicado() != null) {
                externos = externos.stream()
                        .filter(c -> {
                            String municipioReal = municipios.municipioDe(
                                    c.latitud().doubleValue(),
                                    c.longitud().doubleValue()
                            );

                            return municipioReal != null
                                    && List.of(municipioReal.split(" / "))
                                            .contains(datos.municipioIndicado());
                        })
                        .toList();

                if (externos.isEmpty() && locales.isEmpty()) {
                    return respuesta(
                            datos.original(),
                            List.of(),
                            "No encontramos la dirección en el municipio "
                                    + datos.municipioIndicado()
                                    + ". Comprueba el municipio o marca el destino en el mapa."
                    );
                }
            }

        } catch (ResponseStatusException e) {

            if (!locales.isEmpty()) {

                return respuesta(

                        datos.original(),

                        locales,

                        "No fue posible distinguir las cuadras "
                                + "encontradas. Comprueba la ubicación."
                );
            }

            throw e;
        }

        // ========================================
        // IDENTIFICAR VIVIENDAS VERIFICADAS
        // ========================================

        List<CandidatoDireccion> viviendas =

                externos.stream()

                        .filter(c -> !c.aproximada())

                        .toList();

        // ========================================
        // RESOLVER CUADRAS REALMENTE DIFERENTES
        // ========================================

        if (locales.size() > 1) {

            List<CandidatoDireccion> compatibles =

                    new ArrayList<>();

            for (int i = 0; i < cuadras.size(); i++) {

                var cuadra = cuadras.get(i);

                boolean coincide = viviendas.stream()

                        .anyMatch(

                                vivienda -> cercaDeCuadra(

                                        vivienda,

                                        cuadra
                                )
                        );

                if (coincide) {

                    compatibles.add(locales.get(i));
                }
            }

            // Una vivienda compatible con
            // una sola cuadra permite identificarla.

            if (compatibles.size() == 1) {

                return respuesta(

                        datos.original(),

                        compatibles,

                        "Cuadra localizada correctamente."
                );
            }

            return respuesta(

                    datos.original(),

                    compatibles.isEmpty()
                            ? locales
                            : compatibles,

                    "Existen varias cuadras posibles. "
                            + "Comprueba las entrecalles "
                            + "o añade una referencia adicional."
            );
        }

        // ========================================
        // ENTRECALLES NO VERIFICADAS
        // ========================================

        if (datos.tieneEntreCalles()) {

            if (!viviendas.isEmpty()) {

                List<CandidatoDireccion> aproximados =

                        viviendas.stream()

                                .map(this::marcarComoAproximada)

                                .toList();

                return respuesta(

                        datos.original(),

                        aproximados,

                        "Encontramos una posible vivienda, "
                                + "pero no pudimos verificar las entrecalles. "
                                + "Comprueba el punto de entrega."
                );
            }

            // Si no se pudo comprobar la cuadra, ofrecer
            // únicamente una referencia de la calle correcta.
            // El frontend debe exigir confirmación en el mapa.
            List<CandidatoDireccion> referencias = externos.stream()
                    .filter(c -> !c.calle().isBlank()
                            && normalizarCalle(c.calle()).equals(
                                    normalizarCalle(datos.callePrincipal())
                            ))
                    .map(c -> new CandidatoDireccion(
                            c.latitud(),
                            c.longitud(),
                            c.direccionEncontrada(),
                            c.calle(),
                            c.numero(),
                            "referencia_calle",
                            true,
                            c.confianza(),
                            c.fuente()
                    ))
                    .toList();

            if (!referencias.isEmpty()) {
                return respuesta(
                        datos.original(),
                        referencias,
                        "Encontramos la calle, pero no pudimos verificar la cuadra. "
                                + "Marca y confirma el destino exacto en el mapa."
                );
            }

            return respuesta(

                    datos.original(),

                    List.of(),

                    "No se encontró la cuadra indicada. "
                            + "Comprueba los nombres de las calles "
                            + "o selecciona el destino en el mapa."
            );
        }

        // ========================================
        // DIRECCIONES SIN ENTRECALLES
        // ========================================

        if (!viviendas.isEmpty()) {

            return respuesta(

                    datos.original(),

                    viviendas,

                    "Confirma la dirección encontrada."
            );
        }

        // ========================================
        // RESULTADOS APROXIMADOS
        // ========================================

        if (!externos.isEmpty()) {

            List<CandidatoDireccion> aproximados =

                    externos.stream()

                            .map(this::marcarComoAproximada)

                            .toList();

            return respuesta(

                    datos.original(),

                    aproximados,

                    "Confirma la ubicación encontrada "
                            + "o ajusta el punto de entrega."
            );
        }

        // ========================================
        // DIRECCION NO LOCALIZADA
        // ========================================

        return respuesta(

                datos.original(),

                List.of(),

                "No se encontró la dirección. "
                        + "Corrige el texto o selecciona "
                        + "el destino en el mapa."
        );
    }

    // ============================================
    // MARCAR UBICACION NO VERIFICADA
    // ============================================

    private CandidatoDireccion marcarComoAproximada(
            CandidatoDireccion candidato
    ) {

        return new CandidatoDireccion(

                candidato.latitud(),

                candidato.longitud(),

                candidato.direccionEncontrada(),

                candidato.calle(),

                candidato.numero(),

                candidato.tipoResultado(),

                true,

                candidato.confianza(),

                candidato.fuente()
        );
    }

    // ============================================
    // CONSTRUIR RESPUESTA
    // ============================================

    private ResultadoGeocodificacion respuesta(

            String original,

            List<CandidatoDireccion> resultados,

            String mensaje

    ) {

        return new ResultadoGeocodificacion(

                original,

                List.copyOf(resultados),

                mensaje
        );
    }

    // ============================================
    // CONSULTAR API GEOAPIFY
    // ============================================

    private List<CandidatoDireccion> consultarGeoapify(

            String direccion,

            InterpretadorDireccionService.DireccionInterpretada datos

    ) {

        if (

                apiKey == null

                || apiKey.isBlank()

        ) {

            throw noDisponible();
        }

        String texto =
                direccion + ", La Habana, Cuba";

        String url = URL

                + "?text=" + codificar(texto)

                + "&filter=" + codificar("countrycode:cu")

                + "&format=json"

                + "&lang=es"

                + "&limit=5"

                + "&bias=" + codificar(obtenerBias())

                + "&apiKey=" + codificar(apiKey.trim());

        reservarConsulta();

        try {

            HttpRequest request = HttpRequest.newBuilder()

                    .uri(URI.create(url))

                    .timeout(Duration.ofSeconds(8))

                    .header("Accept", "application/json")

                    .GET()

                    .build();

            HttpResponse<String> response = httpClient.send(

                    request,

                    HttpResponse.BodyHandlers.ofString()
            );

            if (response.statusCode() == 429) {

                throw limiteAlcanzado();
            }

            if (response.statusCode() != 200) {

                LOGGER.warn(

                        "Geoapify geocodificación: HTTP {}.",

                        response.statusCode()
                );

                throw noDisponible();
            }

            JsonNode json = objectMapper.reader()

                    .with(
                            DeserializationFeature
                                    .USE_BIG_DECIMAL_FOR_FLOATS
                    )

                    .readTree(response.body());

            JsonNode resultados =
                    json.path("results");

            if (!resultados.isArray()) {

                throw noDisponible();
            }

            List<CandidatoDireccion> candidatos =

                    new ArrayList<>();

            // ====================================
            // PROCESAR RESULTADOS
            // ====================================

            for (JsonNode item : resultados) {

                // Solo aceptar resultados de Cuba.

                if (!"cu".equalsIgnoreCase(

                        item.path("country_code").asText()

                )) {

                    continue;
                }

                String tipo = item.path("result_type")

                        .asText("")

                        .toLowerCase(Locale.ROOT);

                String calle =
                        item.path("street").asText("");

                String numero =
                        item.path("housenumber").asText("");

                String direccionEncontrada =
                        item.path("formatted").asText("");

                // No utilizar municipios o provincias
                // como destino de mensajeria.

                if (!(

                        "building".equals(tipo)

                        || "street".equals(tipo)

                        || (

                                "amenity".equals(tipo)

                                && !calle.isBlank()
                        )

                )) {

                    continue;
                }

                JsonNode lat = item.path("lat");
                JsonNode lon = item.path("lon");

                if (

                        !lat.isNumber()

                        || !lon.isNumber()

                        || direccionEncontrada.isBlank()

                ) {

                    continue;
                }

                BigDecimal latitud =
                        lat.decimalValue();

                BigDecimal longitud =
                        lon.decimalValue();

                if (!coordenadasValidas(

                        latitud,

                        longitud

                )) {

                    continue;
                }

                // =================================
                // EVALUAR PRECISION
                // =================================

                JsonNode rank = item.path("rank");

                double confianza = rank

                        .path("confidence")

                        .asDouble(0);

                double confianzaEdificio = rank

                        .path("confidence_building_level")

                        .asDouble(0);

                boolean coincideCalle =

                        !calle.isBlank()

                        && normalizarCalle(calle).equals(

                                normalizarCalle(
                                        datos.callePrincipal()
                                )
                        );

                boolean coincideNumero =

                        datos.tieneNumero()

                        && !numero.isBlank()

                        && normalizarNumero(numero).equals(

                                normalizarNumero(
                                        datos.numeroCasa()
                                )
                        );

                boolean aproximada =

                        !"building".equals(tipo)

                        || !coincideCalle

                        || !coincideNumero

                        || confianza < 0.90

                        || confianzaEdificio < 0.90;

                candidatos.add(

                        new CandidatoDireccion(

                                latitud.setScale(
                                        7,
                                        RoundingMode.HALF_UP
                                ),

                                longitud.setScale(
                                        7,
                                        RoundingMode.HALF_UP
                                ),

                                municipios.agregarMunicipio(
                                        direccionEncontrada,
                                        latitud.doubleValue(),
                                        longitud.doubleValue()
                                ),

                                calle,

                                numero,

                                tipo,

                                aproximada,

                                confianza,

                                "GEOAPIFY"
                        )
                );
            }

            return candidatos;

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            throw noDisponible();

        } catch (IOException e) {

            LOGGER.warn(

                    "No se pudo consultar la geocodificación."
            );

            throw noDisponible();
        }
    }

    // ============================================
    // VERIFICAR PROXIMIDAD A LA CUADRA
    // ============================================

    private boolean cercaDeCuadra(

            CandidatoDireccion vivienda,

            InterseccionesCallesService.ResultadoCuadra cuadra

    ) {

        double tolerancia =

                cuadra.longitudCuadraMetros().doubleValue()

                        / 2.0 + 40.0;

        return distanciaMetros(

                vivienda.latitud(),

                vivienda.longitud(),

                cuadra.latitud(),

                cuadra.longitud()

        ) <= tolerancia;
    }

    // ============================================
    // CALCULAR DISTANCIA GEOGRAFICA
    // ============================================

    private static double distanciaMetros(

            BigDecimal lat1,

            BigDecimal lon1,

            BigDecimal lat2,

            BigDecimal lon2

    ) {

        double a =
                Math.toRadians(lat1.doubleValue());

        double b =
                Math.toRadians(lat2.doubleValue());

        double dlat = b - a;

        double dlon = Math.toRadians(

                lon2.doubleValue() - lon1.doubleValue()
        );

        double h =

                Math.pow(Math.sin(dlat / 2), 2)

                + Math.cos(a)

                * Math.cos(b)

                * Math.pow(Math.sin(dlon / 2), 2);

        return 6371000.0

                * 2

                * Math.asin(

                        Math.sqrt(
                                Math.max(0, Math.min(1, h))
                        )
                );
    }

    // ============================================
    // PRIORIZAR UBICACIONES CERCANAS A LA TIENDA
    // ============================================

    private String obtenerBias() {

        try {

            BigDecimal latitud =

                    new BigDecimal(tiendaLatitud.trim());

            BigDecimal longitud =

                    new BigDecimal(tiendaLongitud.trim());

            if (coordenadasValidas(

                    latitud,

                    longitud

            )) {

                return "proximity:"

                        + longitud.toPlainString()

                        + ","

                        + latitud.toPlainString();
            }

        } catch (RuntimeException e) {

            // Priorizar Cuba si faltan coordenadas.
        }

        return "countrycode:cu";
    }

    // ============================================
    // CONTROLAR LIMITE DE CONSULTAS EXTERNAS
    // ============================================

    private synchronized void reservarConsulta() {

        Instant ahora = Instant.now();

        long minuto =
                ahora.getEpochSecond() / 60;

        LocalDate dia = ahora

                .atOffset(ZoneOffset.UTC)

                .toLocalDate();

        if (minutoActual != minuto) {

            minutoActual = minuto;

            consultasMinuto = 0;
        }

        if (!dia.equals(diaActual)) {

            diaActual = dia;

            consultasDia = 0;
        }

        if (

                consultasMinuto >= MAX_POR_MINUTO

                || consultasDia >= maxDiario

        ) {

            throw limiteAlcanzado();
        }

        consultasMinuto++;
        consultasDia++;
    }

    // ============================================
    // NORMALIZAR NOMBRE DE LA CALLE
    // ============================================

    private static String normalizarCalle(
            String texto
    ) {

        return Normalizer.normalize(

                        texto,

                        Normalizer.Form.NFD
                )

                .replaceAll("\\p{M}+", "")

                .toLowerCase(Locale.ROOT)

                .replaceAll("[^\\p{L}\\p{N}]+", " ")

                .trim()

                .replaceFirst(
                        "^(calle|avenida|ave|av)\\s+",
                        ""
                )

                .trim();
    }

    // ============================================
    // NORMALIZAR NUMERO DE CASA
    // ============================================

    private static String normalizarNumero(
            String texto
    ) {

        return texto

                .toUpperCase(Locale.ROOT)

                .replaceAll("[#\\s]", "");
    }

    // ============================================
    // VALIDAR COORDENADAS
    // ============================================

    private static boolean coordenadasValidas(

            BigDecimal latitud,

            BigDecimal longitud

    ) {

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
    // CODIFICAR TEXTO PARA LA URL
    // ============================================

    private static String codificar(
            String texto
    ) {

        return URLEncoder.encode(

                texto,

                StandardCharsets.UTF_8
        );
    }

    // ============================================
    // MANEJO DE ERRORES
    // ============================================

    private static ResponseStatusException limiteAlcanzado() {

        return new ResponseStatusException(

                HttpStatus.TOO_MANY_REQUESTS,

                "Se alcanzó el límite de búsquedas externas. "
                        + "Selecciona el destino en el mapa."
        );
    }

    private static ResponseStatusException noDisponible() {

        return new ResponseStatusException(

                HttpStatus.SERVICE_UNAVAILABLE,

                "No se pudo localizar la dirección. "
                        + "Puedes seleccionar el destino en el mapa."
        );
    }
}