package com.gestion.clientes.Repositorios;

import com.gestion.clientes.Entidades.Producto;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ProductoRepository
        extends JpaRepository<Producto, Long> {

    // ============================================
    // BLOQUEAR PRODUCTO DURANTE LA ACTUALIZACION
    // DEL INVENTARIO
    // ============================================

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Producto p WHERE p.id = :id")
    Optional<Producto> buscarParaActualizar(
            @Param("id") Long id
    );
}