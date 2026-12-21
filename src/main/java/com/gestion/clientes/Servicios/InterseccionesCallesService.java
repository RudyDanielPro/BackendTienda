package com.gestion.clientes.Servicios;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;

import java.math.BigDecimal;
import java.math.RoundingMode;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;

import java.util.*;
import java.util.zip.GZIPInputStream;

@Service
public class InterseccionesCallesService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(
                    InterseccionesCallesService.class
            );

    private static final String RECURSO =
            "/calles-habana.tsv.gz";

    // Limite de longitud de la cuadra.
    // No afecta la distancia maxima de mensajeria.

    private static final double MAX_TRAMO_METROS = 1500.0;

    private static final double DISTANCIA_DUPLICADO = 25.0;

    private static final int MAX_RESULTADOS = 8;

    private final Map<Long, Punto> nodos =
            new HashMap<>();

    private final Map<String, List<Tramo>> indice =
            new HashMap<>();

    private boolean disponible;

    // ============================================
    // ESTRUCTURAS INTERNAS DEL MAPA
    // ============================================

    private record Punto(
            double latitud,
            double longitud
    ) {}

    private record Tramo(
            String nombre,
            long[] nodos
    ) {}

    private record Arista(
            long destino,
            double distancia
    ) {}

    private record Visita(
            long nodo,
            double distancia
    ) {}

    private record Candidato(
            Punto punto,
            double longitud
    ) {}

    // ============================================
    // RESULTADO DE BUSQUEDA DE UNA CUADRA
    // ============================================

    public record ResultadoCuadra(

            BigDecimal latitud,

            BigDecimal longitud,

            String direccionEncontrada,

            BigDecimal longitudCuadraMetros

    ) {}

    // ============================================
    // CARGAR MAPA AL INICIAR EL BACKEND
    // ============================================

    public InterseccionesCallesService() {

        try (
                InputStream recurso =

                        InterseccionesCallesService.class

                                .getResourceAsStream(RECURSO)
        ) {

            if (recurso == null) {

                LOGGER.warn(
                        "No se encontró el mapa local de calles."
                );

                return;
            }

            cargar(recurso);

            disponible = !nodos.isEmpty()
                    && !indice.isEmpty();

            LOGGER.info(
                    "Mapa local cargado: {} nodos, {} nombres y alias.",
                    nodos.size(),
                    indice.size()
            );

        } catch (IOException | RuntimeException e) {

            nodos.clear();

            indice.clear();

            disponible = false;

            // Si el mapa local falla, el backend
            // podra continuar utilizando Geoapify.

            LOGGER.warn(
                    "No se pudo cargar el mapa local de calles."
            );
        }
    }

    // ============================================
    // LEER ARCHIVO CARTOGRAFICO COMPRIMIDO
    // ============================================

    private void cargar(
            InputStream recurso
    ) throws IOException {

        try (

                BufferedReader reader = new BufferedReader(

                        new InputStreamReader(

                                new GZIPInputStream(recurso),

                                StandardCharsets.UTF_8
                        )
                )

        ) {

            if (!"# CALLES_HABANA_V1".equals(reader.readLine())) {

                throw new IOException(
                        "Formato del mapa no reconocido."
                );
            }

            String linea;

            while ((linea = reader.readLine()) != null) {

                if (linea.isBlank() || linea.startsWith("#")) {

                    continue;
                }

                String[] partes = linea.split("\\t");

                // ====================================
                // CARGAR NODOS GEOGRAFICOS
                // ====================================

                if (
                        "N".equals(partes[0])
                        && partes.length == 4
                ) {

                    long id = Long.parseLong(partes[1]);

                    nodos.put(

                            id,

                            new Punto(
                                    Double.parseDouble(partes[2]),
                                    Double.parseDouble(partes[3])
                            )
                    );

                } else if (

                        "W".equals(partes[0])
                        && partes.length >= 3

                ) {

                    // ================================
                    // CARGAR TRAMOS DE CALLES
                    // ================================

                    String[] referencias =
                            partes[1].split(",");

                    long[] ids = new long[referencias.length];

                    for (int i = 0; i < referencias.length; i++) {

                        ids[i] = Long.parseLong(referencias[i]);

                        if (!nodos.containsKey(ids[i])) {

                            throw new IOException(
                                    "Nodo no encontrado."
                            );
                        }
                    }

                    Tramo tramo = new Tramo(
                            partes[2],
                            ids
                    );

                    Set<String> claves = new HashSet<>();

                    // Guardar nombres actuales
                    // y nombres alternativos.

                    for (int i = 2; i < partes.length; i++) {

                        String clave = normalizar(partes[i]);

                        if (!clave.isBlank()
                                && claves.add(clave)) {

                            indice.computeIfAbsent(

                                    clave,

                                    k -> new ArrayList<>()

                            ).add(tramo);
                        }
                    }

                } else {

                    throw new IOException(
                            "Registro cartográfico inválido."
                    );
                }
            }
        }
    }

    // ============================================
    // LOCALIZAR UNA CUADRA
    // ============================================

    public List<ResultadoCuadra> buscar(

            String callePrincipal,

            String primeraEntrecalle,

            String segundaEntrecalle

    ) {

        if (!disponible

                || callePrincipal == null

                || primeraEntrecalle == null

                || segundaEntrecalle == null) {

            return List.of();
        }

        String principal = normalizar(callePrincipal);

        String primera = normalizar(primeraEntrecalle);

        String segunda = normalizar(segundaEntrecalle);

        if (

                principal.isBlank()

                || primera.isBlank()

                || segunda.isBlank()

                || principal.equals(primera)

                || principal.equals(segunda)

                || primera.equals(segunda)

        ) {

            return List.of();
        }

        // ========================================
        // ENCONTRAR LAS TRES CALLES
        // ========================================

        List<Tramo> tramosPrincipal =

                indice.getOrDefault(
                        principal,
                        List.of()
                );

        List<Tramo> tramosPrimera =

                indice.getOrDefault(
                        primera,
                        List.of()
                );

        List<Tramo> tramosSegunda =

                indice.getOrDefault(
                        segunda,
                        List.of()
                );

        if (tramosPrincipal.isEmpty()

                || tramosPrimera.isEmpty()

                || tramosSegunda.isEmpty()) {

            return List.of();
        }

        Set<Tramo> principales =
                new HashSet<>(tramosPrincipal);

        Set<Long> idsPrincipal =

                obtenerNodos(tramosPrincipal);

        // ========================================
        // ENCONTRAR LAS DOS INTERSECCIONES
        // ========================================

        Set<Long> crucesPrimera = obtenerCruces(

                tramosPrimera,

                principales,

                idsPrincipal
        );

        Set<Long> crucesSegunda = obtenerCruces(

                tramosSegunda,

                principales,

                idsPrincipal
        );

        if (crucesPrimera.isEmpty()
                || crucesSegunda.isEmpty()) {

            return List.of();
        }

        // ========================================
        // CONSTRUIR TRAZADO DE LA CALLE PRINCIPAL
        // ========================================

        Map<Long, List<Arista>> grafo =

                construirGrafo(tramosPrincipal);

        List<Candidato> candidatos = new ArrayList<>();

        for (long origen : crucesPrimera) {

            candidatos.addAll(

                    buscarTramos(

                            origen,

                            crucesSegunda,

                            grafo
                    )
            );
        }

        // Ordenar resultados de manera determinista.

        candidatos.sort(

                Comparator

                        .comparingDouble(Candidato::longitud)

                        .thenComparingDouble(
                                c -> c.punto().latitud()
                        )

                        .thenComparingDouble(
                                c -> c.punto().longitud()
                        )
        );

        // ========================================
        // ELIMINAR RESULTADOS DUPLICADOS
        // ========================================

        List<Candidato> unicos = new ArrayList<>();

        for (Candidato candidato : candidatos) {

            boolean repetido = unicos.stream().anyMatch(

                    existente -> distancia(

                            existente.punto(),

                            candidato.punto()

                    ) < DISTANCIA_DUPLICADO
            );

            if (!repetido) {

                unicos.add(candidato);
            }

            if (unicos.size() >= MAX_RESULTADOS) {

                break;
            }
        }

        String descripcion = callePrincipal.strip()

                + " entre "

                + primeraEntrecalle.strip()

                + " y "

                + segundaEntrecalle.strip();

        // ========================================
        // DEVOLVER COORDENADAS DE LAS CUADRAS
        // ========================================

        return unicos.stream()

                .map(c -> new ResultadoCuadra(

                        BigDecimal.valueOf(
                                c.punto().latitud()
                        ).setScale(
                                7,
                                RoundingMode.HALF_UP
                        ),

                        BigDecimal.valueOf(
                                c.punto().longitud()
                        ).setScale(
                                7,
                                RoundingMode.HALF_UP
                        ),

                        descripcion,

                        BigDecimal.valueOf(
                                c.longitud()
                        ).setScale(
                                2,
                                RoundingMode.HALF_UP
                        )
                ))

                .toList();
    }

    // ============================================
    // OBTENER NODOS DE UNA CALLE
    // ============================================

    private Set<Long> obtenerNodos(

            List<Tramo> tramos

    ) {

        Set<Long> ids = new HashSet<>();

        for (Tramo tramo : tramos) {

            for (long id : tramo.nodos()) {

                ids.add(id);
            }
        }

        return ids;
    }

    // ============================================
    // BUSCAR NODOS COMPARTIDOS ENTRE CALLES
    // ============================================

    private Set<Long> obtenerCruces(

            List<Tramo> entrecalles,

            Set<Tramo> principales,

            Set<Long> idsPrincipal

    ) {

        Set<Long> cruces = new TreeSet<>();

        for (Tramo tramo : entrecalles) {

            // No confundir dos nombres alternativos
            // de la misma calle con una interseccion.

            if (principales.contains(tramo)) {

                continue;
            }

            for (long id : tramo.nodos()) {

                if (idsPrincipal.contains(id)) {

                    cruces.add(id);
                }
            }
        }

        return cruces;
    }

    // ============================================
    // CONSTRUIR CONEXIONES ENTRE NODOS
    // ============================================

    private Map<Long, List<Arista>> construirGrafo(

            List<Tramo> tramos

    ) {

        Map<Long, List<Arista>> grafo = new HashMap<>();

        for (Tramo tramo : tramos) {

            long[] ids = tramo.nodos();

            for (int i = 1; i < ids.length; i++) {

                long a = ids[i - 1];

                long b = ids[i];

                if (a == b) {

                    continue;
                }

                double metros = distancia(

                        nodos.get(a),

                        nodos.get(b)
                );

                grafo.computeIfAbsent(

                        a,

                        k -> new ArrayList<>()

                ).add(new Arista(b, metros));

                grafo.computeIfAbsent(

                        b,

                        k -> new ArrayList<>()

                ).add(new Arista(a, metros));
            }
        }

        return grafo;
    }

    // ============================================
    // BUSCAR EL TRAMO ENTRE DOS INTERSECCIONES
    // ============================================

    private List<Candidato> buscarTramos(

            long origen,

            Set<Long> destinos,

            Map<Long, List<Arista>> grafo

    ) {

        Map<Long, Double> distancias = new HashMap<>();

        Map<Long, Long> anteriores = new HashMap<>();

        PriorityQueue<Visita> cola =

                new PriorityQueue<>(

                        Comparator

                                .comparingDouble(Visita::distancia)

                                .thenComparingLong(Visita::nodo)
                );

        List<Candidato> candidatos = new ArrayList<>();

        distancias.put(origen, 0.0);

        cola.add(new Visita(origen, 0.0));

        while (!cola.isEmpty()) {

            Visita actual = cola.poll();

            double metros = actual.distancia();

            if (metros > MAX_TRAMO_METROS) {

                break;
            }

            if (metros > distancias.getOrDefault(

                    actual.nodo(),

                    Double.POSITIVE_INFINITY

            )) {

                continue;
            }

            if (

                    actual.nodo() != origen

                    && metros >= 1.0

                    && destinos.contains(actual.nodo())

            ) {

                Punto punto = puntoMedio(

                        origen,

                        actual.nodo(),

                        metros,

                        anteriores
                );

                if (punto != null) {

                    candidatos.add(
                            new Candidato(punto, metros)
                    );
                }
            }

            for (Arista arista : grafo.getOrDefault(

                    actual.nodo(),

                    List.of()

            )) {

                double nueva = metros + arista.distancia();

                if (

                        nueva <= MAX_TRAMO_METROS

                        && nueva < distancias.getOrDefault(

                                arista.destino(),

                                Double.POSITIVE_INFINITY
                        )

                ) {

                    distancias.put(

                            arista.destino(),

                            nueva
                    );

                    anteriores.put(

                            arista.destino(),

                            actual.nodo()
                    );

                    cola.add(

                            new Visita(
                                    arista.destino(),
                                    nueva
                            )
                    );
                }
            }
        }

        return candidatos;
    }

    // ============================================
    // CALCULAR PUNTO MEDIO REAL DEL TRAZADO
    // ============================================

    private Punto puntoMedio(

            long origen,

            long destino,

            double distanciaTotal,

            Map<Long, Long> anteriores

    ) {

        LinkedList<Long> camino = new LinkedList<>();

        long actual = destino;

        camino.addFirst(actual);

        while (actual != origen) {

            Long anterior = anteriores.get(actual);

            if (anterior == null) {

                return null;
            }

            actual = anterior;

            camino.addFirst(actual);
        }

        double restante = distanciaTotal / 2.0;

        Iterator<Long> iterador = camino.iterator();

        Punto a = nodos.get(iterador.next());

        while (iterador.hasNext()) {

            Punto b = nodos.get(iterador.next());

            double tramo = distancia(a, b);

            if (tramo > 0 && restante <= tramo) {

                double proporcion = restante / tramo;

                return new Punto(

                        a.latitud()

                                + proporcion
                                * (b.latitud() - a.latitud()),

                        a.longitud()

                                + proporcion
                                * (b.longitud() - a.longitud())
                );
            }

            restante -= tramo;

            a = b;
        }

        return a;
    }

    // ============================================
    // CALCULAR DISTANCIA GEOGRAFICA EN METROS
    // ============================================

    private static double distancia(

            Punto a,

            Punto b

    ) {

        double lat1 = Math.toRadians(a.latitud());

        double lat2 = Math.toRadians(b.latitud());

        double dlat = lat2 - lat1;

        double dlon = Math.toRadians(

                b.longitud() - a.longitud()
        );

        double h =

                Math.pow(Math.sin(dlat / 2), 2)

                + Math.cos(lat1)

                * Math.cos(lat2)

                * Math.pow(Math.sin(dlon / 2), 2);

        return 6371000.0

                * 2

                * Math.asin(
                        Math.sqrt(Math.min(1, h))
                );
    }

    // ============================================
    // NORMALIZAR NOMBRES DE CALLES
    // ============================================

    private static String normalizar(String texto) {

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
}