package com.tecozam.bills.tarjeta.application;

import com.tecozam.bills.auditoria.application.AuditoriaPinService;
import com.tecozam.bills.auditoria.infrastructure.persistence.PinAccesoEventoRepository;
import com.tecozam.bills.auth.domain.Usuario;
import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioRepository;
import com.tecozam.bills.factura.infrastructure.persistence.TarjetaResumenRepository;
import com.tecozam.bills.prestamo.infrastructure.persistence.PrestamoRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRecurso;
import com.tecozam.bills.shared.domain.enums.Rol;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.tarjeta.domain.TarjetaAsignacion;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.shared.infrastructure.exception.DuplicateResourceException;
import com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException;
import com.tecozam.bills.tarjeta.dto.AsignarTarjetaRequest;
import com.tecozam.bills.tarjeta.dto.MiTarjetaDTO;
import com.tecozam.bills.tarjeta.dto.TarjetaDTO;
import com.tecozam.bills.tarjeta.dto.UpdateTarjetaRequest;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaAsignacionRepository;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import com.tecozam.bills.vehiculo.infrastructure.persistence.VehiculoRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TarjetaServiceTest {

    @Mock TarjetaRepository tarjetaRepository;
    @Mock TarjetaAsignacionRepository tarjetaAsignacionRepository;
    @Mock ProveedorRepository proveedorRepository;
    @Mock TrabajadorRepository trabajadorRepository;
    @Mock VehiculoRepository vehiculoRepository;
    @Mock UsuarioRepository usuarioRepository;
    @Mock UsuarioCampoRepository usuarioCampoRepository;
    @Mock AuditoriaPinService auditoriaPinService;
    @Mock TicketRepository ticketRepository;
    @Mock TarjetaResumenRepository tarjetaResumenRepository;
    @Mock PrestamoRepository prestamoRepository;
    @Mock PinAccesoEventoRepository pinAccesoEventoRepository;

    TarjetaService service;

    Tarjeta tarjeta;
    Trabajador trabajador;

    @BeforeEach
    void setUp() {
        service = new TarjetaService(tarjetaRepository, tarjetaAsignacionRepository, proveedorRepository,
                trabajadorRepository, vehiculoRepository, usuarioRepository, usuarioCampoRepository,
                auditoriaPinService, ticketRepository, tarjetaResumenRepository, prestamoRepository,
                pinAccesoEventoRepository);

        Proveedor proveedor = new Proveedor();
        proveedor.setId(1L);
        proveedor.setNombre("Repsol");

        tarjeta = Tarjeta.builder()
                .numeroTarjeta("9999999999999999")
                .alias("Tarjeta georgi pruebas")
                .proveedor(proveedor)
                .estado(EstadoRecurso.DISPONIBLE)
                .activa(true)
                .build();
        tarjeta.setId(10114L);

        trabajador = new Trabajador();
        trabajador.setId(2L);
        trabajador.setNombre("pruebasXXXXXXX");
        trabajador.setApellidos("pruebas");
    }

    @Test
    @DisplayName("asignar con fechaHasta futura: la tarjeta queda con asignacionActual, no 'disponible' (regresion del bug real)")
    void asignarConFechaHastaFutura_dejaAsignacionActualPoblada() {
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(trabajadorRepository.findById(2L)).thenReturn(Optional.of(trabajador));
        when(tarjetaRepository.save(any(Tarjeta.class))).thenAnswer(inv -> inv.getArgument(0));

        TarjetaAsignacion asignacionGuardada = TarjetaAsignacion.builder()
                .tarjeta(tarjeta)
                .trabajador(trabajador)
                .fechaDesde(LocalDate.now())
                .fechaHasta(LocalDate.now().plusMonths(6))
                .build();
        asignacionGuardada.setId(500L);

        // Tras crear la asignacion, una consulta "activa" (nuevo criterio) SI debe encontrarla
        when(tarjetaAsignacionRepository.findActivaByTarjetaId(eq(10114L), any(LocalDate.class)))
                .thenReturn(Optional.empty(), Optional.of(asignacionGuardada));

        AsignarTarjetaRequest request = new AsignarTarjetaRequest(
                2L, null, LocalDate.now(), LocalDate.now().plusMonths(6));

        service.asignar(10114L, request);
        TarjetaDTO dto = service.findById(10114L);

        assertThat(dto.estado()).isEqualTo("PRESTADO");
        assertThat(dto.asignacionActual()).isNotNull();
        assertThat(dto.asignacionActual().trabajadorNombre()).isEqualTo("pruebasXXXXXXX pruebas");
    }

    @Test
    @DisplayName("findMisTarjetas: una asignacion con fechaHasta futura SI debe aparecer en la PWA")
    void findMisTarjetas_incluyeAsignacionConFechaHastaFutura() {
        var usuarioCampo = new com.tecozam.bills.auth.domain.UsuarioCampo();
        usuarioCampo.setUsername("campo1");
        usuarioCampo.setTrabajador(trabajador);
        when(usuarioCampoRepository.findByUsername("campo1")).thenReturn(Optional.of(usuarioCampo));

        TarjetaAsignacion asignacion = TarjetaAsignacion.builder()
                .tarjeta(tarjeta)
                .trabajador(trabajador)
                .fechaDesde(LocalDate.now())
                .fechaHasta(LocalDate.now().plusMonths(6))
                .build();

        when(tarjetaAsignacionRepository.findActivasByTrabajadorId(eq(2L), any(LocalDate.class)))
                .thenReturn(List.of(asignacion));

        List<MiTarjetaDTO> misTarjetas = service.findMisTarjetas("campo1");

        assertThat(misTarjetas).hasSize(1);
        assertThat(misTarjetas.get(0).alias()).isEqualTo("Tarjeta georgi pruebas");
    }

    @Test
    @DisplayName("findMisTarjetas: expone el vehiculo de la asignacion para que la PWA sepa que vehiculo lleva el operario")
    void findMisTarjetas_exponeElVehiculoDeLaAsignacion() {
        var usuarioCampo = new com.tecozam.bills.auth.domain.UsuarioCampo();
        usuarioCampo.setUsername("campo1");
        usuarioCampo.setTrabajador(trabajador);
        when(usuarioCampoRepository.findByUsername("campo1")).thenReturn(Optional.of(usuarioCampo));

        com.tecozam.bills.vehiculo.domain.Vehiculo vehiculo =
                com.tecozam.bills.vehiculo.domain.Vehiculo.builder().matricula("1234-ABC").build();
        vehiculo.setId(77L);

        TarjetaAsignacion asignacion = TarjetaAsignacion.builder()
                .tarjeta(tarjeta)
                .trabajador(trabajador)
                .vehiculo(vehiculo)
                .fechaDesde(LocalDate.now())
                .build();

        when(tarjetaAsignacionRepository.findActivasByTrabajadorId(eq(2L), any(LocalDate.class)))
                .thenReturn(List.of(asignacion));

        List<MiTarjetaDTO> misTarjetas = service.findMisTarjetas("campo1");

        assertThat(misTarjetas).hasSize(1);
        assertThat(misTarjetas.get(0).vehiculoId()).isEqualTo(77L);
        assertThat(misTarjetas.get(0).vehiculoMatricula()).isEqualTo("1234-ABC");
    }

    @Test
    @DisplayName("devolver cierra la asignacion con fecha de AYER, no hoy (bug real: con fecha de hoy seguia contando como activa el resto del dia)")
    void devolver_cierraAsignacionConFechaDeAyer() {
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaRepository.save(any(Tarjeta.class))).thenAnswer(inv -> inv.getArgument(0));

        TarjetaAsignacion asignacionActiva = TarjetaAsignacion.builder()
                .tarjeta(tarjeta)
                .trabajador(trabajador)
                .fechaDesde(LocalDate.now())
                .fechaHasta(LocalDate.now().plusMonths(6))
                .build();
        asignacionActiva.setId(500L);

        when(tarjetaAsignacionRepository.findActivaByTarjetaId(eq(10114L), any(LocalDate.class)))
                .thenReturn(Optional.of(asignacionActiva));

        service.devolver(10114L);

        ArgumentCaptor<TarjetaAsignacion> captor = ArgumentCaptor.forClass(TarjetaAsignacion.class);
        verify(tarjetaAsignacionRepository).save(captor.capture());
        assertThat(captor.getValue().getFechaHasta()).isEqualTo(LocalDate.now().minusDays(1));
    }

    @Test
    @DisplayName("update corrige el numero de tarjeta cuando el nuevo numero no esta en uso")
    void update_corrigeNumeroTarjeta() {
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaRepository.existsByNumeroTarjeta("1111111111111111")).thenReturn(false);
        when(proveedorRepository.findById(1L)).thenReturn(Optional.of(tarjeta.getProveedor()));
        when(tarjetaRepository.save(any(Tarjeta.class))).thenAnswer(inv -> inv.getArgument(0));

        UpdateTarjetaRequest request = new UpdateTarjetaRequest("1111111111111111", "Alias nuevo", 1L);
        TarjetaDTO dto = service.update(10114L, request);

        assertThat(dto.numeroTarjeta()).isEqualTo("1111111111111111");
        assertThat(dto.alias()).isEqualTo("Alias nuevo");
    }

    @Test
    @DisplayName("update rechaza el numero de tarjeta si ya lo tiene otra tarjeta distinta")
    void update_rechazaNumeroDuplicado() {
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(proveedorRepository.findById(1L)).thenReturn(Optional.of(tarjeta.getProveedor()));
        when(tarjetaRepository.existsByNumeroTarjeta("8888888888888888")).thenReturn(true);

        UpdateTarjetaRequest request = new UpdateTarjetaRequest("8888888888888888", "Alias", 1L);

        assertThatThrownBy(() -> service.update(10114L, request))
                .isInstanceOf(DuplicateResourceException.class);
        verify(tarjetaRepository, never()).save(any(Tarjeta.class));
    }

    @Test
    @DisplayName("eliminar hace borrado logico (softDelete), no borra el registro")
    void eliminar_hacesBorradoLogico() {
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaRepository.save(any(Tarjeta.class))).thenAnswer(inv -> inv.getArgument(0));

        service.eliminar(10114L, false);

        assertThat(tarjeta.isEliminado()).isTrue();
        verify(tarjetaRepository).save(tarjeta);
        verify(tarjetaRepository, never()).delete(any(Tarjeta.class));
    }

    @Test
    @DisplayName("eliminarMasivo con un id inexistente lanza ResourceNotFoundException (rollback real a nivel de transaccion de BD)")
    void eliminarMasivo_idInexistente_lanzaExcepcion() {
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaRepository.findById(999L)).thenReturn(Optional.empty());
        when(tarjetaRepository.save(any(Tarjeta.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> service.eliminarMasivo(List.of(10114L, 999L), false))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("eliminar con real=true borra fisicamente si la tarjeta no tiene historial")
    void eliminar_real_sinHistorial_borraFisicamente() {
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaAsignacionRepository.existsByTarjetaId(10114L)).thenReturn(false);
        when(ticketRepository.existsByTarjetaId(10114L)).thenReturn(false);
        when(tarjetaResumenRepository.existsByTarjetaId(10114L)).thenReturn(false);
        when(prestamoRepository.existsByTarjetaId(10114L)).thenReturn(false);
        when(pinAccesoEventoRepository.existsByTarjetaId(10114L)).thenReturn(false);

        service.eliminar(10114L, true);

        verify(tarjetaRepository).delete(tarjeta);
        verify(tarjetaRepository, never()).save(any(Tarjeta.class));
    }

    @Test
    @DisplayName("eliminar con real=true rechaza el borrado si la tarjeta tiene historial asociado")
    void eliminar_real_conHistorial_lanzaBusinessException() {
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaAsignacionRepository.existsByTarjetaId(10114L)).thenReturn(false);
        when(ticketRepository.existsByTarjetaId(10114L)).thenReturn(true);

        assertThatThrownBy(() -> service.eliminar(10114L, true))
                .isInstanceOf(BusinessException.class);
        verify(tarjetaRepository, never()).delete(any(Tarjeta.class));
        verify(tarjetaRepository, never()).save(any(Tarjeta.class));
    }

    // ── Auditoría 08/12/2026: devolver y número de tarjeta normalizado ──

    @Test
    @DisplayName("devolver no pone DISPONIBLE una tarjeta dada de BAJA")
    void devolver_tarjetaDeBaja_noLaPoneDisponible() {
        tarjeta.setEstado(EstadoRecurso.BAJA);
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaRepository.save(any(Tarjeta.class))).thenAnswer(inv -> inv.getArgument(0));

        TarjetaDTO dto = service.devolver(10114L);

        assertThat(dto.estado()).isEqualTo("BAJA");
    }

    @Test
    @DisplayName("devolver una tarjeta asignada la deja DISPONIBLE (como antes)")
    void devolver_tarjetaPrestada_quedaDisponible() {
        tarjeta.setEstado(EstadoRecurso.PRESTADO);
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(tarjetaRepository.save(any(Tarjeta.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.devolver(10114L).estado()).isEqualTo("DISPONIBLE");
    }

    @Test
    @DisplayName("devolver rechaza la tarjeta si tiene un préstamo activo: se devuelve desde Préstamos")
    void devolver_conPrestamoActivo_rechaza() {
        tarjeta.setEstado(EstadoRecurso.PRESTADO);
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(prestamoRepository.existsByTarjetaIdAndEstadoIn(eq(10114L), any())).thenReturn(true);

        assertThatThrownBy(() -> service.devolver(10114L)).isInstanceOf(BusinessException.class);
        assertThat(tarjeta.getEstado()).isEqualTo(EstadoRecurso.PRESTADO);
        verify(tarjetaRepository, never()).save(any(Tarjeta.class));
    }

    @Test
    @DisplayName("alta de tarjeta Repsol con espacios y prefijo 0007: se guarda como la crea la factura")
    void create_repsol_guardaElNumeroNormalizado() {
        Proveedor repsol = Proveedor.builder().codigo("REPSOL").nombre("Repsol").build();
        repsol.setId(3L);
        when(proveedorRepository.findById(3L)).thenReturn(Optional.of(repsol));
        when(tarjetaRepository.save(any(Tarjeta.class))).thenAnswer(inv -> inv.getArgument(0));

        TarjetaDTO dto = service.create(new com.tecozam.bills.tarjeta.dto.CreateTarjetaRequest("0007 7078 1234 5678", null, 3L));

        assertThat(dto.numeroTarjeta()).isEqualTo("707812345678");
    }

    @Test
    @DisplayName("alta de tarjeta Repsol que, normalizada, ya existe: 409")
    void create_repsol_duplicadaTrasNormalizar_409() {
        Proveedor repsol = Proveedor.builder().codigo("REPSOL").nombre("Repsol").build();
        repsol.setId(3L);
        when(proveedorRepository.findById(3L)).thenReturn(Optional.of(repsol));
        when(tarjetaRepository.existsByNumeroTarjeta("707812345678")).thenReturn(true);

        assertThatThrownBy(() -> service.create(
                new com.tecozam.bills.tarjeta.dto.CreateTarjetaRequest("0007 7078 1234 5678", null, 3L)))
                .isInstanceOf(DuplicateResourceException.class);
        verify(tarjetaRepository, never()).save(any(Tarjeta.class));
    }

    @Test
    @DisplayName("editar una tarjeta Repsol tecleando el mismo número con espacios: no es duplicada y se guarda normalizado")
    void update_repsol_mismoNumeroConEspacios_seGuardaNormalizado() {
        Proveedor repsol = Proveedor.builder().codigo("REPSOL").nombre("Repsol").build();
        repsol.setId(3L);
        tarjeta.setNumeroTarjeta("707812345678");
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(proveedorRepository.findById(3L)).thenReturn(Optional.of(repsol));
        when(tarjetaRepository.save(any(Tarjeta.class))).thenAnswer(inv -> inv.getArgument(0));

        TarjetaDTO dto = service.update(10114L, new UpdateTarjetaRequest("7078 1234 5678", "Alias", 3L));

        assertThat(dto.numeroTarjeta()).isEqualTo("707812345678");
    }

    // ── guardarPin: ADMIN por el rol del token, no por la tabla heredada `usuarios` ──

    @AfterEach
    void limpiarContextoDeSeguridad() {
        SecurityContextHolder.clearContext();
    }

    private void autenticado(String username, String rol) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                username, null, List.of(new SimpleGrantedAuthority(rol))));
    }

    @Test
    @DisplayName("un operario (CAMPO) con el mismo username que un ADMIN heredado no guarda el PIN de una tarjeta que no tiene asignada")
    void guardarPin_campoConUsernameDeAdminHeredado_exigeAsignacion() {
        autenticado("admin", "ROLE_CAMPO");
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));
        when(usuarioCampoRepository.findByUsername("admin"))
                .thenReturn(Optional.of(UsuarioCampo.builder().username("admin").trabajador(trabajador).build()));
        // La trampa: en la tabla heredada hay un ADMIN con el mismo username
        lenient().when(usuarioRepository.findByUsername("admin"))
                .thenReturn(Optional.of(Usuario.builder().username("admin").rol(Rol.ADMIN).build()));
        when(tarjetaAsignacionRepository.findActivaByTarjetaIdAndTrabajadorId(eq(10114L), eq(2L), any()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.guardarPin(10114L, "1234", "admin"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("No tienes asignación activa");
        verify(tarjetaRepository, never()).save(any(Tarjeta.class));
    }

    @Test
    @DisplayName("un ADMIN (rol del token) guarda el PIN de cualquier tarjeta, sin asignacion")
    void guardarPin_admin_noExigeAsignacion() {
        autenticado("jefa_oficina", "ROLE_ADMIN");
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));

        service.guardarPin(10114L, "1234", "jefa_oficina");

        verify(tarjetaRepository).save(tarjeta);
        verify(tarjetaAsignacionRepository, never()).findActivaByTarjetaIdAndTrabajadorId(anyLong(), anyLong(), any());
    }

    // ── Tarjetas nuevas creadas al importar una factura (v1.0.24, S3) ──────────

    /** Caso real: Repsol cambio la 3606 de Tiago por la 4141 y la factura la creo sola. */
    private Tarjeta tarjetaNuevaDeTiago() {
        tarjeta.setCreadaDesdeFactura(true);
        tarjeta.setAliasFactura("T.GOUVEIA");
        tarjeta.setConductorFactura("TIAGO GOUVEIA");
        return tarjeta;
    }

    private Trabajador tiago() {
        Trabajador tiago = Trabajador.builder().nombre("TIAGO ANDRE").apellidos("GOUVEIA PEREIRA").build();
        tiago.setId(7L);
        return tiago;
    }

    private TarjetaAsignacion asignacionActiva(Tarjeta deTarjeta, Trabajador de) {
        return TarjetaAsignacion.builder().tarjeta(deTarjeta).trabajador(de).fechaDesde(LocalDate.now().minusMonths(6)).build();
    }

    @Test
    @DisplayName("una tarjeta creada desde factura lleva la marca, lo que traía la factura y el trabajador sugerido con la tarjeta que sustituye")
    void findById_tarjetaNueva_sugiereTrabajadorYTarjetaAnterior() {
        Trabajador tiago = tiago();
        Tarjeta anterior = Tarjeta.builder().numeroTarjeta("708833651673606").proveedor(tarjeta.getProveedor()).build();
        anterior.setId(3606L);
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjetaNuevaDeTiago()));
        when(trabajadorRepository.findByActivoTrueAndEliminadoEnIsNull()).thenReturn(List.of(tiago, trabajador));
        when(tarjetaAsignacionRepository.findActivasByTrabajadorId(eq(7L), any()))
                .thenReturn(List.of(asignacionActiva(anterior, tiago)));

        TarjetaDTO dto = service.findById(10114L);

        assertThat(dto.creadaDesdeFactura()).isTrue();
        assertThat(dto.aliasFactura()).isEqualTo("T.GOUVEIA");
        assertThat(dto.conductorFactura()).isEqualTo("TIAGO GOUVEIA");
        assertThat(dto.sugerencia()).isNotNull();
        assertThat(dto.sugerencia().trabajadorId()).isEqualTo(7L);
        assertThat(dto.sugerencia().nombre()).isEqualTo("TIAGO ANDRE GOUVEIA PEREIRA");
        assertThat(dto.sugerencia().motivo()).contains("TIAGO GOUVEIA");
        assertThat(dto.sugerencia().tarjetaAnteriorId()).isEqualTo(3606L);
        assertThat(dto.sugerencia().tarjetaAnteriorNumero()).isEqualTo("708833651673606");
    }

    @Test
    @DisplayName("si el conductor no da ningún trabajador, prueba con el alias («T.GOUVEIA»)")
    void findById_tarjetaNueva_sinConductor_sugierePorAlias() {
        Tarjeta nueva = tarjetaNuevaDeTiago();
        nueva.setConductorFactura(null);
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(nueva));
        when(trabajadorRepository.findByActivoTrueAndEliminadoEnIsNull()).thenReturn(List.of(tiago(), trabajador));

        TarjetaDTO dto = service.findById(10114L);

        assertThat(dto.sugerencia().trabajadorId()).isEqualTo(7L);
        assertThat(dto.sugerencia().motivo()).contains("T.GOUVEIA");
        assertThat(dto.sugerencia().tarjetaAnteriorId()).isNull();
    }

    @Test
    @DisplayName("con dos trabajadores posibles no sugiere ninguno")
    void findById_tarjetaNueva_dosCandidatos_sinSugerencia() {
        Trabajador otroTiago = Trabajador.builder().nombre("Tiago").apellidos("Gouveia Santos").build();
        otroTiago.setId(8L);
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjetaNuevaDeTiago()));
        when(trabajadorRepository.findByActivoTrueAndEliminadoEnIsNull()).thenReturn(List.of(tiago(), otroTiago));

        assertThat(service.findById(10114L).sugerencia()).isNull();
    }

    @Test
    @DisplayName("si la factura trae una matrícula, sugiere a quien tiene asignado ese vehículo")
    void findById_tarjetaNueva_sugierePorMatricula() {
        Tarjeta nueva = tarjetaNuevaDeTiago();
        nueva.setAliasFactura("1234 ABC");
        nueva.setConductorFactura(null);
        Trabajador tiago = tiago();
        com.tecozam.bills.vehiculo.domain.Vehiculo furgoneta = new com.tecozam.bills.vehiculo.domain.Vehiculo();
        furgoneta.setId(55L);
        furgoneta.setMatricula("1234-ABC");
        Tarjeta otra = Tarjeta.builder().numeroTarjeta("111").proveedor(tarjeta.getProveedor()).build();
        otra.setId(1L);
        TarjetaAsignacion conVehiculo = asignacionActiva(otra, tiago);
        conVehiculo.setVehiculo(furgoneta);
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(nueva));
        when(trabajadorRepository.findByActivoTrueAndEliminadoEnIsNull()).thenReturn(List.of(tiago));
        when(vehiculoRepository.findActivosPorMatriculaNormalizada("1234ABC")).thenReturn(List.of(furgoneta));
        when(tarjetaAsignacionRepository.findActivasByVehiculoId(eq(55L), any())).thenReturn(List.of(conVehiculo));

        TarjetaDTO dto = service.findById(10114L);

        assertThat(dto.sugerencia().trabajadorId()).isEqualTo(7L);
        assertThat(dto.sugerencia().motivo()).contains("1234 ABC");
    }

    @Test
    @DisplayName("una tarjeta que no viene de una factura no lleva marca ni sugerencia, y no carga los trabajadores")
    void findById_tarjetaNormal_sinMarcaNiSugerencia() {
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjeta));

        TarjetaDTO dto = service.findById(10114L);

        assertThat(dto.creadaDesdeFactura()).isFalse();
        assertThat(dto.sugerencia()).isNull();
        verify(trabajadorRepository, never()).findByActivoTrueAndEliminadoEnIsNull();
    }

    @Test
    @DisplayName("findNuevas devuelve las tarjetas marcadas y no borradas, para el aviso de la web")
    void findNuevas_listaLasMarcadas() {
        when(tarjetaRepository.findByCreadaDesdeFacturaTrueAndEliminadoEnIsNull()).thenReturn(List.of(tarjetaNuevaDeTiago()));
        when(trabajadorRepository.findByActivoTrueAndEliminadoEnIsNull()).thenReturn(List.of(tiago()));

        List<TarjetaDTO> nuevas = service.findNuevas();

        assertThat(nuevas).extracting(TarjetaDTO::id).containsExactly(10114L);
        assertThat(nuevas.get(0).sugerencia().trabajadorId()).isEqualTo(7L);
    }

    @Test
    @DisplayName("marcarRevisada quita la marca y conserva lo que traía la factura")
    void marcarRevisada_quitaLaMarca() {
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjetaNuevaDeTiago()));
        when(tarjetaRepository.save(any(Tarjeta.class))).thenAnswer(inv -> inv.getArgument(0));

        TarjetaDTO dto = service.marcarRevisada(10114L);

        assertThat(tarjeta.isCreadaDesdeFactura()).isFalse();
        assertThat(dto.creadaDesdeFactura()).isFalse();
        assertThat(dto.sugerencia()).isNull();
        assertThat(dto.conductorFactura()).isEqualTo("TIAGO GOUVEIA");
        verify(tarjetaRepository).save(tarjeta);
    }

    @Test
    @DisplayName("marcarRevisada de una tarjeta que no existe: 404")
    void marcarRevisada_inexistente_404() {
        when(tarjetaRepository.findById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.marcarRevisada(1L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("asignar una tarjeta nueva a un trabajador también le quita la marca")
    void asignar_tarjetaNueva_quitaLaMarca() {
        when(tarjetaRepository.findById(10114L)).thenReturn(Optional.of(tarjetaNuevaDeTiago()));
        when(trabajadorRepository.findById(2L)).thenReturn(Optional.of(trabajador));
        when(tarjetaRepository.save(any(Tarjeta.class))).thenAnswer(inv -> inv.getArgument(0));

        TarjetaDTO dto = service.asignar(10114L, new AsignarTarjetaRequest(2L, null, LocalDate.now(), null));

        assertThat(tarjeta.isCreadaDesdeFactura()).isFalse();
        assertThat(dto.creadaDesdeFactura()).isFalse();
        assertThat(dto.estado()).isEqualTo("PRESTADO");
    }
}
