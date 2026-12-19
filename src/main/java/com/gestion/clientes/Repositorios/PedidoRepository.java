package com.gestion.clientes.Repositorios;

import com.gestion.clientes.Entidades.Pedido;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface PedidoRepository
        extends JpaRepository<Pedido, Long> {

    Optional<Pedido> findByIdSolicitud(UUID idSolicitud);

    Optional<Pedido> findByTokenConsulta(UUID tokenConsulta);

    Page<Pedido> findAllByOrderByFechaCreacionDesc(
            Pageable pageable
    );

    Page<Pedido> findByEstadoOrderByFechaCreacionDesc(
            String estado,
            Pageable pageable
    );

    // ============================================
    // BLOQUEAR PEDIDO DURANTE SU ACTUALIZACION
    // ============================================

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Pedido p WHERE p.id = :id")
    Optional<Pedido> buscarParaActualizar(
            @Param("id") Long id
    );
}