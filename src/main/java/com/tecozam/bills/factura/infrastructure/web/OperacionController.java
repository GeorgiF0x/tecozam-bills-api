package com.tecozam.bills.factura.infrastructure.web;

import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.dto.OperacionDTO;
import com.tecozam.bills.factura.dto.OperacionResumenDTO;
import com.tecozam.bills.factura.infrastructure.persistence.OperacionRepository;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/operaciones")
@RequiredArgsConstructor
@Tag(name = "Operaciones", description = "Consulta de operaciones importadas de facturas")
public class OperacionController {

    private final OperacionRepository operacionRepository;

    /**
     * Lista operaciones con filtros opcionales y paginación.
     *
     * @param page             número de página (0-indexed, default 0)
     * @param size             tamaño de página (default 50)
     * @param proveedorId      filtro por proveedor (opcional)
     * @param conceptoUnificado filtro por concepto unificado (opcional, ej: DIESEL, PEAJE)
     * @param fechaDesde       filtro fecha desde (ISO date, opcional)
     * @param fechaHasta       filtro fecha hasta (ISO date, opcional)
     * @param numTarjeta       filtro por últimos dígitos de tarjeta (opcional)
     * @param q                busca por establecimiento, concepto original, número de
     *                         tarjeta, conductor o referencia (opcional)
     * @param soloDisponibles  si true, excluye operaciones ya vinculadas a un ticket
     *                         (usado por el buscador de "vincular operacion")
     * @param importeMin       importe total mínimo, incluido (opcional)
     * @param importeMax       importe total máximo, incluido (opcional)
     * @param litrosMin        litros (cantidad) mínimos, incluidos (opcional)
     * @param litrosMax        litros (cantidad) máximos, incluidos (opcional)
     */
    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'GESTOR', 'CONSULTA')")
    public Page<OperacionDTO> findAll(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) Long proveedorId,
            @RequestParam(required = false) String conceptoUnificado,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fechaDesde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fechaHasta,
            @RequestParam(required = false) String numTarjeta,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Boolean soloDisponibles,
            @RequestParam(required = false) BigDecimal importeMin,
            @RequestParam(required = false) BigDecimal importeMax,
            @RequestParam(required = false) BigDecimal litrosMin,
            @RequestParam(required = false) BigDecimal litrosMax
    ) {
        Pageable pageable = PageRequest.of(page, size);

        LocalDateTime desde = fechaDesde != null ? fechaDesde.atStartOfDay() : null;
        LocalDateTime hasta = fechaHasta != null ? fechaHasta.atTime(23, 59, 59) : null;

        Set<Long> cotejadas = operacionRepository.findIdsCotejadas();
        return operacionRepository
                .findWithFiltersEager(proveedorId, conceptoUnificado, desde, hasta, numTarjeta, q, soloDisponibles,
                        importeMin, importeMax, litrosMin, litrosMax, pageable)
                .map(o -> toDTO(o, cotejadas));
    }

    /**
     * Totales y reparto por concepto, proveedor y conductor de las operaciones que
     * devolvería {@link #findAll} con los mismos filtros, sin traerlas (Gastos).
     */
    @GetMapping("/resumen")
    @PreAuthorize("hasAnyRole('ADMIN', 'GESTOR', 'CONSULTA')")
    public OperacionResumenDTO resumen(
            @RequestParam(required = false) Long proveedorId,
            @RequestParam(required = false) String conceptoUnificado,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fechaDesde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fechaHasta,
            @RequestParam(required = false) String numTarjeta,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Boolean soloDisponibles,
            @RequestParam(required = false) BigDecimal importeMin,
            @RequestParam(required = false) BigDecimal importeMax,
            @RequestParam(required = false) BigDecimal litrosMin,
            @RequestParam(required = false) BigDecimal litrosMax
    ) {
        LocalDateTime desde = fechaDesde != null ? fechaDesde.atStartOfDay() : null;
        LocalDateTime hasta = fechaHasta != null ? fechaHasta.atTime(23, 59, 59) : null;
        return OperacionResumenDTO.de(operacionRepository.resumir(proveedorId, conceptoUnificado, desde, hasta,
                numTarjeta, q, soloDisponibles, importeMin, importeMax, litrosMin, litrosMax));
    }

    /**
     * Lista todas las operaciones pertenecientes a una factura específica.
     */
    @GetMapping("/factura/{facturaId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'GESTOR', 'CONSULTA')")
    public List<OperacionDTO> findByFactura(@PathVariable Long facturaId) {
        Set<Long> cotejadas = operacionRepository.findIdsCotejadas();
        return operacionRepository.findByFacturaId(facturaId).stream()
                .map(o -> toDTO(o, cotejadas))
                .toList();
    }

    // ─────────────────────────────────────────────────────────────────────────

    private OperacionDTO toDTO(Operacion o, Set<Long> cotejadas) {
        String tarjetaNumero = null;
        String conductor = null;
        String proveedorNombre = null;

        if (o.getTarjetaResumen() != null) {
            tarjetaNumero = o.getTarjetaResumen().getNumTarjeta();
            conductor     = o.getTarjetaResumen().getConductor();

            if (o.getTarjetaResumen().getFactura() != null
                    && o.getTarjetaResumen().getFactura().getProveedor() != null) {
                proveedorNombre = o.getTarjetaResumen().getFactura().getProveedor().getNombre();
            }
        }

        return new OperacionDTO(
                o.getId(),
                o.getReferencia(),
                o.getFechaHora(),
                o.getConceptoOriginal(),
                o.getConceptoUnificado(),
                o.getEstablecimiento(),
                o.getKms(),
                o.getCantidad(),
                o.getPrecioNeto(),
                o.getPrecioIvaInc(),
                o.getImporte(),
                o.getImporteTotal(),
                o.importeAntesDeDescuento(),
                o.getDtoPorcentaje(),
                o.getBonificacion(),
                tarjetaNumero,
                conductor,
                proveedorNombre,
                cotejadas.contains(o.getId())
        );
    }
}
