package com.tecozam.bills.tarjeta.infrastructure.web;

import com.tecozam.bills.shared.domain.Textos;
import com.tecozam.bills.tarjeta.application.RevealPinService;
import com.tecozam.bills.tarjeta.application.TarjetaService;
import com.tecozam.bills.tarjeta.dto.AsignarTarjetaRequest;
import com.tecozam.bills.tarjeta.dto.CreateTarjetaRequest;
import com.tecozam.bills.tarjeta.dto.GuardarPinRequest;
import com.tecozam.bills.tarjeta.dto.MiTarjetaDTO;
import com.tecozam.bills.tarjeta.dto.RevealPinRequest;
import com.tecozam.bills.tarjeta.dto.RevealPinResponse;
import com.tecozam.bills.tarjeta.dto.TarjetaAsignacionDTO;
import com.tecozam.bills.tarjeta.dto.TarjetaDTO;
import com.tecozam.bills.tarjeta.dto.UpdateTarjetaRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tarjetas")
@RequiredArgsConstructor
@Tag(name = "Tarjetas")
public class TarjetaController {

    private final TarjetaService tarjetaService;
    private final RevealPinService revealPinService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','GESTOR','CONSULTA')")
    public List<TarjetaDTO> findAll(@RequestParam(defaultValue = "true") boolean activa) {
        return tarjetaService.findAll(activa);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','GESTOR','CONSULTA')")
    public TarjetaDTO findById(@PathVariable Long id) {
        return tarjetaService.findById(id);
    }

    @GetMapping("/nuevas")
    @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    @Operation(summary = "Tarjetas nuevas", description = "Tarjetas creadas al importar una factura que nadie ha revisado ni asignado, con el trabajador sugerido. El aviso de la web.")
    public List<TarjetaDTO> findNuevas() {
        return tarjetaService.findNuevas();
    }

    @PatchMapping("/{id}/revisada")
    @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    @Operation(summary = "Marcar tarjeta nueva como revisada", description = "Quita el aviso de una tarjeta creada al importar una factura. Asignarla también lo quita.")
    public TarjetaDTO marcarRevisada(@PathVariable Long id) {
        return tarjetaService.marcarRevisada(id);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public ResponseEntity<TarjetaDTO> create(@Valid @RequestBody CreateTarjetaRequest request) {
        return ResponseEntity.status(201).body(tarjetaService.create(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public TarjetaDTO update(@PathVariable Long id, @Valid @RequestBody UpdateTarjetaRequest request) {
        return tarjetaService.update(id, request);
    }

    @DeleteMapping("/{id:\\d+}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Eliminar tarjeta", description = "Por defecto, borrado lógico (se conserva para auditoría). Con real=true, borrado físico si no tiene historial asociado")
    public ResponseEntity<Void> eliminar(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean real) {
        tarjetaService.eliminar(id, real);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Eliminar tarjetas en masa", description = "Por defecto, borrado lógico en masa. Con real=true, borrado físico si ninguna tiene historial asociado")
    public ResponseEntity<Void> eliminarMasivo(@RequestBody List<Long> ids, @RequestParam(defaultValue = "false") boolean real) {
        tarjetaService.eliminarMasivo(ids, real);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/asignar")
    @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public TarjetaDTO asignar(@PathVariable Long id, @Valid @RequestBody AsignarTarjetaRequest request) {
        return tarjetaService.asignar(id, request);
    }

    @PostMapping("/{id}/devolver")
    @PreAuthorize("hasAnyRole('ADMIN','GESTOR')")
    public TarjetaDTO devolver(@PathVariable Long id) {
        return tarjetaService.devolver(id);
    }

    @GetMapping("/{id}/asignaciones")
    @PreAuthorize("hasAnyRole('ADMIN','GESTOR','CONSULTA')")
    public List<TarjetaAsignacionDTO> getHistorial(@PathVariable Long id) {
        return tarjetaService.getHistorial(id);
    }

    @PostMapping("/{id}/pin")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Guardar PIN", description = "Guarda o actualiza el PIN de la tarjeta. El conductor solo puede para sus tarjetas asignadas; ADMIN para cualquiera.")
    public ResponseEntity<Map<String, Object>> guardarPin(
            @PathVariable Long id,
            @Valid @RequestBody GuardarPinRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        tarjetaService.guardarPin(id, request.pin(), authentication.getName(),
                clientIp(httpRequest), userAgent(httpRequest));
        return ResponseEntity.ok(Map.of("success", true, "message", "PIN guardado"));
    }

    @PostMapping("/{id}/pin/reveal")
    @PreAuthorize("hasRole('CAMPO')")
    @Operation(summary = "Revelar PIN de tarjeta",
            description = "Devuelve el PIN durante 30s tras validar assertion biométrica o, como fallback, la contraseña del usuario CAMPO. Rate-limit 10/min.")
    public ResponseEntity<RevealPinResponse> revealPin(
            @PathVariable Long id,
            @Valid @RequestBody RevealPinRequest body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        RevealPinResponse resp = revealPinService.reveal(
                id, body, authentication.getName(),
                clientIp(httpRequest), userAgent(httpRequest));
        return ResponseEntity.ok(resp);
    }

    // Recortes a las columnas de auditoria_pin_acceso: las dos cabeceras las manda
    // el cliente y, mas largas, el INSERT de la auditoria daba 500.
    private static String clientIp(HttpServletRequest req) {
        String fwd = req.getHeader("X-Forwarded-For");
        if (fwd != null && !fwd.isBlank()) {
            int comma = fwd.indexOf(',');
            return Textos.recortar((comma > 0 ? fwd.substring(0, comma) : fwd).trim(), 45);
        }
        return req.getRemoteAddr();
    }

    private static String userAgent(HttpServletRequest req) {
        return Textos.recortar(req.getHeader("User-Agent"), 500);
    }

    @GetMapping("/mis-tarjetas")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Mis tarjetas", description = "Devuelve las tarjetas con asignación activa del trabajador autenticado.")
    public ResponseEntity<List<MiTarjetaDTO>> misTarjetas(Authentication authentication) {
        return ResponseEntity.ok(tarjetaService.findMisTarjetas(authentication.getName()));
    }
}
