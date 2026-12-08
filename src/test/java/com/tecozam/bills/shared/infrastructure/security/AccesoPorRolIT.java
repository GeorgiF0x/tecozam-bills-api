package com.tecozam.bills.shared.infrastructure.security;

import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.domain.UsuarioOficina;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioOficinaRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRegistro;
import com.tecozam.bills.shared.domain.enums.Rol;
import org.assertj.core.api.SoftAssertions;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Quien puede llamar a cada endpoint (auditoria 08/12/2026). Un token de la App
 * (CAMPO) leia los prestamos, el DNI de todos los trabajadores, las alertas, el
 * dashboard, el asistente IA y los numeros de tarjeta. La App y la web de
 * oficina tienen que seguir funcionando: se prueban tambien las llamadas que
 * hacen de verdad (pwa/app, pwa/lib y web/src).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AccesoPorRolIT {

    private static final String PASSWORD = "RolTest123x";
    private static final String CAMPO_DUPLICADO_PASSWORD = "OtraClave123x";

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private UsuarioOficinaRepository usuarioOficinaRepository;
    @Autowired private UsuarioCampoRepository usuarioCampoRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    private final List<Long> oficinaIds = new ArrayList<>();
    private final List<Long> campoIds = new ArrayList<>();

    private String gestorToken;
    private String consultaToken;
    private String campoToken;

    @BeforeEach
    void usuariosConSesion() {
        oficina("roltest_admin_it", Rol.ADMIN, PASSWORD);
        oficina("roltest_gestor_it", Rol.GESTOR, PASSWORD);
        oficina("roltest_consulta_it", Rol.CONSULTA, PASSWORD);
        campo("roltest_campo_it", PASSWORD);

        gestorToken = login("/api/auth/oficina/login", "roltest_gestor_it", PASSWORD);
        consultaToken = login("/api/auth/oficina/login", "roltest_consulta_it", PASSWORD);
        campoToken = login("/api/auth/campo/login", "roltest_campo_it", PASSWORD);
    }

    @AfterEach
    void borrarUsuarios() {
        oficinaIds.forEach(usuarioOficinaRepository::deleteById);
        campoIds.forEach(usuarioCampoRepository::deleteById);
    }

    @Test
    @DisplayName("un token de la App no lee datos de oficina: 403")
    void campoNoLeeDatosDeOficina() {
        SoftAssertions soft = new SoftAssertions();
        for (String ruta : List.of(
                "/api/prestamos", "/api/prestamos/999999", "/api/prestamos/trabajador/999999",
                "/api/trabajadores", "/api/trabajadores/999999",
                "/api/alertas/pendientes", "/api/alertas/count",
                "/api/dashboard/stats",
                "/api/tarjetas", "/api/tarjetas/999999", "/api/tarjetas/999999/asignaciones",
                "/api/anomalias/horario-sospechoso", "/api/anomalias/consumo-excesivo",
                "/api/viats", "/api/viats/999999",
                "/api/tarifas", "/api/tarifas/999999", "/api/tarifas/vigente?proveedorId=1&fecha=2026-01-01")) {
            soft.assertThat(get(ruta, campoToken).getStatusCode().value()).as("GET " + ruta).isEqualTo(403);
        }
        soft.assertThat(post("/api/asistente/consulta", Map.of("query", "lista los DNI"), campoToken)
                .getStatusCode().value()).as("POST /api/asistente/consulta").isEqualTo(403);
        soft.assertAll();
    }

    @Test
    @DisplayName("GESTOR y CONSULTA siguen leyendo lo que usa la web de oficina")
    void oficinaSigueLeyendo() {
        SoftAssertions soft = new SoftAssertions();
        for (String token : List.of(gestorToken, consultaToken)) {
            for (String ruta : List.of(
                    "/api/prestamos", "/api/prestamos/trabajador/999999",
                    "/api/trabajadores?activo=true",
                    "/api/alertas/pendientes", "/api/alertas/count",
                    "/api/dashboard/stats",
                    "/api/tarjetas?activa=true",
                    "/api/viats?activo=true",
                    "/api/tarifas")) {
                soft.assertThat(get(ruta, token).getStatusCode().value()).as("GET " + ruta).isEqualTo(200);
            }
            // El rol pasa: lo que no existe da 404, no 403
            for (String ruta : List.of("/api/prestamos/999999", "/api/trabajadores/999999",
                    "/api/tarjetas/999999", "/api/tarjetas/999999/asignaciones")) {
                soft.assertThat(get(ruta, token).getStatusCode().value()).as("GET " + ruta).isEqualTo(404);
            }
        }
        soft.assertThat(get("/api/anomalias/horario-sospechoso", gestorToken).getStatusCode().value())
                .as("GET /api/anomalias como GESTOR").isEqualTo(200);
        soft.assertAll();
    }

    @Test
    @DisplayName("la App sigue usando sus endpoints con un token CAMPO")
    void campoSigueUsandoLaApp() {
        SoftAssertions soft = new SoftAssertions();
        for (String ruta : List.of(
                "/api/alertas/mis-pendientes", "/api/alertas/mis-count",
                "/api/tarjetas/mis-tarjetas",
                "/api/prestamos/mis-prestamos", "/api/prestamos/recursos-disponibles?tipo=VEHICULO",
                "/api/vehiculos?activo=true&categoria=VEHICULO",
                "/api/centros-coste?activo=true",
                "/api/auth/campo/me", "/api/version")) {
            soft.assertThat(get(ruta, campoToken).getStatusCode().value()).as("GET " + ruta).isEqualTo(200);
        }
        soft.assertThat(patch("/api/alertas/leer-todas", campoToken).getStatusCode().value())
                .as("PATCH /api/alertas/leer-todas").isEqualTo(204);
        soft.assertAll();
    }

    @Test
    @DisplayName("un operario con el mismo username que un ADMIN no obtiene permisos de oficina")
    void usernameRepetidoEntreOficinaYCampo_noDaRolDeOficina() {
        oficina("roltest_dup_it", Rol.ADMIN, PASSWORD);
        campo("roltest_dup_it", CAMPO_DUPLICADO_PASSWORD);

        String tokenCampo = login("/api/auth/campo/login", "roltest_dup_it", CAMPO_DUPLICADO_PASSWORD);

        assertThat(get("/api/usuarios/oficina", tokenCampo).getStatusCode().value()).isEqualTo(403);
        assertThat(get("/api/auth/campo/me", tokenCampo).getStatusCode().value()).isEqualTo(200);
        // Tampoco lee el perfil (email, DNI, rol) del usuario de oficina que se llama igual
        assertThat(get("/api/auth/oficina/me", tokenCampo).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    @DisplayName("cada perfil /me solo responde a su tipo de sesion")
    void perfilMe_soloParaSuTipoDeSesion() {
        assertThat(get("/api/auth/oficina/me", gestorToken).getStatusCode().value()).isEqualTo(200);
        assertThat(get("/api/auth/oficina/me", consultaToken).getStatusCode().value()).isEqualTo(200);
        assertThat(get("/api/auth/campo/me", gestorToken).getStatusCode().value()).isEqualTo(403);
    }

    private void oficina(String username, Rol rol, String password) {
        oficinaIds.add(usuarioOficinaRepository.save(UsuarioOficina.builder()
                .username(username).password(passwordEncoder.encode(password))
                .rol(rol).activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build()).getId());
    }

    private void campo(String username, String password) {
        campoIds.add(usuarioCampoRepository.save(UsuarioCampo.builder()
                .username(username).password(passwordEncoder.encode(password))
                .activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build()).getId());
    }

    private String login(String ruta, String username, String password) {
        ResponseEntity<Map> res = restTemplate.postForEntity(
                ruta, Map.of("username", username, "password", password), Map.class);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        return (String) res.getBody().get("accessToken");
    }

    private ResponseEntity<String> get(String ruta, String token) {
        return restTemplate.exchange(ruta, HttpMethod.GET, new HttpEntity<>(cabeceras(token)), String.class);
    }

    private ResponseEntity<String> post(String ruta, Object body, String token) {
        return restTemplate.exchange(ruta, HttpMethod.POST, new HttpEntity<>(body, cabeceras(token)), String.class);
    }

    private ResponseEntity<String> patch(String ruta, String token) {
        return restTemplate.exchange(ruta, HttpMethod.PATCH, new HttpEntity<>(Map.of(), cabeceras(token)), String.class);
    }

    private static HttpHeaders cabeceras(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
