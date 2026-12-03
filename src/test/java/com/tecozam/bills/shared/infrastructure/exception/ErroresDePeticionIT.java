package com.tecozam.bills.shared.infrastructure.exception;

import com.tecozam.bills.auth.domain.UsuarioOficina;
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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Una peticion mal formada es un error del cliente (4xx), no del servidor: antes
 * todas acababan en el manejador generico y la App mostraba «Algo ha fallado en
 * el servidor» (03/12/2026). Se prueba de punta a punta, con Spring resolviendo
 * la excepcion igual que en produccion.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ErroresDePeticionIT {

    private static final String PASSWORD = "ErrTest123x";

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private UsuarioOficinaRepository usuarioOficinaRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    private Long adminId;
    private String token;

    @BeforeEach
    void adminConSesion() {
        adminId = usuarioOficinaRepository.save(UsuarioOficina.builder()
                .username("errtest_admin_it").password(passwordEncoder.encode(PASSWORD))
                .rol(Rol.ADMIN).activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build()).getId();
        token = (String) restTemplate.postForEntity("/api/auth/oficina/login",
                Map.of("username", "errtest_admin_it", "password", PASSWORD), Map.class).getBody().get("accessToken");
    }

    @AfterEach
    void borrarAdmin() {
        usuarioOficinaRepository.deleteById(adminId);
    }

    private ResponseEntity<String> peticion(HttpMethod metodo, String ruta, String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.exchange(ruta, metodo, new HttpEntity<>(json, headers), String.class);
    }

    @Test
    @DisplayName("JSON mal formado, fecha o valor no valido: 400 con mensaje, no 500")
    void cuerpoNoValido_400() {
        assertThat(peticion(HttpMethod.POST, "/api/tickets", "{\"estacion\": \"x\",").getStatusCode().value())
                .isEqualTo(400);
        ResponseEntity<String> fecha = peticion(HttpMethod.POST, "/api/tickets",
                "{\"estacion\":\"x\",\"fechaHora\":\"05/11/2026 19:20\",\"importeTotal\":10}");
        assertThat(fecha.getStatusCode().value()).isEqualTo(400);
        assertThat(fecha.getBody()).contains("formato").doesNotContain("Error interno");
        assertThat(peticion(HttpMethod.POST, "/api/tickets",
                "{\"estacion\":\"x\",\"fechaHora\":\"2026-11-05T19:20:00\",\"importeTotal\":10,\"tipoGasto\":\"GASOLINA\"}")
                .getStatusCode().value()).isEqualTo(400);
    }

    @Test
    @DisplayName("parametro con tipo incorrecto o que falta: 400, no 500")
    void parametroNoValido_400() {
        assertThat(peticion(HttpMethod.GET, "/api/facturas?proveedorId=abc", null).getStatusCode().value()).isEqualTo(400);
        assertThat(peticion(HttpMethod.GET, "/api/tickets/abc", null).getStatusCode().value()).isIn(400, 404);
    }

    @Test
    @DisplayName("ruta que no existe: 404; metodo no permitido: 405, no 500")
    void rutaOMetodoNoValidos_4xx() {
        assertThat(peticion(HttpMethod.GET, "/api/operaciones/1", null).getStatusCode().value()).isEqualTo(404);
        assertThat(peticion(HttpMethod.DELETE, "/api/version", null).getStatusCode().value()).isEqualTo(405);
    }
}
