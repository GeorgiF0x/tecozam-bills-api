package com.tecozam.bills.admin.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** Cambio parcial: un campo que no llega (null) conserva su valor actual. */
public record UpdateConfiguracionImportRequest(
        Boolean modoLlmActivo,
        @Min(value = 1, message = "El margen de importe debe estar entre el 1 y el 15 %")
        @Max(value = 15, message = "El margen de importe debe estar entre el 1 y el 15 %")
        Integer margenImportePct
) {}
