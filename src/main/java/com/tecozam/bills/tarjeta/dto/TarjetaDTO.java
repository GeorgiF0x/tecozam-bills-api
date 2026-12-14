package com.tecozam.bills.tarjeta.dto;

import java.time.LocalDateTime;

public record TarjetaDTO(
        Long id,
        String numeroTarjeta,
        String alias,
        Long proveedorId,
        String proveedorNombre,
        String estado,
        boolean activa,
        LocalDateTime creadoEn,
        TarjetaAsignacionDTO asignacionActual,
        // Tarjeta creada al importar una factura, pendiente de revisar o asignar (v1.0.24)
        boolean creadaDesdeFactura,
        String aliasFactura,
        String conductorFactura,
        // Solo en las marcadas y con un candidato claro; si no, null
        SugerenciaTrabajadorDTO sugerencia
) {}
