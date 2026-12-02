package com.tecozam.bills.factura.domain;

import com.tecozam.bills.shared.domain.enums.ConceptoUnificado;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AnulacionesTest {

    @Test
    @DisplayName("la anulacion cancela el cargo anterior mas cercano, no el cargo bueno posterior (tarjeta ...3556, factura A260737025)")
    void anulacionCancelaElCargoAnterior() {
        Operacion anulado = op(12, 6, "53.00", "32.94");
        Operacion anulacion = op(12, 7, "-53.00", "32.94");
        Operacion bueno = op(12, 8, "53.00", "32.94");

        assertThat(Anulaciones.emparejadas(List.of(bueno, anulacion, anulado)))
                .containsExactlyInAnyOrder(anulado, anulacion);
    }

    @Test
    @DisplayName("sin un cargo anterior del mismo importe y los mismos litros no hay par")
    void sinCargoAnteriorEquivalenteNoHayPar() {
        Operacion cargoPosterior = op(12, 8, "53.00", "32.94");
        Operacion otrosLitros = op(12, 5, "53.00", "30.00");
        Operacion anulacion = op(12, 7, "-53.00", "32.94");

        assertThat(Anulaciones.emparejadas(List.of(cargoPosterior, otrosLitros, anulacion))).isEmpty();
    }

    @Test
    @DisplayName("un descuento negativo no es una anulacion")
    void descuentoNoEsAnulacion() {
        Operacion cargo = op(12, 6, "5.00", null);
        Operacion descuento = op(12, 7, "-5.00", null);
        descuento.setConceptoUnificado(ConceptoUnificado.DESCUENTO.name());

        assertThat(Anulaciones.emparejadas(List.of(cargo, descuento))).isEmpty();
    }

    @Test
    @DisplayName("un cargo de otro concepto con el mismo importe no es el anulado")
    void otroConceptoNoEsPar() {
        Operacion adblue = op(12, 6, "53.00", "32.94");
        adblue.setConceptoUnificado(ConceptoUnificado.ADBLUE.name());
        Operacion anulacion = op(12, 7, "-53.00", "32.94");

        assertThat(Anulaciones.emparejadas(List.of(adblue, anulacion))).isEmpty();
    }

    @Test
    @DisplayName("un cargo de mas de 24 h antes no es el anulado (p. ej. dos peajes iguales en dias distintos)")
    void cargoDeMasDe24hNoEsPar() {
        Operacion cargo = op(12, 6, "3.85", null);
        cargo.setFechaHora(LocalDateTime.of(2026, 7, 10, 12, 6));
        Operacion anulacion = op(12, 7, "-3.85", null);

        assertThat(Anulaciones.emparejadas(List.of(cargo, anulacion))).isEmpty();
    }

    @Test
    @DisplayName("si los litros solo vienen en uno de los dos, basta con el mismo importe, concepto y dia")
    void litrosEnUnSoloLadoSiEsPar() {
        Operacion cargo = op(12, 6, "53.00", null);
        Operacion anulacion = op(12, 7, "-53.00", "32.94");

        assertThat(Anulaciones.emparejadas(List.of(cargo, anulacion))).containsExactlyInAnyOrder(cargo, anulacion);
    }

    private Operacion op(int hora, int minuto, String importe, String litros) {
        return Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 7, 12, hora, minuto))
                .conceptoUnificado(ConceptoUnificado.DIESEL.name())
                .importeTotal(new BigDecimal(importe))
                .cantidad(litros != null ? new BigDecimal(litros) : null)
                .build();
    }
}
