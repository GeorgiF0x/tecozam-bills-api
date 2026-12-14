package com.tecozam.bills.trabajador.application;

import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioOficinaRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioRepository;
import com.tecozam.bills.prestamo.infrastructure.persistence.PrestamoRepository;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaAsignacionRepository;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.dto.TrabajadorDTO;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TrabajadorServiceTest {

    @Mock TrabajadorRepository trabajadorRepository;
    @Mock UsuarioRepository usuarioRepository;
    @Mock UsuarioCampoRepository usuarioCampoRepository;
    @Mock UsuarioOficinaRepository usuarioOficinaRepository;
    @Mock PrestamoRepository prestamoRepository;
    @Mock TarjetaAsignacionRepository tarjetaAsignacionRepository;
    @Mock TicketRepository ticketRepository;
    @Mock TrabajadorResolver trabajadorResolver;

    TrabajadorService service;

    Trabajador trabajador;

    @BeforeEach
    void setUp() {
        service = new TrabajadorService(trabajadorRepository, usuarioRepository, usuarioCampoRepository,
                usuarioOficinaRepository, prestamoRepository, tarjetaAsignacionRepository, ticketRepository,
                trabajadorResolver);

        trabajador = Trabajador.builder()
                .nombre("Georgi")
                .apellidos("Pruebas")
                .email("georgi@example.com")
                .activo(true)
                .build();
        trabajador.setId(20114L);
    }

    @Test
    @DisplayName("eliminar hace borrado logico (softDelete), no borra el registro")
    void eliminar_hacesBorradoLogico() {
        when(trabajadorRepository.findById(20114L)).thenReturn(Optional.of(trabajador));
        when(trabajadorRepository.save(any(Trabajador.class))).thenAnswer(inv -> inv.getArgument(0));

        service.eliminar(20114L, false);

        assertThat(trabajador.isEliminado()).isTrue();
        verify(trabajadorRepository).save(trabajador);
        verify(trabajadorRepository, never()).delete(any(Trabajador.class));
    }

    @Test
    @DisplayName("eliminar con real=true borra fisicamente si el trabajador no tiene historial")
    void eliminar_real_sinHistorial_borraFisicamente() {
        when(trabajadorRepository.findById(20114L)).thenReturn(Optional.of(trabajador));
        when(usuarioRepository.existsByTrabajadorId(20114L)).thenReturn(false);
        when(usuarioCampoRepository.existsByTrabajadorId(20114L)).thenReturn(false);
        when(usuarioOficinaRepository.existsByTrabajadorId(20114L)).thenReturn(false);
        when(prestamoRepository.existsByTrabajadorId(20114L)).thenReturn(false);
        when(tarjetaAsignacionRepository.existsByTrabajadorId(20114L)).thenReturn(false);
        when(ticketRepository.existsByTrabajadorId(20114L)).thenReturn(false);

        service.eliminar(20114L, true);

        verify(trabajadorRepository).delete(trabajador);
        verify(trabajadorRepository, never()).save(any(Trabajador.class));
    }

    @Test
    @DisplayName("eliminar con real=true rechaza el borrado si el trabajador tiene historial asociado")
    void eliminar_real_conHistorial_lanzaBusinessException() {
        when(trabajadorRepository.findById(20114L)).thenReturn(Optional.of(trabajador));
        when(usuarioRepository.existsByTrabajadorId(20114L)).thenReturn(false);
        when(usuarioCampoRepository.existsByTrabajadorId(20114L)).thenReturn(false);
        when(usuarioOficinaRepository.existsByTrabajadorId(20114L)).thenReturn(false);
        when(prestamoRepository.existsByTrabajadorId(20114L)).thenReturn(true);

        assertThatThrownBy(() -> service.eliminar(20114L, true))
                .isInstanceOf(BusinessException.class);
        verify(trabajadorRepository, never()).delete(any(Trabajador.class));
        verify(trabajadorRepository, never()).save(any(Trabajador.class));
    }

    @Test
    @DisplayName("eliminarMasivo con un id inexistente lanza ResourceNotFoundException")
    void eliminarMasivo_idInexistente_lanzaExcepcion() {
        when(trabajadorRepository.findById(20114L)).thenReturn(Optional.of(trabajador));
        when(trabajadorRepository.findById(999L)).thenReturn(Optional.empty());
        when(trabajadorRepository.save(any(Trabajador.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> service.eliminarMasivo(List.of(20114L, 999L), false))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private static Trabajador ficha(long id, String nombre, String apellidos) {
        Trabajador t = Trabajador.builder().nombre(nombre).apellidos(apellidos).activo(true).build();
        t.setId(id);
        return t;
    }

    @Test
    @DisplayName("parecidos: mismo nombre y un apellido en comun, sin tildes ni mayusculas, solo fichas sin usuario de la App")
    void parecidos_mismoNombreYUnApellidoComun() {
        when(trabajadorResolver.buscar("jorge", "Espádas", null, null)).thenReturn(Optional.empty());
        when(trabajadorRepository.findByEliminadoEnIsNull()).thenReturn(List.of(
                ficha(1, "Jorge", "Espadas Ruiz"),
                ficha(2, "Jorge", "Pérez"),
                ficha(3, "Juan", "Espadas"),
                ficha(4, "JORGE", "ESPADAS"),
                ficha(5, "Jorge Luis", "de la Espada Espadas")));
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(1L)).thenReturn(false);
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(4L)).thenReturn(true);
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(5L)).thenReturn(false);

        assertThat(service.parecidos("jorge", "Espádas", null))
                .extracting(TrabajadorDTO::id).containsExactly(1L, 5L);
    }

    @Test
    @DisplayName("parecidos: vacio si el alta ya reutilizaria una ficha (no se crea ninguna nueva)")
    void parecidos_vacioSiElAltaReutilizaUnaFicha() {
        when(trabajadorResolver.buscar("Jorge", "Espadas", null, "1A"))
                .thenReturn(Optional.of(ficha(9, "Jorge", "Espadas")));

        assertThat(service.parecidos("Jorge", "Espadas", "1A")).isEmpty();
        verify(trabajadorRepository, never()).findByEliminadoEnIsNull();
    }

    @Test
    @DisplayName("parecidos: las particulas (de, la, del) no cuentan como apellido en comun")
    void parecidos_particulasNoCuentan() {
        when(trabajadorResolver.buscar("Ana", "de la Torre", null, null)).thenReturn(Optional.empty());
        when(trabajadorRepository.findByEliminadoEnIsNull()).thenReturn(List.of(ficha(1, "Ana", "de la Fuente")));

        assertThat(service.parecidos("Ana", "de la Torre", null)).isEmpty();
    }

    @Test
    @DisplayName("parecidos: una ficha con otro DNI es otra persona y no sale")
    void parecidos_otroDniNoSale() {
        when(trabajadorResolver.buscar("Jorge", "Espadas", null, "22222222-J")).thenReturn(Optional.empty());
        Trabajador otroDni = ficha(1, "Jorge", "Espadas Ruiz");
        otroDni.setDniNie("11111111H");
        Trabajador mismoDni = ficha(2, "Jorge", "Espadas");
        mismoDni.setDniNie("22222222j");
        when(trabajadorRepository.findByEliminadoEnIsNull()).thenReturn(List.of(otroDni, mismoDni));
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(2L)).thenReturn(false);

        assertThat(service.parecidos("Jorge", "Espadas", "22222222-J")).extracting(TrabajadorDTO::id).containsExactly(2L);
    }

    @Test
    @DisplayName("parecidos: si la ficha del mismo nombre ya tiene usuario de la App, el alta creara otra y si avisa")
    void parecidos_fichaExactaConUsuario_avisa() {
        Trabajador ocupada = ficha(9, "Jorge", "Espadas");
        when(trabajadorResolver.buscar("Jorge", "Espadas", null, null)).thenReturn(Optional.of(ocupada));
        when(trabajadorRepository.findByEliminadoEnIsNull()).thenReturn(List.of(ocupada, ficha(1, "Jorge", "Espadas Ruiz")));
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(9L)).thenReturn(true);
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(1L)).thenReturn(false);

        assertThat(service.parecidos("Jorge", "Espadas", null)).extracting(TrabajadorDTO::id).containsExactly(1L);
    }
}
