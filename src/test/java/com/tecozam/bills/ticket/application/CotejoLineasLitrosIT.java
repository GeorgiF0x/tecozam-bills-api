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
        // Su tarjeta no tiene cargos posteriores: su factura aun no esta (v1.0.26, S13)
        assertThat(otro.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(otro.getTipoIncidencia()).isNull();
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

    @Test
    @DisplayName("S5: gasóleo 340,00 + AdBlue 15,00 = 355,00 y en su tarjeta solo el gasóleo: la línea del AdBlue no se da por cotejada con el gasóleo y el ticket queda en INCIDENCIA")
    void respaldoDelTotal_noSeTragaUnaLineaSinOperacion() {
        LocalDateTime f = LocalDateTime.of(2035, 1, 10, 9, 0);
        Tarjeta tarjeta = tarjeta("5101");
        operacion(resumen(tarjeta), f, "DIESEL", "200.00", "340.00", "340.00", null);
        Ticket ticket = ticketRepository.save(conLineas(tarjeta, f,
                linea(f, "GASOLEO A", "200.00", "340.00"), linea(f, "ECO BLUE", "1", "15.00")));
        pasada();
        ticket = recargar(ticket);
        assertThat(ticket.getLineas().get(1).getOperacionCotejada() == null ? null
                : ticket.getLineas().get(1).getOperacionCotejada().getId())
                .as("%s %s", ticket.getEstadoCotejo(), ticket.getObservaciones()).isNull();
        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getObservaciones()).contains("Línea 2 (ECO BLUE)");
    }

    @Test
    @DisplayName("S5: gasóleo 80,00 + tienda 4,00 y solo el gasóleo en la factura: INCIDENCIA por la línea de la tienda, no COTEJADO")
    void respaldoDelTotal_tiendaPagadaAparte() {
        LocalDateTime f = LocalDateTime.of(2035, 1, 20, 9, 0);
        Tarjeta tarjeta = tarjeta("5102");
        operacion(resumen(tarjeta), f, "DIESEL", "44.44", "80.00", "80.00", null);
        Ticket ticket = ticketRepository.save(conLineas(tarjeta, f,
                linea(f, "GASOLEO A", "44.44", "80.00"), linea(f, "BOCADILLO", null, "4.00")));
        pasada();
        ticket = recargar(ticket);
        assertThat(ticket.getEstadoCotejo()).as("%s", ticket.getObservaciones()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getObservaciones()).contains("Línea 2 (BOCADILLO)");
    }

    @Test
    @DisplayName("A1, exclusividad: la operación por el total ya cotejada a otro ticket no la coge el de varias fotos")
    void respaldoDelTotal_exclusividad() {
        LocalDateTime f = LocalDateTime.of(2035, 2, 1, 9, 0);
        Tarjeta tarjeta = tarjeta("5103");
        Operacion total = operacion(resumen(tarjeta), f, "DIESEL", "30.00", "52.50", "52.50", null);
        Ticket uno = ticketRepository.save(ticketDeUnaLinea(tarjeta, f, "52.50", "30.00", "GASOLEO A"));
        pasada();
        assertThat(recargar(uno).getOperacionCotejada().getId()).isEqualTo(total.getId());
        Ticket fotos = ticketRepository.save(conLineas(tarjeta, f.plusMinutes(2),
                linea(f, "GASOLEO A", "20.00", "35.00"), linea(f, "GASOLEO A", "10.00", "17.50")));
        pasada();
        assertThat(ticketRepository.findByOperacionCotejadaIdActivos(total.getId()))
                .extracting(Ticket::getId).containsExactly(uno.getId());
        assertThat(recargar(uno).getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(recargar(fotos).getOperacionCotejada()).isNull();
    }

    @Test
    @DisplayName("S2 + S5: un TARJETA_DISTINTA de 3 líneas con una línea vinculada a mano no pierde ese enlace al re-cotejarse, y recupera por litros la del gasóleo")
    void tarjetaDistintaDeTresLineas_conservaElEnlaceManual() {
        LocalDateTime f = LocalDateTime.of(2035, 3, 1, 9, 0);
        TarjetaResumen r = resumen(tarjeta("4141"));
        Operacion diesel = operacion(r, f, "DIESEL", "45.00", "81.41", "81.41", null);
        Operacion adblue = operacion(r, f, "ADBLUE", "10.00", "18.00", "18.00", null);
        Ticket ticket = ticketRepository.save(conLineas(tarjeta("9616"), f, linea(f, "GASOLEO A", "45.00", "81.41"),
                linea(f, "ECO BLUE", "1", "18.00"), linea(f, "BOCADILLO", null, "4.50")));
        pasada();
        ticket = recargar(ticket);
        assertThat(ticket.getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");
        assertThat(ticket.getLineas().get(0).getOperacionCotejada().getId()).isEqualTo(diesel.getId());

        ticketService.vincularOperacion(ticket.getId(), adblue.getId(), ticket.getLineas().get(1).getId());
        pasada();

        ticket = recargar(ticket);
        assertThat(ticket.getLineas())
                .extracting(l -> l.getOperacionCotejada() == null ? null : l.getOperacionCotejada().getId())
                .as("%s/%s %s", ticket.getEstadoCotejo(), ticket.getTipoIncidencia(), ticket.getObservaciones())
                .containsExactly(diesel.getId(), adblue.getId(), null);
        assertThat(ticket.getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");
    }

    @Test
    @DisplayName("S2: dos TARJETA_DISTINTA soltados en la misma pasada no se roban la operación: el que pierde la suya (la reclama su dueña) no coge la del otro")
    void dosTarjetasDistintasSoltadas_noSeRoban() {
        LocalDateTime f = LocalDateTime.of(2035, 4, 1, 9, 0);
        Tarjeta duenaX = tarjeta("6101");
        Operacion x = operacion(resumen(duenaX), f, "DIESEL", "45.00", "81.00", "81.00", null);
        Operacion y = operacion(resumen(tarjeta("6102")), f.plusMinutes(20), "DIESEL", "45.01", "81.02", "81.02", null);
        Ticket td1 = ticketRepository.save(tarjetaDistinta(tarjeta("6103"), f, x));
        Ticket td2 = ticketRepository.save(tarjetaDistinta(tarjeta("6104"), f.plusMinutes(20), y));
        Ticket duena = ticketRepository.save(ticketDeUnaLinea(duenaX, f, "81.00", "45.00", "GASOLEO A"));
        pasada();
        assertThat(recargar(duena).getOperacionCotejada().getId()).isEqualTo(x.getId());
        Ticket r1 = recargar(td1);
        Ticket r2 = recargar(td2);
        assertThat(r2.getOperacionCotejada() == null ? null : r2.getOperacionCotejada().getId())
                .as("td1 op=%s, td2 %s", r1.getOperacionCotejada() == null ? null : r1.getOperacionCotejada().getId(),
                        r2.getTipoIncidencia())
                .isEqualTo(y.getId());
        assertThat(r1.getOperacionCotejada()).isNull();
    }

    @Test
    @DisplayName("Lo cotejado a mano no se toca: un ticket de varias líneas vinculado a mano y un TARJETA_DISTINTA resuelto siguen igual aunque llegue la dueña")
    void cotejadoAManoNoSeToca() {
        LocalDateTime f = LocalDateTime.of(2035, 5, 1, 9, 0);
        Tarjeta tarjeta = tarjeta("7101");
        Operacion diesel = operacion(resumen(tarjeta), f, "DIESEL", "60.00", "99.00", "99.00", null);
        Ticket aMano = ticketRepository.save(conLineas(tarjeta, f.plusHours(5),
                linea(f.plusHours(5), "GASOLEO A", "30.00", "49.50"), linea(f.plusHours(5), "GASOLEO A", "30.00", "49.50")));
        ticketService.vincularOperacion(aMano.getId(), diesel.getId(), null);

        LocalDateTime g = LocalDateTime.of(2035, 5, 10, 9, 0);
        Tarjeta duena = tarjeta("4142");
        Operacion op = operacion(resumen(duena), g, "DIESEL", "45.00", "81.41", "81.41", null);
        Ticket td = ticketRepository.save(ticketDeUnaLinea(tarjeta("9617"), g, "81.41", "45.00", "GASOLEO A"));
        pasada();
        assertThat(recargar(td).getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");
        ticketService.resolverIncidencia(td.getId(), "confirmada");
        ticketRepository.save(ticketDeUnaLinea(duena, g, "81.41", "45.00", "GASOLEO A"));
        pasada();

        Ticket m = recargar(aMano);
        assertThat(m.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(m.getOperacionCotejada().getId()).isEqualTo(diesel.getId());
        Ticket t = recargar(td);
        assertThat(t.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(t.getOperacionCotejada().getId()).isEqualTo(op.getId());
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

    private Ticket ticketDeUnaLinea(Tarjeta tarjeta, LocalDateTime f, String importe, String litros, String producto) {
        Ticket t = ticket(tarjeta, f, importe, litros);
        t.setProducto(producto);
        t.getLineas().add(TicketLinea.builder().ticket(t).fechaHora(f).producto(producto)
                .litros(new BigDecimal(litros)).importeTotal(new BigDecimal(importe)).build());
        return t;
    }

    /** Como lo deja el respaldo por litros: INCIDENCIA automática con la operación de otra tarjeta. */
    private Ticket tarjetaDistinta(Tarjeta tarjeta, LocalDateTime f, Operacion op) {
        Ticket t = ticketDeUnaLinea(tarjeta, f, "81.00", "45.00", "GASOLEO A");
        t.setEstadoCotejo("INCIDENCIA");
        t.setTipoIncidencia("TARJETA_DISTINTA");
        t.setObservaciones("Auto-detectado: Tarjeta distinta: prueba");
        t.setOperacionCotejada(op);
        return t;
    }

    private TicketLinea linea(LocalDateTime f, String producto, String litros, String importe) {
        return TicketLinea.builder().fechaHora(f).producto(producto).litros(litros == null ? null : new BigDecimal(litros))
                .importeTotal(new BigDecimal(importe)).build();
    }

    /** Agregados como en createOcrValidado: importe y litros suman los de las líneas. */
    private Ticket conLineas(Tarjeta tarjeta, LocalDateTime f, TicketLinea... lineas) {
        Ticket t = ticket(tarjeta, f, "0", "0");
        for (TicketLinea l : lineas) {
            l.setTicket(t);
            t.getLineas().add(l);
            t.setImporteTotal(t.getImporteTotal().add(l.getImporteTotal()));
            if (l.getLitros() != null) {
                t.setLitros(t.getLitros().add(l.getLitros()));
            }
        }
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
