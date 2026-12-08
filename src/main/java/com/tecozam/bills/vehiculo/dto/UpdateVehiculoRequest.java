package com.tecozam.bills.vehiculo.dto;

import jakarta.validation.constraints.Size;

public record UpdateVehiculoRequest(
        @Size(max = 300) String descripcion,
        String estado,
        Boolean activo
) {}
