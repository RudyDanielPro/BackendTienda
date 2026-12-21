package com.gestion.clientes.Repositorios;

import com.gestion.clientes.Entidades.MovimientoInventarioQr;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface MovimientoInventarioQrRepository
        extends JpaRepository<MovimientoInventarioQr, Long> {

    Optional<MovimientoInventarioQr> findByIdSolicitud(
            UUID idSolicitud
    );
}