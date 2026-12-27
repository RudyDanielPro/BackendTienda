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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class CloudinaryService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(CloudinaryService.class);

    private static final String HOST =
            "res.cloudinary.com";

    private static final Pattern RUTA_VERSIONADA =
            Pattern.compile("^v[0-9]+/(.+)\\.([A-Za-z0-9]+)$");

    private static final Pattern ID_VALIDO =
            Pattern.compile("[^\\p{Cntrl}?#&%<>+\\\\]+");

    private final Cloudinary cloudinary;

    private final String cloudName;

    private final String autorizacionAdmin;

    // ============================================
    // CLIENTE HTTP PARA LA ADMIN API
    // ============================================

    private final HttpClient clienteAdmin =
            HttpClient.newBuilder()

                    .connectTimeout(Duration.ofSeconds(10))

                    .followRedirects(HttpClient.Redirect.NEVER)

                    .build();

    private final ObjectMapper json =
            new ObjectMapper();

    // ============================================
    // CONFIGURACION DE CLOUDINARY
    // ============================================

    public CloudinaryService(

            @Value("${CLOUDINARY_CLOUD_NAME}")
            String cloudName,

            @Value("${CLOUDINARY_API_KEY}")
            String apiKey,

            @Value("${CLOUDINARY_API_SECRET}")
            String apiSecret

    ) {

        if (

                cloudName == null || cloudName.isBlank()

                || apiKey == null || apiKey.isBlank()

                || apiSecret == null || apiSecret.isBlank()

        ) {

            throw new IllegalStateException(
                    "Faltan las credenciales de Cloudinary."
            );

        }

        this.cloudName = cloudName.strip();

        String clave = apiKey.strip();

        String secreto = apiSecret.strip();

        // Construir autenticacion Basic directamente.
        // Nunca registrar las credenciales.

        this.autorizacionAdmin =

                "Basic " + Base64.getEncoder()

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

    public Map<?, ?> upload(

            MultipartFile multipartFile

    ) throws IOException {

        if (

                multipartFile == null

                || multipartFile.isEmpty()

        ) {

            throw new IOException("Archivo vacío");

        }

        return cloudinary.uploader().upload(

                multipartFile.getBytes(),

                ObjectUtils.asMap(

                        "resource_type", "image",

                        "type", "upload",

                        "public_id",
                        "anyi-producto-" + UUID.randomUUID(),

                        "overwrite", false,

                        "tags", "canastilla-producto"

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

            return (

                    "https".equalsIgnoreCase(uri.getScheme())

                    || "http".equalsIgnoreCase(uri.getScheme())

                    )

                    && HOST.equalsIgnoreCase(uri.getHost())

                    && uri.getUserInfo() == null

                    && uri.getPort() == -1

                    && uri.getPath() != null

                    && uri.getPath().startsWith(
                            "/" + cloudName + "/"
                    );

        } catch (IllegalArgumentException e) {

            return false;

        }

    }

    // ============================================
    // RECUPERAR PUBLIC ID
    // ============================================

    public Optional<String> obtenerPublicId(

            String ruta

    ) {

        if (!esRutaPropia(ruta)) {

            return Optional.empty();

        }

        URI uri = URI.create(ruta.strip());

        String prefijo =

                "/" + cloudName + "/image/upload/";

        String path = uri.getPath();

        if (!path.startsWith(prefijo)) {

            return Optional.empty();

        }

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

    // ============================================
    // VALIDAR IDENTIFICADOR
    // ============================================

    private static boolean publicIdValido(

            String publicId

    ) {

        if (

                publicId == null

                || publicId.isBlank()

                || publicId.length() > 255

                || !publicId.equals(publicId.strip())

                || !ID_VALIDO.matcher(publicId).matches()

        ) {

            return false;

        }

        for (String segmento : publicId.split("/", -1)) {

            if (

                    segmento.isBlank()

                    || segmento.equals(".")

                    || segmento.equals("..")

            ) {

                return false;

            }

        }

        return true;

    }

    // ============================================
    // RESULTADO DE ELIMINACION
    // ============================================

    public enum ResultadoEliminacion {

        ELIMINADA,

        NO_EXISTIA

    }

    // ============================================
    // ELIMINAR IMAGEN POR IDENTIFICADOR
    // ============================================

    public ResultadoEliminacion eliminarImagen(

            String publicId

    ) throws IOException {

        if (!publicIdValido(publicId)) {

            throw new IllegalArgumentException(
                    "Identificador de Cloudinary inválido."
            );

        }

        Map<?, ?> respuesta =

                cloudinary.uploader().destroy(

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

        if ("not found".equals(resultado)) {

            return ResultadoEliminacion.NO_EXISTIA;

        }

        throw new IOException(
                "Cloudinary no confirmó la eliminación."
        );

    }

    // ============================================
    // DATOS DE IMAGENES
    // ============================================

    public record ImagenCloudinary(

            String publicId,

            String ruta,

            Instant fechaCreacion

    ) {}

    public record PaginaImagenes(

            List<ImagenCloudinary> imagenes,

            String siguienteCursor

    ) {}

    // ============================================
    // CONSTRUIR SOLICITUD HTTP
    // ============================================

    private HttpRequest solicitudListado(

            String cursor

    ) {

        String url =

                "https://api.cloudinary.com/v1_1/"

                + URLEncoder.encode(
                        cloudName,
                        StandardCharsets.UTF_8
                )

                + "/resources/image/upload?max_results=100";

        if (cursor != null && !cursor.isBlank()) {

            url += "&next_cursor="

                    + URLEncoder.encode(
                            cursor,
                            StandardCharsets.UTF_8
                    );

        }

        return HttpRequest.newBuilder(URI.create(url))

                .timeout(Duration.ofSeconds(30))

                .header("Authorization", autorizacionAdmin)

                .header("Accept", "application/json")

                .GET()

                .build();

    }

    // ============================================
    // LISTAR IMAGENES MEDIANTE API HTTP DIRECTA
    // ============================================

    public PaginaImagenes listarImagenes(

            String cursor

    ) throws Exception {

        HttpResponse<String> respuesta;

        try {

            respuesta = clienteAdmin.send(

                    solicitudListado(cursor),

                    HttpResponse.BodyHandlers.ofString(
                            StandardCharsets.UTF_8
                    )

            );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            throw new IOException(
                    "Consulta de Cloudinary interrumpida.",
                    e
            );

        }

        int estado = respuesta.statusCode();

        if (estado != 200) {

            // Registrar exclusivamente el estado HTTP.
            // No exponer claves ni secretos.

            LOGGER.warn(
                    "Cloudinary Admin API respondió HTTP {}.",
                    estado
            );

            throw new IOException(
                    "Cloudinary Admin API respondió HTTP " + estado
            );

        }

        Map<?, ?> datos = json.readValue(

                respuesta.body(),

                Map.class

        );

        return interpretarListado(datos);

    }

    // ============================================
    // VALIDAR RESPUESTA DE CLOUDINARY
    // ============================================

    private PaginaImagenes interpretarListado(

            Map<?, ?> respuesta

    ) throws IOException {

        if (

                respuesta == null

                || !(respuesta.get("resources") instanceof List<?> recursos)

        ) {

            throw new IOException(
                    "No se pudo interpretar el listado de Cloudinary."
            );

        }

        List<ImagenCloudinary> imagenes =
                new ArrayList<>();

        for (Object recurso : recursos) {

            if (

                    !(recurso instanceof Map<?, ?> datos)

                    || !(datos.get("public_id") instanceof String publicId)

                    || !(datos.get("secure_url") instanceof String ruta)

                    || !(datos.get("created_at") instanceof String creada)

                    || !publicIdValido(publicId)

                    || !obtenerPublicId(ruta)
                            .filter(publicId::equals)
                            .isPresent()

            ) {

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
                        "Fecha de imagen inválida en Cloudinary.",
                        e
                );

            }

            imagenes.add(

                    new ImagenCloudinary(

                            publicId,

                            ruta,

                            fecha

                    )

            );

        }

        Object siguiente = respuesta.get("next_cursor");

        if (

                siguiente != null

                && !(siguiente instanceof String)

        ) {

            throw new IOException(
                    "Cursor de Cloudinary inválido."
            );

        }

        String siguienteCursor =

                siguiente instanceof String valor

                && !valor.isBlank()

                        ? valor

                        : null;

        return new PaginaImagenes(

                List.copyOf(imagenes),

                siguienteCursor

        );

    }

}