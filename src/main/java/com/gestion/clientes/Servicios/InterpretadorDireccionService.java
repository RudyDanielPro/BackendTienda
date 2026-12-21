package com.gestion.clientes.Servicios;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class InterpretadorDireccionService {

    private static final Pattern ENTRE_CALLES = Pattern.compile(
            "(?iu)(?:\\s*,\\s*|\\s+)(?:entre\\s+|e\\s*/\\s*)"
    );

    private static final Pattern SEPARAR_ENTRE_CALLES = Pattern.compile(
            "(?iu)\\s+y\\s+|\\s*&\\s*"
    );

    private static final Pattern NUMERO_EXPLICITO = Pattern.compile(
            "(?iu)\\s*(?:#|\\b(?:no\\.?|nro\\.?|num\\.?|número|numero|nº)\\s*)"
                    + "\\s*(\\d+[\\p{L}]?(?:[-/]\\d+[\\p{L}]?)?)\\s*$"
    );

    private static final Pattern SIN_NUMERO = Pattern.compile(
            "(?iu)\\s+(?:s\\s*/\\s*n|sin número|sin numero)\\s*$"
    );

    private static final Pattern NUMERO_FINAL = Pattern.compile(
            "(?iu)^(.+?)\\s+(\\d+[\\p{L}]?(?:[-/]\\d+[\\p{L}]?)?)$"
    );

    private static final String PREFIJO_CALLE =
            "(?:calle|avenida|ave\\.?|av\\.?|pasaje|calzada)";

    private static final Pattern CALLE_NUMERICA = Pattern.compile(
            "(?iu)^(?:" + PREFIJO_CALLE + "\\s+)?"
                    + "(?:\\d+(?:\\s*(?:ra|ro|da|do|ta|to|ma|mo|va|vo|na|no|er|º|ª))?"
                    + "(?:\\s*[- ]?\\s*[a-z])?"
                    + "|(?:primera|primero|primer|segunda|segundo|tercera|tercero|tercer"
                    + "|cuarta|cuarto|quinta|quinto|sexta|sexto|séptima|septima"
                    + "|séptimo|septimo|octava|octavo|novena|noveno|décima|decima"
                    + "|décimo|decimo)(?:\\s+[a-z])?)$"
    );

    private static final Pattern INICIO_CALLE = Pattern.compile(
            "(?iu)^" + PREFIJO_CALLE + "\\s+.+"
    );

    private static final Pattern ALIAS_CARLOS_III = Pattern.compile(
            "(?iu)^(?:" + PREFIJO_CALLE + "\\s+)?carlos\\s+3$"
    );

    // Municipios de La Habana y equivalencias de localidades conocidas.
    // No se deduce el municipio de un texto libre o una referencia ambigua.
    private static final Map<String, String> MUNICIPIOS = Map.ofEntries(
            Map.entry("arroyo naranjo", "Arroyo Naranjo"),
            Map.entry("boyeros", "Boyeros"),
            Map.entry("centro habana", "Centro Habana"),
            Map.entry("cerro", "Cerro"),
            Map.entry("cotorro", "Cotorro"),
            Map.entry("diez de octubre", "Diez de Octubre"),
            Map.entry("10 de octubre", "Diez de Octubre"),
            Map.entry("guanabacoa", "Guanabacoa"),
            Map.entry("habana del este", "Habana del Este"),
            Map.entry("la habana del este", "Habana del Este"),
            Map.entry("la habana vieja", "La Habana Vieja"),
            Map.entry("habana vieja", "La Habana Vieja"),
            Map.entry("la lisa", "La Lisa"),
            Map.entry("marianao", "Marianao"),
            Map.entry("playa", "Playa"),
            Map.entry("plaza de la revolucion", "Plaza de la Revolución"),
            Map.entry("regla", "Regla"),
            Map.entry("san miguel del padron", "San Miguel del Padrón"),
            Map.entry("cojimar", "Habana del Este")
    );

    public record DireccionInterpretada(
            String original,
            String callePrincipal,
            String numeroCasa,
            String primeraEntrecalle,
            String segundaEntrecalle,
            String contexto
    ) {
        public boolean tieneEntreCalles() {
            return primeraEntrecalle != null && segundaEntrecalle != null;
        }

        public boolean tieneNumero() {
            return numeroCasa != null;
        }

        public String municipioIndicado() {
            Set<String> encontrados = municipiosDelContexto(contexto);
            return encontrados.size() == 1
                    ? encontrados.iterator().next()
                    : null;
        }

        public String direccionParaBusqueda() {
            String direccion = callePrincipal;
            if (numeroCasa != null) {
                direccion += " " + numeroCasa;
            }
            if (contexto != null) {
                direccion += ", " + contexto;
            }
            return direccion;
        }
    }

    private record PartesContexto(String calle, String contexto) {}

    public DireccionInterpretada interpretar(String direccion) {

        if (direccion == null
                || direccion.isBlank()
                || direccion.strip().length() > 500
                || direccion.indexOf(0) >= 0) {
            throw invalida("Debes escribir una dirección de entrega válida.");
        }

        // El vale conserva el texto del cliente, no los alias del mapa.
        String original = direccion.strip();
        String texto = original
        .replaceAll("\\s+", " ")
        .trim()
        .replaceAll(
                "(?iu)(?<![\\p{L}\\p{N}])c\\s*[./]\\s*(?=\\d)",
                "Calle "
        );

        PartesContexto prefijo = extraerLocalidadInicial(texto);
        texto = prefijo.calle();

        String principal;
        String primera = null;
        String segunda = null;
        String contexto = prefijo.contexto();
        String numero = null;

        Matcher entre = ENTRE_CALLES.matcher(texto);

        if (entre.find()) {

            principal = limpiar(texto.substring(0, entre.start()));

            String resto = texto.substring(entre.end()).trim();
            String[] partes = resto.split("[,;]", 2);

            if (partes.length == 2) {
                contexto = unirContexto(contexto, limpiar(partes[1]));
            }

            String[] calles = SEPARAR_ENTRE_CALLES.split(partes[0], -1);

            if (calles.length == 2) {
                primera = limpiar(calles[0]);

                PartesContexto sufijo = extraerLocalidadFinal(
                        limpiar(calles[1])
                );

                segunda = sufijo.calle();
                contexto = unirContexto(contexto, sufijo.contexto());

                if (primera == null || segunda == null
                        || primera.equalsIgnoreCase(segunda)) {
                    primera = null;
                    segunda = null;
                }
            }

            if (primera == null || segunda == null) {
                throw invalida(
                        "Indica ambas entrecalles separadas por «y» "
                                + "o marca el destino en el mapa."
                );
            }

        } else {

            String[] partes = texto.split("[,;]", 2);
            principal = limpiar(partes[0]);

            if (partes.length == 2) {
                contexto = unirContexto(contexto, limpiar(partes[1]));
            }
        }

        if (principal == null) {
            throw invalida("Debes indicar la calle principal.");
        }

        Matcher sinNumero = SIN_NUMERO.matcher(principal);

        if (sinNumero.find()) {

            principal = limpiar(principal.substring(0, sinNumero.start()));

        } else {

            Matcher explicito = NUMERO_EXPLICITO.matcher(principal);

            if (explicito.find()) {

                numero = explicito.group(1);
                principal = limpiar(principal.substring(0, explicito.start()));

            } else if (!CALLE_NUMERICA.matcher(principal).matches()
                    && !ALIAS_CARLOS_III.matcher(principal).matches()) {

                Matcher finalNumerico = NUMERO_FINAL.matcher(principal);

                if (finalNumerico.matches()) {

                    String posibleCalle = limpiar(finalNumerico.group(1));

                    if (posibleCalle != null) {
                        principal = posibleCalle;
                        numero = finalNumerico.group(2);
                    }
                }
            }
        }

        if (principal == null) {
            throw invalida("Debes indicar la calle principal.");
        }

        if (municipiosDelContexto(contexto).size() > 1) {
            throw invalida("Indica un único municipio para la entrega.");
        }

        return new DireccionInterpretada(
                original, principal, numero, primera, segunda, contexto
        );
    }

    private static PartesContexto extraerLocalidadInicial(String texto) {
        String[] partes = texto.split("[,;]", 2);

        // Cojímar, 3C entre H y I.
        if (partes.length == 2
                && municipioCanonico(partes[0]) != null
                && !partes[1].isBlank()) {
            return new PartesContexto(partes[1].trim(), limpiar(partes[0]));
        }

        // Cojimar 3C entre H y I. No separar un nombre de calle
        // solo porque comienza con el nombre de un municipio.
        PartesContexto resultado = new PartesContexto(texto, null);

        for (int i = texto.indexOf(' '); i >= 0;
             i = texto.indexOf(' ', i + 1)) {

            String lugar = texto.substring(0, i);
            String resto = texto.substring(i + 1).trim();

            if (municipioCanonico(lugar) == null || resto.isBlank()) {
                continue;
            }

            Matcher entre = ENTRE_CALLES.matcher(resto);
            boolean tieneEntre = entre.find();
            String inicio = tieneEntre
                    ? limpiar(resto.substring(0, entre.start()))
                    : limpiar(resto.split("[,;]", 2)[0]);

            if (inicio == null) {
                continue;
            }

            String nombre = inicio;
            Matcher casa = NUMERO_EXPLICITO.matcher(inicio);
            boolean numeroExplicito = casa.find();

            if (numeroExplicito) {
                nombre = limpiar(inicio.substring(0, casa.start()));
            } else if (tieneEntre
                    && !CALLE_NUMERICA.matcher(inicio).matches()) {
                Matcher finalNumerico = NUMERO_FINAL.matcher(inicio);
                if (finalNumerico.matches()) {
                    nombre = limpiar(finalNumerico.group(1));
                }
            }

            if (INICIO_CALLE.matcher(inicio).matches()
                    || ((tieneEntre || numeroExplicito)
                    && nombre != null
                    && (CALLE_NUMERICA.matcher(nombre).matches()
                    || nombre.matches("(?iu)^[a-z]$")))) {
                resultado = new PartesContexto(resto, lugar);
            }
        }

        return resultado;
    }

    private static PartesContexto extraerLocalidadFinal(String calle) {

        if (calle == null) {
            return new PartesContexto(null, null);
        }

        // Ejemplo: H y I Cojimar.
        // Ejemplo: Xifré y Plasencia en Centro Habana.
        for (int i = calle.indexOf(' '); i >= 0;
             i = calle.indexOf(' ', i + 1)) {

            String inicio = limpiar(calle.substring(0, i));
            String lugar = calle.substring(i + 1).trim();

            if (inicio == null || municipioCanonico(lugar) == null) {
                continue;
            }

            String normalizado = normalizar(lugar);
            boolean explicito = normalizado.startsWith("en ")
                    || normalizado.startsWith("municipio ")
                    || normalizado.startsWith("reparto ");

            if (explicito || CALLE_NUMERICA.matcher(inicio).matches()
                    || inicio.matches("(?iu)^(?:calle\\s+)?[a-z]$")) {
                return new PartesContexto(inicio, lugar);
            }
        }

        return new PartesContexto(calle, null);
    }

    private static Set<String> municipiosDelContexto(String contexto) {
        Set<String> encontrados = new LinkedHashSet<>();

        if (contexto != null) {
            for (String parte : contexto.split("[,;]")) {
                String municipio = municipioCanonico(parte);
                if (municipio != null) {
                    encontrados.add(municipio);
                }
            }
        }

        return encontrados;
    }

    private static String municipioCanonico(String texto) {
        return MUNICIPIOS.get(normalizar(texto)
                .replaceFirst("^(?:en\\s+)?(?:municipio(?:\\s+de)?|reparto(?:\\s+de)?)\\s+", "")
                .replaceFirst("^en\\s+", ""));
    }

    private static String normalizar(String texto) {
        return Normalizer.normalize(texto, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
    }

    private static String unirContexto(String primero, String segundo) {
        if (primero == null) {
            return segundo;
        }
        if (segundo == null || primero.equalsIgnoreCase(segundo)) {
            return primero;
        }
        return primero + ", " + segundo;
    }

    private static String limpiar(String texto) {
        if (texto == null) {
            return null;
        }

        String resultado = texto.trim()
                .replaceAll("^[,;]+|[,;.]+$", "")
                .trim();

        return resultado.isBlank() ? null : resultado;
    }

    private static ResponseStatusException invalida(String mensaje) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
    }
}
