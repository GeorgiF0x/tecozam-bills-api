package com.tecozam.bills.auth.application;

import com.tecozam.bills.auditoria.infrastructure.persistence.PinAccesoEventoRepository;
import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.dto.CrearUsuarioCampoRequest;
import com.tecozam.bills.auth.dto.EditarUsuarioCampoRequest;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRegistro;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.shared.infrastructure.exception.DuplicateResourceException;
import com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException;
import com.tecozam.bills.trabajador.application.TrabajadorResolver;
import com.tecozam.bills.trabajador.domain.OrigenTrabajador;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import com.tecozam.bills.webauthn.infrastructure.persistence.WebauthnCredentialRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UsuarioCampoServiceTest {

    @Mock UsuarioCampoRepository usuarioCampoRepository;
    @Mock TrabajadorRepository trabajadorRepository;
    @Mock TrabajadorResolver trabajadorResolver;
    @Mock PasswordEncoder passwordEncoder;
    @Mock WebauthnCredentialRepository webauthnCredentialRepository;
    @Mock PinAccesoEventoRepository pinAccesoEventoRepository;

    UsuarioCampoService service;

    @BeforeEach
    void setUp() {
        service = new UsuarioCampoService(usuarioCampoRepository, trabajadorRepository, trabajadorResolver,
                passwordEncoder, webauthnCredentialRepository, pinAccesoEventoRepository);
    }

    @Test
    @DisplayName("eliminar hace borrado logico (softDelete), no borra el registro")
    void eliminar_hacesBorradoLogico() {
        UsuarioCampo usuario = UsuarioCampo.builder()
                .username("campo1").activo(true)
                .estadoRegistro(EstadoRegistro.ACTIVO).build();
        usuario.setId(600L);

        when(usuarioCampoRepository.findById(600L)).thenReturn(Optional.of(usuario));
        when(usuarioCampoRepository.save(any(UsuarioCampo.class))).thenAnswer(inv -> inv.getArgument(0));

        service.eliminar(600L, false);

        assertThat(usuario.isEliminado()).isTrue();
        verify(usuarioCampoRepository).save(usuario);
        verify(usuarioCampoRepository, never()).delete(any(UsuarioCampo.class));
    }

    @Test
    @DisplayName("eliminar con real=true borra fisicamente si el usuario no tiene historial")
    void eliminar_real_sinHistorial_borraFisicamente() {
        UsuarioCampo usuario = UsuarioCampo.builder()
                .username("campo2").activo(true)
                .estadoRegistro(EstadoRegistro.ACTIVO).build();
        usuario.setId(601L);

        when(usuarioCampoRepository.findById(601L)).thenReturn(Optional.of(usuario));
        when(webauthnCredentialRepository.existsByUsuarioCampoId(601L)).thenReturn(false);
        when(pinAccesoEventoRepository.existsByUsuarioCampoId(601L)).thenReturn(false);

        service.eliminar(601L, true);

        verify(usuarioCampoRepository).delete(usuario);
        verify(usuarioCampoRepository, never()).save(any(UsuarioCampo.class));
    }

    @Test
    @DisplayName("eliminar con real=true rechaza el borrado si el usuario tiene historial asociado")
    void eliminar_real_conHistorial_lanzaBusinessException() {
        UsuarioCampo usuario = UsuarioCampo.builder()
                .username("campo3").activo(true)
                .estadoRegistro(EstadoRegistro.ACTIVO).build();
        usuario.setId(602L);

        when(usuarioCampoRepository.findById(602L)).thenReturn(Optional.of(usuario));
        when(webauthnCredentialRepository.existsByUsuarioCampoId(602L)).thenReturn(true);

        assertThatThrownBy(() -> service.eliminar(602L, true))
                .isInstanceOf(BusinessException.class);
        verify(usuarioCampoRepository, never()).delete(any(UsuarioCampo.class));
        verify(usuarioCampoRepository, never()).save(any(UsuarioCampo.class));
    }

    @Test
    @DisplayName("editar con puedeEditarTickets=true concede el permiso")
    void editar_concedePermisoEditarTickets() {
        UsuarioCampo usuario = UsuarioCampo.builder()
                .username("campo4").activo(true).puedeEditarTickets(false)
                .estadoRegistro(EstadoRegistro.ACTIVO).build();
        usuario.setId(603L);

        when(usuarioCampoRepository.findById(603L)).thenReturn(Optional.of(usuario));
        when(usuarioCampoRepository.save(any(UsuarioCampo.class))).thenAnswer(inv -> inv.getArgument(0));

        service.editar(603L, new EditarUsuarioCampoRequest(null, null, null, null, true));

        assertThat(usuario.isPuedeEditarTickets()).isTrue();
    }

    @Test
    @DisplayName("editar con puedeEditarTickets=null no toca el permiso existente")
    void editar_sinCampoPermiso_noLoToca() {
        UsuarioCampo usuario = UsuarioCampo.builder()
                .username("campo5").activo(true).puedeEditarTickets(true)
                .estadoRegistro(EstadoRegistro.ACTIVO).build();
        usuario.setId(604L);

        when(usuarioCampoRepository.findById(604L)).thenReturn(Optional.of(usuario));
        when(usuarioCampoRepository.save(any(UsuarioCampo.class))).thenAnswer(inv -> inv.getArgument(0));

        service.editar(604L, new EditarUsuarioCampoRequest("Nuevo Nombre", null, null, null, null));

        assertThat(usuario.isPuedeEditarTickets()).isTrue();
    }

    @Test
    @DisplayName("editar con puedeEditarTickets=false revoca el permiso")
    void editar_revocaPermisoEditarTickets() {
        UsuarioCampo usuario = UsuarioCampo.builder()
                .username("campo6").activo(true).puedeEditarTickets(true)
                .estadoRegistro(EstadoRegistro.ACTIVO).build();
        usuario.setId(605L);

        when(usuarioCampoRepository.findById(605L)).thenReturn(Optional.of(usuario));
        when(usuarioCampoRepository.save(any(UsuarioCampo.class))).thenAnswer(inv -> inv.getArgument(0));

        service.editar(605L, new EditarUsuarioCampoRequest(null, null, null, null, false));

        assertThat(usuario.isPuedeEditarTickets()).isFalse();
    }

    private static CrearUsuarioCampoRequest alta(Long trabajadorId) {
        return new CrearUsuarioCampoRequest("jorge.espadas", "Espadas123", "Jorge", "Espadas", null, null, trabajadorId);
    }

    @Test
    @DisplayName("crear con trabajadorId enlaza esa ficha y no crea otra")
    void crear_conTrabajadorId_enlazaEsaFicha() {
        Trabajador ficha = Trabajador.builder().nombre("Jorge").apellidos("Espadas Ruiz")
                .origen(OrigenTrabajador.IMPORTACION).activo(true).build();
        ficha.setId(7L);
        when(usuarioCampoRepository.existsByUsername("jorge.espadas")).thenReturn(false);
        when(trabajadorRepository.findByIdBloqueando(7L)).thenReturn(Optional.of(ficha));
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(7L)).thenReturn(false);
        when(trabajadorRepository.save(any(Trabajador.class))).thenAnswer(inv -> inv.getArgument(0));
        when(passwordEncoder.encode("Espadas123")).thenReturn("hash");
        when(usuarioCampoRepository.save(any(UsuarioCampo.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.crear(alta(7L)).trabajadorId()).isEqualTo(7L);
        assertThat(ficha.getOrigen()).isEqualTo(OrigenTrabajador.CAMPO);
        verify(trabajadorResolver, never()).resolver(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("crear con trabajadorId que ya tiene usuario de la App da 409 y no guarda")
    void crear_conTrabajadorIdConUsuario_conflicto() {
        Trabajador ficha = Trabajador.builder().nombre("Jorge").apellidos("Espadas").activo(true).build();
        ficha.setId(7L);
        when(usuarioCampoRepository.existsByUsername("jorge.espadas")).thenReturn(false);
        when(trabajadorRepository.findByIdBloqueando(7L)).thenReturn(Optional.of(ficha));
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(7L)).thenReturn(true);

        assertThatThrownBy(() -> service.crear(alta(7L)))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("ya tiene un usuario de la App");
        verify(usuarioCampoRepository, never()).save(any(UsuarioCampo.class));
    }

    @Test
    @DisplayName("crear con trabajadorId borrado o inexistente da 404")
    void crear_conTrabajadorIdBorrado_noEncontrado() {
        Trabajador ficha = Trabajador.builder().nombre("Jorge").apellidos("Espadas").activo(true).build();
        ficha.setId(7L);
        ficha.softDelete();
        when(usuarioCampoRepository.existsByUsername("jorge.espadas")).thenReturn(false);
        when(trabajadorRepository.findByIdBloqueando(7L)).thenReturn(Optional.of(ficha));

        assertThatThrownBy(() -> service.crear(alta(7L))).isInstanceOf(ResourceNotFoundException.class);
        verify(usuarioCampoRepository, never()).save(any(UsuarioCampo.class));
    }

    @Test
    @DisplayName("crear con trabajadorId de una ficha con otro DNI da 400 y no guarda")
    void crear_conTrabajadorIdOtroDni_rechaza() {
        Trabajador ficha = Trabajador.builder().nombre("Jorge").apellidos("Espadas").dniNie("11111111H").activo(true).build();
        ficha.setId(7L);
        when(usuarioCampoRepository.existsByUsername("jorge.espadas")).thenReturn(false);
        when(trabajadorRepository.findByIdBloqueando(7L)).thenReturn(Optional.of(ficha));
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(7L)).thenReturn(false);

        assertThatThrownBy(() -> service.crear(new CrearUsuarioCampoRequest(
                "jorge.espadas", "Espadas123", "Jorge", "Espadas", "22222222J", null, 7L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("El DNI no coincide");
        verify(usuarioCampoRepository, never()).save(any(UsuarioCampo.class));
    }

    @Test
    @DisplayName("crear con trabajadorId bloquea la ficha antes de comprobar si ya tiene usuario (dos admins a la vez)")
    void crear_conTrabajadorId_bloqueaAntesDeComprobar() {
        Trabajador ficha = Trabajador.builder().nombre("Jorge").apellidos("Espadas").activo(true).build();
        ficha.setId(7L);
        when(usuarioCampoRepository.existsByUsername("jorge.espadas")).thenReturn(false);
        when(trabajadorRepository.findByIdBloqueando(7L)).thenReturn(Optional.of(ficha));
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(7L)).thenReturn(false);
        when(usuarioCampoRepository.save(any(UsuarioCampo.class))).thenAnswer(inv -> inv.getArgument(0));

        service.crear(alta(7L));

        InOrder orden = inOrder(trabajadorRepository, usuarioCampoRepository);
        orden.verify(trabajadorRepository).findByIdBloqueando(7L);
        orden.verify(usuarioCampoRepository).existsByTrabajadorIdAndEliminadoEnIsNull(7L);
        orden.verify(usuarioCampoRepository).save(any(UsuarioCampo.class));
    }

    @Test
    @DisplayName("crear sin trabajadorId reutiliza la ficha libre del mismo nombre, bloqueada antes de comprobar")
    void crear_sinTrabajadorId_fichaLibre_laReutilizaBloqueada() {
        Trabajador ficha = Trabajador.builder().nombre("Jorge").apellidos("Espadas")
                .origen(OrigenTrabajador.CAMPO).activo(true).build();
        ficha.setId(9L);
        when(usuarioCampoRepository.existsByUsername("jorge.espadas")).thenReturn(false);
        when(trabajadorResolver.candidatosPorNombre("Jorge", "Espadas", null)).thenReturn(List.of(ficha));
        when(trabajadorRepository.findByIdBloqueando(9L)).thenReturn(Optional.of(ficha));
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(9L)).thenReturn(false);
        when(usuarioCampoRepository.save(any(UsuarioCampo.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.crear(alta(null)).trabajadorId()).isEqualTo(9L);

        InOrder orden = inOrder(trabajadorRepository, usuarioCampoRepository);
        orden.verify(trabajadorRepository).findByIdBloqueando(9L);
        orden.verify(usuarioCampoRepository).existsByTrabajadorIdAndEliminadoEnIsNull(9L);
        verify(trabajadorResolver, never()).crearNuevo(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("crear sin trabajadorId: si la ficha del mismo nombre ya tiene usuario de la App, crea otra en vez de compartirla")
    void crear_sinTrabajadorId_fichaConUsuario_creaOtra() {
        Trabajador ocupada = Trabajador.builder().nombre("Jorge").apellidos("Espadas").activo(true).build();
        ocupada.setId(9L);
        Trabajador nueva = Trabajador.builder().nombre("Jorge").apellidos("Espadas")
                .origen(OrigenTrabajador.CAMPO).activo(true).build();
        nueva.setId(10L);
        when(usuarioCampoRepository.existsByUsername("jorge.espadas")).thenReturn(false);
        when(trabajadorResolver.candidatosPorNombre("Jorge", "Espadas", null)).thenReturn(List.of(ocupada));
        when(trabajadorRepository.findByIdBloqueando(9L)).thenReturn(Optional.of(ocupada));
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(9L)).thenReturn(true);
        when(trabajadorResolver.crearNuevo("Jorge", "Espadas", null, null, OrigenTrabajador.CAMPO)).thenReturn(nueva);
        when(usuarioCampoRepository.save(any(UsuarioCampo.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.crear(alta(null)).trabajadorId()).isEqualTo(10L);
    }
}
