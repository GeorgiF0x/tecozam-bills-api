package com.tecozam.bills.factura.application;

import com.tecozam.bills.admin.application.ConfiguracionImportService;
import com.tecozam.bills.admin.application.ReclasificarTarjetasAViatResponse;
import com.tecozam.bills.admin.application.ReclasificarTarjetasAViatService;
import com.tecozam.bills.admin.dto.ConfiguracionImportDTO;
import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.dto.ImportarFacturaResponse;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParseResult;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParser;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParserFactory;
import com.tecozam.bills.factura.infrastructure.persistence.FacturaRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.domain.enums.ConceptoUnificado;
import com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException;
import com.tecozam.bills.shared.infrastructure.storage.FileStorageService;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaAsignacionRepository;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.ticket.application.TicketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FacturaServiceTest {

    @Mock FacturaRepository facturaRepository;
    @Mock ProveedorRepository proveedorRepository;
    @Mock TarjetaRepository tarjetaRepository;
    @Mock TarjetaAsignacionRepository tarjetaAsignacionRepository;
    @Mock FacturaParserFactory parserFactory;
    @Mock FileStorageService fileStorageService;
    @Mock TicketService ticketService;
    @Mock FacturaImportValidator facturaImportValidator;
    @Mock ConfiguracionImportService configuracionImportService;
    @Mock ReclasificarTarjetasAViatService reclasificarTarjetasAViatService;
    @Mock FacturaParser facturaParser;

    FacturaService service;
    Proveedor proveedor;

    @BeforeEach
    void setUp() {
        service = new FacturaService(facturaRepository, proveedorRepository, tarjetaRepository,
                tarjetaAsignacionRepository, parserFactory, fileStorageService, ticketService,
                facturaImportValidator, configuracionImportService, reclasificarTarjetasAViatService,
                org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class));

        proveedor = new Proveedor();
        proveedor.setId(1L);
        proveedor.setCodigo("REPSOL");
        proveedor.setNombre("Repsol");

        org.mockito.Mockito.lenient().when(proveedorRepository.findById(1L)).thenReturn(Optional.of(proveedor));
        org.mockito.Mockito.lenient().when(parserFactory.getParser(anyString(), any(Boolean.class))).thenReturn(facturaParser);
        org.mockito.Mockito.lenient().when(facturaRepository.save(any(Factura.class))).thenAnswer(inv -> inv.getArgument(0));
        org.mockito.Mockito.lenient().when(tarjetaRepository.findByNumeroTarjeta(anyString())).thenReturn(Optional.empty());
        org.mockito.Mockito.lenient().when(tarjetaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("con modo LLM activo y avisos de plausibilidad, marca la factura para revision manual")
    void importar_modoLlmActivoConAvisos_marcaRequiereRevisionManual() throws Exception {
        when(configuracionImportService.obtener())
                .thenReturn(new ConfiguracionImportDTO(true, null, null));
        when(facturaParser.parse(any(), any())).thenReturn(facturaParseResultConUnaOperacion());
        when(facturaImportValidator.validar(any(Factura.class)))
                .thenReturn(List.of("Total de factura no cuadra (aviso simulado)"));

        ImportarFacturaResponse response = service.importar(1L, pdfFile(), null);

        ArgumentCaptor<Factura> captor = ArgumentCaptor.forClass(Factura.class);
        org.mockito.Mockito.verify(facturaRepository).save(captor.capture());
        assertThat(captor.getValue().isRequiereRevisionManual()).isTrue();
        assertThat(response.avisos()).hasSize(1);
    }

    @Test
    @DisplayName("con modo regex (por defecto) y avisos de plausibilidad, NO marca revision manual — comportamiento sin cambios")
    void importar_modoRegexConAvisos_noMarcaRequiereRevisionManual() throws Exception {
        when(configuracionImportService.obtener())
                .thenReturn(new ConfiguracionImportDTO(false, null, null));
        when(facturaParser.parse(any(), any())).thenReturn(facturaParseResultConUnaOperacion());
        when(facturaImportValidator.validar(any(Factura.class)))
                .thenReturn(List.of("aviso informativo, no bloqueante"));

        service.importar(1L, pdfFile(), null);

        ArgumentCaptor<Factura> captor = ArgumentCaptor.forClass(Factura.class);
        org.mockito.Mockito.verify(facturaRepository).save(captor.capture());
        assertThat(captor.getValue().isRequiereRevisionManual()).isFalse();
    }

    @Test
    @DisplayName("sin avisos de plausibilidad, no marca revision manual aunque el modo LLM este activo")
    void importar_modoLlmActivoSinAvisos_noMarcaRequiereRevisionManual() throws Exception {
        when(configuracionImportService.obtener())
                .thenReturn(new ConfiguracionImportDTO(true, null, null));
        when(facturaParser.parse(any(), any())).thenReturn(facturaParseResultConUnaOperacion());
        when(facturaImportValidator.validar(any(Factura.class))).thenReturn(List.of());

        service.importar(1L, pdfFile(), null);

        ArgumentCaptor<Factura> captor = ArgumentCaptor.forClass(Factura.class);
        org.mockito.Mockito.verify(facturaRepository).save(captor.capture());
        assertThat(captor.getValue().isRequiereRevisionManual()).isFalse();
    }

    // ── Modo IA con respaldo del lector propio (factura real A260737025: la IA
    //    leyo 8 de 687 operaciones; el lector propio, las 687) ──

    @Mock FacturaParser lectorIa;
    @Mock FacturaParser lectorPropio;

    private void modoIaConLectorPropio() {
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(true, null, null));
        when(parserFactory.getParser("REPSOL", true)).thenReturn(lectorIa);
        org.mockito.Mockito.lenient().when(parserFactory.getParser("REPSOL", false)).thenReturn(lectorPropio);
        org.mockito.Mockito.lenient().when(facturaImportValidator.validar(any(Factura.class))).thenReturn(List.of());
    }

    @Test
    @DisplayName("modo IA: si la lectura de la IA no cuadra con el total y la del lector propio si, se guarda la del lector propio")
    void importar_iaNoCuadra_usaLectorPropio() throws Exception {
        modoIaConLectorPropio();
        FacturaParseResult ia = facturaParseResultConUnaOperacion();
        FacturaParseResult propio = facturaParseResultConUnaOperacion();
        propio.getFactura().getTarjetaResumenes().get(0).getOperaciones().add(
                Operacion.builder().fechaHora(LocalDateTime.now()).importeTotal(new BigDecimal("10.00")).build());
        when(lectorIa.parse(any(), any())).thenReturn(ia);
        when(lectorPropio.parse(any(), any())).thenReturn(propio);
        when(facturaImportValidator.cuadraConTotal(ia.getFactura())).thenReturn(false);
        when(facturaImportValidator.cuadraConTotal(propio.getFactura())).thenReturn(true);

        ImportarFacturaResponse response = service.importar(1L, pdfFile(), null);

        ArgumentCaptor<Factura> captor = ArgumentCaptor.forClass(Factura.class);
        verify(facturaRepository).save(captor.capture());
        assertThat(captor.getValue()).isSameAs(propio.getFactura());
        assertThat(captor.getValue().isRequiereRevisionManual()).isFalse();
        assertThat(response.operacionesImportadas()).isEqualTo(2);
    }

    @Test
    @DisplayName("B13: modo IA con la lectura del lector propio: sus avisos son informativos, como en modo lector propio, y la factura no sale del cotejo")
    void importar_iaNoCuadra_usaLectorPropio_avisosNoBloqueanElCotejo() throws Exception {
        modoIaConLectorPropio();
        FacturaParseResult ia = facturaParseResultConUnaOperacion();
        FacturaParseResult propio = facturaParseResultConUnaOperacion();
        // Distinta de la de la IA: Factura usa equals de Lombok y los stubs se pisarian
        propio.getFactura().getTarjetaResumenes().get(0).getOperaciones().add(
                Operacion.builder().fechaHora(LocalDateTime.now()).importeTotal(new BigDecimal("10.00")).build());
        when(lectorIa.parse(any(), any())).thenReturn(ia);
        when(lectorPropio.parse(any(), any())).thenReturn(propio);
        when(facturaImportValidator.cuadraConTotal(ia.getFactura())).thenReturn(false);
        when(facturaImportValidator.cuadraConTotal(propio.getFactura())).thenReturn(true);
        when(facturaImportValidator.validar(any(Factura.class))).thenReturn(List.of("aviso del lector propio"));

        ImportarFacturaResponse response = service.importar(1L, pdfFile(), null);

        ArgumentCaptor<Factura> captor = ArgumentCaptor.forClass(Factura.class);
        verify(facturaRepository).save(captor.capture());
        assertThat(captor.getValue()).isSameAs(propio.getFactura());
        assertThat(captor.getValue().isRequiereRevisionManual()).isFalse();
        assertThat(response.avisos()).containsExactly("aviso del lector propio");
    }

    @Test
    @DisplayName("modo IA: si la lectura de la IA cuadra con el total, no se usa el lector propio")
    void importar_iaCuadra_noUsaLectorPropio() throws Exception {
        modoIaConLectorPropio();
        FacturaParseResult ia = facturaParseResultConUnaOperacion();
        when(lectorIa.parse(any(), any())).thenReturn(ia);
        when(facturaImportValidator.cuadraConTotal(ia.getFactura())).thenReturn(true);

        service.importar(1L, pdfFile(), null);

        ArgumentCaptor<Factura> captor = ArgumentCaptor.forClass(Factura.class);
        verify(facturaRepository).save(captor.capture());
        assertThat(captor.getValue()).isSameAs(ia.getFactura());
        verify(lectorPropio, org.mockito.Mockito.never()).parse(any(), any());
    }

    @Test
    @DisplayName("modo IA: si tampoco cuadra el lector propio, se queda la lectura de la IA con sus avisos (revision manual)")
    void importar_ningunoCuadra_quedaLaIa() throws Exception {
        modoIaConLectorPropio();
        FacturaParseResult ia = facturaParseResultConUnaOperacion();
        FacturaParseResult propio = facturaParseResultConUnaOperacion();
        when(lectorIa.parse(any(), any())).thenReturn(ia);
        when(lectorPropio.parse(any(), any())).thenReturn(propio);
        when(facturaImportValidator.cuadraConTotal(any(Factura.class))).thenReturn(false);
        when(facturaImportValidator.validar(any(Factura.class))).thenReturn(List.of("Total de factura no cuadra"));

        service.importar(1L, pdfFile(), null);

        ArgumentCaptor<Factura> captor = ArgumentCaptor.forClass(Factura.class);
        verify(facturaRepository).save(captor.capture());
        assertThat(captor.getValue()).isSameAs(ia.getFactura());
        assertThat(captor.getValue().isRequiereRevisionManual()).isTrue();
    }

    @Test
    @DisplayName("modo IA: si la IA falla (p. ej. el servicio no responde), se usa el lector propio")
    void importar_iaFalla_usaLectorPropio() throws Exception {
        modoIaConLectorPropio();
        FacturaParseResult propio = facturaParseResultConUnaOperacion();
        when(lectorIa.parse(any(), any())).thenThrow(new RuntimeException("Error del servicio de IA (HTTP 500)"));
        when(lectorPropio.parse(any(), any())).thenReturn(propio);

        service.importar(1L, pdfFile(), null);

        ArgumentCaptor<Factura> captor = ArgumentCaptor.forClass(Factura.class);
        verify(facturaRepository).save(captor.capture());
        assertThat(captor.getValue()).isSameAs(propio.getFactura());
    }

    @Test
    @DisplayName("modo IA: si fallan la IA y el lector propio, el error de siempre con el detalle de la IA")
    void importar_fallanLosDos_errorDeSiempre() throws Exception {
        modoIaConLectorPropio();
        when(lectorIa.parse(any(), any())).thenThrow(new RuntimeException("Error del servicio de IA (HTTP 500)"));
        when(lectorPropio.parse(any(), any())).thenThrow(new IllegalStateException("formato desconocido"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.importar(1L, pdfFile(), null))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.BusinessException.class)
                .hasMessageContaining("No se pudo procesar el PDF")
                .hasMessageContaining("HTTP 500");
        verify(facturaRepository, org.mockito.Mockito.never()).save(any(Factura.class));
    }

    @Test
    @DisplayName("eliminarMasivo elimina todas las facturas indicadas")
    void eliminarMasivo_eliminaVariasFacturas() {
        Factura f1 = Factura.builder().id(10L).numFactura("FA-001").build();
        Factura f2 = Factura.builder().id(20L).numFactura("FA-002").build();

        when(facturaRepository.findById(10L)).thenReturn(Optional.of(f1));
        when(facturaRepository.findById(20L)).thenReturn(Optional.of(f2));
        when(ticketService.desvincularPorFactura(anyLong())).thenReturn(0);

        service.eliminarMasivo(List.of(10L, 20L));

        verify(facturaRepository).delete(f1);
        verify(facturaRepository).delete(f2);
    }

    @Test
    @DisplayName("eliminarMasivo con un id inexistente lanza ResourceNotFoundException (no hace catch silencioso, la transaccion de clase revierte el lote)")
    void eliminarMasivo_idInexistente_lanzaExcepcion() {
        Factura f1 = Factura.builder().id(10L).numFactura("FA-001").build();

        when(facturaRepository.findById(10L)).thenReturn(Optional.of(f1));
        when(facturaRepository.findById(999L)).thenReturn(Optional.empty());
        when(ticketService.desvincularPorFactura(anyLong())).thenReturn(0);

        assertThatThrownBy(() -> service.eliminarMasivo(List.of(10L, 999L)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("eliminarMasivo con un id duplicado en el lote lo procesa una sola vez")
    void eliminarMasivo_idDuplicado_procesaUnaSolaVez() {
        Factura f1 = Factura.builder().id(10L).numFactura("FA-001").build();

        when(facturaRepository.findById(10L)).thenReturn(Optional.of(f1));
        when(ticketService.desvincularPorFactura(anyLong())).thenReturn(0);

        service.eliminarMasivo(List.of(10L, 10L));

        verify(facturaRepository, org.mockito.Mockito.times(1)).delete(f1);
    }

    @Test
    @DisplayName("tras importar una factura CEPSA/MOEVE, invoca la reclasificación automática TARJETA->VIAT con las tarjetas tocadas (dryRun=false)")
    void importar_cepsaMoeve_invocaReclasificacionAutomatica() throws Exception {
        Proveedor cepsa = new Proveedor();
        cepsa.setId(2L);
        cepsa.setCodigo("MOEVE_CEPSA");
        cepsa.setNombre("Moeve/Cepsa");
        when(proveedorRepository.findById(2L)).thenReturn(Optional.of(cepsa));

        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(false, null, null));
        when(facturaParser.parse(any(), any())).thenReturn(facturaParseResultConUnaOperacion());
        when(facturaImportValidator.validar(any(Factura.class))).thenReturn(List.of());
        when(reclasificarTarjetasAViatService.reclasificarTarjetasTocadas(any(), anyBoolean(), anyString()))
                .thenReturn(new ReclasificarTarjetasAViatResponse(false, 0, 0, 0, List.of(), List.of()));

        service.importar(2L, pdfFile(), extractoFile());

        org.mockito.Mockito.verify(reclasificarTarjetasAViatService)
                .reclasificarTarjetasTocadas(any(), eq(false), anyString());
    }

    @Test
    @DisplayName("tras importar una factura REPSOL, NO invoca la reclasificación TARJETA->VIAT (fuera de alcance, solo Cepsa/Moeve)")
    void importar_repsol_noInvocaReclasificacionAutomatica() throws Exception {
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(false, null, null));
        when(facturaParser.parse(any(), any())).thenReturn(facturaParseResultConUnaOperacion());
        when(facturaImportValidator.validar(any(Factura.class))).thenReturn(List.of());

        service.importar(1L, pdfFile(), null);

        org.mockito.Mockito.verifyNoInteractions(reclasificarTarjetasAViatService);
    }

    @Test
    @DisplayName("si la tarjeta facturada ya existe pero esta soft-deleted, la restaura antes de vincularla "
            + "(mismo bug ya corregido en ListadoTarjetasImportService: 'ya existia' sin restore() la deja "
            + "invisible en los listados pese a estar vinculada a la factura)")
    void importar_tarjetaEncontradaSoftDeleted_laRestaura() throws Exception {
        com.tecozam.bills.tarjeta.domain.Tarjeta tarjetaEliminada = com.tecozam.bills.tarjeta.domain.Tarjeta.builder()
                .numeroTarjeta("1234567890123456")
                .proveedor(proveedor)
                .build();
        tarjetaEliminada.setId(99L);
        tarjetaEliminada.softDelete();
        assertThat(tarjetaEliminada.isEliminado()).isTrue();

        when(tarjetaRepository.findByNumeroTarjeta(anyString())).thenReturn(Optional.of(tarjetaEliminada));
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(false, null, null));
        when(facturaParser.parse(any(), any())).thenReturn(facturaParseResultConUnaOperacion());
        when(facturaImportValidator.validar(any(Factura.class))).thenReturn(List.of());

        service.importar(1L, pdfFile(), null);

        assertThat(tarjetaEliminada.isEliminado()).isFalse();
        verify(tarjetaRepository).save(tarjetaEliminada);
    }

    @Test
    @DisplayName("v1.0.24 S3: la tarjeta que crea la factura queda marcada, con el alias y el conductor de su bloque (caso real: la 4141 de Tiago)")
    void importar_tarjetaNueva_quedaMarcadaConAliasYConductor() throws Exception {
        FacturaParseResult resultado = facturaParseResultConUnaOperacion();
        TarjetaResumen tr = resultado.getFactura().getTarjetaResumenes().get(0);
        tr.setAlias("T.GOUVEIA");
        tr.setConductor("TIAGO GOUVEIA");
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(false, null, null));
        when(facturaParser.parse(any(), any())).thenReturn(resultado);
        when(facturaImportValidator.validar(any(Factura.class))).thenReturn(List.of());

        service.importar(1L, pdfFile(), null);

        ArgumentCaptor<com.tecozam.bills.tarjeta.domain.Tarjeta> captor =
                ArgumentCaptor.forClass(com.tecozam.bills.tarjeta.domain.Tarjeta.class);
        verify(tarjetaRepository).save(captor.capture());
        com.tecozam.bills.tarjeta.domain.Tarjeta creada = captor.getValue();
        assertThat(creada.isCreadaDesdeFactura()).isTrue();
        assertThat(creada.getAliasFactura()).isEqualTo("T.GOUVEIA");
        assertThat(creada.getConductorFactura()).isEqualTo("TIAGO GOUVEIA");
        assertThat(creada.getAlias()).isEqualTo("T.GOUVEIA");
    }

    @Test
    @DisplayName("v1.0.24 S3: una tarjeta que ya estaba en el maestro no se marca ni se toca")
    void importar_tarjetaExistente_noSeMarca() throws Exception {
        com.tecozam.bills.tarjeta.domain.Tarjeta existente = com.tecozam.bills.tarjeta.domain.Tarjeta.builder()
                .numeroTarjeta("1234567890123456").alias("Furgoneta obra").proveedor(proveedor).build();
        existente.setId(98L);
        when(tarjetaRepository.findByNumeroTarjeta(anyString())).thenReturn(Optional.of(existente));
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(false, null, null));
        when(facturaParser.parse(any(), any())).thenReturn(facturaParseResultConUnaOperacion());
        when(facturaImportValidator.validar(any(Factura.class))).thenReturn(List.of());

        service.importar(1L, pdfFile(), null);

        assertThat(existente.isCreadaDesdeFactura()).isFalse();
        assertThat(existente.getAliasFactura()).isNull();
        assertThat(existente.getConductorFactura()).isNull();
        org.mockito.Mockito.verify(tarjetaRepository, org.mockito.Mockito.never())
                .save(any(com.tecozam.bills.tarjeta.domain.Tarjeta.class));
    }

    private FacturaParseResult facturaParseResultConUnaOperacion() {
        Factura factura = Factura.builder()
                .numFactura("FA-TEST-001")
                .totalFactura(new BigDecimal("74.00"))
                .build();
        TarjetaResumen tr = TarjetaResumen.builder()
                .numTarjeta("1234567890123456")
                .conductor("Conductor de prueba")
                .operaciones(new java.util.ArrayList<>())
                .build();
        Operacion op = Operacion.builder()
                .fechaHora(LocalDateTime.now())
                .conceptoUnificado(ConceptoUnificado.DIESEL.name())
                .importeTotal(new BigDecimal("74.00"))
                .build();
        tr.getOperaciones().add(op);
        factura.getTarjetaResumenes().add(tr);
        return FacturaParseResult.builder()
                .factura(factura)
                .conceptos(List.of())
                .tarjetaResumenes(List.of(tr))
                .build();
    }

    private MockMultipartFile pdfFile() {
        return new MockMultipartFile("facturaPdf", "factura.pdf", "application/pdf", "contenido".getBytes());
    }

    private MockMultipartFile extractoFile() {
        return new MockMultipartFile("extractoPdf", "extracto.pdf", "application/pdf", "contenido".getBytes());
    }

    private MockMultipartFile excelFile() {
        return new MockMultipartFile("facturaPdf", "factura.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "contenido".getBytes());
    }

    @Test
    @DisplayName("acepta un Excel (.xlsx) como archivo de factura, no solo PDF")
    void importar_excel_seAcepta() throws Exception {
        when(configuracionImportService.obtener())
                .thenReturn(new ConfiguracionImportDTO(true, null, null));
        when(facturaParser.parse(any(), any())).thenReturn(facturaParseResultConUnaOperacion());
        when(facturaImportValidator.validar(any(Factura.class))).thenReturn(List.of());

        ImportarFacturaResponse response = service.importar(1L, excelFile(), null);

        assertThat(response).isNotNull();
        verify(facturaRepository).save(any(Factura.class));
    }

    // ── Marcar como revisada (odd/tasks/paquete-cotejo-b.md, S3) ──

    @Test
    @DisplayName("marcarRevisada solo quita requiereRevisionManual y guarda: el cotejo va aparte (recotejarPendientes) para que un fallo del cotejo no revierta el flag")
    void marcarRevisada_soloGuardaElFlag() {
        Factura factura = Factura.builder().id(10L).numFactura("FA-001").requiereRevisionManual(true).build();
        when(facturaRepository.findById(10L)).thenReturn(Optional.of(factura));

        var dto = service.marcarRevisada(10L);

        assertThat(factura.isRequiereRevisionManual()).isFalse();
        assertThat(dto.requiereRevisionManual()).isFalse();
        verify(facturaRepository).save(factura);
        org.mockito.Mockito.verifyNoInteractions(ticketService);
    }

    @Test
    @DisplayName("marcarRevisadas marca todas las facturas del lote (ids repetidos una sola vez) y no coteja: el cotejo va aparte, una sola vez")
    void marcarRevisadas_marcaTodasSinCotejar() {
        Factura a = Factura.builder().id(10L).numFactura("FA-001").requiereRevisionManual(true).build();
        Factura b = Factura.builder().id(11L).numFactura("FA-002").requiereRevisionManual(true).build();
        when(facturaRepository.findById(10L)).thenReturn(Optional.of(a));
        when(facturaRepository.findById(11L)).thenReturn(Optional.of(b));

        service.marcarRevisadas(List.of(10L, 11L, 10L));

        assertThat(a.isRequiereRevisionManual()).isFalse();
        assertThat(b.isRequiereRevisionManual()).isFalse();
        verify(facturaRepository).save(a);
        verify(facturaRepository).save(b);
        org.mockito.Mockito.verifyNoInteractions(ticketService);
    }

    @Test
    @DisplayName("marcarRevisadas con una factura inexistente lanza 404 (la transaccion revierte el lote entero)")
    void marcarRevisadas_idInexistente_lanzaExcepcion() {
        when(facturaRepository.findById(99L)).thenReturn(Optional.empty());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.marcarRevisadas(List.of(99L)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("recotejarPendientes lanza el mismo cotejo que tras un import")
    void recotejarPendientes_lanzaElCotejo() {
        service.recotejarPendientes();

        verify(ticketService).cotejarPendientes();
    }

    @Test
    @DisplayName("recotejarPendientes no propaga un error del cotejo (solo se registra en el log)")
    void recotejarPendientes_errorEnCotejo_noSePropaga() {
        when(ticketService.cotejarPendientes()).thenThrow(new IllegalStateException("fallo simulado del cotejo"));

        org.assertj.core.api.Assertions.assertThatCode(() -> service.recotejarPendientes())
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("recotejarPendientes corre fuera de cualquier transaccion (NOT_SUPPORTED): el cotejo abre la suya y si falla no marca rollback-only la de marcarRevisada")
    void recotejarPendientes_fueraDeTransaccion() throws Exception {
        var anotacion = FacturaService.class.getMethod("recotejarPendientes")
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);

        assertThat(anotacion).isNotNull();
        assertThat(anotacion.propagation())
                .isEqualTo(org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED);
    }

    @Test
    @DisplayName("marcarRevisada de una factura inexistente lanza ResourceNotFoundException (404)")
    void marcarRevisada_inexistente_lanzaExcepcion() {
        when(facturaRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.marcarRevisada(999L))
                .isInstanceOf(ResourceNotFoundException.class);
        org.mockito.Mockito.verifyNoInteractions(ticketService);
    }

    @Test
    @DisplayName("el FacturaDTO expone requiereRevisionManual")
    void findById_exponeRequiereRevisionManual() {
        Factura factura = Factura.builder().id(10L).numFactura("FA-001").requiereRevisionManual(true).build();
        when(facturaRepository.findById(10L)).thenReturn(Optional.of(factura));

        assertThat(service.findById(10L).requiereRevisionManual()).isTrue();
    }

    // ── Mensaje de extracto obligatorio (S8) ──

    @Test
    @DisplayName("sin extracto para CEPSA/MOEVE, el mensaje dice que el extracto puede ser PDF o Excel")
    void importar_cepsaSinExtracto_mensajeExtractoPdfOExcel() {
        Proveedor cepsa = new Proveedor();
        cepsa.setId(2L);
        cepsa.setCodigo("MOEVE_CEPSA");
        cepsa.setNombre("Moeve/Cepsa");
        when(proveedorRepository.findById(2L)).thenReturn(Optional.of(cepsa));

        assertThatThrownBy(() -> service.importar(2L, pdfFile(), null))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.BusinessException.class)
                .hasMessage("Para facturas de Moeve/Cepsa es obligatorio adjuntar el extracto (PDF o Excel) junto con la factura.");
    }

    @Test
    @DisplayName("rechaza formatos que no son PDF ni Excel (p.ej. imagenes, Word)")
    void importar_formatoNoSoportado_lanzaExcepcion() {
        MockMultipartFile imagen = new MockMultipartFile("facturaPdf", "factura.jpg", "image/jpeg", "contenido".getBytes());

        assertThatThrownBy(() -> service.importar(1L, imagen, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PDF")
                .hasMessageContaining("Excel");

        org.mockito.Mockito.verifyNoInteractions(facturaRepository);
    }
}
