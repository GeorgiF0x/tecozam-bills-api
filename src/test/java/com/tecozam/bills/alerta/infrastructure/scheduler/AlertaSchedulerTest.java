package com.tecozam.bills.alerta.infrastructure.scheduler;

import com.tecozam.bills.prestamo.domain.Prestamo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class AlertaSchedulerTest {

    @Test
    @DisplayName("El aviso que lee el operario nombra el recurso en castellano y da la fecha como dd/MM/yyyy")
    void mensaje_enCastellanoConFechaEspanola() {
        Prestamo tarjeta = new Prestamo();
        tarjeta.setTipoRecurso("TARJETA");
        tarjeta.setFechaFinPrevista(LocalDateTime.of(2026, 12, 6, 18, 0));
        Prestamo vehiculo = new Prestamo();
        vehiculo.setTipoRecurso("VEHICULO");
        vehiculo.setFechaFinPrevista(LocalDateTime.of(2026, 1, 9, 8, 0));

        assertThat(AlertaScheduler.mensaje(tarjeta)).isEqualTo("Préstamo de tarjeta: vence el 06/12/2026");
        assertThat(AlertaScheduler.mensaje(vehiculo)).isEqualTo("Préstamo de vehículo: vence el 09/01/2026");
    }
}
