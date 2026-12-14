package com.tecozam.bills.trabajador.application;

import com.tecozam.bills.auditoria.infrastructure.persistence.PinAccesoEventoRepository;
import com.tecozam.bills.auth.application.UsuarioCampoService;
import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.dto.CrearUsuarioCampoRequest;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioOficinaRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioRepository;
import com.tecozam.bills.prestamo.infrastructure.persistence.PrestamoRepository;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.shared.infrastructure.exception.DuplicateResourceException;
import com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaAsignacionRepository;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.dto.TrabajadorDTO;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import com.tecozam.bills.webauthn.infrastructure.persistence.WebauthnCredentialRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Sondas del verificador para S8 (v1.0.24, ficha parecida): resolver real sobre repositorio simulado. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FichaParecidaProbeTest {

    @Mock TrabajadorRepository trabajadorRepository;
    @Mock UsuarioRepository usuarioRepository;
    @Mock UsuarioCampoRepository usuarioCampoRepository;
    @Mock UsuarioOficinaRepository usuarioOficinaRepository;
    @Mock PrestamoRepository prestamoRepository;
    @Mock TarjetaAsignacionRepository tarjetaAsignacionRepository;
    @Mock TicketRepository ticketRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock WebauthnCredentialRepository webauthnCredentialRepository;
    @Mock PinAccesoEventoRepository pinAccesoEventoRepository;

    TrabajadorResolver resolver;
    TrabajadorService trabajadores;
    UsuarioCampoService usuarios;
    List<Trabajador> fichas = new ArrayList<>();

    @BeforeEach
    void setUp() {
        resolver = new TrabajadorResolver(trabajadorRepository);
        trabajadores = new TrabajadorService(trabajadorRepository, usuarioRepository, usuarioCampoRepository,
                usuarioOficinaRepository, prestamoRepository, tarjetaAsignacionRepository, ticketRepository, resolver);
        usuarios = new UsuarioCampoService(usuarioCampoRepository, trabajadorRepository, resolver,
                passwordEncoder, webauthnCredentialRepository, pinAccesoEventoRepository);
        when(trabajadorRepository.findByEliminadoEnIsNull()).thenAnswer(i -> fichas.stream().filter(t -> !t.isEliminado()).toList());
        when(trabajadorRepository.findByNombreIgnoreCaseAndApellidosIgnoreCaseAndEliminadoEnIsNull(anyString(), anyString()))
                .thenAnswer(i -> fichas.stream().filter(t -> !t.isEliminado()
                        && t.getNombre().equalsIgnoreCase(i.getArgument(0))
                        && t.getApellidos().equalsIgnoreCase(i.getArgument(1))).toList());
        when(trabajadorRepository.findById(any())).thenAnswer(i -> fichas.stream().filter(t -> t.getId().equals(i.getArgument(0))).findFirst());
        when(trabajadorRepository.findByIdBloqueando(any())).thenAnswer(i -> fichas.stream().filter(t -> t.getId().equals(i.getArgument(0))).findFirst());
        when(trabajadorRepository.save(any(Trabajador.class))).thenAnswer(i -> i.getArgument(0));
        when(passwordEncoder.encode(any())).thenReturn("x");
    }

    private Trabajador ficha(long id, String nombre, String apellidos, String dni) {
        Trabajador t = Trabajador.builder().nombre(nombre).apellidos(apellidos).dniNie(dni).activo(true).build();
        t.setId(id);
        fichas.add(t);
        return t;
    }

    private List<Long> ids(String nombre, String apellidos, String dni) {
        return trabajadores.parecidos(nombre, apellidos, dni).stream().map(TrabajadorDTO::id).toList();
    }

    private CrearUsuarioCampoRequest alta(String dni, Long trabajadorId) {
        return new CrearUsuarioCampoRequest("u", "Abcdef12", "Jorge", "Espadas", dni, null, trabajadorId);
    }

    @Test void s8_parecidos_dni() {
        ficha(1, "Jorge", "Espadas Ruiz", "11111111H");
        ficha(2, "Jorge", "Espadas Gil", "22222222-j");
        ficha(3, "Jorge", "Espadas Sanz", null);
        ficha(4, "Jorge", "Espadas Vela", "  ");
        assertThat(ids("Jorge", "Espadas", " 22222222 J ")).containsExactlyInAnyOrder(2L, 3L, 4L);
        assertThat(ids("Jorge", "Espadas", null)).containsExactlyInAnyOrder(1L, 2L, 3L, 4L);
        assertThat(ids("Jorge", "Espadas", "")).containsExactlyInAnyOrder(1L, 2L, 3L, 4L);
    }

    @Test void s8_parecidos_nombres() {
        ficha(10, "JOSE", "MARIA NUÑEZ DE LA PEÑA", null);
        ficha(11, "Luis Jorge", "Espadas", null);
        ficha(12, "João", "da Silva Gonçalves", null);
        ficha(13, "Jorge", "", null);
        ficha(14, "JORGE ESPADAS GARCIA", "", null);
        Trabajador borrada = ficha(15, "Jorge", "Espadas Mora", null);
        borrada.softDelete();
        assertThat(ids("  José María ", "Núñez Peña", null)).containsExactly(10L);
        assertThat(ids("jorge", "ESPADAS", null)).isEmpty(); // 11: primer nombre distinto; 13/14 sin apellidos; 15 borrada
        assertThat(ids("Joao", "Goncalves", null)).containsExactly(12L);
        assertThat(ids("Joao", "da dos", null)).isEmpty();
    }

    @Test void s8_parecidos_vacioSiReutiliza_y_sinUsuario() {
        ficha(20, "Jorge", "Espadas", null);
        ficha(21, "Jorge", "Espadas Ruiz", null);
        assertThat(ids("JORGE", "espadas", null)).isEmpty(); // coincidencia exacta ignoreCase: se reutilizaría
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(21L)).thenReturn(true);
        assertThat(ids("Jorge", "Ruiz", null)).isEmpty();
    }

    @Test void s8_crear_trabajadorId_rechazos_sinEfectos() {
        ficha(30, "Jorge", "Espadas Ruiz", "11111111H");
        ficha(31, "Jorge", "Espadas Gil", null).softDelete();
        ficha(32, "Jorge", "Espadas Sanz", null);
        when(usuarioCampoRepository.existsByTrabajadorIdAndEliminadoEnIsNull(32L)).thenReturn(true);
        assertThatThrownBy(() -> usuarios.crear(alta("22222222J", 30L))).isExactlyInstanceOf(BusinessException.class)
                .hasMessage("El DNI no coincide con el de esa ficha de trabajador.");
        assertThatThrownBy(() -> usuarios.crear(alta(null, 31L))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> usuarios.crear(alta(null, 999L))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> usuarios.crear(alta(null, 32L))).isInstanceOf(DuplicateResourceException.class);
        verify(usuarioCampoRepository, never()).save(any(UsuarioCampo.class));
        verify(trabajadorRepository, never()).save(any(Trabajador.class));
    }

    @Test void s8_crear_trabajadorId_dniCompatible_enlaza() {
        ficha(40, "Jorge", "Espadas Ruiz", "11111111-h");
        ficha(41, "Jorge", "Espadas Gil", null);
        assertThat(usuarios.crear(alta(" 11111111H", 40L)).trabajadorId()).isEqualTo(40L);
        assertThat(usuarios.crear(alta("22222222J", 41L)).trabajadorId()).isEqualTo(41L);
        assertThat(fichas).hasSize(2); // no crea fichas nuevas
    }

    @Test void s8_resolver_dniCompatible_igualQueAntes() {
        // filtro de main: dni == null || t == null || t.isBlank() || norm(t).equals(norm(dni)); dni llega null o trim no vacío
        List<String> entradas = Arrays.asList(null, "11111111H", "11111111-h", "22222222J");
        List<String> fichasDni = Arrays.asList(null, "", "  ", "11111111H", "11111111-h", " 11111111 h ", "22222222J");
        for (String dni : entradas) for (String t : fichasDni) {
            boolean antes = dni == null || t == null || t.isBlank()
                    || t.replaceAll("[^A-Za-z0-9]", "").toUpperCase().equals(dni.replaceAll("[^A-Za-z0-9]", "").toUpperCase());
            assertThat(TrabajadorResolver.dniCompatible(dni, t)).as(dni + " / " + t).isEqualTo(antes);
        }
    }
}
