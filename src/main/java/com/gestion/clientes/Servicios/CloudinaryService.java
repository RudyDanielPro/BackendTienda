package com.gestion.clientes.Servicios;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

@Service
public class CloudinaryService {

    private final Cloudinary cloudinary;

    // ============================================
    // CREDENCIALES OBTENIDAS DESDE RENDER
    // ============================================

    public CloudinaryService(

            @Value("${CLOUDINARY_CLOUD_NAME}")
            String cloudName,

            @Value("${CLOUDINARY_API_KEY}")
            String apiKey,

            @Value("${CLOUDINARY_API_SECRET}")
            String apiSecret
    ) {

        if (cloudName.isBlank()
                || apiKey.isBlank()
                || apiSecret.isBlank()) {

            throw new IllegalStateException(
                    "Faltan las credenciales de Cloudinary."
            );
        }

        this.cloudinary = new Cloudinary(

                ObjectUtils.asMap(

                        "cloud_name", cloudName,

                        "api_key", apiKey,

                        "api_secret", apiSecret,

                        "secure", true
                )
        );
    }

    // ============================================
    // SUBIR IMAGEN A CLOUDINARY
    // ============================================

    public Map<?, ?> upload(
            MultipartFile multipartFile
    ) throws IOException {

        if (multipartFile == null
                || multipartFile.isEmpty()) {

            throw new IOException("Archivo vacío");
        }

        return cloudinary.uploader().upload(

                multipartFile.getBytes(),

                ObjectUtils.emptyMap()
        );
    }
}