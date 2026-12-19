package com.gestion.clientes.Servicios;

import com.gestion.clientes.Entidades.TasaCambio;

import com.gestion.clientes.Repositorios.TasaCambioRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

@Service
public class TasaCambioService {

    private final TasaCambioRepository tasaCambioRepository;

    public TasaCambioService(

            TasaCambioRepository tasaCambioRepository
    ) {

        this.tasaCambioRepository = tasaCambioRepository;
    }

    // ============================================
    // RESPUESTA DE LA TASA DE CAMBIO
    // ============================================

    public record TasaCambioDTO(

            boolean configurada,

            BigDecimal cupPorUsd,

            Instant fechaActualizacion

    ) {}

    // ============================================
    // CONSULTAR TASA DE CAMBIO
    // ============================================

    @Transactional(readOnly = true)
    public TasaCambioDTO consultar() {

        return tasaCambioRepository.findById(1L)

                .map(tasa ->

                        new TasaCambioDTO(

                                true,

                                tasa.getCupPorUsd(),

                                tasa.getFechaActualizacion()
                        )
                )

                .orElseGet(() ->

                        new TasaCambioDTO(

                                false,

                                null,

                                null
                        )
                );
    }

    // ============================================
    // CREAR O MODIFICAR TASA DE CAMBIO
    // ============================================

    @Transactional
    public TasaCambioDTO actualizar(

            BigDecimal nuevaTasa
    ) {

        TasaCambio tasaValidada;

        try {

            tasaValidada = new TasaCambio(nuevaTasa);

        } catch (IllegalArgumentException
                 | ArithmeticException e) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "La tasa de cambio debe ser positiva "
                    + "y tener como máximo dos decimales."
            );
        }

        tasaCambioRepository.guardarTasa(

                tasaValidada.getCupPorUsd()
        );

        return consultar();
    }

    // ============================================
    // OBTENER TASA PARA REGISTRAR PEDIDOS
    // ============================================

    @Transactional(readOnly = true)
    public BigDecimal obtenerTasaObligatoria() {

        return tasaCambioRepository.findById(1L)

                .map(TasaCambio::getCupPorUsd)

                .orElseThrow(() ->

                        new ResponseStatusException(

                                HttpStatus.SERVICE_UNAVAILABLE,

                                "La tienda todavía no ha configurado "
                                + "la tasa de cambio USD/CUP."
                        )
                );
    }

    // ============================================
    // CONVERTIR USD A CUP
    // ============================================

    public BigDecimal convertirUsdACup(

            BigDecimal importeUsd,

            BigDecimal tasa
    ) {

        if (importeUsd == null

                || importeUsd.signum() < 0

                || tasa == null

                || tasa.signum() <= 0) {

            throw new IllegalArgumentException(

                    "Importe o tasa de cambio inválidos."
            );
        }

        return importeUsd

                .multiply(tasa)

                .setScale(

                        2,

                        RoundingMode.HALF_UP
                );
    }
}