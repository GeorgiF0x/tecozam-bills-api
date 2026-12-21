package com.tecozam.bills.ticket.application;

import com.tecozam.bills.ticket.domain.TipoGasto;
import com.tecozam.bills.ticket.dto.LineaOcrDTO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TicketLineaPlausibilidadValidatorTest {

    private final TicketLineaPlausibilidadValidator validator = new TicketLineaPlausibilidadValidator();

    private LineaOcrDTO linea(String estacion, String matricula, BigDecimal litros, BigDecimal precioLitro,
                               BigDecimal importeTotal) {
        return new LineaOcrDTO(0, estacion, LocalDateTime.now(), "GASOLEO", null, matricula, null,
                litros, precioLitro, importeTotal);
    }

    @Test
    void lineaCoherenteNoGeneraAvisos() {
        List<String> avisos = validator.validar(List.of(
                linea("ESTACION A", "1234ABC", new BigDecimal("20.00"), new BigDecimal("1.75"), new BigDecimal("35.00"))),
                TipoGasto.COMBUSTIBLE);

        assertThat(avisos).isEmpty();
    }

    @Test
    void importeQueNoCuadraConLitrosPorPrecioGeneraAviso() {
        List<String> avisos = validator.validar(List.of(
                linea("ESTACION A", "1234ABC", new BigDecimal("20.00"), new BigDecimal("1.75"), new BigDecimal("90.00"))),
                TipoGasto.COMBUSTIBLE);

        assertThat(avisos).anyMatch(a -> a.contains("no cuadra con litros"));
    }

    @Test
    void precioLitroFueraDeRangoGeneraAviso() {
        List<String> avisos = validator.validar(List.of(
                linea("ESTACION A", "1234ABC", new BigDecimal("20.00"), new BigDecimal("9.99"), new BigDecimal("199.80"))),
                TipoGasto.COMBUSTIBLE);

        assertThat(avisos).anyMatch(a -> a.contains("fuera de rango plausible"));
    }

    /** S8 de la v1.0.26: peajes de Bizkaia subidos como combustible (3/11, «63-Usaldebiet», 1,85 €). */
    @Test
    void combustibleSinLitrosNiCarburante_pareceUnPeaje() {
        LineaOcrDTO sinLitros = new LineaOcrDTO(0, "63-Usaldebiet", LocalDateTime.now(), "IBILBIDEA/RECORRIDO",
                null, null, null, null, null, new BigDecimal("1.85"));
        LineaOcrDTO conCeroLitros = new LineaOcrDTO(1, "18-Abadiño", LocalDateTime.now(), null,
                null, null, null, BigDecimal.ZERO, null, new BigDecimal("3.30"));

        assertThat(validator.validar(List.of(sinLitros), TipoGasto.COMBUSTIBLE))
                .containsExactly("Linea 1 (foto 0): sin litros ni carburante, parece un peaje. Si lo es, cámbialo a Peaje.");
        assertThat(validator.validar(List.of(conCeroLitros), TipoGasto.COMBUSTIBLE))
                .containsExactly("Linea 1 (foto 1): sin litros ni carburante, parece un peaje. Si lo es, cámbialo a Peaje.");
    }

    @Test
    void combustibleSinLitrosPeroConGasoleo_noPareceUnPeaje() {
        LineaOcrDTO gasoleoSinLitros = new LineaOcrDTO(0, "ESTACION A", LocalDateTime.now(), "GASOLEO A",
                null, null, null, null, null, new BigDecimal("50.00"));

        assertThat(validator.validar(List.of(gasoleoSinLitros), TipoGasto.COMBUSTIBLE))
                .noneMatch(a -> a.contains("parece un peaje"));
    }

    @Test
    void peajeNoValidaPrecioLitroAunqueSeaCero() {
        List<String> avisos = validator.validar(List.of(
                linea("AP-68 SALIDA 12", null, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("3.30"))),
                TipoGasto.PEAJE);

        assertThat(avisos).isEmpty();
    }

    @Test
    void litrosAbsurdamenteAltosGeneraAviso() {
        List<String> avisos = validator.validar(List.of(
                linea("ESTACION A", "1234ABC", new BigDecimal("900.00"), new BigDecimal("1.75"), new BigDecimal("1575.00"))),
                TipoGasto.COMBUSTIBLE);

        assertThat(avisos).anyMatch(a -> a.contains("inusualmente alto"));
    }

    @Test
    void estacionesDistintasEntreLineasGeneraAviso() {
        List<String> avisos = validator.validar(List.of(
                linea("ESTACION A", "1234ABC", new BigDecimal("20.00"), new BigDecimal("1.75"), new BigDecimal("35.00")),
                linea("ESTACION B", "1234ABC", new BigDecimal("10.00"), new BigDecimal("1.75"), new BigDecimal("17.50"))),
                TipoGasto.COMBUSTIBLE);

        assertThat(avisos).anyMatch(a -> a.contains("estaciones distintas"));
    }

    @Test
    void matriculasDistintasEntreLineasGeneraAviso() {
        List<String> avisos = validator.validar(List.of(
                linea("ESTACION A", "1234ABC", new BigDecimal("20.00"), new BigDecimal("1.75"), new BigDecimal("35.00")),
                linea("ESTACION A", "9999ZZZ", new BigDecimal("10.00"), new BigDecimal("1.75"), new BigDecimal("17.50"))),
                TipoGasto.COMBUSTIBLE);

        assertThat(avisos).anyMatch(a -> a.contains("matriculas distintas"));
    }

    @Test
    void camposNulosNoLanzanExcepcion() {
        List<String> avisos = validator.validar(List.of(
                new LineaOcrDTO(0, null, null, null, null, null, null, null, null, null)),
                TipoGasto.COMBUSTIBLE);

        assertThat(avisos).isEmpty();
    }

    // ── v1.0.24, S4: comprobación de OCR más estricta ──

    private LineaOcrDTO lineaDe(String producto, String litros, String precioLitro, String importe) {
        return new LineaOcrDTO(0, "ESTACION A", LocalDateTime.now(), producto, null, "1234ABC", null,
                new BigDecimal(litros), new BigDecimal(precioLitro), new BigDecimal(importe));
    }

    @Test
    void unDigitoMalLeidoDeUnDosPorCientoAvisa() {
        // 20,00 × 1,750 = 35,00; el OCR leyó 35,70 (2 %): antes pasaba con el 15 %
        assertThat(validator.validar(List.of(lineaDe("GASOLEO", "20.00", "1.750", "35.70")), TipoGasto.COMBUSTIBLE))
                .anyMatch(a -> a.contains("no cuadra con litros"));
    }

    @Test
    void elRedondeoDeCentimosNoAvisa() {
        // 37,52 × 1,859 = 69,7497; y 2,00 × 1,50 = 3,00 frente a 3,08 (2,7 %, pero solo 0,08 €)
        assertThat(validator.validar(List.of(lineaDe("GASOLEO A", "37.52", "1.859", "69.75")), TipoGasto.COMBUSTIBLE))
                .isEmpty();
        assertThat(validator.validar(List.of(lineaDe("GASOLEO A", "2.00", "1.500", "3.08")), TipoGasto.COMBUSTIBLE))
                .isEmpty();
    }

    @Test
    void adBluePorUnidadesNoAvisaDePrecioPorLitro() {
        assertThat(validator.validar(List.of(lineaDe("ECO BLUE", "1.00", "18.00", "18.00")), TipoGasto.COMBUSTIBLE))
                .isEmpty();
        assertThat(validator.validar(List.of(lineaDe("ADBLUE GARRAFA 10L", "2.00", "15.50", "31.00")), TipoGasto.COMBUSTIBLE))
                .isEmpty();
    }
}
