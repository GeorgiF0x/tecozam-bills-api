package com.tecozam.bills.auth.dto;

import jakarta.validation.constraints.Size;

public record EditarUsuarioOficinaRequest(
        @Size(max = 150) String email,
        @Size(max = 100) String nombre,
        @Size(max = 20) String dni
) {
}
