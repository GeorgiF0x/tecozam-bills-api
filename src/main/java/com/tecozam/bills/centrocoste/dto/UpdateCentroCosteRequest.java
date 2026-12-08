package com.tecozam.bills.centrocoste.dto;

import jakarta.validation.constraints.Size;

public record UpdateCentroCosteRequest(
        @Size(max = 120) String nombre,
        @Size(max = 300) String descripcion,
        Boolean activo
) {}
