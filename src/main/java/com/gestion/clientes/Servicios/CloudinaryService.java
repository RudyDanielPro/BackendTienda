package com.gestion.clientes.Servicios;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class CloudinaryService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(CloudinaryService.class);

    private static final String HOST = "res.cloudinary.com";

    private static final Pattern RUTA_VERSIONADA =
            Pattern.compile("^v[0-9]+/(.+)\\.([A-Za-z0-9]+)$");

    private static final Pattern ID_VALIDO =
            Pattern.compile("[^\\p{Cntrl}?#&%<>+\\\\]+");

    // Solo las subidas identificadas por la tienda o las imágenes
    // antiguas verificadas expresamente por el administrador.
    private static final String PREFIJO_TIENDA = "anyi-producto-";
    private static final String TAG_TIENDA = "canastilla-producto";
    private static final String TAG_VERIFICADO = "canastilla-producto-verificado";
    private static final String TAG_PROTEGER = "canastilla-proteger";

    private static final Pattern ID_TIENDA = Pattern.compile(
            "^" + PREFIJO_TIENDA
                    + "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"
    );

    private static boolean perteneceTienda(String publicId, Object valorTags) {
        if (!publicIdValido(publicId)
                || !(valorTags instanceof List<?> tags)
                || tags.stream().anyMatch(tag -> !(tag instanceof String))
                || tags.contains(TAG_PROTEGER)) {
            return false;
        }

        return tags.contains(TAG_VERIFICADO)
                || (ID_TIENDA.matcher(publicId).matches()
                    && tags.contains(TAG_TIENDA));
    }

    private static boolean tieneEtiqueta(Object valorTags, String etiqueta) {
        return valorTags instanceof List<?> tags
                && tags.stream().allMatch(tag -> tag instanceof String)
                && tags.contains(etiqueta);
    }

    private final Cloudinary cloudinary;
    private final String cloudName;
    private final String autorizacionAdmin;
    private final String claveAdminEnmascarada;
    private final boolean secretoConFormatoSospechoso;

    private final HttpClient clienteAdmin = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final ObjectMapper json = new ObjectMapper();

    public CloudinaryService(
            @Value("${CLOUDINARY_CLOUD_NAME}") String cloudName,
            @Value("${CLOUDINARY_API_KEY}") String apiKey,
            @Value("${CLOUDINARY_API_SECRET}") String apiSecret
    ) {
        if (cloudName == null || cloudName.isBlank()
                || apiKey == null || apiKey.isBlank()
                || apiSecret == null || apiSecret.isBlank()) {
            throw new IllegalStateException(
                    "Faltan las credenciales de Cloudinary."
            );
        }

        this.cloudName = cloudName.strip();

        String clave = apiKey.strip();
        String secreto = apiSecret.strip();

        this.claveAdminEnmascarada = clave.matches("[0-9]{5,}")
                ? "****" + clave.substring(clave.length() - 4)
                : "FORMATO_NO_NUMERICO";

        this.secretoConFormatoSospechoso =
                secreto.startsWith("\"")
                || secreto.endsWith("\"")
                || secreto.startsWith("'")
                || secreto.endsWith("'")
                || secreto.codePoints().anyMatch(
                        c -> Character.isWhitespace(c)
                                || Character.isISOControl(c)
                );

        this.autorizacionAdmin = "Basic " + Base64.getEncoder()
                .encodeToString(
                        (clave + ":" + secreto)
                                .getBytes(StandardCharsets.UTF_8)
                );

        this.cloudinary = new Cloudinary(
                ObjectUtils.asMap(
                        "cloud_name", this.cloudName,
                        "api_key", clave,
                        "api_secret", secreto,
                        "secure", true
                )
        );
    }

    // ============================================
    // SUBIR IMAGEN CON IDENTIFICADOR UNICO
    // ============================================

    public Map<?, ?> upload(MultipartFile multipartFile)
            throws IOException {

        if (multipartFile == null || multipartFile.isEmpty()) {
            throw new IOException("Archivo vacío");
        }

        // No reutilizar identificadores: una foto anterior
        // puede seguir pendiente de limpieza en Neon.
        return cloudinary.uploader().upload(
                multipartFile.getBytes(),
                ObjectUtils.asMap(
                        "resource_type", "image",
                        "type", "upload",
                        "public_id", PREFIJO_TIENDA + UUID.randomUUID(),
                        "overwrite", false,
                        "tags", TAG_TIENDA
                )
        );
    }

    // ============================================
    // IDENTIFICAR URL DE NUESTRA CUENTA
    // ============================================

    public boolean esRutaPropia(String ruta) {
        if (ruta == null || ruta.isBlank()) {
            return false;
        }

        try {
            URI uri = URI.create(ruta.strip());

            return ("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme()))
                    && HOST.equalsIgnoreCase(uri.getHost())
                    && uri.getUserInfo() == null
                    && uri.getPort() == -1
                    && uri.getPath() != null
                    && uri.getPath().startsWith("/" + cloudName + "/");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    // ============================================
    // RECUPERAR PUBLIC_ID DE UNA URL ORIGINAL
    // ============================================

    public Optional<String> obtenerPublicId(String ruta) {

        if (!esRutaPropia(ruta)) {
            return Optional.empty();
        }

        URI uri = URI.create(ruta.strip());

        String prefijo = "/" + cloudName + "/image/upload/";
        String path = uri.getPath();

        if (!path.startsWith(prefijo)) {
            return Optional.empty();
        }

        // Solo URLs originales versionadas, como las
        // secure_url que devuelve la subida de Cloudinary.
        // No adivinar IDs en URLs transformadas o ambiguas.
        Matcher matcher = RUTA_VERSIONADA.matcher(
                path.substring(prefijo.length())
        );

        if (!matcher.matches()) {
            return Optional.empty();
        }

        String publicId = matcher.group(1);

        return publicIdValido(publicId)
                ? Optional.of(publicId)
                : Optional.empty();
    }

    private static boolean publicIdValido(String publicId) {
        if (publicId == null || publicId.isBlank()
                || publicId.length() > 255
                || !publicId.equals(publicId.strip())
                || !ID_VALIDO.matcher(publicId).matches()) {
            return false;
        }

        for (String segmento : publicId.split("/", -1)) {
            if (segmento.isBlank()
                    || segmento.equals(".")
                    || segmento.equals("..")) {
                return false;
            }
        }

        return true;
    }

    // ============================================
    // ELIMINAR IMAGEN POR IDENTIFICADOR
    // ============================================

    public enum ResultadoEliminacion {
        ELIMINADA,
        NO_EXISTIA,
        PROTEGIDA
    }

    // Llamar solo despues de comprobar en Neon que
    // ninguna fotografia vigente utiliza este public_id.
    public ResultadoEliminacion eliminarImagen(String publicId)
            throws IOException {

        if (!publicIdValido(publicId)) {
            throw new IllegalArgumentException(
                    "Identificador de Cloudinary inválido."
            );
        }

        // Comprobar la identidad en Cloudinary justo antes de borrar.
        // Nunca confiar exclusivamente en una URL de la cola o del panel.
        PaginaImagenes verificacion = consultarImagenesAdmin(
                solicitudPorId(publicId)
        );

        if (verificacion.siguienteCursor() != null
                || verificacion.imagenes().size() > 1) {
            throw new IOException("No se pudo verificar una imagen única.");
        }

        if (verificacion.imagenes().isEmpty()) {
            return ResultadoEliminacion.NO_EXISTIA;
        }

        ImagenCloudinary imagen = verificacion.imagenes().getFirst();

        if (!publicId.equals(imagen.publicId())) {
            throw new IOException("Cloudinary devolvió otro identificador.");
        }

        if (!imagen.perteneceTienda()) {
            return ResultadoEliminacion.PROTEGIDA;
        }

        Map<?, ?> respuesta = cloudinary.uploader().destroy(
                publicId,
                ObjectUtils.asMap(
                        "resource_type", "image",
                        "type", "upload",
                        "invalidate", true
                )
        );

        Object resultado = respuesta == null
                ? null
                : respuesta.get("result");

        if ("ok".equals(resultado)) {
            return ResultadoEliminacion.ELIMINADA;
        }

        // Si el archivo ya no existe, el objetivo
        // de la limpieza tambien se ha cumplido.
        if ("not found".equals(resultado)) {
            return ResultadoEliminacion.NO_EXISTIA;
        }

        throw new IOException(
                "Cloudinary no confirmó la eliminación."
        );
    }

    // ============================================
    // LISTAR IMAGENES DE LA CUENTA POR PAGINAS
    // ============================================

    public record ImagenCloudinary(
            String publicId,
            String ruta,
            Instant fechaCreacion,
            boolean perteneceTienda,
            boolean proteccionExplicita,
            boolean etiquetaVerificada
    ) {
        // Compatibilidad con comprobaciones y consumidores internos anteriores.
        public ImagenCloudinary(String publicId, String ruta,
                                Instant fechaCreacion, boolean perteneceTienda) {
            this(publicId, ruta, fechaCreacion, perteneceTienda, false, false);
        }
    }

    public record PaginaImagenes(
            List<ImagenCloudinary> imagenes,
            String siguienteCursor
    ) {}

    // Usar la Admin API directamente para evitar depender
    // de la autenticación HTTP interna de la versión del SDK.
    // El SDK sigue a cargo de subir y eliminar imágenes.
    private HttpRequest solicitudListado(String cursor) {

        String url = "https://api.cloudinary.com/v1_1/"
                + URLEncoder.encode(cloudName, StandardCharsets.UTF_8)
                + "/resources/image/upload?max_results=100&tags=true";

        if (cursor != null && !cursor.isBlank()) {
            url += "&next_cursor="
                    + URLEncoder.encode(cursor, StandardCharsets.UTF_8);
        }

        return solicitudAdmin(url);
    }

    // Consulta exacta de un lote. No confiar en IDs de la interfaz
    // sin verificar su existencia en la cuenta configurada.
    private HttpRequest solicitudPorIds(Set<String> ids) {
        StringBuilder url = new StringBuilder(
                "https://api.cloudinary.com/v1_1/"
                        + URLEncoder.encode(cloudName, StandardCharsets.UTF_8)
                        + "/resources/image/upload?max_results=100&tags=true"
        );
        for (String id : ids) {
            url.append("&public_ids%5B%5D=")
                    .append(URLEncoder.encode(id, StandardCharsets.UTF_8));
        }
        return solicitudAdmin(url.toString());
    }

    Map<String, ImagenCloudinary> consultarPorIds(Set<String> ids)
            throws IOException {
        if (ids.isEmpty() || ids.size() > 100
                || ids.stream().anyMatch(id -> !publicIdValido(id))) {
            throw new IllegalArgumentException("Lote de imágenes inválido.");
        }

        PaginaImagenes pagina = consultarImagenesAdmin(solicitudPorIds(ids));
        if (pagina.siguienteCursor() != null) {
            throw new IOException("Respuesta parcial al identificar fotografías.");
        }

        Map<String, ImagenCloudinary> resultado = new LinkedHashMap<>();
        for (ImagenCloudinary imagen : pagina.imagenes()) {
            if (!ids.contains(imagen.publicId())
                    || resultado.putIfAbsent(imagen.publicId(), imagen) != null) {
                throw new IOException("Cloudinary devolvió identificadores inesperados.");
            }
        }
        return resultado;
    }

    // Se invoca bajo el mismo bloqueo de la cola de eliminación.
    // Solo agrega o quita etiquetas propias: nunca renombra ni elimina activos.
    Set<String> clasificarImagenes(Set<String> ids, boolean proteger)
            throws IOException {
        if (ids.isEmpty()) {
            return Set.of();
        }
        Map<String, ImagenCloudinary> antes = consultarPorIds(ids);
        Set<String> existentes = new LinkedHashSet<>(antes.keySet());
        if (existentes.isEmpty()) {
            return Set.of();
        }
        var opciones = ObjectUtils.asMap(
                "resource_type", "image", "type", "upload"
        );

        if (proteger) {
            cloudinary.uploader().addTag(
                    TAG_PROTEGER, existentes.toArray(String[]::new), opciones
            );
        } else {
            // Agregar primero la identificación. No retirar una protección
            // si no se confirma que la etiqueta de tienda fue asignada.
            cloudinary.uploader().addTag(
                    TAG_VERIFICADO, existentes.toArray(String[]::new), opciones
            );
            Map<String, ImagenCloudinary> paso = consultarPorIds(existentes);
            Set<String> quitarProteccion = new LinkedHashSet<>();
            for (ImagenCloudinary imagen : paso.values()) {
                if (imagen.etiquetaVerificada() && imagen.proteccionExplicita()) {
                    quitarProteccion.add(imagen.publicId());
                }
            }
            if (!quitarProteccion.isEmpty()) {
                cloudinary.uploader().removeTag(
                        TAG_PROTEGER, quitarProteccion.toArray(String[]::new), opciones
                );
            }
        }

        // Confirmar el resultado real con la Admin API, no con la intención.
        Map<String, ImagenCloudinary> despues = consultarPorIds(existentes);
        Set<String> confirmadas = new LinkedHashSet<>();
        for (ImagenCloudinary imagen : despues.values()) {
            if (proteger ? imagen.proteccionExplicita()
                    : imagen.etiquetaVerificada() && imagen.perteneceTienda()) {
                confirmadas.add(imagen.publicId());
            }
        }
        return Set.copyOf(confirmadas);
    }

    private HttpRequest solicitudPorId(String publicId) {
        String url = "https://api.cloudinary.com/v1_1/"
                + URLEncoder.encode(cloudName, StandardCharsets.UTF_8)
                + "/resources/image/upload?max_results=2&tags=true&public_ids%5B%5D="
                + URLEncoder.encode(publicId, StandardCharsets.UTF_8);

        return solicitudAdmin(url);
    }

    private HttpRequest solicitudAdmin(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", autorizacionAdmin)
                .header("Accept", "application/json")
                .GET()
                .build();
    }

    public PaginaImagenes listarImagenes(String cursor)
            throws IOException {
        return consultarImagenesAdmin(solicitudListado(cursor));
    }

    PaginaImagenes consultarImagenesAdmin(HttpRequest solicitud)
            throws IOException {

        HttpResponse<String> respuesta;

        try {
            respuesta = clienteAdmin.send(
                    solicitud,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Consulta de Cloudinary interrumpida.", e);
        }

        int estado = respuesta.statusCode();

        if (estado != 200) {

            // Diagnóstico seguro: no registrar el cuerpo original,
            // el secreto ni la cabecera Authorization.
            LOGGER.warn(
                    "Cloudinary Admin API HTTP {} | nube={} | clave={} | "
                            + "formatoSecretSospechoso={} | motivo={}",
                    estado,
                    cloudName.matches("[A-Za-z0-9_-]{1,100}")
                            ? cloudName : "FORMATO_INVALIDO",
                    claveAdminEnmascarada,
                    secretoConFormatoSospechoso,
                    motivoErrorAdmin(respuesta.body())
            );

            throw new IOException("Cloudinary Admin API respondió HTTP " + estado);
        }

        Map<?, ?> datos = json.readValue(respuesta.body(), Map.class);

        return interpretarListado(datos);
    }

    private static String motivoErrorAdmin(String cuerpo) {

        // Cloudinary puede responder con JSON o HTML.
        // Clasificar el mensaje, sin exponer datos sensibles del cuerpo.
        if (cuerpo == null || cuerpo.isBlank()) {
            return "SIN_DETALLE";
        }

        String mensaje = cuerpo.toLowerCase(Locale.ROOT);

        if (mensaje.contains("cloud_name")
                || mensaje.contains("cloud name")) {
            return "NOMBRE_NUBE_MENCIONADO";
        }

        if (mensaje.contains("api secret")
                || mensaje.contains("api_secret")) {
            return "API_SECRET_MENCIONADO";
        }

        if (mensaje.contains("api key")
                || mensaje.contains("api_key")) {
            return "API_KEY_MENCIONADA";
        }

        if (mensaje.contains("ip address")
                || mensaje.contains("ip restriction")
                || mensaje.contains("allowlist")
                || mensaje.contains("whitelist")) {
            return "POSIBLE_RESTRICCION_IP";
        }

        if (mensaje.contains("forbidden")
                || mensaje.contains("permission")
                || mensaje.contains("access denied")) {
            return "ACCESO_RESTRINGIDO";
        }

        if (mensaje.contains("invalid credentials")
                || mensaje.contains("authentication failed")) {
            return "CREDENCIALES_RECHAZADAS";
        }

        if (mensaje.contains("authorization required")
                || mensaje.contains("unauthorized")
                || mensaje.contains("authentication required")) {
            return "AUTENTICACION_REQUERIDA";
        }

        return "DETALLE_NO_RECONOCIDO";
    }

    private PaginaImagenes interpretarListado(Map<?, ?> respuesta)
            throws IOException {

        if (respuesta == null
                || !(respuesta.get("resources") instanceof List<?> recursos)) {
            throw new IOException(
                    "No se pudo interpretar el listado de Cloudinary."
            );
        }

        List<ImagenCloudinary> imagenes = new ArrayList<>();

        for (Object recurso : recursos) {

            if (!(recurso instanceof Map<?, ?> datos)
                    || !(datos.get("public_id") instanceof String publicId)
                    || !(datos.get("secure_url") instanceof String ruta)
                    || !(datos.get("created_at") instanceof String creada)
                    || !publicIdValido(publicId)
                    || !obtenerPublicId(ruta).filter(publicId::equals).isPresent()) {

                // No entregar un listado parcial o inseguro.
                throw new IOException(
                        "No se pudo verificar una imagen del listado."
                );
            }

            Instant fecha;
            try {
                fecha = Instant.parse(creada);
            } catch (DateTimeParseException e) {
                throw new IOException(
                        "Fecha de imagen inválida en Cloudinary.", e
                );
            }

            imagenes.add(new ImagenCloudinary(
                    publicId,
                    ruta,
                    fecha,
                    perteneceTienda(publicId, datos.get("tags")),
                    tieneEtiqueta(datos.get("tags"), TAG_PROTEGER),
                    tieneEtiqueta(datos.get("tags"), TAG_VERIFICADO)
            ));
        }

        Object siguiente = respuesta.get("next_cursor");

        if (siguiente != null && !(siguiente instanceof String)) {
            throw new IOException("Cursor de Cloudinary inválido.");
        }

        String siguienteCursor = siguiente instanceof String valor
                && !valor.isBlank() ? valor : null;

        return new PaginaImagenes(
                List.copyOf(imagenes),
                siguienteCursor
        );
    }
}
