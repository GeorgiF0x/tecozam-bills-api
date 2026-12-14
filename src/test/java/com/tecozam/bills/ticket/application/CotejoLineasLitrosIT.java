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
import jakarta.persistence.EntityManager;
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
    @Autowired private EntityManager em;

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

    @Test
    @DisplayName("S2: un ticket de AdBlue de 20,00 L (con una línea, o sin líneas y con el producto) sin operación en su tarjeta no se vincula por litros al gasóleo de 20,00 L de otra tarjeta")
    void adBluePorLitros_noSaltaAGasoleoAjeno() {
        LocalDateTime f = LocalDateTime.of(2034, 8, 10, 9, 0);
        operacion(resumen(tarjeta("4444")), f, "DIESEL", "20.00", "36.00", "36.00", null);
        Ticket conLinea = ticket(tarjeta("5555"), f, "16.00", "20.00");
        conLinea.getLineas().add(TicketLinea.builder().ticket(conLinea).fechaHora(f).producto("ADBLUE")
                .litros(new BigDecimal("20.00")).importeTotal(new BigDecimal("16.00")).build());
        Ticket sinLineas = ticket(tarjeta("5556"), f, "16.00", "20.00");
        sinLineas.setProducto("AD BLUE");
        ticketRepository.save(conLinea);
        ticketRepository.save(sinLineas);

        ticketService.cotejarPendientes();

        // Por id: el toString de Operacion entra en bucle con su factura
        assertThat(conLinea.getOperacionCotejada() == null ? null : conLinea.getOperacionCotejada().getId())
                .as("%s %s", conLinea.getTipoIncidencia(), conLinea.getObservaciones()).isNull();
        assertThat(sinLineas.getOperacionCotejada() == null ? null : sinLineas.getOperacionCotejada().getId())
                .as("%s %s", sinLineas.getTipoIncidencia(), sinLineas.getObservaciones()).isNull();
    }

    @Test
    @DisplayName("S2: el TARJETA_DISTINTA automático conserva la operación mientras nadie la reclame por su tarjeta (ni otro ticket por litros), y la suelta cuando el dueño sube su ticket en una pasada posterior")
    void duenoEnPasadaPosterior_ganaLaSuya() {
        LocalDateTime f = LocalDateTime.of(2034, 9, 10, 9, 0);
        Tarjeta duena = tarjeta("4141");
        Operacion op = operacion(resumen(duena), f, "DIESEL", "45.00", "81.41", "81.41", null);
        Ticket otro = ticketRepository.save(ticket(tarjeta("9616"), f, "81.41", "45.00"));
        pasada();
        assertThat(recargar(otro).getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");

        Ticket tercero = ticketRepository.save(ticket(tarjeta("7777"), f.plusMinutes(10), "81.41", "45.00"));
        pasada();
        assertThat(recargar(otro).getOperacionCotejada().getId()).isEqualTo(op.getId());
        assertThat(recargar(otro).getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");
        assertThat(recargar(tercero).getOperacionCotejada()).isNull();

        Ticket suyo = ticketRepository.save(ticket(duena, f.plusMinutes(5), "81.41", "45.00"));
        pasada();

        suyo = recargar(suyo);
        otro = recargar(otro);
        assertThat(suyo.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(suyo.getOperacionCotejada().getId()).isEqualTo(op.getId());
        assertThat(otro.getOperacionCotejada()).isNull();
        assertThat(otro.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(otro.getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");
    }

    @Test
    @DisplayName("S5: un enlace de línea hecho a mano (vincular con lineaId) en un ticket de 3 líneas que sigue en INCIDENCIA automática no lo borra el siguiente «Re-cotejar»")
    void enlaceManualDeLinea_sobreviveAlRecotejo() {
        LocalDateTime f = LocalDateTime.of(2034, 10, 10, 12, 0);
        Tarjeta tarjeta = tarjeta("7005");
        Operacion diesel = operacion(resumen(tarjeta), f, "DIESEL", "37.52", "69.75", "69.75", null);
        // El AdBlue lo cobró otra tarjeta y la tienda no está en la factura: el cotejo no los encuentra
        Operacion adblueDeOtra = operacion(resumen(tarjeta("7006")), f, "ADBLUE", "10.00", "18.00", "18.00", null);
        Ticket ticket = ticketDeGasoleoYAdBlue(tarjeta, f);
        ticket.getLineas().add(TicketLinea.builder().ticket(ticket).fechaHora(f).producto("BOCADILLO")
                .importeTotal(new BigDecimal("4.50")).build());
        ticket.setImporteTotal(new BigDecimal("92.25"));
        ticket = ticketRepository.save(ticket);
        pasada();
        ticket = recargar(ticket);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");

        ticketService.vincularOperacion(ticket.getId(), adblueDeOtra.getId(), ticket.getLineas().get(1).getId());
        pasada();

        ticket = recargar(ticket);
        assertThat(ticket.getLineas())
                .extracting(l -> l.getOperacionCotejada() == null ? null : l.getOperacionCotejada().getId())
                .containsExactly(diesel.getId(), adblueDeOtra.getId(), null);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getObservaciones()).contains("Línea 3").doesNotContain("Línea 2");
    }

    @Test
    @DisplayName("A1, como en la v1.0.23: dos fotos de una compra (20 L / 35,00 + 10 L / 17,50) contra UNA operación de 30 L / 52,50 → COTEJADO con todas las líneas en ella; con dos operaciones de 52,50, con la misma línea repetida o con el caso real de 87,75 contra una sola de 61,12, sigue por líneas")
    void variasLineas_unaOperacionDelTotal() {
        LocalDateTime f = LocalDateTime.of(2034, 12, 10, 9, 0);
        Tarjeta k1 = tarjeta("7007");
        Operacion total = operacion(resumen(k1), f, "DIESEL", "30.00", "52.50", "52.50", null);
        Ticket partes = ticketRepository.save(ticketDeGasoleo(k1, f, "20.00", "35.00", "10.00", "17.50"));

        LocalDateTime g = LocalDateTime.of(2034, 12, 12, 9, 0);
        Tarjeta k2 = tarjeta("7008");
        operacion(resumen(k2), g, "DIESEL", "45.00", "81.41", "81.41", null);
        Ticket repetida = ticketRepository.save(ticketDeGasoleo(k2, g, "45.00", "81.41", "45.00", "81.41"));

        LocalDateTime h = LocalDateTime.of(2034, 12, 14, 9, 0);
        Tarjeta k3 = tarjeta("7009");
        Operacion de6112 = operacion(resumen(k3), h, "DIESEL", "37.52", "61.12", "61.12", null);
        Ticket caso8775 = ticketRepository.save(ticketDeGasoleoYAdBlue(k3, h));

        LocalDateTime i = LocalDateTime.of(2034, 12, 16, 9, 0);
        Tarjeta k4 = tarjeta("7010");
        TarjetaResumen r4 = resumen(k4);
        operacion(r4, i, "DIESEL", "30.00", "52.50", "52.50", null);
        operacion(r4, i.plusMinutes(30), "DIESEL", "30.00", "52.50", "52.50", null);
        Ticket dosQueCuadran = ticketRepository.save(ticketDeGasoleo(k4, i, "20.00", "35.00", "10.00", "17.50"));

        ticketService.cotejarPendientes();

        assertThat(partes.getEstadoCotejo()).as(partes.getObservaciones()).isEqualTo("COTEJADO");
        assertThat(partes.getOperacionCotejada()).isEqualTo(total);
        assertThat(partes.getLineas()).extracting(TicketLinea::getOperacionCotejada).containsExactly(total, total);
        assertThat(repetida.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(caso8775.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(caso8775.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
        assertThat(caso8775.getOperacionCotejada()).isEqualTo(de6112);
        assertThat(dosQueCuadran.getEstadoCotejo()).isEqualTo("MULTIPLE");
        assertThat(dosQueCuadran.getOperacionCotejada()).isNull();
    }

    // ── helpers ──

    /** Flush y clear entre pasadas: cada una es una petición distinta, como «Re-cotejar». */
    private void pasada() {
        em.flush();
        em.clear();
        ticketService.cotejarPendientes();
        em.flush();
        em.clear();
    }

    private Ticket recargar(Ticket ticket) {
        return ticketRepository.findById(ticket.getId()).orElseThrow();
    }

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

    /** Ticket de varias fotos de gasóleo: pares litros/importe; agregados como en createOcrValidado. */
    private Ticket ticketDeGasoleo(Tarjeta tarjeta, LocalDateTime f, String... litrosImporte) {
        Ticket t = ticket(tarjeta, f, "0", "0");
        for (int i = 0; i < litrosImporte.length; i += 2) {
            t.getLineas().add(TicketLinea.builder().ticket(t).fechaHora(f).producto("GASOLEO A")
                    .litros(new BigDecimal(litrosImporte[i])).importeTotal(new BigDecimal(litrosImporte[i + 1])).build());
            t.setLitros(t.getLitros().add(new BigDecimal(litrosImporte[i])));
            t.setImporteTotal(t.getImporteTotal().add(new BigDecimal(litrosImporte[i + 1])));
        }
        return t;
    }
}
