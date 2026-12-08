package com.tecozam.bills.auth.application;

import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.domain.UsuarioOficina;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioOficinaRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRegistro;
import com.tecozam.bills.shared.domain.enums.Rol;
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
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Un usuario eliminado (borrado logico) seguia entrando: el login, el refresh y
 * la carga del usuario en cada peticion no miraban {@code eliminadoEn}
 * (auditoria 08/12/2026). Tras eliminarlo no debe poder iniciar sesion, renovar
 * el token ni usar el que ya tenia.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class UsuarioEliminadoIT {

    private static final String PASSWORD = "BorradoTest123x";

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private UsuarioOficinaRepository usuarioOficinaRepository;
    @Autowired private UsuarioCampoRepository usuarioCampoRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    private final List<Long> oficinaIds = new ArrayList<>();
    private final List<Long> campoIds = new ArrayList<>();
    private String adminToken;

    @BeforeEach
    void adminConSesion() {
        oficinaIds.add(oficina("borradotest_admin_it", Rol.ADMIN).getId());
        adminToken = (String) login("/api/auth/oficina/login", "borradotest_admin_it").getBody().get("accessToken");
    }

    @AfterEach
    void borrarUsuarios() {
        oficinaIds.forEach(usuarioOficinaRepository::deleteById);
        campoIds.forEach(usuarioCampoRepository::deleteById);
    }

    @Test
    @DisplayName("operario eliminado: no entra, no renueva y su token deja de valer")
    void campoEliminado_pierdeElAcceso() {
        UsuarioCampo campo = usuarioCampoRepository.save(UsuarioCampo.builder()
                .username("borradotest_campo_it").password(passwordEncoder.encode(PASSWORD))
                .activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build());
        campoIds.add(campo.getId());
        Map<String, Object> tokens = login("/api/auth/campo/login", "borradotest_campo_it").getBody();
        assertThat(get("/api/auth/campo/me", (String) tokens.get("accessToken")).getStatusCode().value()).isEqualTo(200);

        assertThat(delete("/api/usuarios/campo/" + campo.getId(), adminToken).getStatusCode().value()).isEqualTo(204);

        assertThat(login("/api/auth/campo/login", "borradotest_campo_it").getStatusCode().is2xxSuccessful()).isFalse();
        assertThat(restTemplate.postForEntity("/api/auth/campo/refresh",
                Map.of("refreshToken", tokens.get("refreshToken")), String.class).getStatusCode().is2xxSuccessful()).isFalse();
        assertThat(get("/api/auth/campo/me", (String) tokens.get("accessToken")).getStatusCode().is2xxSuccessful()).isFalse();
    }

    @Test
    @DisplayName("usuario de oficina eliminado: no entra, no renueva y su token deja de valer")
    void oficinaEliminado_pierdeElAcceso() {
        UsuarioOficina gestor = oficina("borradotest_gestor_it", Rol.GESTOR);
        oficinaIds.add(gestor.getId());
        Map<String, Object> tokens = login("/api/auth/oficina/login", "borradotest_gestor_it").getBody();
        assertThat(get("/api/dashboard/stats", (String) tokens.get("accessToken")).getStatusCode().value()).isEqualTo(200);

        assertThat(delete("/api/usuarios/oficina/" + gestor.getId(), adminToken).getStatusCode().value()).isEqualTo(204);

        assertThat(login("/api/auth/oficina/login", "borradotest_gestor_it").getStatusCode().is2xxSuccessful()).isFalse();
        assertThat(restTemplate.postForEntity("/api/auth/oficina/refresh",
                Map.of("refreshToken", tokens.get("refreshToken")), String.class).getStatusCode().is2xxSuccessful()).isFalse();
        assertThat(get("/api/dashboard/stats", (String) tokens.get("accessToken")).getStatusCode().is2xxSuccessful()).isFalse();
    }

    @Test
    @DisplayName("un ADMIN no puede desactivarse ni eliminarse a si mismo (dejaria la oficina sin acceso)")
    void adminNoSeDesactivaNiSeEliminaASiMismo() {
        Long adminId = oficinaIds.get(0);

        assertThat(patch("/api/usuarios/oficina/" + adminId + "/desactivar", adminToken).getStatusCode().value()).isEqualTo(400);
        assertThat(delete("/api/usuarios/oficina/" + adminId, adminToken).getStatusCode().value()).isEqualTo(400);

        UsuarioOficina admin = usuarioOficinaRepository.findById(adminId).orElseThrow();
        assertThat(admin.isActivo()).isTrue();
        assertThat(admin.isEliminado()).isFalse();
    }

    @Test
    @DisplayName("un ADMIN no puede rechazarse a si mismo (400, como desactivarse o eliminarse); a otro usuario si lo rechaza")
    void adminNoSeRechazaASiMismo() {
        Long adminId = oficinaIds.get(0);

        assertThat(patch("/api/usuarios/oficina/" + adminId + "/rechazar", adminToken).getStatusCode().value()).isEqualTo(400);

        UsuarioOficina admin = usuarioOficinaRepository.findById(adminId).orElseThrow();
        assertThat(admin.isActivo()).isTrue();
        assertThat(admin.getEstadoRegistro()).isEqualTo(EstadoRegistro.ACTIVO);

        UsuarioOficina otro = oficina("borradotest_rechazado_it", Rol.GESTOR);
        oficinaIds.add(otro.getId());
        assertThat(patch("/api/usuarios/oficina/" + otro.getId() + "/rechazar", adminToken).getStatusCode().value()).isEqualTo(200);
        assertThat(usuarioOficinaRepository.findById(otro.getId()).orElseThrow().getEstadoRegistro())
                .isEqualTo(EstadoRegistro.RECHAZADO);
    }

    private UsuarioOficina oficina(String username, Rol rol) {
        return usuarioOficinaRepository.save(UsuarioOficina.builder()
                .username(username).password(passwordEncoder.encode(PASSWORD))
                .rol(rol).activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build());
    }

    private ResponseEntity<Map> login(String ruta, String username) {
        return restTemplate.postForEntity(ruta, Map.of("username", username, "password", PASSWORD), Map.class);
    }

    private ResponseEntity<String> get(String ruta, String token) {
        return restTemplate.exchange(ruta, HttpMethod.GET, new HttpEntity<>(cabeceras(token)), String.class);
    }

    private ResponseEntity<String> delete(String ruta, String token) {
        return restTemplate.exchange(ruta, HttpMethod.DELETE, new HttpEntity<>(cabeceras(token)), String.class);
    }

    private ResponseEntity<String> patch(String ruta, String token) {
        return restTemplate.exchange(ruta, HttpMethod.PATCH, new HttpEntity<>(Map.of(), cabeceras(token)), String.class);
    }

    private static HttpHeaders cabeceras(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }
}
