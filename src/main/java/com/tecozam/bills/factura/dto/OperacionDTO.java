package com.tecozam.bills.factura.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record OperacionDTO(
        Long id,
        String referencia,
        LocalDateTime fechaHora,
        String conceptoOriginal,
        String conceptoUnificado,
        String establecimiento,
        Integer kms,
        BigDecimal cantidad,
        BigDecimal precioNeto,
        BigDecimal precioIvaInc,
        BigDecimal importe,
        BigDecimal importeTotal,
        // El del surtidor, que es el del ticket; null si no hay descuento
        BigDecimal importeAntesDeDescuento,
        BigDecimal dtoPorcentaje,
        BigDecimal bonificacion,
        String tarjetaNumero,
        String conductor,
        String proveedorNombre,
        // Vinculada a un ticket activo, entero o a una de sus lineas (v1.0.24, S5)
        boolean tieneTicketCotejado
) {}
