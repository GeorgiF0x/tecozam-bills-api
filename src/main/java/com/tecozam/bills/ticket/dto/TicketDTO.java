package com.tecozam.bills.ticket.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record TicketDTO(
        Long id,
        String origen,
        Long proveedorId,
        String proveedorNombre,
        Long trabajadorId,
        String trabajadorNombre,
        Long tarjetaId,
        Long vehiculoId,
        String estacion,
        String direccion,
        LocalDateTime fechaHora,
        String numTarjeta4ultimos,
        String matricula,
        Integer kms,
        String producto,
        BigDecimal litros,
        BigDecimal precioLitro,
        BigDecimal importeTotal,
        String numRecibo,
        String nifEstacion,
        String imagenUrl,
        String concepto,
        String tipoGasto,
        String observaciones,
        String estadoCotejo,
        Long operacionCotejadaId,
        String tipoIncidencia,
        Long asignadoAId,
        String asignadoANombre,
        String notasResolucion,
        LocalDateTime resueltoEn,
        LocalDateTime creadoEn,
        boolean requiereRevisionManual,
        List<TicketLineaDTO> lineas
) {
    /**
     * Una linea de las N que componen el ticket (ver TicketLinea). En los tickets de
     * varias lineas, cada una se coteja con su propia operacion (v1.0.24, S5).
     */
    public record TicketLineaDTO(
            Long id,
            Integer fotoIndice,
            String estacion,
            LocalDateTime fechaHora,
            String producto,
            BigDecimal litros,
            BigDecimal precioLitro,
            BigDecimal importeTotal,
            String numRecibo,
            String matricula,
            String fotoUrl,
            Long operacionCotejadaId,
            OperacionResumenDTO operacion
    ) {}

    /** Lo justo de la operacion enlazada a una linea para enseñarla a su lado. */
    public record OperacionResumenDTO(
            BigDecimal importe,
            BigDecimal importeTotal,
            BigDecimal cantidad,
            LocalDateTime fechaHora,
            String conceptoOriginal
    ) {}
}
