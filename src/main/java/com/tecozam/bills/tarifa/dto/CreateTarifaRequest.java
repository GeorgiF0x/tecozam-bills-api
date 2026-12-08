package com.tecozam.bills.tarifa.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;

public record CreateTarifaRequest(
    @NotNull Long proveedorId,
    String codigoTarifa,
    @NotNull LocalDate vigenteDesde,
    LocalDate vigenteHasta,
    String observaciones,
    @Valid @NotNull List<@NotNull PrecioInput> precios
) {
    public record PrecioInput(
        @NotBlank String producto,
        String conceptoUnificado,
        @NotNull java.math.BigDecimal precioSinIva,
        @NotNull java.math.BigDecimal precioConIva
    ) {}
}
