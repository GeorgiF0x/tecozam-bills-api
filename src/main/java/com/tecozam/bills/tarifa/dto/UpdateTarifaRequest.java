package com.tecozam.bills.tarifa.dto;

import com.tecozam.bills.tarifa.dto.CreateTarifaRequest.PrecioInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;

public record UpdateTarifaRequest(
    String codigoTarifa,
    @NotNull LocalDate vigenteDesde,
    LocalDate vigenteHasta,
    String observaciones,
    @Valid @NotNull List<@NotNull PrecioInput> precios
) {}
