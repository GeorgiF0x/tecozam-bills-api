package com.tecozam.bills.auth.dto;

import jakarta.validation.constraints.Size;

public record EditarUsuarioCampoRequest(
        @Size(max = 100) String nombre,
        @Size(max = 100) String apellidos,
        @Size(max = 20) String dni,
        @Size(max = 20) String telefono,
        Boolean puedeEditarTickets
) {
}
