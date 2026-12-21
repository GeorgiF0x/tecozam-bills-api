package com.tecozam.bills.ticket.infrastructure.persistence;

import com.tecozam.bills.ticket.domain.Ticket;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface TicketRepository extends JpaRepository<Ticket, Long> {

    /** Excluye los tickets borrados logicamente (eliminado_en IS NULL). */
    @Query("SELECT t FROM Ticket t WHERE t.eliminadoEn IS NULL")
    List<Ticket> findAllActivos();

    /** Incluye tickets borrados logicamente: existe la FK, hay historial real. */
    boolean existsByTarjetaId(Long tarjetaId);

    /** Incluye tickets borrados logicamente: existe la FK, hay historial real. */
    boolean existsByVehiculoId(Long vehiculoId);

    /** Incluye tickets borrados logicamente: existe la FK, hay historial real. */
    boolean existsByProveedorId(Long proveedorId);

    /** Incluye tickets borrados logicamente: existe la FK, hay historial real. */
    boolean existsByTrabajadorId(Long trabajadorId);

    @Query("SELECT t FROM Ticket t WHERE t.estadoCotejo = :estadoCotejo AND t.eliminadoEn IS NULL")
    List<Ticket> findByEstadoCotejo(@Param("estadoCotejo") String estadoCotejo);

    @Query("SELECT t FROM Ticket t WHERE t.estadoCotejo IN :estados AND t.eliminadoEn IS NULL")
    List<Ticket> findByEstadoCotejoIn(@Param("estados") List<String> estados);

    /** Incidencias de precio con la operacion ya vinculada, para reevaluarlas en el cotejo. */
    @Query("SELECT t FROM Ticket t JOIN FETCH t.operacionCotejada WHERE t.estadoCotejo = 'INCIDENCIA' " +
            "AND t.tipoIncidencia = 'PRECIO_NO_CONCUERDA' AND t.eliminadoEn IS NULL")
    List<Ticket> findIncidenciasPrecioNoConcuerda();

    /**
     * Candidatos para vincular manualmente a una operacion: da igual el
     * estadoCotejo exacto (PENDIENTE, SIN_COINCIDENCIA, MULTIPLE o INCIDENCIA
     * sin resolver), lo que importa es que todavia no tienen una operacion
     * ya asignada.
     */
    @Query("SELECT t FROM Ticket t WHERE t.operacionCotejada IS NULL AND t.eliminadoEn IS NULL")
    List<Ticket> findSinOperacionVinculada();

    @Query("SELECT t FROM Ticket t WHERE t.trabajador.id = :trabajadorId AND t.eliminadoEn IS NULL")
    List<Ticket> findByTrabajadorId(@Param("trabajadorId") Long trabajadorId);

    @Query("SELECT COUNT(t) FROM Ticket t WHERE t.estadoCotejo IN :estados AND t.eliminadoEn IS NULL")
    long countByEstadoCotejoIn(@Param("estados") List<String> estados);

    /** Tickets no borrados por estado de cotejo: filas (estado, nº), sin cargarlos. */
    @Query("SELECT t.estadoCotejo, COUNT(t) FROM Ticket t WHERE t.eliminadoEn IS NULL GROUP BY t.estadoCotejo")
    List<Object[]> countActivosPorEstadoCotejo();

    /**
     * Tickets cuya operación cotejada, la suya o la de una de sus líneas (v1.0.24, S5),
     * pertenece a una factura concreta (NEW-09). Incluye los borrados: su enlace
     * también impide borrar la operación (FK).
     */
    @Query("SELECT t FROM Ticket t LEFT JOIN t.operacionCotejada o WHERE o.factura.id = :facturaId " +
            "OR EXISTS (SELECT 1 FROM TicketLinea l JOIN l.operacionCotejada lo " +
            "WHERE l.ticket = t AND lo.factura.id = :facturaId)")
    List<Ticket> findByOperacionCotejadaFacturaId(@Param("facturaId") Long facturaId);

    /**
     * Tickets activos ya vinculados a una operacion concreta, enteros o por una de
     * sus lineas (v1.0.24, S5). Se usa para
     * evitar que "Vincular operacion" (accion manual) enlace la misma
     * operacion a dos tickets a la vez.
     */
    @Query("SELECT t FROM Ticket t WHERE t.eliminadoEn IS NULL AND (t.operacionCotejada.id = :operacionId " +
            "OR EXISTS (SELECT 1 FROM TicketLinea l WHERE l.ticket = t AND l.operacionCotejada.id = :operacionId))")
    List<Ticket> findByOperacionCotejadaIdActivos(@Param("operacionId") Long operacionId);

    /**
     * TARJETA_DISTINTA cuya operacion (la cogida por litros) es de esta tarjeta, por su numero
     * completo o por el resumen vinculado a ella, como en el cotejo, y cae en la ventana: lo
     * unico que la subida de un ticket de esa tarjeta puede reclamar (v1.0.24, S2).
     */
    @Query("SELECT t FROM Ticket t JOIN t.operacionCotejada o WHERE t.estadoCotejo = 'INCIDENCIA' " +
            "AND t.tipoIncidencia = 'TARJETA_DISTINTA' AND t.eliminadoEn IS NULL " +
            "AND o.fechaHora BETWEEN :desde AND :hasta " +
            "AND (o.tarjetaResumen.numTarjeta = :numTarjeta OR o.tarjetaResumen.tarjeta.id = :tarjetaId)")
    List<Ticket> findTarjetasDistintasConOperacionDe(
            @Param("numTarjeta") String numTarjeta,
            @Param("tarjetaId") Long tarjetaId,
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta);

    /**
     * Posibles duplicados: misma tarjeta + mismo importe en una ventana de
     * minutos estrecha. Pensado para detectar fotos repetidas de la misma
     * compra real (recibo cliente + comprobante fiscal + copia comercio),
     * que de otro modo generan varios tickets que acaban cotejados contra la
     * misma operación de la factura.
     */
    @Query("SELECT t FROM Ticket t WHERE t.numTarjeta4ultimos = :ultimos4 " +
            "AND t.fechaHora BETWEEN :desde AND :hasta " +
            "AND t.importeTotal = :importeTotal " +
            "AND t.eliminadoEn IS NULL")
    List<Ticket> findPosiblesDuplicados(
            @Param("ultimos4") String ultimos4,
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta,
            @Param("importeTotal") BigDecimal importeTotal
    );
}
