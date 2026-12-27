package com.gestion.clientes.Servicios;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class CloudinaryService {

    private static final String HOST = "res.cloudinary.com";

    private static final Pattern RUTA_VERSIONADA =
            Pattern.compile("^v[0-9]+/(.+)\\.([A-Za-z0-9]+)$");

    private static final Pattern ID_VALIDO =
            Pattern.compile("[^\\p{Cntrl}?#&%<>+\\\\]+");

    private final Cloudinary cloudinary;
    private final String cloudName;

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

        this.cloudinary = new Cloudinary(
                ObjectUtils.asMap(
                        "cloud_name", this.cloudName,
                        "api_key", apiKey,
                        "api_secret", apiSecret,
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

        return cloudinary.uploader().upload(
                multipartFile.getBytes(),
                ObjectUtils.asMap(
                        "resource_type", "image",
                        "type", "upload",
                        "public_id", "anyi-producto-" + UUID.randomUUID(),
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

        // No adivinar identificadores de URLs ambiguas
        // o transformadas.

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
    // RESULTADO DE LA ELIMINACION
    // ============================================

    public enum ResultadoEliminacion {

        ELIMINADA,

        NO_EXISTIA
    }

    // ============================================
    // ELIMINAR IMAGEN POR IDENTIFICADOR
    // ============================================

    // Este metodo se debe llamar despues de comprobar
    // que ningun producto utiliza la fotografia.

    public ResultadoEliminacion eliminarImagen(String publicId)
            throws IOException {

        if (!publicIdValido(publicId)) {

            throw new IllegalArgumentException(
                    "Identificador de Cloudinary inválido."
            );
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

        // Si la imagen ya no existe, no es necesario
        // volver a intentar eliminarla.

        if ("not found".equals(resultado)) {

            return ResultadoEliminacion.NO_EXISTIA;
        }

        throw new IOException(
                "Cloudinary no confirmó la eliminación."
        );
    }

    // ============================================
    // INFORMACION DE UNA IMAGEN
    // ============================================

    public record ImagenCloudinary(

            String publicId,

            String ruta,

            Instant fechaCreacion

    ) {}

    // ============================================
    // PAGINA DE IMAGENES
    // ============================================

    public record PaginaImagenes(

            List<ImagenCloudinary> imagenes,

            String siguienteCursor

    ) {}

    // ============================================
    // LISTAR IMAGENES DE CLOUDINARY
    // ============================================

    @SuppressWarnings({"rawtypes", "unchecked"})
    public PaginaImagenes listarImagenes(String cursor)
            throws Exception {

        Map opciones = ObjectUtils.asMap(

                "resource_type", "image",

                "type", "upload",

                "max_results", 100
        );

        if (cursor != null && !cursor.isBlank()) {

            opciones.put("next_cursor", cursor);
        }

        Map<?, ?> respuesta = cloudinary.api().resources(opciones);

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

                    || !obtenerPublicId(ruta)
                            .filter(publicId::equals)
                            .isPresent()) {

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

        if (siguiente != null && !(siguiente instanceof String)) {

            throw new IOException(
                    "Cursor de Cloudinary inválido."
            );
        }

        String siguienteCursor = siguiente instanceof String valor
                && !valor.isBlank()
                ? valor
                : null;

        return new PaginaImagenes(

                List.copyOf(imagenes),

                siguienteCursor
        );
    }
}