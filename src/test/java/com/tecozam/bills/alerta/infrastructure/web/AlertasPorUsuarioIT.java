package com.tecozam.bills.alerta.infrastructure.web;

import com.tecozam.bills.alerta.domain.AlertaPrestamo;
import com.tecozam.bills.alerta.infrastructure.persistence.AlertaPrestamoRepository;
import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.domain.UsuarioOficina;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioOficinaRepository;
import com.tecozam.bills.centrocoste.domain.CentroCoste;
import com.tecozam.bills.centrocoste.infrastructure.persistence.CentroCosteRepository;
import com.tecozam.bills.prestamo.domain.Prestamo;
import com.tecozam.bills.prestamo.infrastructure.persistence.PrestamoRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRegistro;
import com.tecozam.bills.shared.domain.enums.Rol;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * «Marcar todas como leidas» en la App vaciaba la cola de alertas de la
 * oficina: marcaba las de todos los trabajadores, y un operario podia marcar
 * cualquier alerta por id (auditoria 08/12/2026). Mismas rutas para la App y
 * la web: el operario solo toca las suyas; la oficina, igual que antes.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AlertasPorUsuarioIT {

    private static final String PASSWORD = "AlertaTest123x";

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private UsuarioOficinaRepository usuarioOficinaRepository;
    @Autowired private UsuarioCampoRepository usuarioCampoRepository;
    @Autowired private TrabajadorRepository trabajadorRepository;
    @Autowired private CentroCosteRepository centroCosteRepository;
    @Autowired private PrestamoRepository prestamoRepository;
    @Autowired private AlertaPrestamoRepository alertaPrestamoRepository;

    private CentroCoste centro;
    private Trabajador trabajadorA;
    private Trabajador trabajadorB;
    private UsuarioCampo campoA;
    private UsuarioCampo campoB;
    private UsuarioOficina gestor;
    private Prestamo prestamoA;
    private Prestamo prestamoB;
    private AlertaPrestamo alertaA;
    private AlertaPrestamo alertaB;

    @BeforeEach
    void dosOperariosConUnaAlertaCadaUno() {
        String sufijo = String.valueOf(System.nanoTime());
        centro = centroCosteRepository.save(CentroCoste.builder()
                .codigo("IT-ALERTA-" + sufijo).nombre("Centro alertas IT").build());
        trabajadorA = trabajadorRepository.save(Trabajador.builder().nombre("Ana").apellidos("Alerta IT").build());
        trabajadorB = trabajadorRepository.save(Trabajador.builder().nombre("Beto").apellidos("Alerta IT").build());
        campoA = usuarioCampoRepository.save(campo("alertatest_a_it", trabajadorA));
        campoB = usuarioCampoRepository.save(campo("alertatest_b_it", trabajadorB));
        gestor = usuarioOficinaRepository.save(UsuarioOficina.builder()
                .username("alertatest_gestor_it").password(passwordEncoder.encode(PASSWORD))
                .rol(Rol.GESTOR).activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build());
        prestamoA = prestamoRepository.save(prestamo(trabajadorA));
        prestamoB = prestamoRepository.save(prestamo(trabajadorB));
        alertaA = alertaPrestamoRepository.save(alerta(prestamoA));
        alertaB = alertaPrestamoRepository.save(alerta(prestamoB));
    }

    @AfterEach
    void borrarDatos() {
        alertaPrestamoRepository.deleteAllById(java.util.List.of(alertaA.getId(), alertaB.getId()));
        prestamoRepository.deleteAllById(java.util.List.of(prestamoA.getId(), prestamoB.getId()));
        usuarioCampoRepository.deleteAllById(java.util.List.of(campoA.getId(), campoB.getId()));
        usuarioOficinaRepository.deleteById(gestor.getId());
        trabajadorRepository.deleteAllById(java.util.List.of(trabajadorA.getId(), trabajadorB.getId()));
        centroCosteRepository.deleteById(centro.getId());
    }

    @Test
    @DisplayName("«marcar todas» desde la App solo marca las alertas del operario")
    void campoLeerTodas_soloMarcaLasSuyas() {
        assertThat(patch("/api/alertas/leer-todas", login("/api/auth/campo/login", "alertatest_b_it"))
                .getStatusCode().value()).isEqualTo(204);

        assertThat(leida(alertaA)).isFalse();
        assertThat(leida(alertaB)).isTrue();
    }

    @Test
    @DisplayName("un operario no puede marcar como leida la alerta de otro")
    void campoNoMarcaUnaAlertaAjena() {
        String tokenB = login("/api/auth/campo/login", "alertatest_b_it");

        assertThat(patch("/api/alertas/" + alertaA.getId() + "/leida", tokenB).getStatusCode().value()).isEqualTo(404);
        assertThat(leida(alertaA)).isFalse();

        assertThat(patch("/api/alertas/" + alertaB.getId() + "/leida", tokenB).getStatusCode().value()).isEqualTo(204);
        assertThat(leida(alertaB)).isTrue();
    }

    @Test
    @DisplayName("la oficina sigue marcando todas las alertas y cualquiera por id")
    void oficinaSigueMarcandoTodas() {
        String tokenGestor = login("/api/auth/oficina/login", "alertatest_gestor_it");

        assertThat(patch("/api/alertas/" + alertaA.getId() + "/leida", tokenGestor).getStatusCode().value()).isEqualTo(204);
        assertThat(leida(alertaA)).isTrue();

        assertThat(patch("/api/alertas/leer-todas", tokenGestor).getStatusCode().value()).isEqualTo(204);
        assertThat(leida(alertaB)).isTrue();
    }

    private UsuarioCampo campo(String username, Trabajador trabajador) {
        return UsuarioCampo.builder()
                .username(username).password(passwordEncoder.encode(PASSWORD))
                .activo(true).estadoRegistro(EstadoRegistro.ACTIVO).trabajador(trabajador).build();
    }

    private Prestamo prestamo(Trabajador trabajador) {
        return Prestamo.builder()
                .tipoRecurso("VEHICULO").trabajador(trabajador).centroCoste(centro)
                .tipoPrestamo("TEMPORAL").fechaInicio(LocalDateTime.now().minusDays(10)).build();
    }

    private static AlertaPrestamo alerta(Prestamo prestamo) {
        return AlertaPrestamo.builder()
                .prestamo(prestamo).tipoAlerta("VENCIDO").fechaAlerta(LocalDate.now())
                .mensaje("Prestamo vencido (IT)").build();
    }

    private boolean leida(AlertaPrestamo alerta) {
        return alertaPrestamoRepository.findById(alerta.getId()).orElseThrow().isLeida();
    }

    private String login(String ruta, String username) {
        ResponseEntity<Map> res = restTemplate.postForEntity(
                ruta, Map.of("username", username, "password", PASSWORD), Map.class);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        return (String) res.getBody().get("accessToken");
    }

    private ResponseEntity<String> patch(String ruta, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.exchange(ruta, HttpMethod.PATCH, new HttpEntity<>(Map.of(), headers), String.class);
    }
}
