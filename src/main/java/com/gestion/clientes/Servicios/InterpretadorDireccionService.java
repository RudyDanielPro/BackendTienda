package com.gestion.clientes.Servicios;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class InterpretadorDireccionService {

    // ============================================
    // RECONOCER LAS ENTRECALLES
    // ============================================

    private static final Pattern ENTRE_CALLES =

            Pattern.compile(
                    "(?iu)(?:\\s*,\\s*|\\s+)(?:entre\\s+|e\\s*/\\s*)"
            );

    private static final Pattern SEPARAR_ENTRE_CALLES =

            Pattern.compile("(?iu)\\s+(?:y|&)\\s+");

    // ============================================
    // RECONOCER NUMERO DE LA VIVIENDA
    // ============================================

    private static final Pattern NUMERO_EXPLICITO =

            Pattern.compile(

                    "(?iu)\\s*(?:#|\\b(?:no\\.?|nro\\.?|num\\.?|número|numero|nº)\\s*)"

                    + "\\s*(\\d+[\\p{L}]?(?:[-/]\\d+[\\p{L}]?)?)\\s*$"
            );

    private static final Pattern SIN_NUMERO =

            Pattern.compile(
                    "(?iu)\\s+(?:s\\s*/\\s*n|sin número|sin numero)\\s*$"
            );

    private static final Pattern NUMERO_FINAL =

            Pattern.compile(
                    "(?iu)^(.+?)\\s+(\\d+[\\p{L}]?)$"
            );

    // Evitar confundir calles numericas
    // con numeros de viviendas.
    // Ejemplo: Calle 23.

    private static final Pattern CALLE_NUMERICA =

            Pattern.compile(

                    "(?iu)^(?:(?:calle|avenida|ave\\.?|av\\.?|pasaje|calzada)\\s+)?"

                    + "\\d+[\\p{L}]?$"
            );

    // ============================================
    // DATOS INTERPRETADOS DE LA DIRECCION
    // ============================================

    public record DireccionInterpretada(

            String original,

            String callePrincipal,

            String numeroCasa,

            String primeraEntrecalle,

            String segundaEntrecalle,

            String contexto

    ) {

        public boolean tieneEntreCalles() {

            return primeraEntrecalle != null

                    && segundaEntrecalle != null;
        }

        public boolean tieneNumero() {

            return numeroCasa != null;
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

    // ============================================
    // INTERPRETAR DIRECCION COMPLETA
    // ============================================

    public DireccionInterpretada interpretar(

            String direccion

    ) {

        if (direccion == null

                || direccion.isBlank()

                || direccion.strip().length() > 500

                || direccion.indexOf(0) >= 0) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Debes escribir una dirección de entrega válida."
            );
        }

        // Conservar la direccion original para el vale.

        String original = direccion.strip();

        // Utilizar una copia para interpretar los datos.

        String texto = original

                .replaceAll("\\s+", " ")

                .trim();

        String principal;

        String primera = null;

        String segunda = null;

        String contexto = null;

        String numero = null;

        Matcher entre = ENTRE_CALLES.matcher(texto);

        // ========================================
        // DETECTAR LAS ENTRECALLES
        // ========================================

        if (entre.find()) {

            principal = limpiar(

                    texto.substring(
                            0,
                            entre.start()
                    )
            );

            String resto = texto

                    .substring(entre.end())

                    .trim();

            String[] partes = resto.split("[,;]", 2);

            // Informacion adicional: municipio,
            // reparto u otras referencias.

            if (partes.length == 2) {

                contexto = limpiar(partes[1]);
            }

            String[] calles =

                    SEPARAR_ENTRE_CALLES.split(partes[0]);

            // No inventar una separacion de calles
            // cuando la direccion es ambigua.

            if (calles.length == 2) {

                primera = limpiar(calles[0]);

                segunda = limpiar(calles[1]);

                if (

                        primera == null

                        || segunda == null

                        || primera.equalsIgnoreCase(segunda)

                ) {

                    primera = null;

                    segunda = null;
                }
            }

        } else {

            // Direccion sin entrecalles.

            String[] partes = texto.split("[,;]", 2);

            principal = limpiar(partes[0]);

            if (partes.length == 2) {

                contexto = limpiar(partes[1]);
            }
        }

        if (principal == null) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Debes indicar la calle principal."
            );
        }

        // ========================================
        // DETECTAR NUMERO DE LA CASA
        // ========================================

        Matcher sinNumero = SIN_NUMERO.matcher(principal);

        if (sinNumero.find()) {

            principal = limpiar(

                    principal.substring(
                            0,
                            sinNumero.start()
                    )
            );

        } else {

            Matcher explicito =

                    NUMERO_EXPLICITO.matcher(principal);

            if (explicito.find()) {

                numero = explicito.group(1);

                principal = limpiar(

                        principal.substring(
                                0,
                                explicito.start()
                        )
                );

            } else if (

                    !CALLE_NUMERICA.matcher(principal).matches()

            ) {

                Matcher finalNumerico =

                        NUMERO_FINAL.matcher(principal);

                if (finalNumerico.matches()) {

                    String posibleCalle =

                            limpiar(finalNumerico.group(1));

                    if (posibleCalle != null) {

                        principal = posibleCalle;

                        numero = finalNumerico.group(2);
                    }
                }
            }
        }

        // ========================================
        // VALIDAR CALLE PRINCIPAL
        // ========================================

        if (principal == null) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Debes indicar la calle principal."
            );
        }

        // ========================================
        // DEVOLVER DIRECCION INTERPRETADA
        // ========================================

        return new DireccionInterpretada(

                original,

                principal,

                numero,

                primera,

                segunda,

                contexto
        );
    }

    // ============================================
    // LIMPIAR TEXTOS
    // ============================================

    private static String limpiar(String texto) {

        if (texto == null) {

            return null;
        }

        String resultado = texto.trim()

                .replaceAll("^[,;]+|[,;.]+$", "")

                .trim();

        return resultado.isBlank()

                ? null

                : resultado;
    }
}