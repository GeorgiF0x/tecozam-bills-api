package com.tecozam.bills.auth.dto;

import java.time.LocalDateTime;

public record UsuarioCampoDTO(
        Long id,
        String username,
        String telefono,
        String nombre,
        String apellidos,
        String dni,
        Long trabajadorId,
        boolean activo,
        String estadoRegistro,
        LocalDateTime creadoEn,
        boolean webauthnEnabled,
        boolean puedeEditarTickets,
        // Huella activada en el servidor (app.webauthn.enabled): sin ella la App solo ofrece la contraseña
        boolean biometriaDisponible
) {
}
