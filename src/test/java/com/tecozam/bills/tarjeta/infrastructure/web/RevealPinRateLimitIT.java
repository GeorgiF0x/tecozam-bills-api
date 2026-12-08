package com.tecozam.bills.tarjeta.infrastructure.web;

import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRegistro;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * El limite de 10 intentos/minuto de «revelar PIN» corria antes de Spring
 * Security: sin usuario autenticado, la clave era la IP y, detras del proxy,
 * todos los operarios compartian un unico cubo (auditoria 08/12/2026). El test
 * unitario del filtro no lo veia porque rellena el contexto de seguridad a mano.
 * Los intentos van con java.net.http: el cliente de TestRestTemplate reintenta
 * solo los 429 tras el Retry-After (60 s) y esconderia el bloqueo.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class RevealPinRateLimitIT {

    private static final String PASSWORD = "LimiteTest123x";

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private UsuarioCampoRepository usuarioCampoRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @LocalServerPort private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private final List<Long> campoIds = new ArrayList<>();

    @AfterEach
    void borrarUsuarios() {
        campoIds.forEach(usuarioCampoRepository::deleteById);
    }

    @Test
    @DisplayName("el limite es por operario: agotar el de uno no bloquea a otro desde la misma IP")
    void limitePorOperario_noPorIp() throws Exception {
        String sufijo = String.valueOf(System.nanoTime());
        String tokenA = campoConSesion("limite_a_" + sufijo);
        String tokenB = campoConSesion("limite_b_" + sufijo);

        for (int i = 0; i < 10; i++) {
            assertThat(revelar(tokenA)).as("intento %d de A", i + 1).isNotEqualTo(429);
        }
        assertThat(revelar(tokenA)).as("intento 11 de A").isEqualTo(429);

        assertThat(revelar(tokenB)).as("primer intento de B").isNotEqualTo(429);
    }

    private String campoConSesion(String username) {
        campoIds.add(usuarioCampoRepository.save(UsuarioCampo.builder()
                .username(username).password(passwordEncoder.encode(PASSWORD))
                .activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build()).getId());
        ResponseEntity<Map> res = restTemplate.postForEntity(
                "/api/auth/campo/login", Map.of("username", username, "password", PASSWORD), Map.class);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        return (String) res.getBody().get("accessToken");
    }

    private int revelar(String token) throws Exception {
        HttpRequest peticion = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/tarjetas/999999/pin/reveal"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"password\":\"no-es-la-clave\"}"))
                .build();
        return http.send(peticion, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
