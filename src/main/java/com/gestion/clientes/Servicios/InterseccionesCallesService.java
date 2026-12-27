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

    private static final int MAX_VARIANTES = 12;

    private static final Pattern ALIAS_PARENTESIS =
            Pattern.compile("\\(([^()]*)\\)");

    private static final Pattern NUMEROS =
            Pattern.compile("\\b\\d+[\\p{L}]?\\b");

    // ============================================
    // EQUIVALENCIA DE NUMEROS ROMANOS
    // ============================================

    private static final Map<String, String> ROMANOS =
            Map.of(

                    "i", "1",

                    "ii", "2",

                    "iii", "3",

                    "iv", "4",

                    "v", "5",

                    "vi", "6",

                    "vii", "7",

                    "viii", "8",

                    "ix", "9",

                    "x", "10"
            );

    private final Map<Long, Punto> nodos =
            new HashMap<>();

    private final Map<String, List<Tramo>> indice =
            new HashMap<>();

    private final MunicipiosHabanaService municipios;

    private final Map<String, Set<String>> variantesNumericas =
            new HashMap<>();

    private static final Pattern CALLE_NUMERICA =
            Pattern.compile(
                    "^(\\d+)(?:\\s*(?:ra|ro|da|do|ta|to|ma|mo|va|vo|na|no|er|º|ª))?\\s*([a-z])?$"
            );

    private static final Pattern CALLE_ORDINAL_EN_LETRAS =
            Pattern.compile("^([a-z]+)(?:\\s+([a-z]))?$");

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

    private record Nombre(

            String clave,

            String visible,

            int errores

    ) {}

    private record CruceNombre(

            Nombre nombre,

            Set<Long> cruces

    ) {}

    private record CuadraEncontrada(

            Candidato candidato,

            String descripcion,

            int errores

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

    public InterseccionesCallesService(
            MunicipiosHabanaService municipios
    ) {
        this.municipios = municipios;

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

            for (String clave : indice.keySet()) {
                String equivalente = claveCalleNumerica(clave);

                if (equivalente != null) {
                    variantesNumericas
                            .computeIfAbsent(equivalente, k -> new TreeSet<>())
                            .add(clave);
                }
            }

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
            variantesNumericas.clear();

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

                String[] partes =
                        linea.split("\\t");

                if (

                        "N".equals(partes[0]) &&

                        partes.length == 4

                ) {

                    long id =
                            Long.parseLong(partes[1]);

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

                    // Registrar nombres oficiales,
                    // alias y equivalencias numericas.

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
    // BUSCAR CUADRA MEDIANTE TRES CALLES
    // ============================================

    /**
     * Comprueba un nombre completo o alias exacto del mapa.
     * No aplica correcciones aproximadas ni consume consultas externas.
     */
    public boolean nombreRegistradoExacto(String calle) {
        return disponible && calle != null
                && indice.containsKey(normalizar(calle));
    }

    public List<ResultadoCuadra> buscar(
            String callePrincipal,
            String primeraEntrecalle,
            String segundaEntrecalle
    ) {
        return buscar(callePrincipal, primeraEntrecalle, segundaEntrecalle, null);
    }

    public List<ResultadoCuadra> buscar(
            String callePrincipal,
            String primeraEntrecalle,
            String segundaEntrecalle,
            String municipioIndicado
    ) {
        // Cuadras confirmadas localmente cuyo nombre de entrecalle
        // no está representado en el mapa. No crear cruces artificiales.
        List<ResultadoCuadra> confirmadas = buscarCuadrasConfirmadas(
                callePrincipal, primeraEntrecalle, segundaEntrecalle,
                municipioIndicado
        );

        if (!confirmadas.isEmpty()) {
            return confirmadas;
        }

        List<ResultadoCuadra> exactas = buscarInterno(
                callePrincipal, primeraEntrecalle, segundaEntrecalle,
                municipioIndicado, false
        );

        if (!exactas.isEmpty()) {
            return exactas;
        }

        return buscarInterno(
                callePrincipal, primeraEntrecalle, segundaEntrecalle,
                municipioIndicado, true
        );
    }

    // ============================================
    // CUADRAS CONFIRMADAS LOCALMENTE
    // ============================================

    private List<ResultadoCuadra> buscarCuadrasConfirmadas(
            String callePrincipal,
            String primeraEntrecalle,
            String segundaEntrecalle,
            String municipioIndicado
    ) {
        if (callePrincipal == null
                || primeraEntrecalle == null
                || segundaEntrecalle == null
                || (municipioIndicado != null
                    && !normalizar(municipioIndicado).equals("cerro"))) {
            return List.of();
        }

        String primera = normalizar(primeraEntrecalle);
        String segunda = normalizar(segundaEntrecalle);

        // Aceptar ambas órdenes de las mismas dos entrecalles.
        // No aplicar la excepción por coincidencia parcial.
        boolean entrePatriaYLindero =
                (primera.equals("patria") && segunda.equals("lindero"))
                || (primera.equals("lindero") && segunda.equals("patria"));

        if (!entrePatriaYLindero) {
            return List.of();
        }

        String nombre;
        Punto inicio;
        Punto fin;

        // Coordenadas de los tramos existentes en el mapa OSM local
        // (extracto del 19/12/2026). La referencia a Lindero fue
        // confirmada localmente; no supone una intersección vial OSM.
        switch (normalizar(callePrincipal)) {
            case "zequeira":
                nombre = "Zequeira";
                inicio = new Punto(23.1168440, -82.3768567);
                fin = new Punto(23.1165926, -82.3777063);
                break;

            case "union y ahorro":
                nombre = "Unión y Ahorro";
                inicio = new Punto(23.1164199, -82.3767673);
                fin = new Punto(23.1162193, -82.3774588);
                break;

            case "santovenia":
            case "santo venia":
                nombre = "Santovenia";
                inicio = new Punto(23.1159147, -82.3766402);
                fin = new Punto(23.1157574, -82.3773503);
                break;

            default:
                return List.of();
        }

        // Punto medio del tramo real, no de una vivienda específica.
        BigDecimal latitud = BigDecimal.valueOf(inicio.latitud())
                .add(BigDecimal.valueOf(fin.latitud()))
                .divide(BigDecimal.valueOf(2), 7, RoundingMode.HALF_UP);

        BigDecimal longitud = BigDecimal.valueOf(inicio.longitud())
                .add(BigDecimal.valueOf(fin.longitud()))
                .divide(BigDecimal.valueOf(2), 7, RoundingMode.HALF_UP);

        return List.of(new ResultadoCuadra(
                latitud,
                longitud,
                nombre + " entre Patria y Lindero — Municipio: Cerro",
                BigDecimal.valueOf(distancia(inicio, fin))
                        .setScale(2, RoundingMode.HALF_UP)
        ));
    }

    private List<ResultadoCuadra> buscarInterno(
            String callePrincipal,
            String primeraEntrecalle,
            String segundaEntrecalle,
            String municipioIndicado,
            boolean permitirVariantesNumericas
    ) {

        if (

                !disponible ||

                callePrincipal == null ||

                primeraEntrecalle == null ||

                segundaEntrecalle == null

        ) {

            return List.of();
        }

        // Buscar nombres exactos o similares.

        List<Nombre> principales =
                resolverNombres(callePrincipal, permitirVariantesNumericas);

        List<Nombre> primeras =
                resolverNombres(primeraEntrecalle, permitirVariantesNumericas);

        List<Nombre> segundas =
                resolverNombres(segundaEntrecalle, permitirVariantesNumericas);

        if (

                principales.isEmpty() ||

                primeras.isEmpty() ||

                segundas.isEmpty()

        ) {

            return List.of();
        }

        List<CuadraEncontrada> encontradas =
                new ArrayList<>();

        // ========================================
        // COMPROBAR CONEXION GEOGRAFICA
        // ========================================

        for (Nombre principal : principales) {

            List<Tramo> tramosPrincipal =
                    indice.get(principal.clave());

            Set<Tramo> tramosUnicos =
                    new HashSet<>(tramosPrincipal);

            Set<Long> idsPrincipal =
                    obtenerNodos(tramosPrincipal);

            List<CruceNombre> crucesPrimera =
                    localizarCruces(

                            primeras,

                            principal,

                            tramosUnicos,

                            idsPrincipal
                    );

            List<CruceNombre> crucesSegunda =
                    localizarCruces(

                            segundas,

                            principal,

                            tramosUnicos,

                            idsPrincipal
                    );

            if (

                    crucesPrimera.isEmpty() ||

                    crucesSegunda.isEmpty()

            ) {

                continue;
            }

            Map<Long, List<Arista>> grafo =
                    construirGrafo(tramosPrincipal);

            for (CruceNombre primera : crucesPrimera) {

                for (CruceNombre segunda : crucesSegunda) {

                    if (

                            primera.nombre().clave().equals(

                                    segunda.nombre().clave()
                            )

                    ) {

                        continue;
                    }

                    List<Candidato> candidatos =
                            new ArrayList<>();

                    for (long origen : primera.cruces()) {

                        candidatos.addAll(

                                buscarTramos(

                                        origen,

                                        segunda.cruces(),

                                        grafo
                                )
                        );
                    }

                    // Eliminar recorridos largos
                    // e innecesarios.

                    candidatos =
                            eliminarRodeos(candidatos);

                    String descripcion =

                            principal.visible()

                            + " entre "

                            + primera.nombre().visible()

                            + " y "

                            + segunda.nombre().visible();

                    int errores =

                            principal.errores()

                            + primera.nombre().errores()

                            + segunda.nombre().errores();

                    for (Candidato candidato : candidatos) {

                        encontradas.add(

                                new CuadraEncontrada(

                                        candidato,

                                        descripcion,

                                        errores
                                )
                        );
                    }
                }
            }
        }

        // ========================================
        // ORDENAR RESULTADOS
        // ========================================

        encontradas.sort(

                Comparator

                        .comparingInt(
                                CuadraEncontrada::errores
                        )

                        .thenComparingDouble(
                                c -> c.candidato().longitud()
                        )

                        .thenComparing(
                                CuadraEncontrada::descripcion
                        )

                        .thenComparingDouble(
                                c -> c.candidato().punto().latitud()
                        )

                        .thenComparingDouble(
                                c -> c.candidato().punto().longitud()
                        )
        );

        // ========================================
        // AGRUPAR RESULTADOS DE LA MISMA CUADRA
        // ========================================

        List<CuadraEncontrada> unicas =
                new ArrayList<>();

        for (CuadraEncontrada encontrada : encontradas) {

            if (municipioIndicado != null) {
                Punto punto = encontrada.candidato().punto();
                String municipioReal = municipios.municipioDe(
                        punto.latitud(), punto.longitud()
                );

                if (municipioReal == null
                        || !Arrays.asList(municipioReal.split(" / "))
                                .contains(municipioIndicado)) {
                    continue;
                }
            }


            boolean repetida =

                    unicas.stream().anyMatch(

                            anterior -> mismaCuadra(

                                    anterior.candidato(),

                                    encontrada.candidato()
                            )
                    );

            if (!repetida) {

                unicas.add(encontrada);
            }

            if (unicas.size() >= MAX_RESULTADOS) {

                break;
            }
        }

        // No escoger arbitrariamente entre
        // cuadras realmente diferentes.

        return unicas.stream()

                .map(c -> new ResultadoCuadra(

                        BigDecimal.valueOf(

                                c.candidato().punto().latitud()

                        ).setScale(
                                7,
                                RoundingMode.HALF_UP
                        ),

                        BigDecimal.valueOf(

                                c.candidato().punto().longitud()

                        ).setScale(
                                7,
                                RoundingMode.HALF_UP
                        ),

                        municipios.agregarMunicipio(
                                c.descripcion(),
                                c.candidato().punto().latitud(),
                                c.candidato().punto().longitud()
                        ),

                        BigDecimal.valueOf(

                                c.candidato().longitud()

                        ).setScale(
                                2,
                                RoundingMode.HALF_UP
                        )
                ))

                .toList();
    }

    // ============================================
    // LOCALIZAR CRUCES PARA CADA VARIANTE
    // ============================================

    private List<CruceNombre> localizarCruces(

            List<Nombre> nombres,

            Nombre principal,

            Set<Tramo> principales,

            Set<Long> idsPrincipal

    ) {

        List<CruceNombre> resultados =
                new ArrayList<>();

        for (Nombre nombre : nombres) {

            if (

                    nombre.clave().equals(
                            principal.clave()
                    )

            ) {

                continue;
            }

            Set<Long> cruces = obtenerCruces(

                    indice.get(nombre.clave()),

                    principales,

                    idsPrincipal
            );

            if (!cruces.isEmpty()) {

                resultados.add(

                        new CruceNombre(
                                nombre,
                                cruces
                        )
                );
            }
        }

        return resultados;
    }

    // ============================================
    // CORRECCION ORTOGRAFICA DE CALLES
    // ============================================

    private List<Nombre> resolverNombres(
            String texto,
            boolean permitirVariantesNumericas
    ) {

        String clave = normalizar(texto);

        if (clave.isBlank()) {

            return List.of();
        }

        // Cada variante conserva su propio grafo geográfico.
        // Se comprueban todas las intersecciones reales.
        String equivalente = claveCalleNumerica(clave);

        if (equivalente != null && permitirVariantesNumericas) {
            return variantesNumericas
                    .getOrDefault(equivalente, Set.of())
                    .stream()
                    .map(variante -> new Nombre(
                            variante,
                            variante.equals(clave)
                                    ? texto.strip()
                                    : "Calle " + variante.toUpperCase(Locale.ROOT),
                            variante.equals(clave) ? 0 : 1
                    ))
                    .sorted(Comparator
                            .comparingInt(Nombre::errores)
                            .thenComparing(Nombre::clave))
                    .toList();
        }

        // ========================================
        // PRIORIDAD AL NOMBRE EXACTO
        // ========================================

        if (indice.containsKey(clave)) {

            return List.of(

                    new Nombre(

                            clave,

                            texto.strip(),

                            0
                    )
            );
        }

        if (equivalente != null) {
            return List.of();
        }

        // No corregir nombres demasiado cortos
        // ni calles numericas.

        if (

                clave.length() < 4 ||

                clave.length() > 100 ||

                clave.matches("\\d+[\\p{L}]?")

        ) {

            return List.of();
        }

        // Nombres cortos: un error permitido.
        // Nombres largos: hasta dos errores.

        int maxErrores =

                clave.length() >= 9

                        ? 2

                        : 1;

        List<String> numeros =
                obtenerNumeros(clave);

        List<Nombre> similares =
                new ArrayList<>();

        for (String posible : indice.keySet()) {

            if (

                    Math.abs(
                            clave.length() - posible.length()
                    ) > maxErrores

                    || Math.min(
                            clave.length(),
                            posible.length()
                    ) < 4

                    || !numeros.equals(
                            obtenerNumeros(posible)
                    )

            ) {

                continue;
            }

            int errores = distanciaEdicion(

                    clave,

                    posible
            );

            if (errores <= maxErrores) {

                String nombreReal =

                        indice.get(posible)

                                .get(0)

                                .nombre();

                similares.add(

                        new Nombre(

                                posible,

                                nombreReal,

                                errores
                        )
                );

                // Si existen demasiadas posibles
                // correcciones, no adivinar.

                if (similares.size() > MAX_VARIANTES) {

                    return List.of();
                }
            }
        }

        similares.sort(

                Comparator

                        .comparingInt(Nombre::errores)

                        .thenComparing(Nombre::clave)
        );

        return similares;
    }

    // ============================================
    // EQUIVALENCIAS DE CALLES NUMERICAS
    // ============================================

    private static String claveCalleNumerica(String clave) {
        Matcher numerica = CALLE_NUMERICA.matcher(clave);

        if (numerica.matches()) {
            return numerica.group(1) + ":"
                    + Objects.toString(numerica.group(2), "");
        }

        Matcher ordinal = CALLE_ORDINAL_EN_LETRAS.matcher(clave);

        if (!ordinal.matches()) {
            return null;
        }

        String numero = switch (ordinal.group(1)) {
            case "primera", "primero", "primer" -> "1";
            case "segunda", "segundo" -> "2";
            case "tercera", "tercero", "tercer" -> "3";
            case "cuarta", "cuarto" -> "4";
            case "quinta", "quinto" -> "5";
            case "sexta", "sexto" -> "6";
            case "septima", "septimo" -> "7";
            case "octava", "octavo" -> "8";
            case "novena", "noveno" -> "9";
            case "decima", "decimo" -> "10";
            default -> null;
        };

        return numero == null
                ? null
                : numero + ":" + Objects.toString(ordinal.group(2), "");
    }

    // ============================================
    // PROTEGER NUMEROS DE LAS CALLES
    // ============================================

    private static List<String> obtenerNumeros(

            String nombre

    ) {

        List<String> numeros =
                new ArrayList<>();

        Matcher matcher =
                NUMEROS.matcher(nombre);

        while (matcher.find()) {

            numeros.add(matcher.group());
        }

        return numeros;
    }

    // ============================================
    // DISTANCIA DE EDICION
    // DAMERAU LEVENSHTEIN RESTRINGIDA
    // ============================================

    private static int distanciaEdicion(

            String a,

            String b

    ) {

        int[][] d = new int[

                a.length() + 1

        ][

                b.length() + 1
        ];

        for (int i = 0; i <= a.length(); i++) {

            d[i][0] = i;
        }

        for (int j = 0; j <= b.length(); j++) {

            d[0][j] = j;
        }

        for (int i = 1; i <= a.length(); i++) {

            for (int j = 1; j <= b.length(); j++) {

                int costo =

                        a.charAt(i - 1) == b.charAt(j - 1)

                                ? 0

                                : 1;

                d[i][j] = Math.min(

                        Math.min(

                                d[i - 1][j] + 1,

                                d[i][j - 1] + 1
                        ),

                        d[i - 1][j - 1] + costo
                );

                // Reconocer letras intercambiadas.

                if (

                        i > 1 &&

                        j > 1 &&

                        a.charAt(i - 1) == b.charAt(j - 2) &&

                        a.charAt(i - 2) == b.charAt(j - 1)

                ) {

                    d[i][j] = Math.min(

                            d[i][j],

                            d[i - 2][j - 2] + 1
                    );
                }
            }
        }

        return d[a.length()][b.length()];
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
    // ELIMINAR RODEOS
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
    // COMPROBAR SI ES LA MISMA CUADRA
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

        Punto a =
                nodos.get(iterador.next());

        while (iterador.hasNext()) {

            Punto b =
                    nodos.get(iterador.next());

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

        double dlat =
                lat2 - lat1;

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
    // EXTRAER NOMBRES OFICIALES Y ALIAS
    // ============================================

    private static Set<String> clavesNombre(

            String nombre

    ) {

        Set<String> claves =
                new LinkedHashSet<>();

        claves.add(normalizar(nombre));

        Matcher matcher =
                ALIAS_PARENTESIS.matcher(nombre);

        while (matcher.find()) {

            claves.add(

                    normalizar(matcher.group(1))
            );
        }

        claves.add(

                normalizar(

                        ALIAS_PARENTESIS
                                .matcher(nombre)
                                .replaceAll(" ")
                )
        );

        claves.remove("");

        // ========================================
        // CONVERTIR ALIAS CON NUMEROS ROMANOS
        // ========================================

        // Ejemplo:
        // Carlos III -> Carlos 3

        for (String clave : new ArrayList<>(claves)) {

            int espacio =
                    clave.lastIndexOf(' ');

            if (espacio > 0) {

                String romano =
                        clave.substring(espacio + 1);

                String numero =
                        ROMANOS.get(romano);

                if (numero != null) {

                    claves.add(

                            clave.substring(0, espacio + 1)

                            + numero
                    );
                }
            }
        }

        return claves;
    }

    // ============================================
    // NORMALIZAR NOMBRES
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