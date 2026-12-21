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

    @MockitoBean private FacturaParserFactory parserFactory;
    @MockitoBean private ConfiguracionImportService configuracionImportService;
    @MockitoBean private FileStorageService fileStorageService;

    private Proveedor repsol;
    private final List<Long> tickets = new ArrayList<>();
    private final List<Long> facturas = new ArrayList<>();
    private final List<String> numerosTarjeta = new ArrayList<>();

    @BeforeEach
    void preparar() {
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(false, null, null));
        repsol = proveedorRepository.findByCodigo("REPSOL").orElseThrow();
    }

    @AfterEach
    void limpiar() {
        tickets.forEach(ticketRepository::deleteById);
        facturas.forEach(facturaRepository::deleteById);
        numerosTarjeta.forEach(n -> tarjetaRepository.findByNumeroTarjeta(n).ifPresent(tarjetaRepository::delete));
    }

    // ── La observacion que escribe una persona ──

    @Test
    @DisplayName("la observación de la persona sobrevive al cotejo: queda debajo del motivo de OPERACION_NO_EXISTE y, al llegar la factura, el ticket se coteja y conserva solo su texto")
    void observacionHumanaSobreviveAlCotejo() throws Exception {
        LocalDateTime f = LocalDateTime.of(2033, 1, 10, 9, 0);
        Ticket t = ticket(f, "41.11", null, "PENDIENTE", "vehículo prestado");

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
