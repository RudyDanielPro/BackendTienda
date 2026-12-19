package com.gestion.clientes.Entidades;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

@Entity
@Table(name = "tasa_cambio")
public class TasaCambio {

    @Id
    private Long id;

    @Column(
            name = "cup_por_usd",
            nullable = false,
            precision = 12,
            scale = 2
    )
    private BigDecimal cupPorUsd;

    @Column(
            name = "fecha_actualizacion",
            nullable = false
    )
    private Instant fechaActualizacion;

    protected TasaCambio() {}

    public TasaCambio(BigDecimal cupPorUsd) {

        this.id = 1L;

        actualizar(cupPorUsd);
    }

    // ============================================
    // ACTUALIZAR TASA DE CAMBIO
    // ============================================

    public void actualizar(BigDecimal nuevaTasa) {

        if (nuevaTasa == null
                || nuevaTasa.signum() <= 0) {

            throw new IllegalArgumentException(
                    "La tasa de cambio debe ser mayor que cero."
            );
        }

        BigDecimal tasaValidada = nuevaTasa.setScale(

                2,

                RoundingMode.UNNECESSARY
        );

        if (tasaValidada.precision() > 12) {

            throw new IllegalArgumentException(
                    "La tasa supera el rango permitido."
            );
        }

        this.cupPorUsd = tasaValidada;

        this.fechaActualizacion = Instant.now();
    }

    // ============================================
    // GETTERS
    // ============================================

    public Long getId() {

        return id;
    }

    public BigDecimal getCupPorUsd() {

        return cupPorUsd;
    }

    public Instant getFechaActualizacion() {

        return fechaActualizacion;
    }
}