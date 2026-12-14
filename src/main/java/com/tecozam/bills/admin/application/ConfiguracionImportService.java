package com.tecozam.bills.admin.application;

import com.tecozam.bills.admin.domain.ConfiguracionImport;
import com.tecozam.bills.admin.dto.ConfiguracionImportDTO;
import com.tecozam.bills.admin.infrastructure.persistence.ConfiguracionImportRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Interruptor global (fila unica) que decide si el import de listado de
 * tarjetas y de facturas/extracto usa el parser determinista de siempre
 * (por defecto) o un LLM. Cambiar este valor tiene impacto financiero real
 * (ver odd/tasks/import-llm-switch.md), por eso cada cambio queda en el log.
 * Guarda tambien el margen de importe del cotejo (v1.0.24, S1), que lee TicketService.
 */
@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class ConfiguracionImportService {

    private final ConfiguracionImportRepository configuracionImportRepository;

    @Transactional(readOnly = true)
    public ConfiguracionImportDTO obtener() {
        return toDTO(obtenerEntidad());
    }

    /** Cambio parcial: lo que llega a null conserva su valor. */
    public ConfiguracionImportDTO actualizar(Boolean modoLlmActivo, Integer margenImportePct, String usuario) {
        ConfiguracionImport configuracion = obtenerEntidad();

        if (modoLlmActivo != null && configuracion.isModoLlmActivo() != modoLlmActivo) {
            configuracion.setModoLlmActivo(modoLlmActivo);
            log.info("Modo LLM de import {} por {}", modoLlmActivo ? "ACTIVADO" : "DESACTIVADO", usuario);
        }
        if (margenImportePct != null && configuracion.getMargenImportePct() != margenImportePct) {
            log.info("Margen de importe del cotejo: {} % -> {} % por {}",
                    configuracion.getMargenImportePct(), margenImportePct, usuario);
            configuracion.setMargenImportePct(margenImportePct);
        }
        configuracion.setActualizadoEn(LocalDateTime.now());
        configuracion.setActualizadoPor(usuario);

        return toDTO(configuracionImportRepository.save(configuracion));
    }

    /**
     * Lee la fila unica de configuracion. La migracion V26 la crea (y V41 la
     * pone a modoLlmActivo=true, el default actual), pero por robustez (p.ej.
     * entornos de test que no corren Flyway) se crea perezosamente si no
     * existe todavia.
     */
    private ConfiguracionImport obtenerEntidad() {
        List<ConfiguracionImport> filas = configuracionImportRepository.findAll();
        if (!filas.isEmpty()) {
            return filas.get(0);
        }
        return configuracionImportRepository.save(
                ConfiguracionImport.builder().modoLlmActivo(true).build());
    }

    private ConfiguracionImportDTO toDTO(ConfiguracionImport configuracion) {
        return new ConfiguracionImportDTO(
                configuracion.isModoLlmActivo(),
                configuracion.getActualizadoEn(),
                configuracion.getActualizadoPor(),
                configuracion.getMargenImportePct());
    }
}
