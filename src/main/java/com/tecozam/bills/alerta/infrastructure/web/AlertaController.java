package com.tecozam.bills.alerta.infrastructure.web;

import com.tecozam.bills.alerta.application.AlertaService;
import com.tecozam.bills.alerta.dto.AlertaDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/alertas")
@RequiredArgsConstructor
@Tag(name = "Alertas", description = "Gestión de alertas de préstamos")
public class AlertaController {

    private final AlertaService alertaService;

    @GetMapping("/pendientes")
    @PreAuthorize("hasAnyRole('ADMIN','GESTOR','CONSULTA')")
    @Operation(summary = "Listar alertas pendientes", description = "Obtiene todas las alertas no leídas ordenadas por fecha")
    public ResponseEntity<List<AlertaDTO>> findPendientes() {
        return ResponseEntity.ok(alertaService.findPendientes());
    }

    @GetMapping("/mis-pendientes")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Mis alertas pendientes", description = "Devuelve las alertas pendientes asociadas a préstamos del trabajador autenticado.")
    public ResponseEntity<List<AlertaDTO>> findMisPendientes(Authentication authentication) {
        return ResponseEntity.ok(alertaService.findMisPendientes(authentication.getName()));
    }

    @GetMapping("/count")
    @PreAuthorize("hasAnyRole('ADMIN','GESTOR','CONSULTA')")
    @Operation(summary = "Contar alertas pendientes", description = "Retorna el número de alertas no leídas")
    public ResponseEntity<Long> count() {
        return ResponseEntity.ok(alertaService.countPendientes());
    }

    @GetMapping("/mis-count")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Contar mis alertas pendientes", description = "Retorna el número de alertas pendientes del trabajador autenticado")
    public ResponseEntity<Long> countMisPendientes(Authentication authentication) {
        return ResponseEntity.ok(alertaService.countMisPendientes(authentication.getName()));
    }

    @PatchMapping("/{id}/leida")
    @Operation(summary = "Marcar alerta como leída", description = "Marca una alerta específica como leída. Un operario (App) solo las suyas.")
    public ResponseEntity<Void> marcarLeida(@PathVariable Long id, Authentication authentication) {
        alertaService.marcarLeida(id, usernameSiEsCampo(authentication));
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/leer-todas")
    @Operation(summary = "Marcar todas como leídas", description = "Marca todas las alertas pendientes como leídas. Un operario (App) solo las suyas.")
    public ResponseEntity<Void> marcarTodasLeidas(Authentication authentication) {
        alertaService.marcarTodasLeidas(usernameSiEsCampo(authentication));
        return ResponseEntity.noContent().build();
    }

    // Mismas rutas para la App y la web: con un token CAMPO se limita a sus alertas.
    private static String usernameSiEsCampo(Authentication authentication) {
        boolean campo = authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_CAMPO".equals(a.getAuthority()));
        return campo ? authentication.getName() : null;
    }
}
