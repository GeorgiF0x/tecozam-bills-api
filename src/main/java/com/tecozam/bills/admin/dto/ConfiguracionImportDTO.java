package com.tecozam.bills.admin.dto;

import com.tecozam.bills.admin.domain.ConfiguracionImport;

import java.time.LocalDateTime;

public record ConfiguracionImportDTO(
        boolean modoLlmActivo,
        LocalDateTime actualizadoEn,
        String actualizadoPor,
        int margenImportePct
) {
    /** Sin margen explicito, el de por defecto (5 %). */
    public ConfiguracionImportDTO(boolean modoLlmActivo, LocalDateTime actualizadoEn, String actualizadoPor) {
        this(modoLlmActivo, actualizadoEn, actualizadoPor, ConfiguracionImport.MARGEN_IMPORTE_PCT_DEFECTO);
    }
}
