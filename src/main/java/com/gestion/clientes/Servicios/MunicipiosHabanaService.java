package com.gestion.clientes.Servicios;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class MunicipiosHabanaService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(MunicipiosHabanaService.class);

    private static final String RECURSO = "/municipios-habana.tsv";

    private record Punto(double latitud, double longitud) {}

    private record Anillo(boolean interior, List<Punto> puntos) {}

    private final Map<String, List<Anillo>> municipios = new TreeMap<>();

    public MunicipiosHabanaService() {
        try (
                InputStream recurso = getClass().getResourceAsStream(RECURSO)
        ) {
            if (recurso == null) {
                LOGGER.warn("No se encontró el archivo de municipios.");
                return;
            }

            try (BufferedReader lector = new BufferedReader(
                    new InputStreamReader(recurso, StandardCharsets.UTF_8)
            )) {
                if (!"# MUNICIPIOS_HABANA_V1".equals(lector.readLine())) {
                    throw new IOException("Formato de municipios no reconocido.");
                }

                String linea;

                while ((linea = lector.readLine()) != null) {
                    if (linea.isBlank() || linea.startsWith("#")) {
                        continue;
                    }

                    String[] partes = linea.split("\\t", -1);

                    if (partes.length != 3
                            || partes[0].isBlank()
                            || !Set.of("outer", "inner").contains(partes[1])) {
                        throw new IOException("Registro de municipio inválido.");
                    }

                    List<Punto> puntos = new ArrayList<>();

                    for (String par : partes[2].split(";")) {
                        String[] valores = par.split(",", -1);

                        if (valores.length != 2) {
                            throw new IOException("Coordenada inválida.");
                        }

                        double lat = Double.parseDouble(valores[0]);
                        double lon = Double.parseDouble(valores[1]);

                        if (!coordenadasValidas(lat, lon)) {
                            throw new IOException("Coordenada inválida.");
                        }

                        puntos.add(new Punto(lat, lon));
                    }

                    if (puntos.size() < 4
                            || !puntos.get(0).equals(puntos.get(puntos.size() - 1))) {
                        throw new IOException("Polígono incompleto.");
                    }

                    municipios.computeIfAbsent(partes[0], clave -> new ArrayList<>())
                            .add(new Anillo("inner".equals(partes[1]), List.copyOf(puntos)));
                }
            }

            if (municipios.size() != 15
                    || municipios.values().stream().anyMatch(
                            anillos -> anillos.stream().noneMatch(a -> !a.interior())
                    )) {
                throw new IOException("Faltan límites municipales.");
            }

            LOGGER.info("Límites de {} municipios cargados.", municipios.size());

        } catch (IOException | RuntimeException e) {
            municipios.clear();
            LOGGER.warn("No se pudo cargar el mapa de municipios.", e);
        }
    }

    // Solo utilizando los polígonos locales, sin consultar ninguna API.
    public String municipioDe(double latitud, double longitud) {
        if (!coordenadasValidas(latitud, longitud)) {
            return null;
        }

        List<String> coincidencias = new ArrayList<>();

        for (var entrada : municipios.entrySet()) {
            boolean exterior = false;
            boolean interior = false;

            for (Anillo anillo : entrada.getValue()) {
                if (contiene(anillo.puntos(), latitud, longitud)) {
                    if (anillo.interior()) {
                        interior = true;
                    } else {
                        exterior = true;
                    }
                }
            }

            if (exterior && !interior) {
                coincidencias.add(entrada.getKey());
            }
        }

        return coincidencias.isEmpty()
                ? null
                : String.join(" / ", coincidencias);
    }

    public String agregarMunicipio(
            String direccion,
            double latitud,
            double longitud
    ) {
        String municipio = municipioDe(latitud, longitud);

        return direccion + " — Municipio: "
                + (municipio == null ? "Sin identificar" : municipio);
    }

    private static boolean coordenadasValidas(double lat, double lon) {
        return Double.isFinite(lat) && Double.isFinite(lon)
                && lat >= -90 && lat <= 90
                && lon >= -180 && lon <= 180;
    }

    private static boolean contiene(List<Punto> puntos, double lat, double lon) {
        boolean dentro = false;

        for (int i = 1; i < puntos.size(); i++) {
            Punto a = puntos.get(i - 1);
            Punto b = puntos.get(i);

            // Un punto situado justo en la frontera puede
            // pertenecer a ambos municipios colindantes.
            double dx = b.longitud() - a.longitud();
            double dy = b.latitud() - a.latitud();
            double longitudSegmento = Math.hypot(dx, dy);

            if (longitudSegmento > 0
                    && Math.abs(dx * (lat - a.latitud())
                            - dy * (lon - a.longitud()))
                            <= 1e-9 * longitudSegmento
                    && lon >= Math.min(a.longitud(), b.longitud()) - 1e-9
                    && lon <= Math.max(a.longitud(), b.longitud()) + 1e-9
                    && lat >= Math.min(a.latitud(), b.latitud()) - 1e-9
                    && lat <= Math.max(a.latitud(), b.latitud()) + 1e-9) {
                return true;
            }

            if ((a.latitud() > lat) != (b.latitud() > lat)) {
                double cruce = a.longitud()
                        + (b.longitud() - a.longitud())
                        * (lat - a.latitud())
                        / (b.latitud() - a.latitud());

                if (lon < cruce) {
                    dentro = !dentro;
                }
            }
        }

        return dentro;
    }
}
