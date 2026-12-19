package com.gestion.clientes.Repositorios;

import com.gestion.clientes.Entidades.TasaCambio;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;

@Repository
public interface TasaCambioRepository
        extends JpaRepository<TasaCambio, Long> {

    // ============================================
    // CREAR O ACTUALIZAR LA TASA DE CAMBIO
    // ============================================

    @Modifying(
            flushAutomatically = true,
            clearAutomatically = true
    )
    @Query(

            value = """
                    INSERT INTO tasa_cambio (
                        id,
                        cup_por_usd,
                        fecha_actualizacion
                    )
                    VALUES (
                        1,
                        :cupPorUsd,
                        CURRENT_TIMESTAMP
                    )
                    ON CONFLICT (id)
                    DO UPDATE SET
                        cup_por_usd = EXCLUDED.cup_por_usd,
                        fecha_actualizacion = CURRENT_TIMESTAMP
                    """,

            nativeQuery = true
    )
    int guardarTasa(

            @Param("cupPorUsd")
            BigDecimal cupPorUsd
    );
}