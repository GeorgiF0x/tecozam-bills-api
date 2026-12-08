package com.tecozam.bills.factura.application;

import com.tecozam.bills.admin.application.ConfiguracionImportService;
import com.tecozam.bills.admin.application.ReclasificarTarjetasAViatService;
import com.tecozam.bills.admin.dto.ConfiguracionImportDTO;
import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.dto.ImportarFacturaLoteItemDTO;
import com.tecozam.bills.factura.dto.ImportarFacturaLoteResultadoDTO;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParseResult;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParserFactory;
import com.tecozam.bills.factura.infrastructure.persistence.FacturaRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.infrastructure.exception.DuplicateResourceException;
import com.tecozam.bills.shared.infrastructure.storage.FileStorageService;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.ticket.application.TicketService;
import com.tecozam.bills.ticket.domain.Ticket;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import com.tecozam.bills.viat.infrastructure.persistence.ViatRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * El cotejo y la reclasificacion TARJETA→VIAT corren despues del commit del import
 * (auditoria final, sondas del verificador independiente), en la importacion
 * individual y en la de lote. Sin @Transactional: lo que se prueba es el commit. Lo
 * que crea se borra al final, tambien el VIAT de la reclasificacion y su auditoria.
 */
@SpringBootTest
@ActiveProfiles("test")
class FacturaImportTransaccionIT {

    @Autowired private FacturaService facturaService;
    @Autowired private FacturaLoteImportService facturaLoteImportService;
    @Autowired private FacturaRepository facturaRepository;
    @Autowired private ProveedorRepository proveedorRepository;
    @Autowired private TarjetaRepository tarjetaRepository;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private ViatRepository viatRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    @MockitoBean private FacturaParserFactory parserFactory;
    @MockitoBean private ConfiguracionImportService configuracionImportService;
    @MockitoBean private FileStorageService fileStorageService;
    @MockitoSpyBean private TicketService ticketService;
    @MockitoSpyBean private ReclasificarTarjetasAViatService reclasificarService;

    private Proveedor repsol;
    private Proveedor moeve;
    private final List<Long> tickets = new ArrayList<>();
    private final List<Long> facturas = new ArrayList<>();
    private final List<String> numeros = new ArrayList<>();

    @BeforeEach
    void preparar() {
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(false, null, null));
        repsol = proveedorRepository.findByCodigo("REPSOL").orElseThrow();
        moeve = proveedorRepository.findByCodigo("MOEVE_CEPSA").orElseThrow();
        // Los espias se reinician solos tras cada test; esto quita las llamadas del arranque
        Mockito.clearInvocations(ticketService, reclasificarService);
    }

    @AfterEach
    void limpiar() {
        tickets.forEach(ticketRepository::deleteById);
        facturas.forEach(facturaRepository::deleteById);
        numeros.forEach(n -> {
            tarjetaRepository.findByNumeroTarjeta(n).ifPresent(tarjetaRepository::delete);
            // La auditoria de la reclasificacion apunta al VIAT y no tiene repositorio
            jdbcTemplate.update("DELETE FROM auditoria_reclasificacion_tarjetas WHERE numero = ?", n);
            viatRepository.findByCodigo(n).ifPresent(viatRepository::delete);
        });
    }

    @Test
    @DisplayName("una importación individual coteja una sola vez, después del commit, y el ticket queda COTEJADO")
    void importIndividual_cotejaUnaSolaVez() throws Exception {
        LocalDateTime f = LocalDateTime.of(2034, 1, 5, 9, 0);
        Ticket t = ticket(f, "33.33");
        lector(factura(numero("7078"), op(f, "33.33", "DIESEL")));

        facturas.add(facturaService.importar(repsol.getId(), pdf("factura"), null).facturaId());

        verify(ticketService, times(1)).cotejarPendientes();
        assertThat(ticketRepository.findById(t.getId()).orElseThrow().getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    @Test
    @DisplayName("una importación rechazada por factura duplicada no lanza el cotejo")
    void importDuplicado_noCoteja() throws Exception {
        String numFactura = "TEST-DUP-" + System.nanoTime();
        LocalDateTime f = LocalDateTime.of(2034, 1, 6, 9, 0);
        lector(facturaConNumero(numFactura, numero("7078"), op(f, "10.00", "DIESEL")));
        facturas.add(facturaService.importar(repsol.getId(), pdf("factura"), null).facturaId());
        Mockito.clearInvocations(ticketService);

        lector(facturaConNumero(numFactura, numero("7078"), op(f, "10.00", "DIESEL")));
        assertThatThrownBy(() -> facturaService.importar(repsol.getId(), pdf("factura"), null))
                .isInstanceOf(DuplicateResourceException.class);

        verify(ticketService, never()).cotejarPendientes();
    }

    @Test
    @DisplayName("un lote de dos facturas guarda las dos, coteja una vez por factura y los dos tickets quedan COTEJADO")
    void lote_cotejaUnaVezPorFactura() {
        LocalDateTime f = LocalDateTime.of(2034, 2, 5, 9, 0);
        Ticket t1 = ticket(f, "21.21");
        Ticket t2 = ticket(f.plusDays(1), "22.22");
        FacturaParseResult r1 = factura(numero("7078"), op(f, "21.21", "DIESEL"));
        FacturaParseResult r2 = factura(numero("7078"), op(f.plusDays(1), "22.22", "DIESEL"));
        when(parserFactory.getParser(anyString(), anyBoolean())).thenReturn((pdf, ex) -> r1, (pdf, ex) -> r2);

        List<ImportarFacturaLoteResultadoDTO> res = importarLoteDeDos();

        res.forEach(r -> facturas.add(r.facturaId()));
        assertThat(res).allMatch(ImportarFacturaLoteResultadoDTO::exito);
        verify(ticketService, times(2)).cotejarPendientes();
        assertThat(ticketRepository.findById(t1.getId()).orElseThrow().getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticketRepository.findById(t2.getId()).orElseThrow().getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    @Test
    @DisplayName("si el cotejo falla durante un lote (un PENDIENTE sin fecha), las dos facturas quedan guardadas y los dos resultados salen bien")
    void lote_cotejoFallido_noPierdeFacturas() {
        // Disparador real: tickets.fecha_hora admite NULL (V5) y el cotejo falla con un PENDIENTE sin fecha
        tickets.add(ticketRepository.save(Ticket.builder().origen("MANUAL").estacion("TEST LOTE SIN FECHA")
                .importeTotal(new BigDecimal("1.00")).estadoCotejo("PENDIENTE").build()).getId());
        FacturaParseResult r1 = factura(numero("7078"), op(LocalDateTime.of(2034, 3, 5, 9, 0), "11.00", "DIESEL"));
        FacturaParseResult r2 = factura(numero("7078"), op(LocalDateTime.of(2034, 3, 6, 9, 0), "12.00", "DIESEL"));
        when(parserFactory.getParser(anyString(), anyBoolean())).thenReturn((pdf, ex) -> r1, (pdf, ex) -> r2);

        List<ImportarFacturaLoteResultadoDTO> res = importarLoteDeDos();

        res.forEach(r -> { if (r.facturaId() != null) facturas.add(r.facturaId()); });
        assertThat(res).allMatch(ImportarFacturaLoteResultadoDTO::exito);
        assertThat(res).allMatch(r -> facturaRepository.findById(r.facturaId()).isPresent());
    }

    @Test
    @DisplayName("Moeve: tras el commit, la reclasificación mueve a VIAT la tarjeta que solo tiene peajes y después se coteja una vez")
    void moeve_reclasificaTrasElCommit() throws Exception {
        String num = numero("708011");
        LocalDateTime f = LocalDateTime.of(2034, 4, 5, 9, 0);
        lector(factura(num, op(f, "4.35", "PEAJE"), op(f.plusHours(1), "5.10", "PEAJE"),
                op(f.plusHours(2), "3.20", "PEAJE")));

        Long id = facturaService.importar(moeve.getId(), pdf("factura"), pdf("extracto")).facturaId();
        facturas.add(id);

        verify(reclasificarService, times(1)).reclasificarTarjetasTocadas(any(), anyBoolean(), anyString());
        verify(ticketService, times(1)).cotejarPendientes();
        assertThat(facturaRepository.findById(id)).isPresent();
        assertThat(tarjetaRepository.findByNumeroTarjeta(num)).isEmpty();
        assertThat(viatRepository.findByCodigo(num)).isPresent();
    }

    @Test
    @DisplayName("Moeve: si la reclasificación falla, la factura queda guardada y el cotejo corre igual")
    void moeve_reclasificacionFallida_noPierdeFacturaYCoteja() throws Exception {
        doThrow(new IllegalStateException("fallo simulado de la reclasificacion")).when(reclasificarService)
                .reclasificarTarjetasTocadas(any(), anyBoolean(), anyString());
        LocalDateTime f = LocalDateTime.of(2034, 5, 5, 9, 0);
        lector(factura(numero("708011"), op(f, "4.35", "PEAJE")));

        Long id = facturaService.importar(moeve.getId(), pdf("factura"), pdf("extracto")).facturaId();
        facturas.add(id);

        assertThat(facturaRepository.findById(id)).isPresent();
        verify(ticketService, times(1)).cotejarPendientes();
    }

    @Test
    @DisplayName("marcar una factura como revisada y re-cotejar, como hace el controlador, coteja una sola vez")
    void marcarRevisadaYRecotejar_cotejaUnaSolaVez() throws Exception {
        lector(factura(numero("7078"), op(LocalDateTime.of(2034, 6, 5, 9, 0), "10.00", "DIESEL")));
        Long id = facturaService.importar(repsol.getId(), pdf("factura"), null).facturaId();
        facturas.add(id);
        Mockito.clearInvocations(ticketService);

        facturaService.marcarRevisada(id);
        facturaService.recotejarPendientes();

        verify(ticketService, times(1)).cotejarPendientes();
    }

    // ── helpers ──

    private Ticket ticket(LocalDateTime f, String importe) {
        Ticket t = ticketRepository.save(Ticket.builder().origen("MANUAL").estacion("TEST IMPORT TX")
                .fechaHora(f).importeTotal(new BigDecimal(importe)).estadoCotejo("PENDIENTE").build());
        tickets.add(t.getId());
        return t;
    }

    private String numero(String prefijo) {
        String n = prefijo + String.format("%012d", System.nanoTime() % 1_000_000_000_000L);
        numeros.add(n);
        return n;
    }

    private Operacion op(LocalDateTime f, String importe, String concepto) {
        return Operacion.builder().fechaHora(f).conceptoUnificado(concepto).establecimiento("E.S. TEST IMPORT TX")
                .importeTotal(new BigDecimal(importe)).build();
    }

    private FacturaParseResult factura(String num, Operacion... ops) {
        return facturaConNumero("TEST-TX-" + System.nanoTime(), num, ops);
    }

    private FacturaParseResult facturaConNumero(String numFactura, String num, Operacion... ops) {
        Factura factura = Factura.builder().numFactura(numFactura).totalFactura(new BigDecimal("1.00")).build();
        TarjetaResumen resumen = TarjetaResumen.builder().numTarjeta(num).factura(factura)
                .operaciones(new ArrayList<>()).build();
        for (Operacion o : ops) {
            o.setTarjetaResumen(resumen);
            o.setFactura(factura);
            resumen.getOperaciones().add(o);
        }
        factura.getTarjetaResumenes().add(resumen);
        return FacturaParseResult.builder().factura(factura).conceptos(List.of()).tarjetaResumenes(List.of(resumen)).build();
    }

    private void lector(FacturaParseResult r) throws Exception {
        when(parserFactory.getParser(anyString(), anyBoolean())).thenReturn((pdf, ex) -> r);
    }

    private List<ImportarFacturaLoteResultadoDTO> importarLoteDeDos() {
        return facturaLoteImportService.importarLote(List.of(
                        new ImportarFacturaLoteItemDTO(repsol.getId(), "factura_0", null),
                        new ImportarFacturaLoteItemDTO(repsol.getId(), "factura_1", null)),
                Map.<String, MultipartFile>of("factura_0", pdf("factura_0"), "factura_1", pdf("factura_1")));
    }

    private MockMultipartFile pdf(String nombre) {
        return new MockMultipartFile(nombre, nombre + ".pdf", "application/pdf", "%PDF-test".getBytes());
    }
}
