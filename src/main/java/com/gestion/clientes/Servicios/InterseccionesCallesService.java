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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

@Service
public class InterseccionesCallesService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(
                    InterseccionesCallesService.class
            );

    private static final String RECURSO =
            "/calles-habana.tsv.gz";

    private static final double MAX_TRAMO_METROS = 1500.0;

    private static final double DISTANCIA_DUPLICADO = 35.0;

    private static final double DISTANCIA_MISMA_ESQUINA = 45.0;

    private static final int MAX_RESULTADOS = 8;

    private static final Pattern ALIAS_PARENTESIS =
            Pattern.compile("\\(([^()]*)\\)");

    private final Map<Long, Punto> nodos =
            new HashMap<>();

    private final Map<String, List<Tramo>> indice =
            new HashMap<>();

    private boolean disponible;

    // ============================================
    // ESTRUCTURAS DEL MAPA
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
            long origen,
            long destino,
            Punto punto,
            double longitud
    ) {}

    public record ResultadoCuadra(
            BigDecimal latitud,
            BigDecimal longitud,
            String direccionEncontrada,
            BigDecimal longitudCuadraMetros
    ) {}

    // ============================================
    // CARGAR MAPA LOCAL
    // ============================================

    public InterseccionesCallesService() {

        try (InputStream recurso =
                     InterseccionesCallesService.class
                             .getResourceAsStream(RECURSO)) {

            if (recurso == null) {

                LOGGER.warn(
                        "No se encontró el mapa local de calles."
                );

                return;
            }

            cargar(recurso);

            disponible =
                    !nodos.isEmpty() &&
                    !indice.isEmpty();

            LOGGER.info(
                    "Mapa local cargado: {} nodos, {} nombres y alias.",
                    nodos.size(),
                    indice.size()
            );

        } catch (IOException | RuntimeException e) {

            nodos.clear();

            indice.clear();

            disponible = false;

            LOGGER.warn(
                    "No se pudo cargar el mapa local de calles."
            );
        }
    }

    // ============================================
    // LEER ARCHIVO CARTOGRAFICO
    // ============================================

    private void cargar(InputStream recurso)
            throws IOException {

        try (BufferedReader reader =
                     new BufferedReader(

                             new InputStreamReader(

                                     new GZIPInputStream(recurso),

                                     StandardCharsets.UTF_8
                             )
                     )) {

            if (!"# CALLES_HABANA_V1".equals(
                    reader.readLine())) {

                throw new IOException(
                        "Formato del mapa no reconocido."
                );
            }

            String linea;

            while ((linea = reader.readLine()) != null) {

                if (
                        linea.isBlank() ||
                        linea.startsWith("#")
                ) {

                    continue;
                }

                String[] partes = linea.split("\\t");

                if (
                        "N".equals(partes[0]) &&
                        partes.length == 4
                ) {

                    long id = Long.parseLong(
                            partes[1]
                    );

                    nodos.put(
                            id,
                            new Punto(
                                    Double.parseDouble(partes[2]),
                                    Double.parseDouble(partes[3])
                            )
                    );

                } else if (
                        "W".equals(partes[0]) &&
                        partes.length >= 3
                ) {

                    String[] referencias =
                            partes[1].split(",");

                    long[] ids =
                            new long[referencias.length];

                    for (
                            int i = 0;
                            i < referencias.length;
                            i++
                    ) {

                        ids[i] = Long.parseLong(
                                referencias[i]
                        );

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

                    Set<String> claves =
                            new HashSet<>();

                    // Registrar nombres oficiales
                    // y todos sus alias.

                    for (
                            int i = 2;
                            i < partes.length;
                            i++
                    ) {

                        for (
                                String clave :
                                clavesNombre(partes[i])
                        ) {

                            if (claves.add(clave)) {

                                indice.computeIfAbsent(
                                        clave,
                                        k -> new ArrayList<>()
                                ).add(tramo);
                            }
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
    // LOCALIZAR CUADRA MEDIANTE TRES CALLES
    // ============================================

    public List<ResultadoCuadra> buscar(

            String callePrincipal,

            String primeraEntrecalle,

            String segundaEntrecalle

    ) {

        if (
                !disponible ||
                callePrincipal == null ||
                primeraEntrecalle == null ||
                segundaEntrecalle == null
        ) {

            return List.of();
        }

        String principal =
                normalizar(callePrincipal);

        String primera =
                normalizar(primeraEntrecalle);

        String segunda =
                normalizar(segundaEntrecalle);

        if (
                principal.isBlank() ||
                primera.isBlank() ||
                segunda.isBlank() ||
                principal.equals(primera) ||
                principal.equals(segunda) ||
                primera.equals(segunda)
        ) {

            return List.of();
        }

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

        if (
                tramosPrincipal.isEmpty() ||
                tramosPrimera.isEmpty() ||
                tramosSegunda.isEmpty()
        ) {

            return List.of();
        }

        Set<Tramo> principales =
                new HashSet<>(tramosPrincipal);

        Set<Long> idsPrincipal =
                obtenerNodos(tramosPrincipal);

        // Localizar la primera esquina.

        Set<Long> crucesPrimera =
                obtenerCruces(
                        tramosPrimera,
                        principales,
                        idsPrincipal
                );

        // Localizar la segunda esquina.

        Set<Long> crucesSegunda =
                obtenerCruces(
                        tramosSegunda,
                        principales,
                        idsPrincipal
                );

        if (
                crucesPrimera.isEmpty() ||
                crucesSegunda.isEmpty()
        ) {

            return List.of();
        }

        // Construir solamente el grafo de la
        // calle principal.

        Map<Long, List<Arista>> grafo =
                construirGrafo(tramosPrincipal);

        List<Candidato> candidatos =
                new ArrayList<>();

        for (long origen : crucesPrimera) {

            candidatos.addAll(

                    buscarTramos(
                            origen,
                            crucesSegunda,
                            grafo
                    )
            );
        }

        // ========================================
        // ELIMINAR RECORRIDOS INNECESARIOS
        // ========================================

        candidatos = eliminarRodeos(candidatos);

        candidatos.sort(

                Comparator
                        .comparingDouble(
                                Candidato::longitud
                        )
                        .thenComparingDouble(
                                c -> c.punto().latitud()
                        )
                        .thenComparingDouble(
                                c -> c.punto().longitud()
                        )
        );

        // ========================================
        // AGRUPAR CALZADAS DE LA MISMA CUADRA
        // ========================================

        List<Candidato> unicos =
                new ArrayList<>();

        for (Candidato candidato : candidatos) {

            boolean repetido =
                    unicos.stream().anyMatch(

                            existente -> mismaCuadra(
                                    existente,
                                    candidato
                            )
                    );

            if (!repetido) {

                unicos.add(candidato);
            }

            if (unicos.size() >= MAX_RESULTADOS) {

                break;
            }
        }

        String descripcion =
                callePrincipal.strip()
                        + " entre "
                        + primeraEntrecalle.strip()
                        + " y "
                        + segundaEntrecalle.strip();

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
    // ENCONTRAR NODOS DE UNA CALLE
    // ============================================

    private Set<Long> obtenerNodos(
            List<Tramo> tramos
    ) {

        Set<Long> ids =
                new HashSet<>();

        for (Tramo tramo : tramos) {

            for (long id : tramo.nodos()) {

                ids.add(id);
            }
        }

        return ids;
    }

    // ============================================
    // LOCALIZAR INTERSECCIONES REALES
    // ============================================

    private Set<Long> obtenerCruces(

            List<Tramo> entrecalles,

            Set<Tramo> principales,

            Set<Long> idsPrincipal

    ) {

        Set<Long> cruces =
                new TreeSet<>();

        for (Tramo tramo : entrecalles) {

            // Evitar interpretar dos alias de la
            // misma calle como una interseccion.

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
    // CONSTRUIR GRAFO DE LA CALLE PRINCIPAL
    // ============================================

    private Map<Long, List<Arista>> construirGrafo(

            List<Tramo> tramos

    ) {

        Map<Long, List<Arista>> grafo =
                new HashMap<>();

        for (Tramo tramo : tramos) {

            long[] ids = tramo.nodos();

            for (
                    int i = 1;
                    i < ids.length;
                    i++
            ) {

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
    // BUSCAR TRAMOS ENTRE AMBAS ESQUINAS
    // ============================================

    private List<Candidato> buscarTramos(

            long origen,

            Set<Long> destinos,

            Map<Long, List<Arista>> grafo

    ) {

        Map<Long, Double> distancias =
                new HashMap<>();

        Map<Long, Long> anteriores =
                new HashMap<>();

        PriorityQueue<Visita> cola =
                new PriorityQueue<>(

                        Comparator
                                .comparingDouble(
                                        Visita::distancia
                                )
                                .thenComparingLong(
                                        Visita::nodo
                                )
                );

        List<Candidato> candidatos =
                new ArrayList<>();

        distancias.put(origen, 0.0);

        cola.add(new Visita(origen, 0.0));

        while (!cola.isEmpty()) {

            Visita actual = cola.poll();

            double metros = actual.distancia();

            if (metros > MAX_TRAMO_METROS) {

                break;
            }

            if (
                    metros > distancias.getOrDefault(
                            actual.nodo(),
                            Double.POSITIVE_INFINITY
                    )
            ) {

                continue;
            }

            if (
                    actual.nodo() != origen &&
                    metros >= 1.0 &&
                    destinos.contains(actual.nodo())
            ) {

                Punto punto = puntoMedio(

                        origen,

                        actual.nodo(),

                        metros,

                        anteriores
                );

                if (punto != null) {

                    candidatos.add(

                            new Candidato(

                                    origen,

                                    actual.nodo(),

                                    punto,

                                    metros
                            )
                    );
                }
            }

            for (
                    Arista arista :
                    grafo.getOrDefault(
                            actual.nodo(),
                            List.of()
                    )
            ) {

                double nueva =
                        metros + arista.distancia();

                if (
                        nueva <= MAX_TRAMO_METROS &&

                        nueva < distancias.getOrDefault(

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
    // ELIMINAR RODEOS Y TRAMOS INNECESARIOS
    // ============================================

    private List<Candidato> eliminarRodeos(

            List<Candidato> candidatos

    ) {

        Map<Long, Double> minOrigen =
                new HashMap<>();

        Map<Long, Double> minDestino =
                new HashMap<>();

        for (Candidato c : candidatos) {

            minOrigen.merge(

                    c.origen(),

                    c.longitud(),

                    Math::min
            );

            minDestino.merge(

                    c.destino(),

                    c.longitud(),

                    Math::min
            );
        }

        return new ArrayList<>(

                candidatos.stream()

                        .filter(c -> dentroDelMargen(

                                c.longitud(),

                                minOrigen.get(c.origen())
                        ))

                        .filter(c -> dentroDelMargen(

                                c.longitud(),

                                minDestino.get(c.destino())
                        ))

                        .toList()
        );
    }

    private static boolean dentroDelMargen(

            double longitud,

            double minima

    ) {

        return longitud <= minima
                + Math.max(25.0, minima * 0.35);
    }

    // ============================================
    // COMPROBAR SI DOS RESULTADOS SON LA
    // MISMA CUADRA
    // ============================================

    private boolean mismaCuadra(

            Candidato a,

            Candidato b

    ) {

        return distancia(

                a.punto(),

                b.punto()

        ) <= DISTANCIA_DUPLICADO

                && distancia(

                        nodos.get(a.origen()),

                        nodos.get(b.origen())

                ) <= DISTANCIA_MISMA_ESQUINA

                && distancia(

                        nodos.get(a.destino()),

                        nodos.get(b.destino())

                ) <= DISTANCIA_MISMA_ESQUINA;
    }

    // ============================================
    // CALCULAR PUNTO MEDIO DE LA CUADRA
    // ============================================

    private Punto puntoMedio(

            long origen,

            long destino,

            double distanciaTotal,

            Map<Long, Long> anteriores

    ) {

        LinkedList<Long> camino =
                new LinkedList<>();

        long actual = destino;

        camino.addFirst(actual);

        while (actual != origen) {

            Long anterior =
                    anteriores.get(actual);

            if (anterior == null) {

                return null;
            }

            actual = anterior;

            camino.addFirst(actual);
        }

        double restante =
                distanciaTotal / 2.0;

        Iterator<Long> iterador =
                camino.iterator();

        Punto a = nodos.get(
                iterador.next()
        );

        while (iterador.hasNext()) {

            Punto b = nodos.get(
                    iterador.next()
            );

            double tramo = distancia(a, b);

            if (
                    tramo > 0 &&
                    restante <= tramo
            ) {

                double proporcion =
                        restante / tramo;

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
    // DISTANCIA GEOGRAFICA EN METROS
    // ============================================

    private static double distancia(

            Punto a,

            Punto b

    ) {

        double lat1 =
                Math.toRadians(a.latitud());

        double lat2 =
                Math.toRadians(b.latitud());

        double dlat = lat2 - lat1;

        double dlon = Math.toRadians(

                b.longitud() - a.longitud()
        );

        double h =

                Math.pow(Math.sin(dlat / 2), 2)

                        + Math.cos(lat1)

                        * Math.cos(lat2)

                        * Math.pow(
                                Math.sin(dlon / 2),
                                2
                        );

        return 6371000.0 * 2

                * Math.asin(

                        Math.sqrt(Math.min(1, h))
                );
    }

    // ============================================
    // EXTRAER NOMBRES OFICIALES Y ALIAS
    // ============================================

    private static Set<String> clavesNombre(

            String nombre

    ) {

        Set<String> claves =
                new LinkedHashSet<>();

        // Ejemplo:
        // Avenida Salvador Allende (Carlos III)

        claves.add(normalizar(nombre));

        Matcher matcher =
                ALIAS_PARENTESIS.matcher(nombre);

        // Registrar Carlos III como alias.

        while (matcher.find()) {

            claves.add(

                    normalizar(matcher.group(1))
            );
        }

        // Registrar Salvador Allende como nombre
        // independiente del alias.

        claves.add(

                normalizar(

                        ALIAS_PARENTESIS
                                .matcher(nombre)
                                .replaceAll(" ")
                )
        );

        claves.remove("");

        return claves;
    }

    // ============================================
    // NORMALIZAR NOMBRES DE CALLES
    // ============================================

    private static String normalizar(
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
}