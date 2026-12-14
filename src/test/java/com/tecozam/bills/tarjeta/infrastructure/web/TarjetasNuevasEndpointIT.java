package com.tecozam.bills.tarjeta.infrastructure.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tecozam.bills.auth.domain.UsuarioOficina;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioOficinaRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRegistro;
import com.tecozam.bills.shared.domain.enums.Rol;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Aviso de tarjetas nuevas (v1.0.24 S3) por HTTP: GET /api/tarjetas/nuevas y
 * PATCH /api/tarjetas/{id}/revisada, solo ADMIN y GESTOR, como el resto de
 * escrituras de TarjetaController.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class TarjetasNuevasEndpointIT {

    private static final String PASSWORD = "NuevasTest123x";

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private UsuarioOficinaRepository usuarioOficinaRepository;
    @Autowired private ProveedorRepository proveedorRepository;
    @Autowired private TarjetaRepository tarjetaRepository;
    @Autowired private TrabajadorRepository trabajadorRepository;

    private final List<Long> oficinaIds = new ArrayList<>();
    private Proveedor proveedor;
    private Trabajador trabajador;
    private Tarjeta tarjeta;
    private String adminToken;
    private String gestorToken;
    private String consultaToken;

    @BeforeEach
    void tarjetaNuevaYUsuarios() {
        String sufijo = String.valueOf(System.nanoTime());
        proveedor = proveedorRepository.save(Proveedor.builder()
                .codigo("IT-NUEVAS-" + sufijo).nombre("Proveedor nuevas IT").activo(true).build());
        trabajador = trabajadorRepository.save(Trabajador.builder()
                .nombre("Zacarías").apellidos("Nuevasit Prueba").activo(true).build());
        tarjeta = tarjetaRepository.save(Tarjeta.builder().numeroTarjeta("IT-NUEVAS-" + sufijo).proveedor(proveedor)
                .creadaDesdeFactura(true).aliasFactura("Z.NUEVASIT").conductorFactura("ZACARIAS NUEVASIT").build());

        adminToken = login("nuevas_admin_" + sufijo, Rol.ADMIN);
        gestorToken = login("nuevas_gestor_" + sufijo, Rol.GESTOR);
        consultaToken = login("nuevas_consulta_" + sufijo, Rol.CONSULTA);
    }

    @AfterEach
    void borrarDatos() {
        oficinaIds.forEach(usuarioOficinaRepository::deleteById);
        tarjetaRepository.deleteById(tarjeta.getId());
        trabajadorRepository.deleteById(trabajador.getId());
        proveedorRepository.deleteById(proveedor.getId());
    }

    @Test
    @DisplayName("CONSULTA no ve el aviso ni lo quita: 403")
    void consulta_403() {
        assertThat(get("/api/tarjetas/nuevas", consultaToken).getStatusCode().value()).isEqualTo(403);
        assertThat(patch("/api/tarjetas/" + tarjeta.getId() + "/revisada", consultaToken).getStatusCode().value())
                .isEqualTo(403);
        assertThat(tarjetaRepository.findById(tarjeta.getId()).orElseThrow().isCreadaDesdeFactura()).isTrue();
    }

    @Test
    @DisplayName("ADMIN y GESTOR ven la tarjeta nueva con lo que trae la factura y el trabajador sugerido")
    void adminYGestor_venElAviso() throws Exception {
        for (String token : List.of(adminToken, gestorToken)) {
            ResponseEntity<String> res = get("/api/tarjetas/nuevas", token);
            assertThat(res.getStatusCode().value()).isEqualTo(200);

            JsonNode nueva = buscar(res.getBody(), tarjeta.getId());
            assertThat(nueva).isNotNull();
            assertThat(nueva.get("creadaDesdeFactura").asBoolean()).isTrue();
            assertThat(nueva.get("aliasFactura").asText()).isEqualTo("Z.NUEVASIT");
            assertThat(nueva.get("conductorFactura").asText()).isEqualTo("ZACARIAS NUEVASIT");
            assertThat(nueva.get("sugerencia").get("trabajadorId").asLong()).isEqualTo(trabajador.getId());
            assertThat(nueva.get("sugerencia").get("nombre").asText()).isEqualTo("Zacarías Nuevasit Prueba");
            assertThat(nueva.get("sugerencia").get("motivo").asText()).contains("ZACARIAS NUEVASIT");
        }
    }

    @Test
    @DisplayName("GESTOR la marca como revisada: 200, sin marca y fuera del aviso")
    void gestor_marcaRevisada() throws Exception {
        ResponseEntity<String> res = patch("/api/tarjetas/" + tarjeta.getId() + "/revisada", gestorToken);

        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(objectMapper.readTree(res.getBody()).get("creadaDesdeFactura").asBoolean()).isFalse();
        assertThat(tarjetaRepository.findById(tarjeta.getId()).orElseThrow().isCreadaDesdeFactura()).isFalse();
        assertThat(buscar(get("/api/tarjetas/nuevas", gestorToken).getBody(), tarjeta.getId())).isNull();
    }

    @Test
    @DisplayName("revisar una tarjeta que no existe: 404")
    void revisada_inexistente_404() {
        assertThat(patch("/api/tarjetas/999999999/revisada", adminToken).getStatusCode().value()).isEqualTo(404);
    }

    private JsonNode buscar(String json, Long id) throws Exception {
        for (JsonNode t : objectMapper.readTree(json)) {
            if (t.get("id").asLong() == id) {
                return t;
            }
        }
        return null;
    }

    private String login(String username, Rol rol) {
        oficinaIds.add(usuarioOficinaRepository.save(UsuarioOficina.builder()
                .username(username).password(passwordEncoder.encode(PASSWORD))
                .rol(rol).activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build()).getId());
        ResponseEntity<Map> res = restTemplate.postForEntity(
                "/api/auth/oficina/login", Map.of("username", username, "password", PASSWORD), Map.class);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        return (String) res.getBody().get("accessToken");
    }

    private ResponseEntity<String> get(String ruta, String token) {
        return restTemplate.exchange(ruta, HttpMethod.GET, new HttpEntity<>(cabeceras(token)), String.class);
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
