package com.tecozam.bills.ticket.application;

import com.tecozam.bills.admin.application.ConfiguracionImportService;
import com.tecozam.bills.admin.dto.ConfiguracionImportDTO;
import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioRepository;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.infrastructure.persistence.OperacionRepository;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.infrastructure.storage.FileStorageService;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.tarjeta.domain.TarjetaAsignacion;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaAsignacionRepository;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.ticket.domain.Ticket;
import com.tecozam.bills.ticket.domain.TicketLinea;
import com.tecozam.bills.ticket.domain.TipoGasto;
import com.tecozam.bills.ticket.dto.CreateTicketManualRequest;
import com.tecozam.bills.ticket.dto.CreateTicketOcrValidadoRequest;
import com.tecozam.bills.ticket.dto.LineaOcrDTO;
import com.tecozam.bills.ticket.dto.TicketDTO;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketLineaRepository;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import com.tecozam.bills.vehiculo.domain.CategoriaRecurso;
import com.tecozam.bills.vehiculo.domain.Vehiculo;
import com.tecozam.bills.vehiculo.infrastructure.persistence.VehiculoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketServiceTest {

    @Mock TicketRepository ticketRepository;
    @Mock OperacionRepository operacionRepository;
    @Mock ProveedorRepository proveedorRepository;
    @Mock TrabajadorRepository trabajadorRepository;
    @Mock TarjetaRepository tarjetaRepository;
    @Mock TarjetaAsignacionRepository tarjetaAsignacionRepository;
    @Mock VehiculoRepository vehiculoRepository;
    @Mock UsuarioRepository usuarioRepository;
    @Mock UsuarioCampoRepository usuarioCampoRepository;
    @Mock FileStorageService fileStorageService;
    @Mock TicketLineaRepository ticketLineaRepository;
    @Mock ConfiguracionImportService configuracionImportService;

    TicketService service;

    Trabajador trabajador;
    Tarjeta tarjeta;
    Vehiculo vehiculo;

    @BeforeEach
    void setUp() {
        service = new TicketService(ticketRepository, operacionRepository, proveedorRepository,
                trabajadorRepository, tarjetaRepository, tarjetaAsignacionRepository, vehiculoRepository,
                usuarioRepository, usuarioCampoRepository, fileStorageService,
                new TicketLineaPlausibilidadValidator(), ticketLineaRepository, configuracionImportService);
        org.mockito.Mockito.lenient().when(configuracionImportService.obtener())
                .thenReturn(new ConfiguracionImportDTO(true, null, null));
        // Su factura ya esta importada: sin candidata, la operacion no existe
        org.mockito.Mockito.lenient().when(operacionRepository.countPosteriores(anyBoolean(), any(), any())).thenReturn(1L);

        trabajador = new Trabajador();
        trabajador.setId(2L);

        tarjeta = Tarjeta.builder().numeroTarjeta("708011008022419012").alias("X9371509K").build();
        tarjeta.setId(200L);

        vehiculo = new Vehiculo();
        vehiculo.setId(1L);
        vehiculo.setMatricula("1234ABC");
    }

    @Test
    @DisplayName("createOcrValidado rellena numTarjeta4ultimos con los ultimos 4 digitos de la tarjeta (bug real: se guardaba null, rompiendo el cotejo por lote sin filtro de tarjeta)")
    void createOcrValidado_rellenaNumTarjeta4ultimos() {
        UsuarioCampo campo = new UsuarioCampo();
        campo.setUsername("campo1");
        campo.setTrabajador(trabajador);
        when(usuarioCampoRepository.findByUsername("campo1")).thenReturn(Optional.of(campo));

        when(tarjetaRepository.findById(200L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaAsignacionRepository.findActivaByTarjetaIdAndTrabajadorId(eq(200L), eq(2L), any(LocalDate.class)))
                .thenReturn(Optional.of(new TarjetaAsignacion()));
        when(vehiculoRepository.findById(1L)).thenReturn(Optional.of(vehiculo));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateTicketOcrValidadoRequest request = new CreateTicketOcrValidadoRequest(
                200L, null, CategoriaRecurso.VEHICULO, 1L, 5L, null, TipoGasto.COMBUSTIBLE,
                List.of(new LineaOcrDTO(0, "P.A. MARCO CANAVESES SOALHÕES",
                        LocalDateTime.of(2026, 6, 5, 16, 23), "GASOLEO", null, null, null,
                        new BigDecimal("28.56"), new BigDecimal("1.961"), new BigDecimal("52.30"))));

        service.createOcrValidado("campo1", request, request.lineas(), List.of());

        ArgumentCaptor<Ticket> captor = ArgumentCaptor.forClass(Ticket.class);
        verify(ticketRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        assertThat(captor.getAllValues().get(0).getNumTarjeta4ultimos()).isEqualTo("9012");
    }

    @Test
    @DisplayName("S1 v1.0.26: si la foto no se puede guardar, el ticket se crea igual y sus observaciones dicen por qué (caso real: producción, 21/12)")
    void createOcrValidado_fotoNoGuardada_loDiceEnObservaciones() throws Exception {
        UsuarioCampo campo = new UsuarioCampo();
        campo.setUsername("campo1");
        campo.setTrabajador(trabajador);
        when(usuarioCampoRepository.findByUsername("campo1")).thenReturn(Optional.of(campo));
        when(tarjetaRepository.findById(200L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaAsignacionRepository.findActivaByTarjetaIdAndTrabajadorId(eq(200L), eq(2L), any(LocalDate.class)))
                .thenReturn(Optional.of(new TarjetaAsignacion()));
        when(vehiculoRepository.findById(1L)).thenReturn(Optional.of(vehiculo));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(fileStorageService.saveTicketFoto(any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenThrow(new java.nio.file.AccessDeniedException("/app/uploads/tickets/2026/12"));

        CreateTicketOcrValidadoRequest request = new CreateTicketOcrValidadoRequest(
                200L, null, CategoriaRecurso.VEHICULO, 1L, 5L, null, TipoGasto.COMBUSTIBLE,
                List.of(new LineaOcrDTO(0, "SIMANCAS II", LocalDateTime.of(2026, 12, 20, 20, 0), "DIESEL",
                        null, null, null, new BigDecimal("40.74"), new BigDecimal("1.759"), new BigDecimal("71.66"))));
        var foto = new org.springframework.mock.web.MockMultipartFile("imagenes", "f.jpg", "image/jpeg", new byte[]{1, 2});

        TicketDTO creado = service.createOcrValidado("campo1", request, request.lineas(), List.of(foto));

        assertThat(creado.observaciones())
                .contains("Foto no guardada en el servidor")
                .contains("AccessDeniedException")
                .contains("/app/uploads/tickets/2026/12");
        assertThat(creado.lineas()).singleElement().extracting(TicketDTO.TicketLineaDTO::fotoUrl).isNull();
    }

    @Test
    @DisplayName("createOcrValidado con discrepancia de precio vincula la operacion y marca INCIDENCIA de inmediato — bug real: antes se quedaba callado en PENDIENTE hasta pulsar Re-cotejar a mano")
    void createOcrValidado_conDiscrepancia_marcaIncidenciaDeInmediato() {
        UsuarioCampo campo = new UsuarioCampo();
        campo.setUsername("campo1");
        campo.setTrabajador(trabajador);
        when(usuarioCampoRepository.findByUsername("campo1")).thenReturn(Optional.of(campo));

        when(tarjetaRepository.findById(200L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaAsignacionRepository.findActivaByTarjetaIdAndTrabajadorId(eq(200L), eq(2L), any(LocalDate.class)))
                .thenReturn(Optional.of(new TarjetaAsignacion()));
        when(vehiculoRepository.findById(1L)).thenReturn(Optional.of(vehiculo));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        Operacion operacionConPrecioDistinto = Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 6, 5, 16, 23))
                .importeTotal(new BigDecimal("40.00"))
                .build();
        operacionConPrecioDistinto.setId(99L);
        when(operacionRepository.findParaCotejoConTarjetaExacta(any(), any(), eq("708011008022419012"), any()))
                .thenReturn(List.of(operacionConPrecioDistinto));

        CreateTicketOcrValidadoRequest request = new CreateTicketOcrValidadoRequest(
                200L, null, CategoriaRecurso.VEHICULO, 1L, 5L, null, TipoGasto.COMBUSTIBLE,
                List.of(new LineaOcrDTO(0, "P.A. MARCO CANAVESES SOALHÕES",
                        LocalDateTime.of(2026, 6, 5, 16, 23), "GASOLEO", null, null, null,
                        new BigDecimal("28.56"), new BigDecimal("1.961"), new BigDecimal("52.30"))));

        var resultado = service.createOcrValidado("campo1", request, request.lineas(), List.of());

        assertThat(resultado.estadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(resultado.tipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
        assertThat(resultado.operacionCotejadaId()).isNotNull();
    }

    @Test
    @DisplayName("escalarTicketsAntiguos escala a INCIDENCIA los tickets PENDIENTE/SIN_COINCIDENCIA con mas de 30 dias desde la fecha de la operacion")
    void escalarTicketsAntiguos_escalaLosSuficientementeAntiguos() {
        Ticket viejo = Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .fechaHora(LocalDateTime.now().minusDays(35))
                .importeTotal(new BigDecimal("52.30"))
                .build();
        Ticket reciente = Ticket.builder()
                .estadoCotejo("SIN_COINCIDENCIA")
                .fechaHora(LocalDateTime.now().minusDays(10))
                .importeTotal(new BigDecimal("40.00"))
                .build();

        when(ticketRepository.findByEstadoCotejoIn(List.of("PENDIENTE", "SIN_COINCIDENCIA")))
                .thenReturn(List.of(viejo, reciente));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        int escalados = service.escalarTicketsAntiguos();

        assertThat(escalados).isEqualTo(1);
        assertThat(viejo.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(viejo.getTipoIncidencia()).isEqualTo("SIN_COTEJAR_1_MES");
        assertThat(reciente.getEstadoCotejo()).isEqualTo("SIN_COINCIDENCIA");
    }

    @Test
    @DisplayName("candidatosParaVincular devuelve tickets sin operacion vinculada sin importar su estadoCotejo "
            + "— bug real: el picker de \"Vincular a ticket\" solo pedia PENDIENTE y un ticket escalado a "
            + "INCIDENCIA por llevar mas de un mes sin cotejar nunca aparecia en el buscador")
    void candidatosParaVincular_incluyeIncidenciaSinOperacion() {
        Ticket incidenciaSinVincular = Ticket.builder()
                .estadoCotejo("INCIDENCIA")
                .tipoIncidencia("SIN_COTEJAR_1_MES")
                .importeTotal(new BigDecimal("60.95"))
                .build();

        when(ticketRepository.findSinOperacionVinculada()).thenReturn(List.of(incidenciaSinVincular));

        var candidatos = service.candidatosParaVincular();

        assertThat(candidatos).hasSize(1);
        assertThat(candidatos.get(0).estadoCotejo()).isEqualTo("INCIDENCIA");
    }

    @Test
    @DisplayName("eliminar hace borrado logico (softDelete), no borra la fila")
    void eliminar_hacesBorradoLogico() {
        Ticket ticket = Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .importeTotal(new BigDecimal("52.30"))
                .build();
        ticket.setId(10L);

        when(ticketRepository.findById(10L)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        service.eliminar(10L);

        assertThat(ticket.isEliminado()).isTrue();
        assertThat(ticket.getEliminadoEn()).isNotNull();
        verify(ticketRepository).save(ticket);
    }

    @Test
    @DisplayName("eliminar sobre un ticket inexistente lanza ResourceNotFoundException")
    void eliminar_ticketInexistente_lanzaExcepcion() {
        when(ticketRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.eliminar(999L))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("eliminarMasivo hace borrado logico de todos los tickets indicados")
    void eliminarMasivo_marcaVariosTicketsComoEliminados() {
        Ticket t1 = Ticket.builder().estadoCotejo("PENDIENTE").importeTotal(new BigDecimal("10.00")).build();
        t1.setId(1L);
        Ticket t2 = Ticket.builder().estadoCotejo("PENDIENTE").importeTotal(new BigDecimal("20.00")).build();
        t2.setId(2L);

        when(ticketRepository.findById(1L)).thenReturn(Optional.of(t1));
        when(ticketRepository.findById(2L)).thenReturn(Optional.of(t2));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        service.eliminarMasivo(List.of(1L, 2L));

        assertThat(t1.isEliminado()).isTrue();
        assertThat(t2.isEliminado()).isTrue();
        verify(ticketRepository).save(t1);
        verify(ticketRepository).save(t2);
    }

    @Test
    @DisplayName("eliminarMasivo con un id inexistente lanza ResourceNotFoundException")
    void eliminarMasivo_idInexistente_lanzaExcepcion() {
        Ticket t1 = Ticket.builder().estadoCotejo("PENDIENTE").importeTotal(new BigDecimal("10.00")).build();
        t1.setId(1L);

        when(ticketRepository.findById(1L)).thenReturn(Optional.of(t1));
        when(ticketRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.eliminarMasivo(List.of(1L, 999L)))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException.class);
    }

    // ─── Autoservicio: eliminarPropio / actualizarPropio ───────────────────────

    private void mockTrabajadorCampo(String username, Trabajador t) {
        UsuarioCampo campo = new UsuarioCampo();
        campo.setUsername(username);
        campo.setTrabajador(t);
        when(usuarioCampoRepository.findByUsername(username)).thenReturn(Optional.of(campo));
    }

    @Test
    @DisplayName("eliminarPropio borra (logico) un ticket propio en PENDIENTE")
    void eliminarPropio_propioYPendiente_hacesBorradoLogico() {
        mockTrabajadorCampo("campo1", trabajador);
        Ticket ticket = Ticket.builder()
                .trabajador(trabajador)
                .estadoCotejo("PENDIENTE")
                .importeTotal(new BigDecimal("3.30"))
                .build();
        ticket.setId(50L);
        when(ticketRepository.findById(50L)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        service.eliminarPropio("campo1", 50L);

        assertThat(ticket.isEliminado()).isTrue();
        verify(ticketRepository).save(ticket);
    }

    @Test
    @DisplayName("eliminarPropio sobre un ticket de OTRO trabajador lanza BusinessException")
    void eliminarPropio_deOtroTrabajador_lanzaExcepcion() {
        mockTrabajadorCampo("campo1", trabajador);
        Trabajador otro = new Trabajador();
        otro.setId(99L);
        Ticket ticket = Ticket.builder()
                .trabajador(otro)
                .estadoCotejo("PENDIENTE")
                .importeTotal(new BigDecimal("3.30"))
                .build();
        ticket.setId(50L);
        when(ticketRepository.findById(50L)).thenReturn(Optional.of(ticket));

        assertThatThrownBy(() -> service.eliminarPropio("campo1", 50L))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.BusinessException.class);
        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    @Test
    @DisplayName("eliminarPropio sobre un ticket ya COTEJADO lanza BusinessException")
    void eliminarPropio_noPendiente_lanzaExcepcion() {
        mockTrabajadorCampo("campo1", trabajador);
        Ticket ticket = Ticket.builder()
                .trabajador(trabajador)
                .estadoCotejo("COTEJADO")
                .importeTotal(new BigDecimal("3.30"))
                .build();
        ticket.setId(50L);
        when(ticketRepository.findById(50L)).thenReturn(Optional.of(ticket));

        assertThatThrownBy(() -> service.eliminarPropio("campo1", 50L))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.BusinessException.class);
        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    @Test
    @DisplayName("actualizarPropio corrige los datos de un ticket propio en PENDIENTE")
    void actualizarPropio_propioYPendiente_actualizaCampos() {
        mockTrabajadorCampo("campo1", trabajador);
        Ticket ticket = Ticket.builder()
                .trabajador(trabajador)
                .estadoCotejo("PENDIENTE")
                .estacion("MAL ESCRITO")
                .importeTotal(new BigDecimal("3.30"))
                .build();
        ticket.setId(50L);
        when(ticketRepository.findById(50L)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        com.tecozam.bills.ticket.dto.ActualizarTicketPropioRequest request =
                new com.tecozam.bills.ticket.dto.ActualizarTicketPropioRequest(
                        "AP-68 SALIDA 12", LocalDateTime.of(2026, 11, 12, 11, 46),
                        new BigDecimal("3.30"), null, null, TipoGasto.PEAJE);

        var dto = service.actualizarPropio("campo1", 50L, request);

        assertThat(dto.estacion()).isEqualTo("AP-68 SALIDA 12");
        assertThat(dto.tipoGasto()).isEqualTo("PEAJE");
        verify(ticketRepository).save(ticket);
    }

    @Test
    @DisplayName("actualizarPropio sobre un ticket ya COTEJADO lanza BusinessException")
    void actualizarPropio_noPendiente_lanzaExcepcion() {
        mockTrabajadorCampo("campo1", trabajador);
        Ticket ticket = Ticket.builder()
                .trabajador(trabajador)
                .estadoCotejo("COTEJADO")
                .importeTotal(new BigDecimal("3.30"))
                .build();
        ticket.setId(50L);
        when(ticketRepository.findById(50L)).thenReturn(Optional.of(ticket));

        com.tecozam.bills.ticket.dto.ActualizarTicketPropioRequest request =
                new com.tecozam.bills.ticket.dto.ActualizarTicketPropioRequest(
                        "X", LocalDateTime.now(), new BigDecimal("3.30"), null, null, TipoGasto.PEAJE);

        assertThatThrownBy(() -> service.actualizarPropio("campo1", 50L, request))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.BusinessException.class);
        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    // ─── obtenerFotoLinea ───────────────────────────────────────────────────

    @Test
    @DisplayName("obtenerFotoLinea devuelve los bytes de la foto cuando el ticket es propio")
    void obtenerFotoLinea_propia_devuelveBytes() throws Exception {
        mockTrabajadorCampo("campo1", trabajador);
        Ticket ticket = Ticket.builder().trabajador(trabajador).build();
        TicketLinea linea = TicketLinea.builder().ticket(ticket).fotoUrl("uploads/tickets/2026/12/t_1_0.png").build();
        when(ticketLineaRepository.findById(7L)).thenReturn(Optional.of(linea));
        when(fileStorageService.leer("uploads/tickets/2026/12/t_1_0.png")).thenReturn(new byte[]{1, 2, 3});

        var foto = service.obtenerFotoLinea(7L, "campo1", false);

        assertThat(foto.bytes()).containsExactly(1, 2, 3);
        assertThat(foto.contentType()).isEqualTo("image/png");
    }

    @Test
    @DisplayName("obtenerFotoLinea con la foto apuntada en la BD pero ausente del almacen da 404 (caso tras actualizar)")
    void obtenerFotoLinea_fotoAusenteDelAlmacen_noEncontrada() throws Exception {
        Ticket ticket = Ticket.builder().trabajador(trabajador).build();
        TicketLinea linea = TicketLinea.builder().ticket(ticket).fotoUrl("uploads/tickets/2026/10/t_1_0.jpg").build();
        when(ticketLineaRepository.findById(7L)).thenReturn(Optional.of(linea));
        when(fileStorageService.leer("uploads/tickets/2026/10/t_1_0.jpg")).thenThrow(new java.nio.file.NoSuchFileException("t_1_0.jpg"));

        assertThatThrownBy(() -> service.obtenerFotoLinea(7L, "admin", true))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("obtenerFotoLinea de un ticket de OTRO trabajador lanza BusinessException")
    void obtenerFotoLinea_deOtroTrabajador_lanzaExcepcion() {
        mockTrabajadorCampo("campo1", trabajador);
        Trabajador otro = new Trabajador();
        otro.setId(99L);
        Ticket ticket = Ticket.builder().trabajador(otro).build();
        TicketLinea linea = TicketLinea.builder().ticket(ticket).fotoUrl("/no/importa.png").build();
        when(ticketLineaRepository.findById(7L)).thenReturn(Optional.of(linea));

        assertThatThrownBy(() -> service.obtenerFotoLinea(7L, "campo1", false))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.BusinessException.class);
    }

    @Test
    @DisplayName("obtenerFotoLinea como ADMIN puede ver la foto de cualquier trabajador")
    void obtenerFotoLinea_comoAdmin_puedeVerCualquierFoto() throws Exception {
        Trabajador otro = new Trabajador();
        otro.setId(99L);
        Ticket ticket = Ticket.builder().trabajador(otro).build();
        TicketLinea linea = TicketLinea.builder().ticket(ticket).fotoUrl("uploads/tickets/2026/12/t_2_0.jpg").build();
        when(ticketLineaRepository.findById(7L)).thenReturn(Optional.of(linea));
        when(fileStorageService.leer("uploads/tickets/2026/12/t_2_0.jpg")).thenReturn(new byte[]{9, 9});

        var foto = service.obtenerFotoLinea(7L, "admin", true);

        assertThat(foto.bytes()).containsExactly(9, 9);
    }

    @Test
    @DisplayName("cotejarPendientes vincula la operacion aunque el importe no coincida (tarjetas de flota facturan a precio pactado, distinto del ticket fisico) — bug real: antes quedaba en SIN_COINCIDENCIA")
    void cotejarPendientes_vinculaOperacionConImporteDistinto() {
        Ticket ticket = Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 4))
                .importeTotal(new BigDecimal("74.00"))
                .litros(new BigDecimal("44.90"))
                .numTarjeta4ultimos("5614")
                .build();

        Operacion operacion = Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 4))
                .importeTotal(new BigDecimal("63.27"))
                .cantidad(new BigDecimal("44.90"))
                .establecimiento("E.S. GEVORA")
                .build();

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("5614"), any()))
                .thenReturn(List.of(operacion));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
    }

    /** Factura real Moeve BA72400000032674, tarjeta ...4814: 36,36 L x 1,636 = 59,48, descuento LIS -3,527, final 55,95. */
    private Operacion operacionMoeve4814() {
        return Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 3, 4, 19, 19, 43))
                .importeTotal(new BigDecimal("55.95"))
                .dtoTotal(new BigDecimal("-3.527"))
                .cantidad(new BigDecimal("36.36"))
                .establecimiento("E.S. LOESSA I")
                .build();
    }

    private Ticket ticketMoeve4814() {
        return Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .fechaHora(LocalDateTime.of(2026, 3, 4, 19, 20, 10))
                .importeTotal(new BigDecimal("59.48"))
                .numTarjeta4ultimos("4814")
                .build();
    }

    @Test
    @DisplayName("cotejarPendientes coteja un ticket Moeve con la operacion aunque la factura traiga el importe tras el descuento de flota: el ticket muestra el de antes (caso real: ticket 59,48 vs factura 32674 55,95)")
    void cotejarPendientes_moeveCuadraConElImporteAntesDelDescuento() {
        Ticket ticket = ticketMoeve4814();
        Operacion operacion = operacionMoeve4814();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("4814"), any())).thenReturn(List.of(operacion));

        var resultado = service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getTipoIncidencia()).isNull();
        assertThat(resultado.cotejados()).isEqualTo(1);
    }

    @Test
    @DisplayName("Repsol: el ticket con el importe de surtidor cuadra con la operacion aunque la factura descuente 0,14 €/L (caso real ticket #554: 78,18 frente a 72,57, descuento 5,61 en positivo)")
    void cotejarPendientes_repsolCuadraConElImporteAntesDelDescuento() {
        Ticket ticket = Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .fechaHora(LocalDateTime.of(2026, 11, 9, 15, 40))
                .importeTotal(new BigDecimal("78.18"))
                .litros(new BigDecimal("40.09"))
                .numTarjeta4ultimos("3812")
                .build();
        Operacion operacion = Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 11, 9, 15, 40))
                .importe(new BigDecimal("78.18"))
                .dtoTotal(new BigDecimal("5.61"))
                .importeTotal(new BigDecimal("72.57"))
                .cantidad(new BigDecimal("40.09"))
                .establecimiento("CABECICOS BLANCOS CR 23.400")
                .build();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("3812"), any())).thenReturn(List.of(operacion));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getTipoIncidencia()).isNull();
    }

    @Test
    @DisplayName("cotejarPendientes pasa a COTEJADO una incidencia automatica 'precio no concuerda' que ya cuadra con el importe antes del descuento, y limpia el tipo y la observacion")
    void cotejarPendientes_reevaluaPrecioNoConcuerdaAutomatica() {
        Operacion operacion = operacionMoeve4814();
        Ticket ticket = ticketMoeve4814();
        ticket.setEstadoCotejo("INCIDENCIA");
        ticket.setTipoIncidencia("PRECIO_NO_CONCUERDA");
        ticket.setObservaciones("Auto-detectado: Importe ticket: 59,48€ vs operación: 55,95€ (diferencia >5%)");
        ticket.setOperacionCotejada(operacion);
        when(ticketRepository.findIncidenciasPrecioNoConcuerda()).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        var resultado = service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
        assertThat(ticket.getTipoIncidencia()).isNull();
        assertThat(ticket.getObservaciones()).isNull();
        assertThat(resultado.cotejados()).isEqualTo(1);
        verify(ticketRepository).saveAll(List.of(ticket));
    }

    /** Promocion Moeve ya guardada: dto_total es DECIMAL(10,2), asi que -1,444 queda en -1,44 igual que el total. */
    private Operacion promocionMoeveGuardada() {
        return Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 3, 26, 9, 11, 11))
                .conceptoUnificado("DESCUENTO")
                .importeTotal(new BigDecimal("-1.44"))
                .dtoTotal(new BigDecimal("-1.44"))
                .build();
    }

    @Test
    @DisplayName("una promocion Moeve (descuento == total, importe antes del descuento 0) no cuadra con un repostaje: sigue siendo PRECIO_NO_CONCUERDA")
    void cotejarPendientes_promocionMoeveNoCuadraConUnRepostaje() {
        Ticket ticket = Ticket.builder().estadoCotejo("PENDIENTE").fechaHora(LocalDateTime.of(2026, 3, 26, 9, 12))
                .importeTotal(new BigDecimal("52.90")).numTarjeta4ultimos("6114").build();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("6114"), any())).thenReturn(List.of(promocionMoeveGuardada()));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
    }

    @Test
    @DisplayName("una incidencia de precio automatica vinculada a una promocion Moeve no pasa a COTEJADO al re-cotejar")
    void cotejarPendientes_noReevaluaIncidenciaVinculadaAUnaPromocion() {
        Ticket ticket = ticketMoeve4814();
        ticket.setEstadoCotejo("INCIDENCIA");
        ticket.setTipoIncidencia("PRECIO_NO_CONCUERDA");
        ticket.setObservaciones("Auto-detectado: Importe ticket: 59,48€ vs operación: -1,44€ (diferencia >5%)");
        Operacion promocion = promocionMoeveGuardada();
        promocion.setFechaHora(ticket.getFechaHora()); // misma hora: solo puede pararlo el importe
        ticket.setOperacionCotejada(promocion);
        when(ticketRepository.findIncidenciasPrecioNoConcuerda()).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
    }

    @Test
    @DisplayName("una incidencia de precio ya resuelta no se reevalua aunque su observacion sea automatica")
    void cotejarPendientes_noReevaluaPrecioResuelto() {
        Ticket ticket = ticketMoeve4814();
        ticket.setEstadoCotejo("INCIDENCIA");
        ticket.setTipoIncidencia("PRECIO_NO_CONCUERDA");
        ticket.setObservaciones("Auto-detectado: Importe ticket: 59,48€ vs operación: 55,95€ (diferencia >5%)");
        ticket.setOperacionCotejada(operacionMoeve4814());
        ticket.setResueltoEn(LocalDateTime.of(2026, 12, 1, 10, 0));
        when(ticketRepository.findIncidenciasPrecioNoConcuerda()).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
    }

    @Test
    @DisplayName("una persona que vuelve a marcar la incidencia sin escribir observacion la saca de las automaticas: el cotejo ya no la reevalua")
    void marcarIncidenciaSinObservacion_dejaDeSerAutomatica() {
        Ticket ticket = ticketMoeve4814();
        ticket.setEstadoCotejo("INCIDENCIA");
        ticket.setTipoIncidencia("PRECIO_NO_CONCUERDA");
        ticket.setObservaciones("Auto-detectado: Importe ticket: 59,48€ vs operación: 55,95€ (diferencia >5%)");
        ticket.setOperacionCotejada(operacionMoeve4814());
        when(ticketRepository.findById(7L)).thenReturn(java.util.Optional.of(ticket));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        service.marcarIncidencia(7L, "", null, null);

        assertThat(ticket.getObservaciones()).doesNotStartWith("Auto-detectado")
                .contains("Importe ticket: 59,48€ vs operación: 55,95€");
        when(ticketRepository.findIncidenciasPrecioNoConcuerda()).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        service.cotejarPendientes();
        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
    }

    @Test
    @DisplayName("cotejarPendientes no toca una incidencia 'precio no concuerda' que ya ha revisado una persona")
    void cotejarPendientes_noReevaluaPrecioRevisadoPorUnaPersona() {
        Ticket ticket = ticketMoeve4814();
        ticket.setEstadoCotejo("INCIDENCIA");
        ticket.setTipoIncidencia("PRECIO_NO_CONCUERDA");
        ticket.setObservaciones("El gestor lo esta revisando con la gasolinera");
        ticket.setOperacionCotejada(operacionMoeve4814());
        when(ticketRepository.findIncidenciasPrecioNoConcuerda()).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
    }

    @Test
    @DisplayName("cotejarPendientes descarta el cargo anulado y su anulacion: coteja con el cargo bueno (factura real A260737025, tarjeta ...3556) — antes quedaba MULTIPLE")
    void cotejarPendientes_descartaCargoAnuladoYCotejaConElBueno() {
        Ticket ticket = ticketAnulacion("53.00", "32.94", 12, 8);
        com.tecozam.bills.factura.domain.TarjetaResumen tr = resumenConId(7L);
        Operacion anulado = opResumen(1L, tr, 12, 6, "53.00", "32.94");
        Operacion anulacion = opResumen(2L, tr, 12, 7, "-53.00", "32.94");
        Operacion bueno = opResumen(3L, tr, 12, 8, "53.00", "32.94");

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("3556"), any()))
                .thenReturn(List.of(anulado, anulacion, bueno));
        when(operacionRepository.findByFacturaIdAndTarjetaResumenId(70L, 7L)).thenReturn(List.of(anulado, anulacion, bueno));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(bueno);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    @Test
    @DisplayName("cotejarPendientes: un cargo anulado sin cargo bueno no es un gasto real, el ticket no se coteja con el")
    void cotejarPendientes_cargoAnuladoSinRecarga_noSeCoteja() {
        Ticket ticket = ticketAnulacion("74.69", "40.84", 18, 0);
        com.tecozam.bills.factura.domain.TarjetaResumen tr = resumenConId(8L);
        Operacion anulado = opResumen(4L, tr, 17, 57, "74.69", "40.84");
        Operacion anulacion = opResumen(5L, tr, 18, 1, "-74.69", "40.84");

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("3556"), any()))
                .thenReturn(List.of(anulado, anulacion));
        when(operacionRepository.findByFacturaIdAndTarjetaResumenId(80L, 8L)).thenReturn(List.of(anulado, anulacion));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isNull();
        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");
        assertThat(ticket.getObservaciones()).startsWith("Auto-detectado").contains("anulad");
    }

    @Test
    @DisplayName("cotejarPendientes: si la busqueda por tarjeta exacta solo trae el par anulado, prueba por los ultimos 4 de la misma Tarjeta")
    void cotejarPendientes_exactaSoloConParAnulado_pruebaUltimos4() {
        com.tecozam.bills.tarjeta.domain.Tarjeta tarjeta = new com.tecozam.bills.tarjeta.domain.Tarjeta();
        tarjeta.setId(30L);
        tarjeta.setNumeroTarjeta("7078833651673556");
        Ticket ticket = ticketAnulacion("53.00", "32.94", 12, 8);
        ticket.setTarjeta(tarjeta);
        com.tecozam.bills.factura.domain.TarjetaResumen exacto = resumenConId(10L);
        exacto.setTarjeta(tarjeta);
        com.tecozam.bills.factura.domain.TarjetaResumen otroNumero = resumenConId(11L);
        otroNumero.setTarjeta(tarjeta);
        Operacion anulado = opResumen(7L, exacto, 12, 6, "53.00", "32.94");
        Operacion anulacion = opResumen(8L, exacto, 12, 7, "-53.00", "32.94");
        Operacion bueno = opResumen(9L, otroNumero, 12, 8, "53.00", "32.94");

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjetaExacta(any(), any(), eq("7078833651673556"), any()))
                .thenReturn(List.of(anulado, anulacion));
        when(operacionRepository.findByFacturaIdAndTarjetaResumenId(100L, 10L)).thenReturn(List.of(anulado, anulacion));
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("3556"), any())).thenReturn(List.of(bueno));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(bueno);
    }

    @Test
    @DisplayName("cotejarPendientes reintenta un MULTIPLE sin operacion: si la ambiguedad desaparece queda COTEJADO (ticket de una factura marcada como revisada antes de la v1.0.21)")
    void cotejarPendientes_reintentaMultipleSinOperacion() {
        Ticket ticket = ticketReintentable("MULTIPLE", null, null);
        Operacion operacion = operacionTicket508();

        when(ticketRepository.findByEstadoCotejoIn(List.of("SIN_COINCIDENCIA", "INCIDENCIA", "MULTIPLE"))).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(operacion));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
    }

    private Ticket ticketAnulacion(String importe, String litros, int hora, int minuto) {
        return Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .fechaHora(LocalDateTime.of(2026, 7, 12, hora, minuto))
                .importeTotal(new BigDecimal(importe))
                .litros(new BigDecimal(litros))
                .numTarjeta4ultimos("3556")
                .build();
    }

    /** Resumen con id y una factura con id = id * 10 (las operaciones se buscan por factura + resumen). */
    private com.tecozam.bills.factura.domain.TarjetaResumen resumenConId(Long id) {
        com.tecozam.bills.factura.domain.TarjetaResumen tr = new com.tecozam.bills.factura.domain.TarjetaResumen();
        tr.setId(id);
        com.tecozam.bills.factura.domain.Factura factura = new com.tecozam.bills.factura.domain.Factura();
        factura.setId(id * 10);
        tr.setFactura(factura);
        return tr;
    }

    private Operacion opResumen(Long id, com.tecozam.bills.factura.domain.TarjetaResumen tr,
            int hora, int minuto, String importe, String litros) {
        Operacion op = Operacion.builder()
                .tarjetaResumen(tr)
                .factura(tr.getFactura())
                .fechaHora(LocalDateTime.of(2026, 7, 12, hora, minuto))
                .conceptoUnificado("DIESEL")
                .importeTotal(new BigDecimal(importe))
                .cantidad(new BigDecimal(litros))
                .build();
        op.setId(id);
        return op;
    }

    @Test
    @DisplayName("cotejarPendientes desambigua entre varias operaciones de la misma tarjeta eligiendo la mas cercana en importe (diesel + AdBlue repostados casi a la vez)")
    void cotejarPendientes_desambiguaPorImporteCercano() {
        Ticket ticket = Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 4))
                .importeTotal(new BigDecimal("74.00"))
                .numTarjeta4ultimos("5614")
                .build();

        Operacion diesel = Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 4))
                .importeTotal(new BigDecimal("63.27"))
                .build();
        Operacion adblue = Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 5))
                .importeTotal(new BigDecimal("20.70"))
                .build();

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("5614"), any()))
                .thenReturn(List.of(adblue, diesel));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(diesel);
    }

    @Test
    @DisplayName("cotejarPendientes marca MULTIPLE cuando dos operaciones quedan igual de cerca en importe (ambiguedad real, no se arriesga a cotejar mal)")
    void cotejarPendientes_variasCandidatasEmpatadas_marcaMultiple() {
        Ticket ticket = Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 4))
                .importeTotal(new BigDecimal("50.00"))
                .numTarjeta4ultimos("5614")
                .build();

        Operacion op1 = Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 4))
                .importeTotal(new BigDecimal("45.00"))
                .build();
        Operacion op2 = Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 6))
                .importeTotal(new BigDecimal("55.00"))
                .build();

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("5614"), any()))
                .thenReturn(List.of(op1, op2));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("MULTIPLE");
        assertThat(ticket.getOperacionCotejada()).isNull();
    }

    @Test
    @DisplayName("createManual lanza BusinessException si ya existe un ticket con la misma tarjeta, fecha e importe (foto repetida de la misma compra)")
    void createManual_duplicado_lanzaExcepcion() {
        CreateTicketManualRequest request = new CreateTicketManualRequest(
                null, null, null, null,
                "E.S. ESPINOSA", LocalDateTime.of(2026, 7, 21, 12, 18),
                new BigDecimal("12.02"), null, null, null, null, null, null,
                "9309", null, null, null);

        when(ticketRepository.findPosiblesDuplicados(eq("9309"), any(), any(), eq(new BigDecimal("12.02"))))
                .thenReturn(List.of(new Ticket()));

        assertThatThrownBy(() -> service.createManual(request))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.BusinessException.class);

        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    @Test
    @DisplayName("createManual sin tarjeta conocida no comprueba duplicados (no hay señal fuerte para distinguir compras distintas)")
    void createManual_sinTarjeta_noComprubaDuplicados() {
        CreateTicketManualRequest request = new CreateTicketManualRequest(
                null, null, null, null,
                "E.S. ESPINOSA", LocalDateTime.of(2026, 7, 21, 12, 18),
                new BigDecimal("12.02"), null, null, null, null, null, null,
                null, null, null, null);

        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        service.createManual(request);

        verify(ticketRepository, never()).findPosiblesDuplicados(any(), any(), any(), any());
        verify(ticketRepository).save(any(Ticket.class));
    }

    @Test
    @DisplayName("createOcrValidado lanza BusinessException si ya existe un ticket duplicado (misma tarjeta, fecha e importe)")
    void createOcrValidado_duplicado_lanzaExcepcion() {
        UsuarioCampo campo = new UsuarioCampo();
        campo.setUsername("campo1");
        campo.setTrabajador(trabajador);
        when(usuarioCampoRepository.findByUsername("campo1")).thenReturn(Optional.of(campo));

        when(tarjetaRepository.findById(200L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaAsignacionRepository.findActivaByTarjetaIdAndTrabajadorId(eq(200L), eq(2L), any(LocalDate.class)))
                .thenReturn(Optional.of(new TarjetaAsignacion()));
        when(vehiculoRepository.findById(1L)).thenReturn(Optional.of(vehiculo));
        when(ticketRepository.findPosiblesDuplicados(eq("9012"), any(), any(), eq(new BigDecimal("52.30"))))
                .thenReturn(List.of(new Ticket()));

        CreateTicketOcrValidadoRequest request = new CreateTicketOcrValidadoRequest(
                200L, null, CategoriaRecurso.VEHICULO, 1L, 5L, null, TipoGasto.COMBUSTIBLE,
                List.of(new LineaOcrDTO(0, "P.A. MARCO CANAVESES SOALHÕES",
                        LocalDateTime.of(2026, 6, 5, 16, 23), "GASOLEO", null, null, null,
                        new BigDecimal("28.56"), new BigDecimal("1.961"), new BigDecimal("52.30"))));

        assertThatThrownBy(() -> service.createOcrValidado("campo1", request, request.lineas(), List.of()))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.BusinessException.class);

        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    @Test
    @DisplayName("cotejarPendientes usa la tarjeta completa (exacta) cuando el ticket tiene una Tarjeta formal vinculada, no solo los ultimos 4 digitos — evita colisiones entre tarjetas distintas con el mismo sufijo")
    void cotejarPendientes_usaTarjetaExactaCuandoHayTarjetaVinculada() {
        Ticket ticket = Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 4))
                .importeTotal(new BigDecimal("74.00"))
                .numTarjeta4ultimos("5614")
                .tarjeta(tarjeta) // tarjeta de prueba: numeroTarjeta "708011008022419012"
                .build();

        Operacion operacion = Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 4))
                .importeTotal(new BigDecimal("74.00"))
                .build();

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjetaExacta(any(), any(), eq("708011008022419012"), any()))
                .thenReturn(List.of(operacion));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        verify(operacionRepository, never()).findParaCotejoConTarjeta(any(), any(), any(), any());
    }

    @Test
    @DisplayName("cotejarPendientes marca discrepancia de precio aunque la operacion venga con importe negativo (nota de credito) — antes dividir por un importe negativo invertia el signo y el chequeo nunca saltaba")
    void cotejarPendientes_detectaDiscrepanciaConImporteNegativoEnOperacion() {
        Ticket ticket = Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 4))
                .importeTotal(new BigDecimal("50.00"))
                .numTarjeta4ultimos("5614")
                .build();

        Operacion operacionNegativa = Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 4))
                .importeTotal(new BigDecimal("-50.00"))
                .build();

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("5614"), any()))
                .thenReturn(List.of(operacionNegativa));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
    }

    @Test
    @DisplayName("cotejarPendientes marca FECHA_INCORRECTA cuando la operacion esta a mas de 90 min del ticket, dentro de la ventana de busqueda de +-2h — antes el umbral de 240 min nunca podia saltar")
    void cotejarPendientes_detectaFechaIncorrectaDentroDeLaVentanaDeBusqueda() {
        Ticket ticket = Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .fechaHora(LocalDateTime.of(2026, 7, 1, 10, 0))
                .importeTotal(new BigDecimal("50.00"))
                .numTarjeta4ultimos("5614")
                .build();

        Operacion operacionLejana = Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 7, 1, 11, 45)) // 105 min de diferencia
                .importeTotal(new BigDecimal("50.00"))
                .build();

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("5614"), any()))
                .thenReturn(List.of(operacionLejana));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("FECHA_INCORRECTA");
    }

    // ── Reintento de SIN_COINCIDENCIA e INCIDENCIA automatica (odd/tasks/paquete-cotejo-b.md, S1) ──

    private Ticket ticketReintentable(String estado, String tipoIncidencia, String observaciones) {
        return Ticket.builder()
                .estadoCotejo(estado)
                .tipoIncidencia(tipoIncidencia)
                .observaciones(observaciones)
                .fechaHora(LocalDateTime.of(2026, 10, 6, 8, 54))
                .importeTotal(new BigDecimal("107.00"))
                .litros(new BigDecimal("53.39"))
                .numTarjeta4ultimos("2025")
                .build();
    }

    private Operacion operacionTicket508() {
        return Operacion.builder()
                .fechaHora(LocalDateTime.of(2026, 10, 6, 8, 52, 54))
                .importeTotal(new BigDecimal("107.00"))
                .cantidad(new BigDecimal("53.39"))
                .build();
    }

    @Test
    @DisplayName("cotejarPendientes reintenta una INCIDENCIA automatica 'operacion no existe' y, si aparece la operacion en +-2h, la deja COTEJADA y limpia el tipo y la observacion automatica (caso real ticket #508)")
    void cotejarPendientes_reintentaIncidenciaAutomatica_quedaCotejadaYLimpia() {
        Ticket ticket = ticketReintentable("INCIDENCIA", "OPERACION_NO_EXISTE",
                "Auto-detectado: no se encontró operación coincidente en ±24h");
        Operacion operacion = operacionTicket508();

        when(ticketRepository.findByEstadoCotejoIn(List.of("SIN_COINCIDENCIA", "INCIDENCIA", "MULTIPLE"))).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(operacion));

        var resultado = service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
        assertThat(ticket.getTipoIncidencia()).isNull();
        assertThat(ticket.getObservaciones()).isNull();
        assertThat(resultado.cotejados()).isEqualTo(1);
    }

    @Test
    @DisplayName("cotejarPendientes marca MULTIPLE un SIN_COINCIDENCIA reintentado cuando aparecen dos candidatas empatadas en importe")
    void cotejarPendientes_reintentaSinCoincidencia_candidatasEmpatadas_marcaMultiple() {
        Ticket ticket = ticketReintentable("SIN_COINCIDENCIA", null, null);
        Operacion op1 = Operacion.builder().fechaHora(ticket.getFechaHora()).importeTotal(new BigDecimal("100.00")).build();
        Operacion op2 = Operacion.builder().fechaHora(ticket.getFechaHora()).importeTotal(new BigDecimal("114.00")).build();

        when(ticketRepository.findByEstadoCotejoIn(List.of("SIN_COINCIDENCIA", "INCIDENCIA", "MULTIPLE"))).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(op1, op2));

        var resultado = service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("MULTIPLE");
        assertThat(ticket.getOperacionCotejada()).isNull();
        assertThat(resultado.multiples()).isEqualTo(1);
    }

    @Test
    @DisplayName("cotejarPendientes: una incidencia automatica que pasa a MULTIPLE deja de decir que la operacion no existe")
    void cotejarPendientes_incidenciaAutomaticaPasaAMultiple_limpiaNoExiste() {
        Ticket ticket = ticketReintentable("INCIDENCIA", "OPERACION_NO_EXISTE",
                "Auto-detectado: no se encontró operación coincidente en ±24h");
        Operacion op1 = Operacion.builder().fechaHora(ticket.getFechaHora()).importeTotal(new BigDecimal("100.00")).build();
        Operacion op2 = Operacion.builder().fechaHora(ticket.getFechaHora()).importeTotal(new BigDecimal("114.00")).build();

        when(ticketRepository.findByEstadoCotejoIn(List.of("SIN_COINCIDENCIA", "INCIDENCIA", "MULTIPLE"))).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(op1, op2));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("MULTIPLE");
        assertThat(ticket.getTipoIncidencia()).isNull();
        assertThat(ticket.getObservaciones()).isNull();
    }

    @Test
    @DisplayName("cotejarPendientes no toca un ticket reintentado si sigue sin candidata en +-2h: ni cambia de estado, ni empeora, ni busca en +-24h")
    void cotejarPendientes_reintentadoSinCandidatas_noSeToca() {
        Ticket sinCoincidencia = ticketReintentable("SIN_COINCIDENCIA", null, "Nota del operario");
        Ticket incidenciaAntigua = ticketReintentable("INCIDENCIA", "SIN_COTEJAR_1_MES",
                "Auto-detectado: han pasado más de 30 días desde la operación sin encontrar una factura que la cubra");

        when(ticketRepository.findByEstadoCotejoIn(List.of("SIN_COINCIDENCIA", "INCIDENCIA", "MULTIPLE")))
                .thenReturn(List.of(sinCoincidencia, incidenciaAntigua));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        var resultado = service.cotejarPendientes();

        assertThat(sinCoincidencia.getEstadoCotejo()).isEqualTo("SIN_COINCIDENCIA");
        assertThat(sinCoincidencia.getObservaciones()).isEqualTo("Nota del operario");
        assertThat(incidenciaAntigua.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(incidenciaAntigua.getTipoIncidencia()).isEqualTo("SIN_COTEJAR_1_MES");
        assertThat(incidenciaAntigua.getObservaciones()).startsWith("Auto-detectado");
        assertThat(resultado).isEqualTo(new com.tecozam.bills.ticket.dto.CotejoResultDTO(0, 0, 0, 0, 0));
        // Una llamada por ticket (solo la estricta +-2h), nunca la ampliada de +-24h
        verify(operacionRepository, org.mockito.Mockito.times(2)).findParaCotejoConTarjeta(any(), any(), eq("2025"), any());
    }

    @Test
    @DisplayName("cotejarPendientes nunca toca una INCIDENCIA marcada o resuelta por una persona, ni una con otro tipo de incidencia")
    void cotejarPendientes_incidenciaHumanaOResuelta_noSeToca() {
        Ticket marcadaPorPersona = ticketReintentable("INCIDENCIA", "OPERACION_NO_EXISTE", "Revisado por el gestor: falta la factura");
        Ticket resuelta = ticketReintentable("INCIDENCIA", "OPERACION_NO_EXISTE",
                "Auto-detectado: no se encontró operación coincidente en ±24h");
        resuelta.setResueltoEn(LocalDateTime.of(2026, 10, 20, 9, 0));
        Ticket otroTipo = ticketReintentable("INCIDENCIA", "TARJETA_INCORRECTA",
                "Auto-detectado: no se encontró operación coincidente en ±24h");

        when(ticketRepository.findByEstadoCotejoIn(List.of("SIN_COINCIDENCIA", "INCIDENCIA", "MULTIPLE")))
                .thenReturn(List.of(marcadaPorPersona, resuelta, otroTipo));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        org.mockito.Mockito.lenient().when(operacionRepository.findParaCotejoConTarjeta(any(), any(), any(), any()))
                .thenReturn(List.of(operacionTicket508()));

        service.cotejarPendientes();

        for (Ticket t : List.of(marcadaPorPersona, resuelta, otroTipo)) {
            assertThat(t.getEstadoCotejo()).isEqualTo("INCIDENCIA");
            assertThat(t.getOperacionCotejada()).isNull();
        }
        verify(operacionRepository, never()).findParaCotejoConTarjeta(any(), any(), any(), any());
    }

    @Test
    @DisplayName("cotejarPendientes sigue marcando INCIDENCIA OPERACION_NO_EXISTE un PENDIENTE sin ninguna candidata en +-24h (comportamiento previo)")
    void cotejarPendientes_pendienteSinCandidatas_sigueMarcandoOperacionNoExiste() {
        Ticket ticket = ticketReintentable("PENDIENTE", null, null);

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        var resultado = service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");
        assertThat(ticket.getObservaciones()).startsWith("Auto-detectado");
        assertThat(resultado.incidencias()).isEqualTo(1);
    }

    // ── Fallback a ultimos 4 digitos (S2) ──

    @Test
    @DisplayName("cotejarPendientes, con Tarjeta formal y sin coincidencia por numero exacto, busca por los ultimos 4 digitos de la Tarjeta, no por el numTarjeta4ultimos escrito a mano (createManual los rellena por separado)")
    void cotejarPendientes_tarjetaExactaSinResultado_usaUltimos4DeLaTarjetaNoDelTextoLibre() {
        Tarjeta tarjetaCepsa = Tarjeta.builder().numeroTarjeta("708011008022412025").build();
        tarjetaCepsa.setId(301L); // la operacion es de esta misma Tarjeta (el fallback solo acepta esas)
        Ticket ticket = ticketReintentable("PENDIENTE", null, null);
        ticket.setNumTarjeta4ultimos("9999");
        ticket.setTarjeta(tarjetaCepsa);
        Operacion operacion = operacionDeResumenConTarjeta(tarjetaCepsa);

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjetaExacta(any(), any(), eq("708011008022412025"), any())).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(operacion));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    private Operacion operacionDeResumenConTarjeta(Tarjeta tarjetaDelResumen) {
        Operacion op = operacionTicket508();
        op.setTarjetaResumen(com.tecozam.bills.factura.domain.TarjetaResumen.builder()
                .numTarjeta("708011008099992025")
                .tarjeta(tarjetaDelResumen)
                .build());
        return op;
    }

    @Test
    @DisplayName("el fallback por ultimos 4 descarta operaciones de OTRA Tarjeta del maestro que comparte sufijo: el ticket acaba como si no hubiera candidata")
    void cotejarPendientes_fallbackUltimos4_descartaOperacionDeOtraTarjeta() {
        Tarjeta tarjetaA = Tarjeta.builder().numeroTarjeta("708011008022412025").build();
        tarjetaA.setId(201L);
        Tarjeta tarjetaB = Tarjeta.builder().numeroTarjeta("708011008099992025").build();
        tarjetaB.setId(202L);
        Ticket ticket = ticketReintentable("PENDIENTE", null, null);
        ticket.setTarjeta(tarjetaA);

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjetaExacta(any(), any(), eq("708011008022412025"), any())).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any()))
                .thenReturn(List.of(operacionDeResumenConTarjeta(tarjetaB)));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isNull();
        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");
    }

    @Test
    @DisplayName("el fallback por ultimos 4 descarta operaciones cuyo resumen no tiene Tarjeta (solo pasa con dispositivos reclasificados a VIAT)")
    void cotejarPendientes_fallbackUltimos4_descartaResumenSinTarjeta() {
        Tarjeta tarjetaA = Tarjeta.builder().numeroTarjeta("708011008022412025").build();
        tarjetaA.setId(201L);
        Ticket ticket = ticketReintentable("PENDIENTE", null, null);
        ticket.setTarjeta(tarjetaA);
        Operacion peajeViat = operacionDeResumenConTarjeta(null);

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjetaExacta(any(), any(), eq("708011008022412025"), any())).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(peajeViat));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isNull();
        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");
    }

    // ── resueltoEn al reabrir una incidencia automatica ──

    // B2 (auditoria final): antes estos dos casos reabrian la incidencia y borraban resueltoEn.
    // Una incidencia resuelta a mano sin operacion no se reabre sola; solo cambia si llega su operacion.

    @Test
    @DisplayName("B2: un ticket resuelto a mano sin operacion (resolverIncidencia lo dejo PENDIENTE) no vuelve a OPERACION_NO_EXISTE en el cotejo")
    void cotejarPendientes_resueltoSinOperacion_noSeReabre() {
        Ticket ticket = ticketReintentable("PENDIENTE", null, null);
        ticket.setResueltoEn(LocalDateTime.of(2026, 10, 20, 9, 0));

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        var resultado = service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(ticket.getTipoIncidencia()).isNull();
        assertThat(ticket.getResueltoEn()).isEqualTo(LocalDateTime.of(2026, 10, 20, 9, 0));
        assertThat(resultado.incidencias()).isZero();
    }

    @Test
    @DisplayName("B2: el escalado de las 08:30 no reabre como SIN_COTEJAR_1_MES un ticket resuelto a mano sin operacion")
    void escalarTicketsAntiguos_resueltoSinOperacion_noSeReabre() {
        Ticket viejo = Ticket.builder()
                .estadoCotejo("PENDIENTE")
                .fechaHora(LocalDateTime.now().minusDays(35))
                .importeTotal(new BigDecimal("52.30"))
                .resueltoEn(LocalDateTime.now().minusDays(5))
                .build();

        when(ticketRepository.findByEstadoCotejoIn(List.of("PENDIENTE", "SIN_COINCIDENCIA"))).thenReturn(List.of(viejo));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        int escalados = service.escalarTicketsAntiguos();

        assertThat(escalados).isZero();
        assertThat(viejo.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(viejo.getResueltoEn()).isNotNull();
    }

    // ── Asignacion en el reintento ──

    private com.tecozam.bills.auth.domain.Usuario usuario(long id, com.tecozam.bills.shared.domain.enums.Rol rol) {
        return com.tecozam.bills.auth.domain.Usuario.builder().id(id).username("u" + id).rol(rol).activo(true).build();
    }

    @Test
    @DisplayName("en el reintento, si el resultado es una INCIDENCIA, no se quita el responsable que ya tenia el ticket (reasignacion humana)")
    void cotejarPendientes_reintentoConDiscrepancia_mantieneAsignadoExistente() {
        var gestor = usuario(1L, com.tecozam.bills.shared.domain.enums.Rol.GESTOR);
        var responsable = usuario(7L, com.tecozam.bills.shared.domain.enums.Rol.ADMIN);
        Ticket ticket = ticketReintentable("SIN_COINCIDENCIA", null, null);
        ticket.setAsignadoA(responsable);
        Operacion conOtroImporte = Operacion.builder()
                .fechaHora(ticket.getFechaHora()).importeTotal(new BigDecimal("50.00")).build();

        when(ticketRepository.findByEstadoCotejoIn(List.of("SIN_COINCIDENCIA", "INCIDENCIA", "MULTIPLE"))).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of(gestor));
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(conOtroImporte));

        service.cotejarPendientes();

        assertThat(ticket.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
        assertThat(ticket.getAsignadoA()).isEqualTo(responsable);
    }

    @Test
    @DisplayName("en un PENDIENTE con discrepancia se sigue asignando el gestor por defecto (comportamiento previo)")
    void cotejarPendientes_pendienteConDiscrepancia_asignaGestorPorDefecto() {
        var gestor = usuario(1L, com.tecozam.bills.shared.domain.enums.Rol.GESTOR);
        Ticket ticket = ticketReintentable("PENDIENTE", null, null);
        ticket.setAsignadoA(usuario(7L, com.tecozam.bills.shared.domain.enums.Rol.ADMIN));
        Operacion conOtroImporte = Operacion.builder()
                .fechaHora(ticket.getFechaHora()).importeTotal(new BigDecimal("50.00")).build();

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of(gestor));
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(conOtroImporte));

        service.cotejarPendientes();

        assertThat(ticket.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
        assertThat(ticket.getAsignadoA()).isEqualTo(gestor);
    }

    @Test
    @DisplayName("cotejarPendientes, con Tarjeta formal y numTarjeta4ultimos vacio, usa los ultimos 4 digitos del numero de la Tarjeta en el fallback")
    void cotejarPendientes_tarjetaExactaSinResultado_sinUltimos4_usaLosDeLaTarjeta() {
        Tarjeta tarjetaCepsa = Tarjeta.builder().numeroTarjeta("708011008022412025").build();
        tarjetaCepsa.setId(301L); // la operacion es de esta misma Tarjeta (el fallback solo acepta esas)
        Ticket ticket = ticketReintentable("PENDIENTE", null, null);
        ticket.setNumTarjeta4ultimos(null);
        ticket.setTarjeta(tarjetaCepsa);
        Operacion operacion = operacionDeResumenConTarjeta(tarjetaCepsa);

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(operacion));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
    }

    @Test
    @DisplayName("cotejarPendientes sin ninguna tarjeta conocida sigue buscando solo por importe (comportamiento previo)")
    void cotejarPendientes_sinTarjeta_buscaPorImporte() {
        Ticket ticket = ticketReintentable("PENDIENTE", null, null);
        ticket.setNumTarjeta4ultimos(null);
        Operacion operacion = operacionTicket508();

        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejo(any(), any(), eq(new BigDecimal("107.00")), any())).thenReturn(List.of(operacion));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
        verify(operacionRepository, never()).findParaCotejoConTarjeta(any(), any(), any(), any());
    }

    @Test
    @DisplayName("vincularOperacion rechaza vincular una operacion que ya esta cotejada contra otro ticket activo")
    void vincularOperacion_operacionYaVinculadaAOtroTicket_lanzaExcepcion() {
        Ticket ticketOrigen = Ticket.builder().estadoCotejo("PENDIENTE").build();
        ticketOrigen.setId(1L);
        Ticket ticketDestino = Ticket.builder().estadoCotejo("PENDIENTE").build();
        ticketDestino.setId(2L);
        Operacion operacion = Operacion.builder().importeTotal(new BigDecimal("50.00")).build();
        operacion.setId(500L);

        when(ticketRepository.findById(2L)).thenReturn(Optional.of(ticketDestino));
        when(operacionRepository.findById(500L)).thenReturn(Optional.of(operacion));
        when(ticketRepository.findByOperacionCotejadaIdActivos(500L)).thenReturn(List.of(ticketOrigen));

        assertThatThrownBy(() -> service.vincularOperacion(2L, 500L, null))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.BusinessException.class);

        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    @Test
    @DisplayName("vincularOperacion permite re-vincular el mismo ticket a la misma operacion (no es un conflicto real)")
    void vincularOperacion_mismoTicketMismaOperacion_noLanzaExcepcion() {
        Ticket ticket = Ticket.builder().estadoCotejo("COTEJADO").build();
        ticket.setId(2L);
        Operacion operacion = Operacion.builder().importeTotal(new BigDecimal("50.00")).build();
        operacion.setId(500L);

        when(ticketRepository.findById(2L)).thenReturn(Optional.of(ticket));
        when(operacionRepository.findById(500L)).thenReturn(Optional.of(operacion));
        when(ticketRepository.findByOperacionCotejadaIdActivos(500L)).thenReturn(List.of(ticket));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        service.vincularOperacion(2L, 500L, null);

        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    // ── Auditoria final, unidad B (odd/tasks/auditoria-final-y-regresion.md, T2b) ──

    private static final List<String> REINTENTABLES = List.of("SIN_COINCIDENCIA", "INCIDENCIA", "MULTIPLE");

    @Test
    @DisplayName("B1: el cotejo no borra la observacion de la persona: «vehículo prestado» sigue tras OPERACION_NO_EXISTE y tras cotejarse al llegar la factura")
    void cotejo_conservaLaObservacionDeLaPersona() {
        Ticket ticket = ticketReintentable("PENDIENTE", null, "vehículo prestado");
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        service.cotejarPendientes();

        assertThat(ticket.getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");
        assertThat(ticket.getObservaciones()).startsWith("Auto-detectado").contains("vehículo prestado");

        // Llega la factura con su operacion
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of());
        when(ticketRepository.findByEstadoCotejoIn(REINTENTABLES)).thenReturn(List.of(ticket));
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(operacionTicket508()));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getTipoIncidencia()).isNull();
        assertThat(ticket.getObservaciones()).isEqualTo("vehículo prestado");
    }

    @Test
    @DisplayName("B1: una incidencia de precio en un ticket OCR conserva «Recibo: N | Revisar: …» y, al reevaluarse y cuadrar, vuelve a quedar solo ese texto")
    void cotejo_conservaLaObservacionDelOcr() {
        String ocr = "OCR validado con PIN — Recibo: 4471 | Revisar: precio/litro fuera de rango";
        Ticket ticket = ticketMoeve4814();
        ticket.setObservaciones(ocr);
        Operacion conOtroPrecio = operacionMoeve4814();
        conOtroPrecio.setDtoTotal(null); // sin descuento: 59,48 frente a 55,95 no cuadra
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("4814"), any())).thenReturn(List.of(conOtroPrecio));

        service.cotejarPendientes();

        assertThat(ticket.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
        assertThat(ticket.getObservaciones()).startsWith("Auto-detectado").endsWith(ocr);

        // La factura se corrige y ya trae el descuento: la reevaluacion la da por buena
        conOtroPrecio.setDtoTotal(new BigDecimal("-3.527"));
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of());
        when(ticketRepository.findIncidenciasPrecioNoConcuerda()).thenReturn(List.of(ticket));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getObservaciones()).isEqualTo(ocr);
    }

    @Test
    @DisplayName("B2: resuelta «pagado en efectivo» una SIN_COTEJAR_1_MES sin operacion, sigue resuelta tras el escalado y el cotejo")
    void resolverSinOperacion_sigueResueltaTrasEscaladoYCotejo() {
        Ticket ticket = ticketReintentable("INCIDENCIA", "SIN_COTEJAR_1_MES",
                "Auto-detectado: han pasado más de 30 días desde la operación sin encontrar una factura que la cubra");
        ticket.setFechaHora(LocalDateTime.now().minusDays(40));
        when(ticketRepository.findById(9L)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        service.resolverIncidencia(9L, "pagado en efectivo");

        when(ticketRepository.findByEstadoCotejoIn(List.of("PENDIENTE", "SIN_COINCIDENCIA"))).thenReturn(List.of(ticket));
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        service.escalarTicketsAntiguos();
        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isNotEqualTo("INCIDENCIA");
        assertThat(ticket.getResueltoEn()).isNotNull();
        assertThat(ticket.getNotasResolucion()).isEqualTo("pagado en efectivo");
    }

    @Test
    @DisplayName("B2: si despues llega la operacion de un ticket resuelto sin operacion, el cotejo lo vincula igual")
    void resueltoSinOperacion_siLlegaSuOperacion_seCoteja() {
        Ticket ticket = ticketReintentable("PENDIENTE", null, null);
        ticket.setResueltoEn(LocalDateTime.of(2026, 10, 20, 9, 0));
        Operacion operacion = operacionTicket508();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(operacion));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
    }

    private Operacion operacionDeFactura(long facturaId) {
        com.tecozam.bills.factura.domain.Factura factura = new com.tecozam.bills.factura.domain.Factura();
        factura.setId(facturaId);
        Operacion op = operacionTicket508();
        op.setFactura(factura);
        return op;
    }

    @Test
    @DisplayName("B3: borrar y reimportar una factura no convierte en COTEJADO una INCIDENCIA marcada a mano (p. ej. un fraude): sigue en INCIDENCIA")
    void eliminarYReimportarFactura_noCotejaUnaIncidenciaMarcadaAMano() {
        Ticket fraude = ticketReintentable("INCIDENCIA", "OTRO", "Sospecha de fraude: repostaje fuera de ruta");
        fraude.setOperacionCotejada(operacionDeFactura(70L));
        var responsable = usuario(7L, com.tecozam.bills.shared.domain.enums.Rol.GESTOR);
        fraude.setAsignadoA(responsable);
        Ticket cotejado = ticketReintentable("INCIDENCIA", "PRECIO_NO_CONCUERDA",
                "Auto-detectado: Importe ticket: 107,00€ vs operación: 90,00€ (diferencia >5%)\nNota del gestor");
        cotejado.setOperacionCotejada(operacionDeFactura(70L));
        cotejado.setResueltoEn(LocalDateTime.of(2026, 10, 20, 9, 0));
        List<Ticket> todos = List.of(fraude, cotejado);
        when(ticketRepository.findByOperacionCotejadaFacturaId(70L)).thenReturn(todos);

        service.desvincularPorFactura(70L);

        assertThat(fraude.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(fraude.getOperacionCotejada()).isNull();
        assertThat(fraude.getTipoIncidencia()).isEqualTo("OTRO");
        assertThat(fraude.getAsignadoA()).isEqualTo(responsable);
        assertThat(cotejado.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(cotejado.getOperacionCotejada()).isNull();
        assertThat(cotejado.getTipoIncidencia()).isNull();
        assertThat(cotejado.getResueltoEn()).isNull();
        assertThat(cotejado.getObservaciones()).isEqualTo("Nota del gestor");

        // Reimportada la factura, el cotejo encuentra la operacion de nuevo
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenAnswer(inv ->
                todos.stream().filter(t -> "PENDIENTE".equals(t.getEstadoCotejo())).toList());
        when(ticketRepository.findByEstadoCotejoIn(REINTENTABLES)).thenAnswer(inv ->
                todos.stream().filter(t -> REINTENTABLES.contains(t.getEstadoCotejo())).toList());
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(operacionTicket508()));

        service.cotejarPendientes();

        assertThat(fraude.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(fraude.getOperacionCotejada()).isNull();
        assertThat(cotejado.getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    @Test
    @DisplayName("B4: dos prepagos de 50,00 € con la misma tarjeta a las 10:00 y a las 11:30: el ticket de las 10:00 se coteja con la de las 10:00, no queda MULTIPLE")
    void cotejarPendientes_mismoImporte_ganaLaMasCercanaEnHora() {
        Ticket ticket = Ticket.builder().estadoCotejo("PENDIENTE").fechaHora(LocalDateTime.of(2026, 7, 1, 10, 0))
                .importeTotal(new BigDecimal("50.00")).numTarjeta4ultimos("5614").build();
        Operacion las10 = Operacion.builder().fechaHora(LocalDateTime.of(2026, 7, 1, 10, 0)).importeTotal(new BigDecimal("50.00")).build();
        Operacion las1130 = Operacion.builder().fechaHora(LocalDateTime.of(2026, 7, 1, 11, 30)).importeTotal(new BigDecimal("50.00")).build();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("5614"), any())).thenReturn(List.of(las1130, las10));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(las10);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    @Test
    @DisplayName("B4: dos operaciones dentro de 0,10 € del ticket (49,95 y 50,05) a la misma distancia en hora siguen siendo MULTIPLE")
    void cotejarPendientes_mismoImporteYMismaDistancia_sigueMultiple() {
        Ticket ticket = Ticket.builder().estadoCotejo("PENDIENTE").fechaHora(LocalDateTime.of(2026, 7, 1, 10, 0))
                .importeTotal(new BigDecimal("50.00")).numTarjeta4ultimos("5614").build();
        Operacion antes = Operacion.builder().fechaHora(LocalDateTime.of(2026, 7, 1, 9, 50)).importeTotal(new BigDecimal("49.95")).build();
        Operacion despues = Operacion.builder().fechaHora(LocalDateTime.of(2026, 7, 1, 10, 10)).importeTotal(new BigDecimal("50.05")).build();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("5614"), any())).thenReturn(List.of(antes, despues));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("MULTIPLE");
        assertThat(ticket.getOperacionCotejada()).isNull();
    }

    @Test
    @DisplayName("B4: 50,00 € a las 09:30 y 50,08 € a las 10:30 frente a un ticket de 50,00 € a las 10:00: empatan en hora y gana la de importe exacto, no MULTIPLE")
    void cotejarPendientes_mismaDistanciaEnHora_ganaElImporteExacto() {
        Ticket ticket = Ticket.builder().estadoCotejo("PENDIENTE").fechaHora(LocalDateTime.of(2026, 7, 1, 10, 0))
                .importeTotal(new BigDecimal("50.00")).numTarjeta4ultimos("5614").build();
        Operacion exacta = Operacion.builder().fechaHora(LocalDateTime.of(2026, 7, 1, 9, 30)).importeTotal(new BigDecimal("50.00")).build();
        Operacion casi = Operacion.builder().fechaHora(LocalDateTime.of(2026, 7, 1, 10, 30)).importeTotal(new BigDecimal("50.08")).build();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("5614"), any())).thenReturn(List.of(casi, exacta));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(exacta);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    @Test
    @DisplayName("B3: desvincular un ticket COTEJADO le quita tambien el responsable (asignadoA)")
    void desvincular_quitaElResponsable() {
        Ticket ticket = ticketReintentable("COTEJADO", null, null);
        ticket.setId(10L);
        ticket.setOperacionCotejada(operacionDeFactura(70L));
        ticket.setAsignadoA(usuario(7L, com.tecozam.bills.shared.domain.enums.Rol.GESTOR));
        when(ticketRepository.findById(10L)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        service.desvincular(10L);

        assertThat(ticket.getAsignadoA()).isNull();
        assertThat(ticket.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(ticket.getOperacionCotejada()).isNull();
        verify(ticketRepository).save(ticket);
    }

    @Test
    @DisplayName("B5: una incidencia automatica nueva sobre un ticket resuelto antes no arrastra el «Resuelto en» de la anterior")
    void cotejarPendientes_incidenciaNueva_borraResueltoEnAnterior() {
        Ticket ticket = ticketReintentable("PENDIENTE", null, null);
        ticket.setResueltoEn(LocalDateTime.of(2026, 10, 20, 9, 0));
        Operacion conOtroImporte = Operacion.builder().fechaHora(ticket.getFechaHora()).importeTotal(new BigDecimal("50.00")).build();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(conOtroImporte));

        service.cotejarPendientes();

        assertThat(ticket.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
        assertThat(ticket.getResueltoEn()).isNull();
    }

    @Test
    @DisplayName("B6: el texto de FECHA_INCORRECTA dice el umbral real (90 min), no «>4h»")
    void cotejarPendientes_fechaIncorrecta_textoConElUmbralReal() {
        Ticket ticket = Ticket.builder().estadoCotejo("PENDIENTE").fechaHora(LocalDateTime.of(2026, 7, 1, 10, 0))
                .importeTotal(new BigDecimal("50.00")).numTarjeta4ultimos("5614").build();
        Operacion lejana = Operacion.builder().fechaHora(LocalDateTime.of(2026, 7, 1, 11, 45)).importeTotal(new BigDecimal("50.00")).build();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("5614"), any())).thenReturn(List.of(lejana));

        service.cotejarPendientes();

        assertThat(ticket.getTipoIncidencia()).isEqualTo("FECHA_INCORRECTA");
        assertThat(ticket.getObservaciones()).contains("90 min").doesNotContain("4h");
    }

    @Test
    @DisplayName("B7: si el precio ya cuadra con el descuento pero los litros no, la incidencia pasa a LITROS_NO_COINCIDEN con su texto")
    void cotejarPendientes_precioYaCuadraPeroLitrosNo_pasaALitros() {
        Operacion operacion = operacionMoeve4814(); // 36,36 L
        Ticket ticket = ticketMoeve4814();
        ticket.setLitros(new BigDecimal("45.00"));
        ticket.setEstadoCotejo("INCIDENCIA");
        ticket.setTipoIncidencia("PRECIO_NO_CONCUERDA");
        ticket.setObservaciones("Auto-detectado: Importe ticket: 59,48€ vs operación: 55,95€ (diferencia >5%)");
        ticket.setOperacionCotejada(operacion);
        when(ticketRepository.findIncidenciasPrecioNoConcuerda()).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("LITROS_NO_COINCIDEN");
        assertThat(ticket.getObservaciones()).startsWith("Auto-detectado: Litros ticket");
    }

    @Test
    @DisplayName("B8: un ticket OCR sin fecha no se crea con la hora de subida (UTC en el servidor): error claro y no se guarda")
    void createOcrValidado_sinFecha_lanzaErrorClaro() {
        UsuarioCampo campo = new UsuarioCampo();
        campo.setUsername("campo1");
        campo.setTrabajador(trabajador);
        when(usuarioCampoRepository.findByUsername("campo1")).thenReturn(Optional.of(campo));
        when(tarjetaRepository.findById(200L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaAsignacionRepository.findActivaByTarjetaIdAndTrabajadorId(eq(200L), eq(2L), any(LocalDate.class)))
                .thenReturn(Optional.of(new TarjetaAsignacion()));
        when(vehiculoRepository.findById(1L)).thenReturn(Optional.of(vehiculo));
        CreateTicketOcrValidadoRequest request = new CreateTicketOcrValidadoRequest(
                200L, null, CategoriaRecurso.VEHICULO, 1L, 5L, null, TipoGasto.COMBUSTIBLE,
                List.of(new LineaOcrDTO(0, "E.S. SIN FECHA", null, "GASOLEO", null, null, null,
                        new BigDecimal("28.56"), new BigDecimal("1.961"), new BigDecimal("52.30"))));

        assertThatThrownBy(() -> service.createOcrValidado("campo1", request, request.lineas(), List.of()))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.BusinessException.class)
                .hasMessage("El ticket no tiene fecha y hora: escríbelas antes de enviarlo")
                .extracting("field").isEqualTo("fechaHora");
        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    @Test
    @DisplayName("un ticket OCR con varias fotos en el que solo una línea trae fecha toma esa fecha y se crea")
    void createOcrValidado_unaLineaSinFecha_usaLaFechaDeLaOtra() {
        UsuarioCampo campo = new UsuarioCampo();
        campo.setUsername("campo1");
        campo.setTrabajador(trabajador);
        when(usuarioCampoRepository.findByUsername("campo1")).thenReturn(Optional.of(campo));
        when(tarjetaRepository.findById(200L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaAsignacionRepository.findActivaByTarjetaIdAndTrabajadorId(eq(200L), eq(2L), any(LocalDate.class)))
                .thenReturn(Optional.of(new TarjetaAsignacion()));
        when(vehiculoRepository.findById(1L)).thenReturn(Optional.of(vehiculo));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        LocalDateTime fecha = LocalDateTime.of(2026, 6, 5, 16, 23);
        CreateTicketOcrValidadoRequest request = new CreateTicketOcrValidadoRequest(
                200L, null, CategoriaRecurso.VEHICULO, 1L, 5L, null, TipoGasto.COMBUSTIBLE,
                List.of(new LineaOcrDTO(0, "E.S. X", null, "GASOLEO", null, null, null,
                                new BigDecimal("20.00"), new BigDecimal("1.500"), new BigDecimal("30.00")),
                        new LineaOcrDTO(1, "E.S. X", fecha, "GASOLEO", null, null, null,
                                new BigDecimal("20.00"), new BigDecimal("1.500"), new BigDecimal("30.00"))));

        var creado = service.createOcrValidado("campo1", request, request.lineas(), List.of());

        assertThat(creado.fechaHora()).isEqualTo(fecha);
    }

    @Test
    @DisplayName("B15: vincular a mano un ticket que ya tiene otra operacion da error claro: no se cambia sin desvincular antes")
    void vincularOperacion_ticketYaVinculadoAOtra_lanzaExcepcion() {
        Operacion actual = Operacion.builder().importeTotal(new BigDecimal("50.00")).build();
        actual.setId(400L);
        Ticket ticket = Ticket.builder().estadoCotejo("COTEJADO").operacionCotejada(actual).build();
        ticket.setId(2L);
        Operacion otra = Operacion.builder().importeTotal(new BigDecimal("50.00")).build();
        otra.setId(500L);
        when(ticketRepository.findById(2L)).thenReturn(Optional.of(ticket));
        org.mockito.Mockito.lenient().when(operacionRepository.findById(500L)).thenReturn(Optional.of(otra));
        org.mockito.Mockito.lenient().when(ticketRepository.findByOperacionCotejadaIdActivos(500L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.vincularOperacion(2L, 500L, null))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.BusinessException.class)
                .hasMessageContaining("desvincúl");
        assertThat(ticket.getOperacionCotejada()).isEqualTo(actual);
        verify(ticketRepository, never()).save(any(Ticket.class));
    }
    // ── v1.0.24 (odd/tasks/v1024-cotejo-lineas-litros.md): litros, tarjeta distinta, margen y varias lineas ──

    @Test
    @DisplayName("S2: con dos candidatas de la misma tarjeta, los litros (±0,02 L) desempatan antes que el importe y la hora")
    void cotejar_litrosDesempatanAntesQueElImporte() {
        Ticket ticket = Ticket.builder().estadoCotejo("PENDIENTE").fechaHora(LocalDateTime.of(2026, 7, 1, 10, 0))
                .importeTotal(new BigDecimal("70.00")).litros(new BigDecimal("40.00")).numTarjeta4ultimos("5614").build();
        Operacion mismoImporte = Operacion.builder().fechaHora(LocalDateTime.of(2026, 7, 1, 10, 0))
                .importeTotal(new BigDecimal("70.00")).cantidad(new BigDecimal("30.00")).build();
        Operacion mismosLitros = Operacion.builder().fechaHora(LocalDateTime.of(2026, 7, 1, 10, 20))
                .importeTotal(new BigDecimal("68.00")).cantidad(new BigDecimal("40.01")).build();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("5614"), any()))
                .thenReturn(List.of(mismoImporte, mismosLitros));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(mismosLitros);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    @Test
    @DisplayName("S2, caso real #537: 27/11 14:50, 45,00 L y 81,41 € con la tarjeta acabada en 9616; la factura lo carga en la 4141 → vinculado con TARJETA_DISTINTA, nunca COTEJADO")
    void cotejar_respaldoPorLitros_unaSola_tarjetaDistinta() {
        Tarjeta elegida = Tarjeta.builder().numeroTarjeta("7078800000009616").build();
        elegida.setId(300L);
        Ticket ticket = Ticket.builder().estadoCotejo("PENDIENTE").fechaHora(LocalDateTime.of(2026, 11, 27, 14, 50))
                .importeTotal(new BigDecimal("81.41")).litros(new BigDecimal("45.00")).tarjeta(elegida)
                .numTarjeta4ultimos("9616").build();
        Operacion deOtraTarjeta = operacion537();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoPorLitros(any(), any(), eq(new BigDecimal("44.98")),
                eq(new BigDecimal("45.02")), any())).thenReturn(List.of(deOtraTarjeta));

        var resultado = service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(deOtraTarjeta);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");
        assertThat(ticket.getObservaciones())
                .startsWith("Auto-detectado: Tarjeta distinta: el operario eligió la tarjeta acabada en 9616")
                .contains("en la tarjeta acabada en 4141")
                .doesNotContain("además");
        assertThat(resultado.incidencias()).isEqualTo(1);
    }

    @Test
    @DisplayName("S2: el ticket sin tarjeta que no cuadra por importe usa el mismo respaldo por litros y lo dice")
    void cotejar_respaldoPorLitros_ticketSinTarjeta() {
        Ticket ticket = Ticket.builder().estadoCotejo("PENDIENTE").fechaHora(LocalDateTime.of(2026, 11, 27, 14, 50))
                .importeTotal(new BigDecimal("81.41")).litros(new BigDecimal("45.00")).build();
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoPorLitros(any(), any(), any(), any(), any())).thenReturn(List.of(operacion537()));

        service.cotejarPendientes();

        assertThat(ticket.getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");
        assertThat(ticket.getObservaciones()).contains("el ticket no tiene tarjeta").contains("acabada en 4141");
    }

    @Test
    @DisplayName("S2: varias operaciones con esos litros, o una que no es de combustible, no se tocan: el ticket sigue el camino de siempre")
    void cotejar_respaldoPorLitros_variasONoCombustible_noSeToca() {
        Ticket varias = ticketReintentable("PENDIENTE", null, null);
        Operacion otra = operacion537();
        otra.setCantidad(new BigDecimal("53.39"));
        Operacion otraMas = operacion537();
        otraMas.setCantidad(new BigDecimal("53.40"));
        Operacion adblue = operacion537();
        adblue.setConceptoUnificado("ADBLUE");
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(varias));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoPorLitros(any(), any(), any(), any(), any()))
                .thenReturn(List.of(otra, otraMas), List.of(adblue));

        service.cotejarPendientes();
        assertThat(varias.getOperacionCotejada()).isNull();
        assertThat(varias.getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");

        Ticket soloAdblue = ticketReintentable("PENDIENTE", null, null);
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(soloAdblue));
        service.cotejarPendientes();
        assertThat(soloAdblue.getOperacionCotejada()).isNull();
        assertThat(soloAdblue.getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");
    }

    @Test
    @DisplayName("S2: si después aparece una operación de la propia tarjeta, gana esa a la de la tarjeta distinta")
    void cotejar_tarjetaDistinta_ganaLaDeSuTarjeta() {
        Ticket ticket = ticketReintentable("INCIDENCIA", "TARJETA_DISTINTA",
                "Auto-detectado: Tarjeta distinta: el operario eligió la tarjeta acabada en 2025, pero ...\nNota");
        ticket.setOperacionCotejada(operacion537());
        Operacion suya = operacionTicket508();
        when(ticketRepository.findByEstadoCotejoIn(REINTENTABLES)).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(suya));

        service.cotejarPendientes();

        assertThat(ticket.getOperacionCotejada()).isEqualTo(suya);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getTipoIncidencia()).isNull();
        assertThat(ticket.getObservaciones()).isEqualTo("Nota");
    }

    @Test
    @DisplayName("S1: el margen de importe sale de la configuración: con un 10 %, 107,00 frente a 99,00 (7,5 %) se coteja; y el texto dice el margen real")
    void cotejar_margenDeImporteConfigurable() {
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(true, null, null, 10));
        Ticket cuadra = ticketReintentable("PENDIENTE", null, null);
        Ticket noCuadra = ticketReintentable("PENDIENTE", null, null);
        noCuadra.setNumTarjeta4ultimos("5614");
        Operacion a99 = operacionTicket508();
        a99.setImporteTotal(new BigDecimal("99.00"));
        Operacion a90 = operacionTicket508();
        a90.setImporteTotal(new BigDecimal("90.00"));
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(cuadra, noCuadra));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(a99));
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("5614"), any())).thenReturn(List.of(a90));

        service.cotejarPendientes();

        assertThat(cuadra.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(noCuadra.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
        assertThat(noCuadra.getObservaciones()).contains("(diferencia >10%)");
    }

    @Test
    @DisplayName("S1: al re-cotejar, una incidencia automática de precio que ya entra en el margen nuevo pasa a COTEJADO")
    void cotejar_reevaluacionDePrecio_usaElMargenNuevo() {
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(true, null, null, 10));
        Operacion a99 = operacionTicket508();
        a99.setImporteTotal(new BigDecimal("99.00"));
        Ticket ticket = ticketReintentable("INCIDENCIA", "PRECIO_NO_CONCUERDA",
                "Auto-detectado: Importe ticket: 107.00€ vs operación: 99.00€ (diferencia >5%)");
        ticket.setOperacionCotejada(a99);
        when(ticketRepository.findIncidenciasPrecioNoConcuerda()).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getTipoIncidencia()).isNull();
    }

    @Test
    @DisplayName("S5: un ticket de tres líneas (gasóleo, ECO BLUE y lavado) se coteja línea a línea con la operación de cada producto y queda COTEJADO")
    void cotejar_variasLineas_cadaUnaConSuOperacion() {
        Ticket ticket = ticketDeLineas(lineaGasoleo(), lineaEcoBlue(), linea("LAVADO", null, "12.00"));
        Operacion diesel = opRepsol("DIESEL", "37.52", "69.75", "64.50", "5.25");
        Operacion adblue = opRepsol("ADBLUE", "10.00", "18.00", "18.00", null);
        Operacion lavado = opRepsol("LAVADO", null, "12.00", "12.00", null);
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any()))
                .thenReturn(List.of(lavado, adblue, diesel));

        var resultado = service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getLineas()).extracting(TicketLinea::getOperacionCotejada).containsExactly(diesel, adblue, lavado);
        assertThat(ticket.getOperacionCotejada()).isEqualTo(diesel);
        assertThat(resultado.cotejados()).isEqualTo(1);
    }

    @Test
    @DisplayName("S5: si una línea no tiene operación, el ticket queda en INCIDENCIA diciendo qué línea; las demás quedan enlazadas")
    void cotejar_variasLineas_unaSinOperacion_incidenciaConLaLinea() {
        Ticket ticket = ticketDeLineas(lineaGasoleo(), lineaEcoBlue());
        Operacion diesel = opRepsol("DIESEL", "37.52", "69.75", "64.50", "5.25");
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(diesel));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(ticket.getTipoIncidencia()).isEqualTo("OPERACION_NO_EXISTE");
        assertThat(ticket.getObservaciones())
                .isEqualTo("Auto-detectado: Línea 2 (ECO BLUE): no se encontró su operación de "
                        + String.format("%.2f", 18.00) + "€ en ±2h");
        assertThat(ticket.getLineas().get(0).getOperacionCotejada()).isEqualTo(diesel);
        assertThat(ticket.getLineas().get(1).getOperacionCotejada()).isNull();
        assertThat(ticket.getOperacionCotejada()).isEqualTo(diesel);
    }

    @Test
    @DisplayName("S5: una línea cuyo importe no cuadra deja INCIDENCIA de precio con el número de la línea")
    void cotejar_variasLineas_discrepanciaEnUnaLinea() {
        Ticket ticket = ticketDeLineas(lineaGasoleo(), lineaEcoBlue());
        Operacion diesel = opRepsol("DIESEL", "37.52", "61.12", "61.12", null);
        Operacion adblue = opRepsol("ADBLUE", "1.00", "18.00", "18.00", null);
        when(ticketRepository.findByEstadoCotejo("PENDIENTE")).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(diesel, adblue));

        service.cotejarPendientes();

        assertThat(ticket.getTipoIncidencia()).isEqualTo("PRECIO_NO_CONCUERDA");
        assertThat(ticket.getObservaciones())
                .startsWith("Auto-detectado: Línea 1 (GASOLEO A): Importe ticket: " + String.format("%.2f€ vs operación: %.2f€", 69.75, 61.12));
        assertThat(ticket.getLineas()).extracting(TicketLinea::getOperacionCotejada).containsExactly(diesel, adblue);
    }

    @Test
    @DisplayName("S5: una incidencia automática antigua de un ticket de varias líneas (enlazado entero a la operación del gasóleo) se re-coteja por líneas y queda COTEJADO")
    void cotejar_variasLineas_incidenciaAntiguaSeRecotejaPorLineas() {
        Ticket ticket = ticketDeLineas(lineaGasoleo(), lineaEcoBlue());
        Operacion diesel = opRepsol("DIESEL", "37.52", "69.75", "64.50", "5.25");
        Operacion adblue = opRepsol("ADBLUE", "1.00", "18.00", "18.00", null);
        ticket.setEstadoCotejo("INCIDENCIA");
        ticket.setTipoIncidencia("PRECIO_NO_CONCUERDA");
        ticket.setObservaciones("Auto-detectado: Importe ticket: 87.75€ vs operación: 64.50€ (diferencia >5%)");
        ticket.setOperacionCotejada(diesel);
        when(ticketRepository.findByEstadoCotejoIn(REINTENTABLES)).thenReturn(List.of(ticket));
        org.mockito.Mockito.lenient().when(ticketRepository.findIncidenciasPrecioNoConcuerda()).thenReturn(List.of(ticket));
        when(usuarioRepository.findAll()).thenReturn(List.of());
        when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any())).thenReturn(List.of(diesel, adblue));

        service.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getTipoIncidencia()).isNull();
        assertThat(ticket.getObservaciones()).isNull();
        assertThat(ticket.getLineas()).extracting(TicketLinea::getOperacionCotejada).containsExactly(diesel, adblue);
    }

    @Test
    @DisplayName("S5: desvincular quita también los enlaces de las líneas")
    void desvincular_limpiaLosEnlacesDeLinea() {
        Ticket ticket = ticketDeLineas(lineaGasoleo(), lineaEcoBlue());
        ticket.setId(10L);
        Operacion diesel = opRepsol("DIESEL", "37.52", "69.75", "64.50", "5.25");
        ticket.setOperacionCotejada(diesel);
        ticket.getLineas().get(0).setOperacionCotejada(diesel);
        ticket.getLineas().get(1).setOperacionCotejada(opRepsol("ADBLUE", "1.00", "18.00", "18.00", null));
        when(ticketRepository.findById(10L)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        service.desvincular(10L);

        assertThat(ticket.getOperacionCotejada()).isNull();
        assertThat(ticket.getLineas()).extracting(TicketLinea::getOperacionCotejada).containsOnlyNulls();
    }

    @Test
    @DisplayName("S5: al borrar la factura se quitan los enlaces de línea; la INCIDENCIA marcada a mano conserva su estado")
    void desvincularPorFactura_limpiaLosEnlacesDeLinea() {
        Ticket automatico = ticketDeLineas(lineaGasoleo(), lineaEcoBlue());
        Ticket aMano = ticketDeLineas(lineaGasoleo(), lineaEcoBlue());
        aMano.setEstadoCotejo("INCIDENCIA");
        aMano.setTipoIncidencia("OTRO");
        aMano.setObservaciones("posible fraude");
        for (Ticket t : List.of(automatico, aMano)) {
            Operacion diesel = operacionDeFactura(70L);
            t.setOperacionCotejada(diesel);
            t.getLineas().get(0).setOperacionCotejada(diesel);
            t.getLineas().get(1).setOperacionCotejada(operacionDeFactura(70L));
        }
        when(ticketRepository.findByOperacionCotejadaFacturaId(70L)).thenReturn(List.of(automatico, aMano));

        service.desvincularPorFactura(70L);

        assertThat(automatico.getEstadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(aMano.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        for (Ticket t : List.of(automatico, aMano)) {
            assertThat(t.getOperacionCotejada()).isNull();
            assertThat(t.getLineas()).extracting(TicketLinea::getOperacionCotejada).containsOnlyNulls();
        }
    }

    @Test
    @DisplayName("S5: vincular a mano con lineaId enlaza solo esa línea; con todas enlazadas queda COTEJADO")
    void vincularOperacion_conLinea_soloEsaLinea() {
        Ticket ticket = ticketDeLineas(lineaGasoleo(), lineaEcoBlue());
        ticket.setId(2L);
        ticket.getLineas().get(0).setId(21L);
        ticket.getLineas().get(1).setId(22L);
        ticket.setEstadoCotejo("INCIDENCIA");
        Operacion diesel = opRepsol("DIESEL", "37.52", "69.75", "64.50", "5.25");
        diesel.setId(500L);
        Operacion adblue = opRepsol("ADBLUE", "1.00", "18.00", "18.00", null);
        adblue.setId(501L);
        ticket.setOperacionCotejada(diesel);
        ticket.getLineas().get(0).setOperacionCotejada(diesel);
        when(ticketRepository.findById(2L)).thenReturn(Optional.of(ticket));
        when(operacionRepository.findById(501L)).thenReturn(Optional.of(adblue));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        var dto = service.vincularOperacion(2L, 501L, 22L);

        assertThat(ticket.getLineas()).extracting(TicketLinea::getOperacionCotejada).containsExactly(diesel, adblue);
        assertThat(ticket.getOperacionCotejada()).isEqualTo(diesel);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(dto.lineas().get(1).operacionCotejadaId()).isEqualTo(501L);
        assertThat(dto.lineas().get(1).operacion().importeTotal()).isEqualByComparingTo("18.00");
    }

    @Test
    @DisplayName("S5: vincular con un lineaId que no es de ese ticket da 404 y no toca nada")
    void vincularOperacion_lineaDeOtroTicket_noEncontrada() {
        Ticket ticket = ticketDeLineas(lineaGasoleo(), lineaEcoBlue());
        ticket.setId(2L);
        when(ticketRepository.findById(2L)).thenReturn(Optional.of(ticket));

        assertThatThrownBy(() -> service.vincularOperacion(2L, 501L, 99L))
                .isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException.class);
        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    @Test
    @DisplayName("S5: vincular sin lineaId en un ticket de varias líneas enlaza el ticket y su línea principal, como antes")
    void vincularOperacion_sinLinea_enlazaLaLineaPrincipal() {
        Ticket ticket = ticketDeLineas(lineaEcoBlue(), lineaGasoleo());
        ticket.setId(2L);
        Operacion diesel = opRepsol("DIESEL", "37.52", "69.75", "64.50", "5.25");
        diesel.setId(500L);
        when(ticketRepository.findById(2L)).thenReturn(Optional.of(ticket));
        when(operacionRepository.findById(500L)).thenReturn(Optional.of(diesel));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));

        service.vincularOperacion(2L, 500L, null);

        assertThat(ticket.getOperacionCotejada()).isEqualTo(diesel);
        assertThat(ticket.getLineas()).extracting(TicketLinea::getOperacionCotejada).containsExactly(null, diesel);
        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
    }

    @Test
    @DisplayName("S2, rendimiento: una subida sin candidatas no carga todas las INCIDENCIA; solo busca los TARJETA_DISTINTA con una operación de su tarjeta")
    void createOcrValidado_sinCandidatas_noCargaTodasLasIncidencias() {
        CreateTicketOcrValidadoRequest request = prepararSubida();

        service.createOcrValidado("campo1", request, request.lineas(), List.of());

        verify(ticketRepository, never()).findByEstadoCotejoIn(any());
        verify(ticketRepository).findTarjetasDistintasConOperacionDe(eq("708011008022419012"), eq(200L),
                eq(LocalDateTime.of(2026, 6, 5, 14, 23)), eq(LocalDateTime.of(2026, 6, 5, 18, 23)));
    }

    @Test
    @DisplayName("S2: si el re-cotejo falla a medias en la subida, el TARJETA_DISTINTA soltado vuelve a tener su operación y el ticket nuevo sigue PENDIENTE sin enlazar")
    void createOcrValidado_falloAlRecotejar_noDejaNadaAMedias() {
        CreateTicketOcrValidadoRequest request = prepararSubida();
        Operacion deSuTarjeta = Operacion.builder().conceptoUnificado("DIESEL")
                .fechaHora(LocalDateTime.of(2026, 6, 5, 16, 23)).cantidad(new BigDecimal("28.56"))
                .importe(new BigDecimal("52.30")).importeTotal(new BigDecimal("52.30")).build();
        Ticket retenido = ticketReintentable("INCIDENCIA", "TARJETA_DISTINTA", "Auto-detectado: Tarjeta distinta: prueba");
        retenido.setOperacionCotejada(deSuTarjeta);
        // Antes la subida cargaba todas las INCIDENCIA; ahora solo las que tienen una operacion de su tarjeta
        org.mockito.Mockito.lenient().when(ticketRepository.findByEstadoCotejoIn(List.of("INCIDENCIA"))).thenReturn(List.of(retenido));
        org.mockito.Mockito.lenient().when(ticketRepository.findTarjetasDistintasConOperacionDe(any(), any(), any(), any()))
                .thenReturn(List.of(retenido));
        when(operacionRepository.findParaCotejoConTarjetaExacta(any(), any(), eq("708011008022419012"), any()))
                .thenReturn(List.of(), List.of(deSuTarjeta));
        org.mockito.Mockito.lenient().when(operacionRepository.findParaCotejoConTarjeta(any(), any(), eq("2025"), any()))
                .thenThrow(new IllegalStateException("caída al re-cotejar el TARJETA_DISTINTA"));

        var creado = service.createOcrValidado("campo1", request, request.lineas(), List.of());

        assertThat(retenido.getOperacionCotejada()).isSameAs(deSuTarjeta);
        assertThat(retenido.getEstadoCotejo()).isEqualTo("INCIDENCIA");
        assertThat(retenido.getTipoIncidencia()).isEqualTo("TARJETA_DISTINTA");
        assertThat(creado.estadoCotejo()).isEqualTo("PENDIENTE");
        assertThat(creado.lineas()).extracting(TicketDTO.TicketLineaDTO::operacionCotejadaId).containsOnlyNulls();
    }

    /** Subida OCR de campo1 con la tarjeta 200: una línea de gasóleo, 28,56 L y 52,30 € el 05/06/2026 a las 16:23. */
    private CreateTicketOcrValidadoRequest prepararSubida() {
        UsuarioCampo campo = new UsuarioCampo();
        campo.setUsername("campo1");
        campo.setTrabajador(trabajador);
        when(usuarioCampoRepository.findByUsername("campo1")).thenReturn(Optional.of(campo));
        when(tarjetaRepository.findById(200L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaAsignacionRepository.findActivaByTarjetaIdAndTrabajadorId(eq(200L), eq(2L), any(LocalDate.class)))
                .thenReturn(Optional.of(new TarjetaAsignacion()));
        when(vehiculoRepository.findById(1L)).thenReturn(Optional.of(vehiculo));
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(inv -> inv.getArgument(0));
        return new CreateTicketOcrValidadoRequest(
                200L, null, CategoriaRecurso.VEHICULO, 1L, 5L, null, TipoGasto.COMBUSTIBLE,
                List.of(new LineaOcrDTO(0, "E.S. PRUEBA", LocalDateTime.of(2026, 6, 5, 16, 23), "GASOLEO", null, null, null,
                        new BigDecimal("28.56"), new BigDecimal("1.831"), new BigDecimal("52.30"))));
    }

    private static final java.util.concurrent.atomic.AtomicLong SECUENCIA = new java.util.concurrent.atomic.AtomicLong(800);

    /** Operacion real de la factura del ticket #537: tarjeta acabada en 4141, 45,00 L, 81,41 antes del descuento y 75,11 final. */
    private Operacion operacion537() {
        return Operacion.builder()
                .tarjetaResumen(com.tecozam.bills.factura.domain.TarjetaResumen.builder().numTarjeta("7078833600004141").build())
                .conceptoUnificado("DIESEL").fechaHora(LocalDateTime.of(2026, 11, 27, 14, 50))
                .cantidad(new BigDecimal("45.00")).importe(new BigDecimal("81.41"))
                .importeTotal(new BigDecimal("75.11")).dtoTotal(new BigDecimal("6.30")).build();
    }

    /** Operacion Repsol del mismo repostaje (misma hora), una por producto. */
    private Operacion opRepsol(String concepto, String litros, String importe, String importeTotal, String dto) {
        return Operacion.builder().conceptoUnificado(concepto).fechaHora(LocalDateTime.of(2026, 10, 6, 8, 54))
                .cantidad(litros == null ? null : new BigDecimal(litros)).importe(new BigDecimal(importe))
                .importeTotal(new BigDecimal(importeTotal)).dtoTotal(dto == null ? null : new BigDecimal(dto))
                .referencia("R" + SECUENCIA.incrementAndGet()).build();
    }

    private TicketLinea lineaGasoleo() {
        return linea("GASOLEO A", "37.52", "69.75");
    }

    private TicketLinea lineaEcoBlue() {
        return linea("ECO BLUE", "1.00", "18.00");
    }

    private TicketLinea linea(String producto, String litros, String importe) {
        return TicketLinea.builder().producto(producto).fechaHora(LocalDateTime.of(2026, 10, 6, 8, 54))
                .litros(litros == null ? null : new BigDecimal(litros)).importeTotal(new BigDecimal(importe)).build();
    }

    /** Ticket PENDIENTE de la tarjeta 2025 con estas lineas; importe agregado como en createOcrValidado. */
    private Ticket ticketDeLineas(TicketLinea... lineas) {
        Ticket ticket = ticketReintentable("PENDIENTE", null, null);
        ticket.setImporteTotal(java.util.Arrays.stream(lineas).map(TicketLinea::getImporteTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        for (TicketLinea l : lineas) {
            l.setTicket(ticket);
            ticket.getLineas().add(l);
        }
        return ticket;
    }
}
