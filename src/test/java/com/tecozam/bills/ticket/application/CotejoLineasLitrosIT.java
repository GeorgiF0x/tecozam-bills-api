package com.tecozam.bills.ticket.application;

import com.tecozam.bills.factura.application.FacturaService;
import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.dto.OperacionDTO;
import com.tecozam.bills.factura.infrastructure.persistence.FacturaRepository;
import com.tecozam.bills.factura.infrastructure.persistence.OperacionRepository;
import com.tecozam.bills.factura.infrastructure.persistence.TarjetaResumenRepository;
import com.tecozam.bills.factura.infrastructure.web.OperacionController;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.ticket.domain.Ticket;
import com.tecozam.bills.ticket.domain.TicketLinea;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * v1.0.24 (odd/tasks/v1024-cotejo-lineas-litros.md, S2 y S5) contra el SQL Server real:
 * la exclusividad de las consultas (NOT EXISTS sobre tickets y lineas), el respaldo por
 * litros y la FK de ticket_lineas.operacion_cotejada_id al borrar la factura. Fechas en
 * 2034 y tarjetas unicas para no cruzarse con datos de desarrollo; @Transactional lo deshace.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CotejoLineasLitrosIT {

    @Autowired private TicketService ticketService;
    @Autowired private FacturaService facturaService;
    @Autowired private OperacionController operacionController;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private OperacionRepository operacionRepository;
    @Autowired private FacturaRepository facturaRepository;
    @Autowired private TarjetaResumenRepository tarjetaResumenRepository;
    @Autowired private TarjetaRepository tarjetaRepository;
    @Autowired private ProveedorRepository proveedorRepository;

    private Proveedor proveedor;
    private Factura factura;

    @BeforeEach
    void preparar() {
        proveedor = proveedorRepository.save(Proveedor.builder()
                .codigo("TEST-V1024-" + System.nanoTime()).nombre("Proveedor test v1.0.24").activo(true).build());
        factura = facturaRepository.save(Factura.builder().proveedor(proveedor).numFactura("TEST-V1024").build());
    }

    @Test
    @DisplayName("S2, caso #537: el ticket con la tarjeta acabada en 9616 y la operación en la 4141 (14:50, 45,00 L, importe 81,41 y total 75,11) queda vinculado con TARJETA_DISTINTA")
    void caso537_seVinculaConTarjetaDistinta() {
        LocalDateTime f = LocalDateTime.of(2034, 11, 27, 14, 50);
        Tarjeta elegida = tarjeta("9616");
        Operacion op = operacion(resumen(tarjeta("4141")), f, "DIESEL", "45.00", "81.41", "75.11", "6.30");
        Ticket ticket = ticketRepository.save(ticket(elegida, f, "81.41", "45.00"));

        ticketService.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");
        assertThat(ticket.getOperacionCotejada()).isEqualTo(op);
        assertThat(ticket.getObservaciones()).contains("acabada en 9616").contains("acabada en 4141");
    }

    @Test
    @DisplayName("S2: el respaldo por litros va después: si el dueño de la operación coteja en la misma pasada, se la queda él aunque el otro ticket se haya subido antes")
    void elDuenoDeLaOperacionGanaAlRespaldo() {
        LocalDateTime f = LocalDateTime.of(2034, 3, 5, 9, 0);
        Tarjeta duena = tarjeta("4141");
        Operacion op = operacion(resumen(duena), f, "DIESEL", "45.00", "81.41", "75.11", "6.30");
        Ticket otraTarjeta = ticketRepository.save(ticket(tarjeta("9616"), f, "81.41", "45.00"));
        Ticket suyo = ticketRepository.save(ticket(duena, f, "81.41", "45.00"));

        ticketService.cotejarPendientes();

        assertThat(suyo.getOperacionCotejada()).isEqualTo(op);
        assertThat(suyo.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(otraTarjeta.getOperacionCotejada()).isNull();
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("S5, caso real: 87,75 € con gasóleo 37,52 L / 69,75 € y ECO BLUE 1 u / 18,00 €, y en la factura las dos operaciones de Repsol con la misma referencia y hora → COTEJADO línea a línea, y las dos operaciones quedan usadas y cotejadas en Operaciones")
    void variasLineas_cotejadoPorLinea_operacionesUsadas() {
        LocalDateTime f = LocalDateTime.of(2034, 4, 10, 12, 0);
        Tarjeta tarjeta = tarjeta("7001");
        TarjetaResumen resumen = resumen(tarjeta);
        Operacion diesel = operacion(resumen, f, "DIESEL", "37.52", "69.75", "64.50", "5.25");
        Operacion adblue = operacion(resumen, f, "ADBLUE", "1.00", "18.00", "18.00", null);
        Ticket ticket = ticketRepository.save(ticketDeGasoleoYAdBlue(tarjeta, f));
        Ticket otro = ticketRepository.save(ticket(tarjeta, f, "18.00", null));

        ticketService.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getLineas()).extracting(TicketLinea::getOperacionCotejada).containsExactly(diesel, adblue);
        assertThat(ticket.getOperacionCotejada()).isEqualTo(diesel);
        // Exclusividad: el otro ticket de 18,00 € de la misma tarjeta y hora no se queda el AdBlue
        assertThat(otro.getOperacionCotejada()).isNull();
        assertThatThrownBy(() -> ticketService.vincularOperacion(otro.getId(), adblue.getId(), null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("ya está vinculada a otro ticket");
        assertThat(operacionRepository.findIdsCotejadas()).contains(diesel.getId(), adblue.getId());
        assertThat(operacionRepository.findWithFiltersEager(null, null, null, null, resumen.getNumTarjeta(), null, true,
                null, null, null, null, PageRequest.of(0, 50)).getContent()).isEmpty();
        assertThat(operacionController.findByFactura(factura.getId()))
                .extracting(OperacionDTO::tieneTicketCotejado).containsOnly(true);
    }

    @Test
    @DisplayName("S5: dos tickets iguales de varias líneas en la misma pasada no comparten operaciones (exclusividad por línea antes del commit)")
    void dosTicketsDeVariasLineas_noCompartenOperaciones() {
        LocalDateTime f = LocalDateTime.of(2034, 5, 10, 12, 0);
        Tarjeta tarjeta = tarjeta("7002");
        TarjetaResumen resumen = resumen(tarjeta);
        Operacion diesel = operacion(resumen, f, "DIESEL", "37.52", "69.75", "64.50", "5.25");
        Operacion adblue = operacion(resumen, f, "ADBLUE", "1.00", "18.00", "18.00", null);
        ticketRepository.save(ticketDeGasoleoYAdBlue(tarjeta, f));
        ticketRepository.save(ticketDeGasoleoYAdBlue(tarjeta, f.plusMinutes(1)));

        ticketService.cotejarPendientes();

        assertThat(ticketRepository.findByOperacionCotejadaIdActivos(diesel.getId())).hasSize(1);
        assertThat(ticketRepository.findByOperacionCotejadaIdActivos(adblue.getId())).hasSize(1);
    }

    @Test
    @DisplayName("S5: la incidencia de precio antigua de un ticket de varias líneas, enlazado entero a la operación del gasóleo, se re-coteja por líneas y vuelve a elegir su propia operación")
    void incidenciaAntiguaDeVariasLineas_seRecotejaConSuPropiaOperacion() {
        LocalDateTime f = LocalDateTime.of(2034, 6, 10, 12, 0);
        Tarjeta tarjeta = tarjeta("7003");
        TarjetaResumen resumen = resumen(tarjeta);
        Operacion diesel = operacion(resumen, f, "DIESEL", "37.52", "69.75", "64.50", "5.25");
        Operacion adblue = operacion(resumen, f, "ADBLUE", "1.00", "18.00", "18.00", null);
        Ticket antiguo = ticketDeGasoleoYAdBlue(tarjeta, f);
        antiguo.setEstadoCotejo("INCIDENCIA");
        antiguo.setTipoIncidencia("PRECIO_NO_CONCUERDA");
        antiguo.setObservaciones("Auto-detectado: Importe ticket: 87,75€ vs operación: 64,50€ (diferencia >5%)");
        antiguo.setOperacionCotejada(diesel);
        Ticket ticket = ticketRepository.saveAndFlush(antiguo);

        ticketService.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getTipoIncidencia()).isNull();
        assertThat(ticket.getLineas()).extracting(TicketLinea::getOperacionCotejada).containsExactly(diesel, adblue);
    }

    @Test
    @DisplayName("S5: borrar la factura quita los enlaces de línea (la FK no lo impide) y el ticket vuelve a PENDIENTE")
    void borrarLaFactura_quitaLosEnlacesDeLinea() {
        LocalDateTime f = LocalDateTime.of(2034, 7, 10, 12, 0);
        Tarjeta tarjeta = tarjeta("7004");
        TarjetaResumen resumen = resumen(tarjeta);
        operacion(resumen, f, "DIESEL", "37.52", "69.75", "64.50", "5.25");
        operacion(resumen, f, "ADBLUE", "1.00", "18.00", "18.00", null);
        Ticket ticket = ticketRepository.save(ticketDeGasoleoYAdBlue(tarjeta, f));
        ticketService.cotejarPendientes();
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        ticketRepository.flush();

        facturaService.eliminar(factura.getId());
        facturaRepository.flush();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(ticket.getOperacionCotejada()).isNull();
        assertThat(ticket.getLineas()).extracting(TicketLinea::getOperacionCotejada).containsOnlyNulls();
    }

    // ── helpers ──

    private Tarjeta tarjeta(String ultimos4) {
        String numero = "70788" + String.format("%07d", System.nanoTime() % 10_000_000L) + ultimos4;
        return tarjetaRepository.save(Tarjeta.builder().numeroTarjeta(numero).alias("TARJETA TEST V1024")
                .proveedor(proveedor).build());
    }

    /** Tambien en las colecciones en memoria: borrar la factura las recorre en cascada. */
    private TarjetaResumen resumen(Tarjeta tarjeta) {
        TarjetaResumen resumen = tarjetaResumenRepository.save(TarjetaResumen.builder()
                .factura(factura).numTarjeta(tarjeta.getNumeroTarjeta()).tarjeta(tarjeta).build());
        factura.getTarjetaResumenes().add(resumen);
        return resumen;
    }

    private Operacion operacion(TarjetaResumen resumen, LocalDateTime f, String concepto, String litros,
                                String importe, String importeTotal, String dto) {
        Operacion op = operacionRepository.save(Operacion.builder()
                .tarjetaResumen(resumen).factura(factura).referencia("1214713").establecimiento("E.S. TEST V1024")
                .conceptoUnificado(concepto).fechaHora(f).cantidad(new BigDecimal(litros))
                .importe(new BigDecimal(importe)).importeTotal(new BigDecimal(importeTotal))
                .dtoTotal(dto == null ? null : new BigDecimal(dto)).build());
        resumen.getOperaciones().add(op);
        return op;
    }

    private Ticket ticket(Tarjeta tarjeta, LocalDateTime f, String importe, String litros) {
        return Ticket.builder().origen("MANUAL").estacion("E.S. TEST V1024").estadoCotejo("PENDIENTE")
                .tarjeta(tarjeta).fechaHora(f).importeTotal(new BigDecimal(importe))
                .litros(litros == null ? null : new BigDecimal(litros)).build();
    }

    private Ticket ticketDeGasoleoYAdBlue(Tarjeta tarjeta, LocalDateTime f) {
        Ticket t = ticket(tarjeta, f, "87.75", "38.52");
        t.getLineas().addAll(List.of(
                TicketLinea.builder().ticket(t).fechaHora(f).producto("GASOLEO A").litros(new BigDecimal("37.52"))
                        .precioLitro(new BigDecimal("1.859")).importeTotal(new BigDecimal("69.75")).build(),
                TicketLinea.builder().ticket(t).fechaHora(f).producto("ECO BLUE").litros(new BigDecimal("1.00"))
                        .precioLitro(new BigDecimal("18.000")).importeTotal(new BigDecimal("18.00")).build()));
        return t;
    }
}
