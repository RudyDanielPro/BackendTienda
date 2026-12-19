
package com.gestion.clientes.Repositorios;

import com.gestion.clientes.Entidades.Producto;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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

    // ============================================
    // PRODUCTOS DISPONIBLES
    // AL MENOS UNA TALLA CON STOCK MAYOR QUE CERO
    // ============================================

    @Query(
        value = """
            SELECT p FROM Producto p
            WHERE EXISTS (
                SELECT t.id
                FROM ProductoTalla t
                WHERE t.producto = p
                AND t.stock > 0
            )
            """,
        countQuery = """
            SELECT COUNT(p) FROM Producto p
            WHERE EXISTS (
                SELECT t.id
                FROM ProductoTalla t
                WHERE t.producto = p
                AND t.stock > 0
            )
            """
    )
    Page<Producto> buscarDisponibles(
            Pageable pageable
    );

    // ============================================
    // PRODUCTOS AGOTADOS
    // NINGUNA TALLA CON STOCK MAYOR QUE CERO
    // ============================================

    @Query(
        value = """
            SELECT p FROM Producto p
            WHERE NOT EXISTS (
                SELECT t.id
                FROM ProductoTalla t
                WHERE t.producto = p
                AND t.stock > 0
            )
            """,
        countQuery = """
            SELECT COUNT(p) FROM Producto p
            WHERE NOT EXISTS (
                SELECT t.id
                FROM ProductoTalla t
                WHERE t.producto = p
                AND t.stock > 0
            )
            """
    )
    Page<Producto> buscarAgotados(
            Pageable pageable
    );
}
