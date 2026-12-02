package com.tecozam.bills.factura.application;

import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.shared.domain.enums.ConceptoUnificado;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FacturaImportValidatorTest {

    private final FacturaImportValidator validator = new FacturaImportValidator();

    @Test
    void operacionPlausible_noGeneraAvisos() {
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        factura.setTotalFactura(new BigDecimal("74.00"));
        factura.setBaseImponible(new BigDecimal("61.16"));
        factura.setTotalIva(new BigDecimal("12.84"));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL,
                "44.90", "1.648", "74.00"));

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).isEmpty();
    }

    @Test
    void cantidadEnConceptoSinLitrosReales_generaAviso_replicaBugRealDeTienda() {
        // Replica exacta del bug real ya corregido en RepsolFacturaParser: una
        // linea de TIENDA (61,96 61,96 en el PDF) donde el importe se leia
        // dos veces y la primera ocurrencia se guardaba como "cantidad".
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.OTROS,
                "61.96", null, "61.96"));

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).anyMatch(a -> a.contains("no deberia tener litros"));
    }

    @Test
    void precioPorLitroFueraDeRango_generaAviso() {
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        // precio/litro de 12,02€ — imposible para diesel, tipico de un
        // importe de tienda leido en la columna de precio.
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL,
                "1", "12.02", "12.02"));

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).anyMatch(a -> a.contains("precio/litro"));
    }

    @Test
    void cantidadRepostajeAbsurdamenteAlta_generaAviso() {
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        // Mismo patron real del bug: importe de tienda (61,96) guardado como
        // si fueran 61,96 litros en un repostaje.
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL,
                "619.60", "1.648", "1020.68"));

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).anyMatch(a -> a.contains("repostaje"));
    }

    @Test
    void importeNoCuadraConCantidadPorPrecio_generaAviso() {
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL,
                "44.90", "1.648", "500.00"));

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).anyMatch(a -> a.contains("no cuadra"));
    }

    @Test
    void moeveDescuentoAlmacenadoEnNegativo_noGeneraAvisoFalsoDeNoCuadra() {
        // Bug real (Moeve, modo regex): dtoTotal viene del extracto ya con el
        // signo negativo (p. ej. "-7,023"), a diferencia de Repsol que lo
        // guarda en positivo. El validador restaba dtoTotal asumiendo signo
        // positivo (convencion de Repsol) y, al restar un negativo, SUMABA el
        // descuento en vez de aplicarlo — disparando un aviso falso en casi
        // toda la factura. Caso real: tarjeta 708011008022414419, operacion
        // DIESEL del 2026-09-01: 36,20 x 1,858 - 7,023 = 60,25 (cuadra con el
        // importe real 60,24); el bug calculaba 36,20 x 1,858 + 7,023 = 74,30.
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30));
        TarjetaResumen tr = tarjetaResumen(factura, "708011008022414419");
        Operacion op = Operacion.builder()
                .tarjetaResumen(tr)
                .factura(factura)
                .fechaHora(LocalDateTime.of(2026, 9, 1, 14, 44))
                .conceptoUnificado(ConceptoUnificado.DIESEL.name())
                .cantidad(new BigDecimal("36.20"))
                .precioUnitario(new BigDecimal("1.858"))
                .dtoTotal(new BigDecimal("-7.023"))
                .importeTotal(new BigDecimal("60.24"))
                .build();
        tr.getOperaciones().add(op);

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).noneMatch(a -> a.contains("no cuadra"));
    }

    @Test
    void moeveSinDescuentoRealConImporteRepetidoComoDtoTotal_noGeneraAvisoFalso() {
        // Bug real (Moeve, modo regex): cuando una operacion NO tiene
        // descuento, el extracto repite el mismo importe en vez de imprimir
        // una columna de descuento real. El parser, que identifica dtoTotal
        // solo contando posiciones desde el final (sin verificar que sea un
        // descuento real), confundia ese importe repetido con un descuento
        // -- casi cancelando el calculo entero y disparando diferencias de
        // cientos de miles por ciento. Caso real: tarjeta 708011008022420119,
        // operacion DIESEL del 2026-09-05: 21,94 x 1,759 = 38,59 (coincide ya
        // con el importe real sin tocar dtoTotal); el bug restaba el
        // "dtoTotal" repetido (38,59) dejando un calculado de ~0,00.
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30));
        TarjetaResumen tr = tarjetaResumen(factura, "708011008022420119");
        Operacion op = Operacion.builder()
                .tarjetaResumen(tr)
                .factura(factura)
                .fechaHora(LocalDateTime.of(2026, 9, 5, 7, 24))
                .conceptoUnificado(ConceptoUnificado.DIESEL.name())
                .cantidad(new BigDecimal("21.94"))
                .precioUnitario(new BigDecimal("1.759"))
                .dtoTotal(new BigDecimal("38.59"))
                .importeTotal(new BigDecimal("38.59"))
                .build();
        tr.getOperaciones().add(op);

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).noneMatch(a -> a.contains("no cuadra"));
    }

    @Test
    void fechaFueraDelPeriodoDeFactura_generaAviso() {
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 1, 1, 10, 0), ConceptoUnificado.DIESEL,
                "44.90", "1.648", "74.00"));

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).anyMatch(a -> a.contains("fuera del periodo"));
    }

    @Test
    void descuentoNegativo_noGeneraAvisoDeSigno() {
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        Operacion descuento = operacion(tr, factura,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DESCUENTO,
                null, null, "-5.00");
        tr.getOperaciones().add(descuento);

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).noneMatch(a -> a.contains("importe negativo"));
    }

    @Test
    void anulacionDeUnCargoDeLaMismaTarjeta_noGeneraAvisos_replicaFacturaRealA260737025() {
        // Repsol incluye en la factura las anulaciones: cargo, anulacion
        // (mismos litros, importe en negativo) y, a veces, el cargo bueno.
        // Tarjeta ...3556, 12/07/2026.
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(factura, "7078833651673556");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 12, 12, 6), ConceptoUnificado.DIESEL, "32.94", "1.609", "53.00"));
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 12, 12, 7), ConceptoUnificado.DIESEL, "32.94", "1.609", "-53.00"));
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 12, 12, 8), ConceptoUnificado.DIESEL, "32.94", "1.609", "53.00"));

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).noneMatch(a -> a.contains("importe negativo") || a.contains("no cuadra con cantidad"));
    }

    @Test
    void importeNegativoSinCargoQueAnularEnLaMismaTarjeta_sigueGenerandoAvisos() {
        // El cargo de 53,00 esta en OTRA tarjeta: no es una anulacion de esta.
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen otra = tarjetaResumen(factura, "1111");
        otra.getOperaciones().add(operacion(otra, factura,
                LocalDateTime.of(2026, 7, 12, 12, 6), ConceptoUnificado.DIESEL, "32.94", "1.609", "53.00"));
        TarjetaResumen tr = tarjetaResumen(factura, "2222");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 12, 12, 7), ConceptoUnificado.DIESEL, "32.94", "1.609", "-53.00"));

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).anyMatch(a -> a.contains("importe negativo"));
        assertThat(avisos).anyMatch(a -> a.contains("no cuadra con cantidad"));
    }

    @Test
    void importeNegativoConCargoDelMismoImportePeroOtrosLitros_sigueGenerandoAviso() {
        // Mismo importe por casualidad, pero no es el mismo repostaje: no es su anulacion
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(factura, "7078833651673556");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 12, 12, 6), ConceptoUnificado.DIESEL, "30.00", "1.767", "53.00"));
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 12, 12, 7), ConceptoUnificado.DIESEL, "32.94", "1.609", "-53.00"));

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).anyMatch(a -> a.contains("importe negativo"));
    }

    @Test
    void totalFacturaCuadraConSumaDeOperaciones_noGeneraAviso() {
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        factura.setTotalFactura(new BigDecimal("74.00"));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL,
                "44.90", "1.648", "74.00"));

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).noneMatch(a -> a.contains("Total de factura"));
    }

    @Test
    void totalFacturaNoCuadraConSumaDeOperaciones_generaAviso_replicaLlmSeSaltaOperacion() {
        // Escenario del modo LLM (ver odd/tasks/import-llm-switch.md): el
        // total impreso en la cabecera es 200,00€ pero solo se extrajo una
        // operacion de 74,00€ — indica que el LLM se salto o no vio el resto.
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        factura.setTotalFactura(new BigDecimal("200.00"));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL,
                "44.90", "1.648", "74.00"));

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).anyMatch(a -> a.contains("Total de factura"));
    }

    @Test
    void cuadraConTotal_sumaDentroDeLaTolerancia_true_yFueraDeElla_false() {
        Factura cuadra = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        cuadra.setTotalFactura(new BigDecimal("74.50"));
        TarjetaResumen tr = tarjetaResumen(cuadra, "1234");
        tr.getOperaciones().add(operacion(tr, cuadra,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL, "44.90", "1.648", "74.00"));
        // Factura real A260737025 leida por la IA: 421,93 de 40.021,51
        Factura incompleta = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        incompleta.setTotalFactura(new BigDecimal("40021.51"));
        TarjetaResumen tr2 = tarjetaResumen(incompleta, "1234");
        tr2.getOperaciones().add(operacion(tr2, incompleta,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL, "44.90", "1.648", "421.93"));

        assertThat(validator.cuadraConTotal(cuadra)).isTrue();
        assertThat(validator.cuadraConTotal(incompleta)).isFalse();
    }

    @Test
    void cuadraConTotal_sinTotalOSinOperaciones_false() {
        Factura sinTotal = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(sinTotal, "1234");
        tr.getOperaciones().add(operacion(tr, sinTotal,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL, "44.90", "1.648", "74.00"));
        Factura sinOperaciones = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        sinOperaciones.setTotalFactura(new BigDecimal("74.00"));

        assertThat(validator.cuadraConTotal(sinTotal)).isFalse();
        assertThat(validator.cuadraConTotal(sinOperaciones)).isFalse();
    }

    @Test
    void totalFacturaNula_generaAvisoDeRevisionManual() {
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL,
                "44.90", "1.648", "74.00"));
        // factura.totalFactura queda null (parser no lo pudo extraer)

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).anyMatch(a -> a.contains("No se pudo extraer el total de la factura"));
    }

    @Test
    void baseImponibleNula_generaAvisoDeRevisionManual() {
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL,
                "44.90", "1.648", "74.00"));
        // factura.baseImponible queda null (parser no lo pudo extraer)

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).anyMatch(a -> a.contains("No se pudo extraer la base imponible"));
    }

    @Test
    void totalIvaNulo_generaAvisoDeRevisionManual() {
        Factura factura = facturaConPeriodo(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        TarjetaResumen tr = tarjetaResumen(factura, "1234");
        tr.getOperaciones().add(operacion(tr, factura,
                LocalDateTime.of(2026, 7, 15, 10, 0), ConceptoUnificado.DIESEL,
                "44.90", "1.648", "74.00"));
        // factura.totalIva queda null (parser no lo pudo extraer)

        List<String> avisos = validator.validar(factura);

        assertThat(avisos).anyMatch(a -> a.contains("No se pudo extraer el IVA"));
    }

    // ─── Helpers ──────────────────────────────────────────────────────────

    private Factura facturaConPeriodo(LocalDate desde, LocalDate hasta) {
        Factura factura = Factura.builder()
                .periodoDesde(desde)
                .periodoHasta(hasta)
                .build();
        return factura;
    }

    private TarjetaResumen tarjetaResumen(Factura factura, String numTarjeta) {
        TarjetaResumen tr = TarjetaResumen.builder()
                .factura(factura)
                .numTarjeta(numTarjeta)
                .build();
        factura.getTarjetaResumenes().add(tr);
        return tr;
    }

    private Operacion operacion(TarjetaResumen tr, Factura factura, LocalDateTime fecha,
            ConceptoUnificado concepto, String cantidad, String precioUnitario, String importeTotal) {
        return Operacion.builder()
                .tarjetaResumen(tr)
                .factura(factura)
                .fechaHora(fecha)
                .conceptoUnificado(concepto.name())
                .cantidad(cantidad != null ? new BigDecimal(cantidad) : null)
                .precioUnitario(precioUnitario != null ? new BigDecimal(precioUnitario) : null)
                .importeTotal(new BigDecimal(importeTotal))
                .build();
    }
}
