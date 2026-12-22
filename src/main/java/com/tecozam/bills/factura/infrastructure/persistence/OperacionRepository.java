package com.tecozam.bills.factura.infrastructure.persistence;

import com.tecozam.bills.factura.domain.Operacion;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Repository
public interface OperacionRepository extends JpaRepository<Operacion, Long> {

    /**
     * Exclusividad del cotejo: la operacion no esta vinculada a otro ticket activo,
     * ni entera ni a una de sus lineas (v1.0.24, S5). Las del propio ticket
     * ({@code :ticketId}) si valen: al re-cotejarlo tiene que poder volver a elegirlas.
     */
    String LIBRE_PARA_EL_TICKET =
            "NOT EXISTS (SELECT 1 FROM Ticket t WHERE t.operacionCotejada = o AND t.eliminadoEn IS NULL " +
            "AND (:ticketId IS NULL OR t.id <> :ticketId)) " +
            "AND NOT EXISTS (SELECT 1 FROM TicketLinea l WHERE l.operacionCotejada = o AND l.ticket.eliminadoEn IS NULL " +
            "AND (:ticketId IS NULL OR l.ticket.id <> :ticketId))";

    /**
     * Filtros del listado de operaciones ({@link #findWithFiltersEager}), compartidos con
     * {@link #resumir} para que los totales de Gastos cuadren siempre con su tabla. Usa los
     * alias {@code o} (operacion), {@code tr} (resumen de tarjeta) y {@code f} (factura).
     */
    String FILTROS_LISTADO =
            "(:proveedorId IS NULL OR f.proveedor.id = :proveedorId) " +
            "AND (:conceptoUnificado IS NULL OR o.conceptoUnificado = :conceptoUnificado) " +
            "AND (:fechaDesde IS NULL OR o.fechaHora >= :fechaDesde) " +
            "AND (:fechaHasta IS NULL OR o.fechaHora <= :fechaHasta) " +
            "AND (:numTarjeta IS NULL OR tr.numTarjeta LIKE %:numTarjeta) " +
            "AND (:importeMin IS NULL OR o.importeTotal >= :importeMin) " +
            "AND (:importeMax IS NULL OR o.importeTotal <= :importeMax) " +
            "AND (:litrosMin IS NULL OR o.cantidad >= :litrosMin) " +
            "AND (:litrosMax IS NULL OR o.cantidad <= :litrosMax) " +
            "AND (:q IS NULL OR LOWER(o.establecimiento) LIKE LOWER(CONCAT('%', :q, '%')) " +
            "     OR LOWER(o.conceptoOriginal) LIKE LOWER(CONCAT('%', :q, '%')) " +
            "     OR LOWER(tr.numTarjeta) LIKE LOWER(CONCAT('%', :q, '%')) " +
            "     OR LOWER(tr.conductor) LIKE LOWER(CONCAT('%', :q, '%')) " +
            "     OR LOWER(o.referencia) LIKE LOWER(CONCAT('%', :q, '%'))) " +
            "AND ((:soloDisponibles) IS NULL OR (:soloDisponibles) = FALSE OR (NOT EXISTS (" +
            "     SELECT 1 FROM Ticket t WHERE t.operacionCotejada = o AND t.eliminadoEn IS NULL) " +
            "     AND NOT EXISTS (SELECT 1 FROM TicketLinea l WHERE l.operacionCotejada = o " +
            "     AND l.ticket.eliminadoEn IS NULL))) ";

    /** Devuelve el rango de fechas disponible: [min, max] o null si no hay datos */
    @Query("SELECT MIN(o.fechaHora), MAX(o.fechaHora) FROM Operacion o WHERE o.fechaHora IS NOT NULL")
    Object[] findDateRange();

    /**
     * Total de operaciones históricas (todas las facturas, no solo la recién
     * importada) de la tarjeta del maestro con id {@code tarjetaId}, vía
     * {@code Operacion.tarjetaResumen.tarjeta}. Usado por la reclasificación
     * automática TARJETA→VIAT de Cepsa/Moeve (ver
     * odd/tasks/bugs-fecha-nan-y-reclasificacion-cepsa.md): el umbral de 3+
     * operaciones se evalúa sobre el historial real, no sobre la factura
     * actual en solitario.
     */
    long countByTarjetaResumen_Tarjeta_Id(Long tarjetaId);

    /**
     * Igual que {@link #countByTarjetaResumen_Tarjeta_Id} pero solo las
     * operaciones cuyo {@code conceptoUnificado} NO coincide con el indicado
     * (p. ej. {@code ConceptoUnificado.PEAJE.name()}). Un resultado de 0
     * significa "100% de las operaciones son de ese concepto".
     */
    long countByTarjetaResumen_Tarjeta_IdAndConceptoUnificadoNot(Long tarjetaId, String conceptoUnificado);

    /**
     * v1.0.26, S9 y S13: cargos (solo peajes, o todo menos peajes) despues de una fecha. Si hay alguno, la
     * factura de esas fechas esta importada. {@code tarjeta}: numero completo, "%" + ultimos 4, o null para todas.
     */
    @Query("SELECT COUNT(o) FROM Operacion o LEFT JOIN o.tarjetaResumen tr WHERE o.fechaHora > :despues " +
            "AND ((:peajes = true AND o.conceptoUnificado = 'PEAJE') " +
            "OR (:peajes = false AND (o.conceptoUnificado IS NULL OR o.conceptoUnificado <> 'PEAJE'))) " +
            "AND (:tarjeta IS NULL OR tr.numTarjeta LIKE :tarjeta)")
    long countPosteriores(@Param("peajes") boolean peajes, @Param("despues") LocalDateTime despues,
            @Param("tarjeta") String tarjeta);

    @Query("SELECT o FROM Operacion o " +
            "LEFT JOIN FETCH o.tarjetaResumen tr " +
            "LEFT JOIN FETCH tr.factura f " +
            "LEFT JOIN FETCH f.proveedor " +
            "WHERE o.factura.id = :facturaId")
    List<Operacion> findByFacturaId(@Param("facturaId") Long facturaId);

    /**
     * Todas las operaciones de una tarjeta en una factura (para emparejar
     * anulaciones en el cotejo). Filtra tambien por factura para usar su indice.
     */
    List<Operacion> findByFacturaIdAndTarjetaResumenId(Long facturaId, Long tarjetaResumenId);

    /**
     * Candidatas para cotejo por los ultimos 4 digitos de la tarjeta. Se usa
     * cuando el ticket no tiene una {@code Tarjeta} formal vinculada (tickets
     * manuales/OCR legacy sin tarjetaId) y como fallback de
     * {@link #findParaCotejoConTarjetaExacta} cuando el numero completo no
     * encuentra nada (ver TicketService.buscarCandidatas, que en ese caso
     * solo acepta operaciones de un resumen vinculado a esa misma Tarjeta). Tarjeta+fecha/hora es una clave casi unica, así que el
     * importe NO filtra aqui (las tarjetas de flota facturan a precio
     * pactado, distinto del precio de venta al publico que marca el ticket
     * fisico — filtrar por importe exacto descartaba candidatas validas). El
     * importe se usa despues, en detectarDiscrepancia y en el desempate entre
     * varias candidatas.
     *
     * Se excluyen operaciones ya cotejadas contra otro ticket activo: sin
     * esto, dos tickets distintos (no duplicados de la misma foto — eso ya lo
     * bloquea verificarNoEsDuplicado) podian acabar vinculados a la MISMA
     * operacion si ambos caian cerca en fecha/importe (bug real, sin
     * exclusividad ninguna query lo impedia).
     */
    @Query("SELECT o FROM Operacion o " +
            "WHERE o.fechaHora BETWEEN :desde AND :hasta " +
            "AND o.tarjetaResumen.numTarjeta LIKE %:ultimos4 " +
            "AND o.factura.requiereRevisionManual = false " +
            "AND " + LIBRE_PARA_EL_TICKET)
    List<Operacion> findParaCotejoConTarjeta(
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta,
            @Param("ultimos4") String ultimos4,
            @Param("ticketId") Long ticketId
    );

    /**
     * Igual que {@link #findParaCotejoConTarjeta}, pero comparando el numero
     * de tarjeta COMPLETO en vez de solo los ultimos 4 digitos. Con flotas
     * grandes, dos tarjetas distintas pueden compartir los mismos ultimos 4
     * digitos (con ~130 tarjetas reales, la probabilidad de al menos una
     * colision es de ~57% — paradoja del cumpleaños); comparar el numero
     * completo cuando el ticket tiene una Tarjeta formal vinculada elimina
     * ese riesgo por completo. Se usa como primera opcion; si no encuentra
     * nada, TicketService.buscarCandidatas cae a {@link #findParaCotejoConTarjeta}
     * con los ultimos 4 de la Tarjeta y solo se queda con las operaciones
     * cuyo resumen esta vinculado a esa misma Tarjeta.
     */
    @Query("SELECT o FROM Operacion o " +
            "WHERE o.fechaHora BETWEEN :desde AND :hasta " +
            "AND o.tarjetaResumen.numTarjeta = :numTarjetaCompleto " +
            "AND o.factura.requiereRevisionManual = false " +
            "AND " + LIBRE_PARA_EL_TICKET)
    List<Operacion> findParaCotejoConTarjetaExacta(
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta,
            @Param("numTarjetaCompleto") String numTarjetaCompleto,
            @Param("ticketId") Long ticketId
    );

    /**
     * Sin tarjeta conocida, el importe es la unica señal fuerte disponible.
     * Tambien se usa como busqueda ampliada (ventana +-24h) cuando la
     * busqueda estricta no encuentra nada. Excluye operaciones ya cotejadas
     * (ver {@link #findParaCotejoConTarjeta}).
     */
    // Importe final o importe antes del descuento (misma regla que Operacion.importeAntesDeDescuento)
    @Query("SELECT o FROM Operacion o WHERE o.fechaHora BETWEEN :desde AND :hasta " +
            "AND (ABS(o.importeTotal - :importe) < 0.10 " +
            "OR ABS(CASE WHEN o.dtoTotal <> 0 AND o.importeTotal > 0 " +
            "THEN o.importeTotal + ABS(o.dtoTotal) END - :importe) < 0.10) " +
            "AND o.factura.requiereRevisionManual = false " +
            "AND " + LIBRE_PARA_EL_TICKET)
    List<Operacion> findParaCotejo(
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta,
            @Param("importe") BigDecimal importe,
            @Param("ticketId") Long ticketId
    );

    /**
     * Respaldo por litros del cotejo (v1.0.24, S2): operaciones de cualquier tarjeta
     * con estos litros en la ventana, para cuando la tarjeta del ticket no tiene
     * ninguna (el operario eligio otra) o el ticket no tiene tarjeta. Que sean de
     * combustible y que quede una sola lo decide TicketService.
     */
    @Query("SELECT o FROM Operacion o WHERE o.fechaHora BETWEEN :desde AND :hasta " +
            "AND o.cantidad BETWEEN :litrosMin AND :litrosMax " +
            "AND o.factura.requiereRevisionManual = false " +
            "AND " + LIBRE_PARA_EL_TICKET)
    List<Operacion> findParaCotejoPorLitros(
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta,
            @Param("litrosMin") BigDecimal litrosMin,
            @Param("litrosMax") BigDecimal litrosMax,
            @Param("ticketId") Long ticketId
    );

    /**
     * Respaldo de los peajes (v1.0.26, S12): peajes con este importe (final o antes del
     * descuento) cargados en un dispositivo del maestro de Vía-T. Que quede uno solo lo
     * decide TicketService.
     */
    @Query("SELECT o FROM Operacion o WHERE o.fechaHora BETWEEN :desde AND :hasta " +
            "AND o.conceptoUnificado = 'PEAJE' " +
            "AND (ABS(o.importeTotal - :importe) <= 0.01 " +
            "OR ABS(CASE WHEN o.dtoTotal <> 0 AND o.importeTotal > 0 " +
            "THEN o.importeTotal + ABS(o.dtoTotal) END - :importe) <= 0.01) " +
            "AND EXISTS (SELECT 1 FROM Viat v WHERE v.codigo = o.tarjetaResumen.numTarjeta) " +
            "AND o.factura.requiereRevisionManual = false " +
            "AND " + LIBRE_PARA_EL_TICKET)
    List<Operacion> findPeajesDeViatParaCotejo(
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta,
            @Param("importe") BigDecimal importe,
            @Param("ticketId") Long ticketId
    );

    @Query("SELECT t.operacionCotejada.id FROM Ticket t WHERE t.operacionCotejada IS NOT NULL AND t.eliminadoEn IS NULL")
    List<Long> findIdsCotejadasPorTicket();

    @Query("SELECT l.operacionCotejada.id FROM TicketLinea l " +
            "WHERE l.operacionCotejada IS NOT NULL AND l.ticket.eliminadoEn IS NULL")
    List<Long> findIdsCotejadasPorLinea();

    /** Operaciones vinculadas a un ticket activo, entero o a una de sus lineas (v1.0.24, S5). */
    default Set<Long> findIdsCotejadas() {
        Set<Long> ids = new HashSet<>(findIdsCotejadasPorTicket());
        ids.addAll(findIdsCotejadasPorLinea());
        return ids;
    }

    @Query("SELECT o FROM Operacion o " +
            "JOIN o.tarjetaResumen tr " +
            "JOIN tr.factura f " +
            "WHERE (:proveedorId IS NULL OR f.proveedor.id = :proveedorId) " +
            "AND (:conceptoUnificado IS NULL OR o.conceptoUnificado = :conceptoUnificado) " +
            "AND (:fechaDesde IS NULL OR o.fechaHora >= :fechaDesde) " +
            "AND (:fechaHasta IS NULL OR o.fechaHora <= :fechaHasta) " +
            "ORDER BY o.fechaHora DESC")
    Page<Operacion> findWithFilters(
            @Param("proveedorId") Long proveedorId,
            @Param("conceptoUnificado") String conceptoUnificado,
            @Param("fechaDesde") LocalDateTime fechaDesde,
            @Param("fechaHasta") LocalDateTime fechaHasta,
            Pageable pageable
    );

    /**
     * @param numTarjeta filtra por ultimos digitos de la tarjeta (opcional). Sin
     *                    esto, el buscador de "vincular operacion" solo veia los
     *                    200 resultados mas recientes del rango de fechas de
     *                    TODAS las tarjetas de la factura — con flotas grandes,
     *                    la operacion real quedaba fuera de esos 200 aunque
     *                    existiera (bug real reportado por el cliente).
     * @param q          busca por establecimiento, concepto original, numero de
     *                    tarjeta, conductor o referencia (opcional, contiene, sin
     *                    distinguir mayusculas), en servidor en vez de solo sobre
     *                    la pagina ya traida.
     * @param soloDisponibles si es TRUE, excluye operaciones ya vinculadas a un
     *                    ticket no eliminado, entero o por linea. Usado solo por
     *                    el buscador de "vincular operacion" — el listado general
     *                    de Operaciones sigue mostrando todas (parametro NULL o
     *                    FALSE). Bug real: sin esto, una operacion ya consumida
     *                    por un ticket seguia apareciendo como candidata para
     *                    vincular otro ticket, sin aviso.
     * @param importeMin  importeTotal minimo, incluido (opcional).
     * @param importeMax  importeTotal maximo, incluido (opcional).
     * @param litrosMin   cantidad (litros) minima, incluida (opcional).
     * @param litrosMax   cantidad (litros) maxima, incluida (opcional).
     */
    @Query("SELECT o FROM Operacion o " +
            "LEFT JOIN FETCH o.tarjetaResumen tr " +
            "LEFT JOIN FETCH tr.factura f " +
            "LEFT JOIN FETCH f.proveedor " +
            "WHERE " + FILTROS_LISTADO +
            "ORDER BY o.fechaHora DESC")
    Page<Operacion> findWithFiltersEager(
            @Param("proveedorId") Long proveedorId,
            @Param("conceptoUnificado") String conceptoUnificado,
            @Param("fechaDesde") LocalDateTime fechaDesde,
            @Param("fechaHasta") LocalDateTime fechaHasta,
            @Param("numTarjeta") String numTarjeta,
            @Param("q") String q,
            @Param("soloDisponibles") Boolean soloDisponibles,
            @Param("importeMin") BigDecimal importeMin,
            @Param("importeMax") BigDecimal importeMax,
            @Param("litrosMin") BigDecimal litrosMin,
            @Param("litrosMax") BigDecimal litrosMax,
            Pageable pageable
    );

    /**
     * Las operaciones de {@link #findWithFiltersEager} con los mismos filtros, contadas y sumadas
     * por concepto, proveedor y conductor: una fila por combinación (concepto, proveedor,
     * conductor, nº, Σimporte, Σlitros). Concepto y conductor se agrupan distinguiendo
     * mayúsculas, como hacía la web al sumarlas; la colación de la BD no las distingue.
     */
    @Query("SELECT collate(o.conceptoUnificado as Latin1_General_BIN2), p.nombre, " +
            "collate(tr.conductor as Latin1_General_BIN2), COUNT(o), SUM(o.importeTotal), SUM(o.cantidad) " +
            "FROM Operacion o " +
            "LEFT JOIN o.tarjetaResumen tr " +
            "LEFT JOIN tr.factura f " +
            "LEFT JOIN f.proveedor p " +
            "WHERE " + FILTROS_LISTADO +
            "GROUP BY collate(o.conceptoUnificado as Latin1_General_BIN2), p.id, p.nombre, " +
            "collate(tr.conductor as Latin1_General_BIN2)")
    List<Object[]> resumir(
            @Param("proveedorId") Long proveedorId,
            @Param("conceptoUnificado") String conceptoUnificado,
            @Param("fechaDesde") LocalDateTime fechaDesde,
            @Param("fechaHasta") LocalDateTime fechaHasta,
            @Param("numTarjeta") String numTarjeta,
            @Param("q") String q,
            @Param("soloDisponibles") Boolean soloDisponibles,
            @Param("importeMin") BigDecimal importeMin,
            @Param("importeMax") BigDecimal importeMax,
            @Param("litrosMin") BigDecimal litrosMin,
            @Param("litrosMax") BigDecimal litrosMax
    );
}
