package com.tecozam.bills.trabajador.infrastructure.persistence;

import com.tecozam.bills.trabajador.domain.Trabajador;
import org.springframework.data.jpa.repository.JpaRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TrabajadorRepository extends JpaRepository<Trabajador, Long> {

    List<Trabajador> findByActivoTrue();

    List<Trabajador> findByEliminadoEnIsNull();

    List<Trabajador> findByActivoTrueAndEliminadoEnIsNull();

    Optional<Trabajador> findByEmail(String email);

    boolean existsByEmail(String email);

    /** Buscar por nombre + apellidos (case-insensitive). Útil para detectar
     *  duplicados en imports cuando el trabajador no trae email. */
    Optional<Trabajador> findFirstByNombreIgnoreCaseAndApellidosIgnoreCase(
            String nombre, String apellidos);

    List<Trabajador> findByNombreIgnoreCaseAndApellidosIgnoreCaseAndEliminadoEnIsNull(String nombre, String apellidos);

    /**
     * La ficha bloqueada hasta el final de la transaccion (UPDLOCK en SQL Server).
     * El alta de un usuario de la App la pide antes de comprobar si la ficha ya
     * tiene usuario: dos altas a la vez sobre la misma ficha se ponen en cola.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Trabajador t where t.id = :id")
    Optional<Trabajador> findByIdBloqueando(@Param("id") Long id);
}
