package com.tecozam.bills.ticket.application;

import com.tecozam.bills.admin.application.ConfiguracionImportService;
import com.tecozam.bills.admin.dto.ConfiguracionImportDTO;
import com.tecozam.bills.factura.application.FacturaService;
import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParseResult;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParserFactory;
import com.tecozam.bills.factura.infrastructure.persistence.FacturaRepository;
import com.tecozam.bills.factura.infrastructure.persistence.OperacionRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.shared.infrastructure.storage.FileStorageService;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.ticket.domain.Ticket;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import com.tecozam.bills.viat.domain.Viat;
import com.tecozam.bills.viat.infrastructure.persistence.ViatRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Casos del cotejo de punta a punta contra SQL Server (auditoria final, sondas del
 * verificador independiente). Sin @Transactional: el import hace commit y su cotejo
 * corre de verdad despues. Mismos @MockitoBean que FacturaImportCotejoIT para
 * reutilizar el contexto. Cada test usa su propia fecha para no cruzarse con los demas;
 * lo que crea se borra al final.
 */
@SpringBootTest
@ActiveProfiles("test")
class CotejoCasosIT {

    private static final String PRECIO_ANTIGUO =
            "Auto-detectado: Importe ticket: 78.18 vs operación: 72.57 (diferencia >5%)";

    @Autowired private FacturaService facturaService;
    @Autowired private TicketService ticketService;
    @Autowired private FacturaRepository facturaRepository;
    @Autowired private OperacionRepository operacionRepository;
    @Autowired private ProveedorRepository proveedorRepository;
    @Autowired private TarjetaRepository tarjetaRepository;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private ViatRepository viatRepository;

    @MockitoBean private FacturaParserFactory parserFactory;
    @MockitoBean private ConfiguracionImportService configuracionImportService;
    @MockitoBean private FileStorageService fileStorageService;

    private Proveedor repsol;
    private final List<Long> tickets = new ArrayList<>();
    private final List<Long> facturas = new ArrayList<>();
    private final List<String> numerosTarjeta = new ArrayList<>();
    private final List<Long> viats = new ArrayList<>();

    @BeforeEach
    void preparar() {
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(false, null, null));
        repsol = proveedorRepository.findByCodigo("REPSOL").orElseThrow();
    }

    @AfterEach
    void limpiar() {
        tickets.forEach(ticketRepository::deleteById);
        facturas.forEach(facturaRepository::deleteById);
        viats.forEach(viatRepository::deleteById);
        numerosTarjeta.forEach(n -> tarjetaRepository.findByNumeroTarjeta(n).ifPresent(tarjetaRepository::delete));
    }

    // ── La observacion que escribe una persona ──

    @Test
    @DisplayName("la observación de la persona sobrevive al cotejo: queda debajo del motivo de OPERACION_NO_EXISTE y, al llegar la factura, el ticket se coteja y conserva solo su texto")
    void observacionHumanaSobreviveAlCotejo() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 1, 10, 9, 0);
        Ticket t = ticket(f, "41.11", null, "PENDIENTE", "vehículo prestado");
        importar(null, op(f.plusDays(3), "9.99", null, null)); // la factura de esas fechas ya esta importada

        ticketService.cotejarPendientes();

        Ticket incidencia = recargar(t);
        assertThat(incidencia.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(incidencia.getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");
        assertThat(incidencia.getObservaciones())
                .isEqualTo("Auto-detectado: no se encontró operación coincidente en ±24h\nvehículo prestado");

        importar(null, op(f.plusMinutes(1), "41.11", null, null));

        Ticket cotejado = recargar(t);
        assertThat(cotejado.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(cotejado.getTipoIncidencia()).isNull();
        assertThat(cotejado.getObservaciones()).isEqualTo("vehículo prestado");
    }

    // ── v1.0.26, S9: peajes cuya factura de peajes aun no se ha importado ──

    @Test
    @DisplayName("un peaje sin ningún peaje posterior de su tarjeta (falta su factura de peajes) sigue PENDIENTE, sin «Operación no existe», y casa al llegar la factura")
    void peajeSinFacturaDePeajes_siguePendienteYCasaAlLlegar() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 1, 20, 10, 29);
        String numero = numeroNuevo();
        Tarjeta tarjeta = tarjetaRepository.save(Tarjeta.builder().numeroTarjeta(numero).proveedor(repsol).build());
        importar(numero, op(f.plusDays(4), "64.16", null, "41.15")); // su gasóleo sí está importado
        Ticket t = peaje(f, "2.45", tarjeta);

        ticketService.cotejarPendientes();

        Ticket pendiente = recargar(t);
        assertThat(pendiente.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(pendiente.getTipoIncidencia()).isNull();
        assertThat(pendiente.getObservaciones()).isNull();

        importar(numero, peajeOp(f.plusMinutes(3), "2.45"));

        assertThat(recargar(t).getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    @Test
    @DisplayName("un peaje cuya tarjeta ya tiene peajes posteriores importados y no aparece abre «Operación no existe» explicando la factura de peajes y el Vía-T")
    void peajeConPeajesPosteriores_abreIncidenciaConTextoDePeaje() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 1, 22, 10, 29);
        String numero = numeroNuevo();
        Tarjeta tarjeta = tarjetaRepository.save(Tarjeta.builder().numeroTarjeta(numero).proveedor(repsol).build());
        importar(numero, peajeOp(f.plusDays(3), "6.85"));
        Ticket t = peaje(f, "2.45", tarjeta);

        ticketService.cotejarPendientes();

        Ticket r = recargar(t);
        assertThat(r.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(r.getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");
        assertThat(r.getObservaciones()).isEqualTo(
                "Auto-detectado: no se encontró el peaje en ±24h: puede faltar la factura de peajes de esas fechas o haberse pagado con un Vía-T");
    }

    // ── v1.0.26, S12: peajes pagados con Vía-T ──

    @Test
    @DisplayName("un peaje que no está en su tarjeta y cuadra con un único cargo de Vía-T se vincula como propuesta, sin darlo por cotejado; si luego llega el de su tarjeta, gana el suyo")
    void peajeConViaT_sePropone_yLoRecuperaSuTarjeta() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 11, 3, 10, 29);
        String numero = numeroNuevo();
        Ticket t = peaje(f, "2.45", tarjeta(numero));
        String viat = viatNuevo();

        Long factura = importar(viat, peajeOp(f.plusMinutes(6), "2.45"), peajeOp(f.plusMinutes(8), "2.50"),
                peajeOp(f.plusMinutes(40), "2.45"));

        Ticket r = recargar(t);
        assertThat(r.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(r.getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");
        assertThat(r.getOperacionCotejada().getId()).isEqualTo(operacionesPorHora(factura).get(0).getId());
        assertThat(r.getObservaciones()).startsWith("Auto-detectado: Pagado con Vía-T")
                .contains(numero.substring(numero.length() - 4)).contains(viat.substring(viat.length() - 4));

        Long suya = importar(numero, peajeOp(f.plusMinutes(2), "2.45"));

        Ticket cotejado = recargar(t);
        assertThat(cotejado.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(cotejado.getTipoIncidencia()).isNull();
        assertThat(cotejado.getObservaciones()).isNull();
        assertThat(cotejado.getOperacionCotejada().getId()).isEqualTo(operacionUnica(suya).getId());
    }

    @Test
    @DisplayName("con dos cargos de Vía-T iguales, con uno a más de 15 min o con uno de una tarjeta que no es Vía-T, el peaje se queda como estaba")
    void peajeSinUnUnicoCargoDeViaT_sigueIgual() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 11, 5, 10, 29);
        Ticket unico = peaje(f, "2.45", tarjeta(numeroNuevo()));
        Ticket lejos = peaje(f.plusHours(4), "3.15", tarjeta(numeroNuevo()));
        Ticket otraTarjeta = peaje(f.plusHours(8), "4.05", tarjeta(numeroNuevo()));

        importar(viatNuevo(), peajeOp(f.plusMinutes(3), "2.45"), peajeOp(f.plusHours(4).plusMinutes(16), "3.15"));
        importar(numeroNuevo(), peajeOp(f.plusHours(8), "4.05"));
        Ticket dos = peaje(f.plusDays(1), "5.55", tarjeta(numeroNuevo()));
        importar(viatNuevo(), peajeOp(f.plusDays(1).minusMinutes(5), "5.55"), peajeOp(f.plusDays(1).plusMinutes(5), "5.55"));

        assertThat(recargar(unico).getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");
        for (Ticket t : List.of(lejos, otraTarjeta, dos)) {
            Ticket r = recargar(t);
            assertThat(r.getEstadoCotejo()).isEqualTo("PENDIENTE");
            assertThat(r.getOperacionCotejada()).isNull();
            assertThat(r.getTipoIncidencia()).isNull();
        }
    }

    @Test
    @DisplayName("un repostaje de su tarjeta en la misma franja no se confunde con el peaje: se propone el Vía-T")
    void peajeConRepostajeDeSuTarjetaCerca_proponeElViaT() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 11, 9, 10, 29);
        String numero = numeroNuevo();
        Tarjeta tarjeta = tarjeta(numero);
        Long factura = importar(viatNuevo(), peajeOp(f.plusMinutes(6), "2.45"));
        importar(numero, op(f.plusMinutes(50), "64.16", null, "41.15"));
        Ticket t = peaje(f, "2.45", tarjeta);

        ticketService.cotejarPendientes();

        Ticket r = recargar(t);
        assertThat(r.getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");
        assertThat(r.getOperacionCotejada().getId()).isEqualTo(operacionUnica(factura).getId());
    }

    @Test
    @DisplayName("si su cargo de Vía-T deja de valer y aún falta su factura de peajes, vuelve a PENDIENTE, no a «Operación no existe»")
    void peajeQuePierdeElViaT_vuelveAPendiente() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 11, 12, 10, 29);
        Ticket t = peaje(f, "2.45", tarjeta(numeroNuevo()));
        String viat = viatNuevo();
        importar(viat, peajeOp(f.plusMinutes(6), "2.45"));
        assertThat(recargar(t).getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");

        importar(viat, peajeOp(f.plusMinutes(4), "2.45")); // ahora hay dos: ya no se sabe cual es
        Ticket r = recargar(t);

        assertThat(r.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(r.getTipoIncidencia()).isNull();
        assertThat(r.getObservaciones()).isNull();
        assertThat(r.getOperacionCotejada()).isNull();
    }

    // ── v1.0.26, S13: productos distintos, hora equivocada y repostajes sin factura ──

    @Test
    @DisplayName("caso real #560: la gasolina no se queda con el lavado que cae en ±2 h; si su cargo (misma tarjeta, litros e importe) está a otra hora, se propone como «Fecha incorrecta», y el lavado casa con el suyo")
    void gasolinaConLaHoraMal_noSeQuedaConElLavado() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 12, 5, 6, 59);
        String numero = numeroNuevo();
        Tarjeta tarjeta = tarjeta(numero);
        Ticket gasolina = repostaje(f, "32.47", "20.63", tarjeta, "Gasolina Sin Plomo 95");
        Ticket lavado = repostaje(f.plusMinutes(117), "4.95", "1.00", tarjeta, "Lavado/Engrase");
        Operacion cargoLavado = op(f.plusMinutes(116), "4.95", null, null);
        cargoLavado.setConceptoUnificado("LAVADO");
        Operacion cargoGasolina = op(f.plusMinutes(159), "30.41", "-2.06", "20.63");
        cargoGasolina.setConceptoUnificado("GASOLINA");

        List<Operacion> ops = operacionesPorHora(importar(numero, cargoLavado, cargoGasolina));

        Ticket g = recargar(gasolina);
        assertThat(g.getOperacionCotejada().getId()).isEqualTo(ops.get(1).getId());
        assertThat(g.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(g.getTipoIncidencia()).isEqualTo("FECHA_INCORRECTA");
        assertThat(g.getObservaciones()).startsWith("Auto-detectado: Fecha ticket");
        Ticket l = recargar(lavado);
        assertThat(l.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(l.getOperacionCotejada().getId()).isEqualTo(ops.get(0).getId());
    }

    @Test
    @DisplayName("si el importe cuadra, un producto mal leído no impide cotejar: diésel en el ticket y gasolina en la factura")
    void productoMalLeidoConImporteIgual_seCoteja() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 12, 8, 9, 0);
        String numero = numeroNuevo();
        Ticket t = repostaje(f, "50.00", null, tarjeta(numero), "Diesel");
        Operacion o = op(f.plusMinutes(1), "50.00", null, "30.00");
        o.setConceptoUnificado("GASOLINA");

        importar(numero, o);

        assertThat(recargar(t).getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    @Test
    @DisplayName("un cargo anulado de otro producto con el importe del ticket no cuenta: casa con el cargo bueno y, sin él, con ninguno")
    void cargoAnuladoDeOtroProducto_noEsCandidato() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 12, 20, 9, 0);
        String numero = numeroNuevo();
        Tarjeta tarjeta = tarjeta(numero);
        Ticket conRefactura = repostaje(f, "50.00", null, tarjeta, "Diesel");
        Ticket soloAnulado = repostaje(f.plusDays(2), "60.00", null, tarjeta, "Diesel");
        Operacion[] ops = {op(f.plusMinutes(1), "50.00", null, "30.00"), op(f.plusMinutes(2), "-50.00", null, "-30.00"),
                op(f.plusMinutes(3), "50.00", null, "28.00"),
                op(f.plusDays(2).plusMinutes(1), "60.00", null, "36.00"), op(f.plusDays(2).plusMinutes(2), "-60.00", null, "-36.00")};
        for (int i : new int[] {0, 1, 3, 4}) {
            ops[i].setConceptoUnificado("GASOLINA");
        }

        List<Operacion> cargos = operacionesPorHora(importar(numero, ops));

        assertThat(recargar(conRefactura).getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(recargar(conRefactura).getOperacionCotejada().getId()).isEqualTo(cargos.get(2).getId());
        assertThat(recargar(soloAnulado).getOperacionCotejada()).isNull();
    }

    @Test
    @DisplayName("a otra hora no se propone nada si los litros cuadran pero el importe no")
    void otraHoraConOtroImporte_noSePropone() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 12, 11, 7, 0);
        String numero = numeroNuevo();
        Ticket t = repostaje(f, "60.00", "40.00", tarjeta(numero), "Diesel");

        importar(numero, op(f.plusHours(5), "66.00", null, "40.00"), op(f.plusDays(3), "10.00", null, "6.00"));

        Ticket r = recargar(t);
        assertThat(r.getOperacionCotejada()).isNull();
        assertThat(r.getEstadoCotejo()).isEqualTo("SIN_COINCIDENCIA");
    }

    @Test
    @DisplayName("un repostaje cuya tarjeta no tiene cargos posteriores (falta su factura) sigue PENDIENTE aunque haya peajes; con un repostaje posterior sí abre «Operación no existe»")
    void repostajeSinSuFactura_siguePendiente() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 12, 15, 9, 0);
        String numero = numeroNuevo();
        Ticket t = repostaje(f, "70.00", "41.00", tarjeta(numero), "Diesel");
        importar(numero, peajeOp(f.plusDays(2), "2.45"));

        ticketService.cotejarPendientes();

        Ticket pendiente = recargar(t);
        assertThat(pendiente.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(pendiente.getTipoIncidencia()).isNull();

        importar(numero, op(f.plusDays(3), "55.00", null, "33.00"));

        assertThat(recargar(t).getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");
    }

    // ── Reevaluacion de PRECIO_NO_CONCUERDA ──

    @Test
    @DisplayName("una incidencia de precio con el formato antiguo «Revisada a mano. Auto-detectado: …» la ha revisado una persona: el cotejo no la reevalúa y conserva su texto")
    void precioRevisadoAManoConFormatoAntiguo_noSeReevalua() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 2, 11, 10, 0);
        Operacion o = operacionUnica(importar(null, op(f, "72.57", "5.61", "40.00")));
        String obs = "Revisada a mano. " + PRECIO_ANTIGUO;
        Ticket t = ticketConIncidenciaDePrecio(f, "78.18", "40.00", o, obs);

        ticketService.cotejarPendientes();

        Ticket r = recargar(t);
        assertThat(r.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(r.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
        assertThat(r.getObservaciones()).isEqualTo(obs);
    }

    @Test
    @DisplayName("una incidencia de precio automática con una nota debajo que ya cuadra con el importe antes del descuento pasa a COTEJADO y conserva solo la nota")
    void precioAutomaticoConNota_seCotejaYConservaLaNota() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 2, 12, 10, 0);
        Operacion o = operacionUnica(importar(null, op(f, "72.57", "5.61", "40.00")));
        Ticket t = ticketConIncidenciaDePrecio(f, "78.18", "40.00", o,
                PRECIO_ANTIGUO + "\nOCR validado con PIN — Recibo: 123");

        ticketService.cotejarPendientes();

        Ticket r = recargar(t);
        assertThat(r.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(r.getObservaciones()).isEqualTo("OCR validado con PIN — Recibo: 123");
    }

    @Test
    @DisplayName("una incidencia de precio automática cuyo precio ya cuadra pero cuyos litros no pasa a LITROS_NO_COINCIDEN, con solo su motivo")
    void precioCuadraPeroLitrosNo_pasaALitros() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 2, 13, 10, 0);
        Operacion o = operacionUnica(importar(null, op(f, "72.57", "5.61", "40.00")));
        Ticket t = ticketConIncidenciaDePrecio(f, "78.18", "20.00", o, PRECIO_ANTIGUO);

        ticketService.cotejarPendientes();

        Ticket r = recargar(t);
        assertThat(r.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(r.getTipoIncidencia()).isEqualTo("LITROS_NO_COINCIDEN");
        assertThat(r.getObservaciones()).startsWith("Auto-detectado: Litros ticket").doesNotContain("\n");
    }

    // ── Incidencias resueltas sin operacion ──

    @Test
    @DisplayName("una incidencia SIN_COTEJAR_1_MES resuelta «pagado en efectivo» sigue resuelta tras el escalado diario y el cotejo")
    void resueltaSinOperacion_noSeReabre() {
        LocalDateTime f = LocalDateTime.now().minusDays(40).withSecond(0).withNano(0);
        Ticket t = ticket(f, "13.37", null, "INCIDENCIA",
                "Auto-detectado: han pasado más de 30 días desde la operación sin encontrar una factura que la cubra");
        t.setTipoIncidencia("SIN_COTEJAR_1_MES");
        ticketRepository.save(t);

        ticketService.resolverIncidencia(t.getId(), "pagado en efectivo");
        ticketService.escalarTicketsAntiguos();
        ticketService.cotejarPendientes();
        ticketService.escalarTicketsAntiguos();

        Ticket r = recargar(t);
        assertThat(r.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(r.getResueltoEn()).isNotNull();
        assertThat(r.getNotasResolucion()).isEqualTo("pagado en efectivo");
    }

    // ── Desempate entre varias operaciones ──

    @Test
    @DisplayName("dos prepagos de 50,00 € con la misma tarjeta a las 10:00 y a las 11:30: cada ticket se coteja con la operación de su hora y ninguno queda MULTIPLE")
    void dosPrepagosIguales_desempataLaHora() throws Exception {
        LocalDateTime diez = LocalDateTime.of(2033, 4, 10, 10, 0);
        String num = numeroNuevo();
        Long fid = importar(num, op(diez, "50.00", null, null), op(diez.plusMinutes(90), "50.00", null, null));
        Tarjeta tarjeta = tarjetaRepository.findByNumeroTarjeta(num).orElseThrow();
        Ticket a = ticket(diez, "50.00", tarjeta, "PENDIENTE", null);
        Ticket b = ticket(diez.plusMinutes(90), "50.00", tarjeta, "PENDIENTE", null);

        ticketService.cotejarPendientes();

        List<Operacion> ops = operacionesPorHora(fid);
        Ticket ra = recargar(a);
        Ticket rb = recargar(b);
        assertThat(ra.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(rb.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ra.getOperacionCotejada().getId()).isEqualTo(ops.get(0).getId());
        assertThat(rb.getOperacionCotejada().getId()).isEqualTo(ops.get(1).getId());
    }

    @Test
    @DisplayName("50,00 € a las 09:30 y 50,08 € a las 10:30 frente a un ticket de 50,00 € a las 10:00: empatan en hora y gana la de importe exacto, no MULTIPLE")
    void empateEnHora_ganaElImporteExacto() throws Exception {
        LocalDateTime diez = LocalDateTime.of(2033, 4, 20, 10, 0);
        String num = numeroNuevo();
        Long fid = importar(num, op(diez.minusMinutes(30), "50.00", null, null), op(diez.plusMinutes(30), "50.08", null, null));
        Tarjeta tarjeta = tarjetaRepository.findByNumeroTarjeta(num).orElseThrow();
        Ticket a = ticket(diez, "50.00", tarjeta, "PENDIENTE", null);

        ticketService.cotejarPendientes();

        Operacion exacta = operacionRepository.findByFacturaId(fid).stream()
                .filter(o -> o.getImporteTotal().compareTo(new BigDecimal("50.00")) == 0).findFirst().orElseThrow();
        Ticket ra = recargar(a);
        assertThat(ra.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ra.getOperacionCotejada().getId()).isEqualTo(exacta.getId());
    }

    // ── Textos y fechas de las incidencias automaticas ──

    @Test
    @DisplayName("una incidencia automática nueva sobre un ticket resuelto antes no arrastra el «Resuelto en» de la anterior")
    void incidenciaNueva_limpiaResueltoEn() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 8, 10, 10, 0);
        String num = numeroNuevo();
        importar(num, op(f, "50.00", null, null));
        Tarjeta tarjeta = tarjetaRepository.findByNumeroTarjeta(num).orElseThrow();
        Ticket t = ticket(f, "90.00", tarjeta, "PENDIENTE", null);
        t.setResueltoEn(LocalDateTime.of(2033, 1, 1, 0, 0));
        ticketRepository.save(t);

        ticketService.cotejarPendientes();

        Ticket r = recargar(t);
        assertThat(r.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(r.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
        assertThat(r.getResueltoEn()).isNull();
    }

    @Test
    @DisplayName("una operación a 100 minutos del ticket da FECHA_INCORRECTA y el texto dice el umbral real (diferencia >90 min), no «>4h»")
    void fechaIncorrecta_textoConElUmbralReal() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 5, 10, 10, 0);
        String num = numeroNuevo();
        importar(num, op(f.plusMinutes(100), "30.00", null, null));
        Tarjeta tarjeta = tarjetaRepository.findByNumeroTarjeta(num).orElseThrow();
        Ticket t = ticket(f, "30.00", tarjeta, "PENDIENTE", null);

        ticketService.cotejarPendientes();

        Ticket r = recargar(t);
        assertThat(r.getTipoIncidencia()).isEqualTo("FECHA_INCORRECTA");
        assertThat(r.getObservaciones()).contains("(diferencia >90 min)").doesNotContain("4h");
    }

    // ── Borrar y reimportar una factura ──

    @Test
    @DisplayName("una INCIDENCIA marcada a mano sobrevive a borrar y reimportar la factura: sigue en INCIDENCIA con su tipo y su texto")
    void incidenciaAMano_sobreviveAReimportar() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 6, 10, 10, 0);
        Ticket t = ticket(f, "61.61", null, "PENDIENTE", null);
        Long fid = importar(null, op(f, "61.61", null, null));
        assertThat(recargar(t).getEstadoCotejo()).isEqualTo("COTEJADO");
        ticketService.marcarIncidencia(t.getId(), "posible fraude", "OTRO", null);

        facturaService.eliminar(fid);
        facturas.remove(fid);
        Ticket trasBorrar = recargar(t);
        assertThat(trasBorrar.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(trasBorrar.getOperacionCotejada()).isNull();

        importar(null, op(f, "61.61", null, null));

        Ticket r = recargar(t);
        assertThat(r.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(r.getTipoIncidencia()).isEqualTo("OTRO");
        assertThat(r.getObservaciones()).isEqualTo("posible fraude");
    }

    @Test
    @DisplayName("al borrar la factura, un ticket con una incidencia automática ya resuelta vuelve a PENDIENTE limpio: sin operación, sin tipo, sin «Resuelto en» y con la nota de la persona")
    void incidenciaAutomaticaResuelta_vuelveAPendienteLimpia() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 6, 20, 10, 0);
        String num = numeroNuevo();
        Long fid = importar(num, op(f, "50.00", null, null));
        Tarjeta tarjeta = tarjetaRepository.findByNumeroTarjeta(num).orElseThrow();
        Ticket t = ticket(f, "90.00", tarjeta, "PENDIENTE", "nota");
        ticketService.cotejarPendientes();
        assertThat(recargar(t).getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
        ticketService.resolverIncidencia(t.getId(), "ok");

        facturaService.eliminar(fid);
        facturas.remove(fid);

        Ticket r = recargar(t);
        assertThat(r.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(r.getOperacionCotejada()).isNull();
        assertThat(r.getTipoIncidencia()).isNull();
        assertThat(r.getResueltoEn()).isNull();
        assertThat(r.getObservaciones()).isEqualTo("nota");
    }

    // ── Vincular a mano ──

    @Test
    @DisplayName("vincular a mano un ticket ya vinculado a otra operación da error y no la cambia; a la misma operación sí; tras desvincular se puede vincular a la otra")
    void revincularExigeDesvincularAntes() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 7, 10, 10, 0);
        Ticket t = ticket(f, "70.70", null, "PENDIENTE", null);
        List<Operacion> ops = operacionesPorHora(importar(null, op(f, "70.70", null, null), op(f.plusHours(5), "80.80", null, null)));
        assertThat(recargar(t).getOperacionCotejada().getId()).isEqualTo(ops.get(0).getId());

        assertThatThrownBy(() -> ticketService.vincularOperacion(t.getId(), ops.get(1).getId(), null))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Este ticket ya está vinculado a otra operación — desvincúlalo primero si quieres cambiarla");
        assertThat(recargar(t).getOperacionCotejada().getId()).isEqualTo(ops.get(0).getId());

        assertThat(ticketService.vincularOperacion(t.getId(), ops.get(0).getId(), null).estadoCotejo()).isEqualTo("COTEJADO");

        var desvinculado = ticketService.desvincular(t.getId());
        assertThat(desvinculado.estadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(desvinculado.operacionCotejadaId()).isNull();

        ticketService.vincularOperacion(t.getId(), ops.get(1).getId(), null);
        assertThat(recargar(t).getOperacionCotejada().getId()).isEqualTo(ops.get(1).getId());
    }

    // ── helpers ──

    private Ticket ticket(LocalDateTime f, String importe, Tarjeta tarjeta, String estado, String obs) {
        Ticket t = ticketRepository.save(Ticket.builder().origen("MANUAL").estacion("TEST COTEJO")
                .fechaHora(f).importeTotal(new BigDecimal(importe)).tarjeta(tarjeta)
                .estadoCotejo(estado).observaciones(obs).build());
        tickets.add(t.getId());
        return t;
    }

    private Ticket peaje(LocalDateTime f, String importe, Tarjeta tarjeta) {
        Ticket t = ticketRepository.save(Ticket.builder().origen("OCR_VALIDADO").estacion("Autopista Vasco-Aragonesa")
                .tipoGasto("PEAJE").fechaHora(f).importeTotal(new BigDecimal(importe)).tarjeta(tarjeta)
                .estadoCotejo("PENDIENTE").build());
        tickets.add(t.getId());
        return t;
    }

    private Tarjeta tarjeta(String numero) {
        return tarjetaRepository.save(Tarjeta.builder().numeroTarjeta(numero).proveedor(repsol).build());
    }

    private String viatNuevo() {
        String numero = numeroNuevo();
        viats.add(viatRepository.save(Viat.builder().codigo(numero).build()).getId());
        return numero;
    }

    private Ticket repostaje(LocalDateTime f, String importe, String litros, Tarjeta tarjeta, String producto) {
        Ticket t = ticketRepository.save(Ticket.builder().origen("OCR_VALIDADO").estacion("TEST COTEJO").producto(producto)
                .fechaHora(f).importeTotal(new BigDecimal(importe)).litros(litros != null ? new BigDecimal(litros) : null)
                .tarjeta(tarjeta).estadoCotejo("PENDIENTE").build());
        tickets.add(t.getId());
        return t;
    }

    private Operacion peajeOp(LocalDateTime f, String importe) {
        return Operacion.builder().fechaHora(f).conceptoUnificado("PEAJE").establecimiento("VASCO-ARAGONESA TEST")
                .importeTotal(new BigDecimal(importe)).build();
    }

    private Ticket ticketConIncidenciaDePrecio(LocalDateTime f, String importe, String litros, Operacion o, String obs) {
        Ticket t = ticketRepository.save(Ticket.builder().origen("MANUAL").estacion("TEST COTEJO")
                .fechaHora(f).importeTotal(new BigDecimal(importe)).litros(new BigDecimal(litros))
                .estadoCotejo("INCIDENCIA").tipoIncidencia("PRECIO_NO_CONCUERDA").operacionCotejada(o)
                .observaciones(obs).build());
        tickets.add(t.getId());
        return t;
    }

    /** Fuera de transaccion: la operacion vinculada es un proxy LAZY, pero su getId() no necesita sesion. */
    private Ticket recargar(Ticket t) {
        return ticketRepository.findById(t.getId()).orElseThrow();
    }

    private Operacion operacionUnica(Long facturaId) {
        return operacionRepository.findByFacturaId(facturaId).get(0);
    }

    private List<Operacion> operacionesPorHora(Long facturaId) {
        return operacionRepository.findByFacturaId(facturaId).stream()
                .sorted(Comparator.comparing(Operacion::getFechaHora)).toList();
    }

    private String numeroNuevo() {
        String n = "70788" + String.format("%011d", System.nanoTime() % 100_000_000_000L);
        numerosTarjeta.add(n);
        return n;
    }

    private Operacion op(LocalDateTime f, String importe, String dto, String litros) {
        return Operacion.builder().fechaHora(f).conceptoUnificado("DIESEL").establecimiento("E.S. TEST COTEJO")
                .cantidad(litros == null ? null : new BigDecimal(litros)).importeTotal(new BigDecimal(importe))
                .dtoTotal(dto == null ? null : new BigDecimal(dto)).build();
    }

    /** Importa por FacturaService una factura Repsol con estas operaciones; el cotejo corre tras el commit. */
    private Long importar(String numTarjeta, Operacion... operaciones) throws Exception {
        String num = numTarjeta != null ? numTarjeta : numeroNuevo();
        Factura factura = Factura.builder().numFactura("TEST-COTEJO-" + System.nanoTime())
                .totalFactura(new BigDecimal("1.00")).build();
        TarjetaResumen resumen = TarjetaResumen.builder().numTarjeta(num).factura(factura)
                .operaciones(new ArrayList<>()).build();
        for (Operacion o : operaciones) {
            o.setTarjetaResumen(resumen);
            o.setFactura(factura);
            resumen.getOperaciones().add(o);
        }
        factura.getTarjetaResumenes().add(resumen);
        FacturaParseResult r = FacturaParseResult.builder().factura(factura).conceptos(List.of())
                .tarjetaResumenes(List.of(resumen)).build();
        when(parserFactory.getParser(anyString(), anyBoolean())).thenReturn((pdf, extracto) -> r);
        Long id = facturaService.importar(repsol.getId(),
                new MockMultipartFile("factura", "factura.pdf", "application/pdf", "%PDF-test".getBytes()), null)
                .facturaId();
        facturas.add(id);
        return id;
    }
}
