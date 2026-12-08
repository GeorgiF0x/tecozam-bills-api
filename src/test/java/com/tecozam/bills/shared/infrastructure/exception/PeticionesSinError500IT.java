package com.tecozam.bills.shared.infrastructure.exception;

import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.domain.UsuarioOficina;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioOficinaRepository;
import com.tecozam.bills.centrocoste.domain.CentroCoste;
import com.tecozam.bills.centrocoste.infrastructure.persistence.CentroCosteRepository;
import com.tecozam.bills.prestamo.domain.Prestamo;
import com.tecozam.bills.prestamo.infrastructure.persistence.PrestamoRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRecurso;
import com.tecozam.bills.shared.domain.enums.EstadoRegistro;
import com.tecozam.bills.shared.domain.enums.Rol;
import com.tecozam.bills.tarifa.infrastructure.persistence.TarifaRepository;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import com.tecozam.bills.vehiculo.domain.CategoriaRecurso;
import com.tecozam.bills.vehiculo.domain.Vehiculo;
import com.tecozam.bills.vehiculo.infrastructure.persistence.VehiculoRepository;
import com.tecozam.bills.viat.domain.Viat;
import com.tecozam.bills.viat.infrastructure.persistence.ViatRepository;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Peticiones que daban 500 y deben dar un 4xx con mensaje (auditoria
 * 08/12/2026): textos mas largos que su columna en la BD del cliente (creada
 * por Flyway, con longitudes mas cortas que las de Hibernate), datos que
 * faltan, importes de tarifa vacios, tarifas solapadas, el import por PDF sin
 * IA disponible y el borrado de un VIAT con historial. Reutilizable: si aparece
 * otro 500 de este tipo, se anade aqui su peticion.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PeticionesSinError500IT {

    private static final String PASSWORD = "Sin500Test123x";

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UsuarioOficinaRepository usuarioOficinaRepository;
    @Autowired private UsuarioCampoRepository usuarioCampoRepository;
    @Autowired private ProveedorRepository proveedorRepository;
    @Autowired private CentroCosteRepository centroCosteRepository;
    @Autowired private TrabajadorRepository trabajadorRepository;
    @Autowired private VehiculoRepository vehiculoRepository;
    @Autowired private ViatRepository viatRepository;
    @Autowired private PrestamoRepository prestamoRepository;
    @Autowired private TarifaRepository tarifaRepository;

    private String sufijo;
    private UsuarioOficina admin;
    private UsuarioCampo campo;
    private Proveedor proveedor;
    private CentroCoste centro;
    private Trabajador trabajador;
    private Vehiculo vehiculo;
    private Viat viat;
    private Prestamo prestamo;
    private String token;

    @BeforeEach
    void datosBase() {
        sufijo = String.valueOf(System.nanoTime());
        admin = usuarioOficinaRepository.save(UsuarioOficina.builder()
                .username("sin500_admin_" + sufijo).password(passwordEncoder.encode(PASSWORD))
                .rol(Rol.ADMIN).activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build());
        campo = usuarioCampoRepository.save(UsuarioCampo.builder()
                .username("sin500_campo_" + sufijo).password(passwordEncoder.encode(PASSWORD))
                .activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build());
        proveedor = proveedorRepository.save(Proveedor.builder()
                .codigo("IT-500-" + sufijo).nombre("Proveedor sin 500 IT").activo(true).build());
        centro = centroCosteRepository.save(CentroCoste.builder()
                .codigo("IT-500-" + sufijo).nombre("Centro sin 500 IT").build());
        trabajador = trabajadorRepository.save(Trabajador.builder().nombre("Sin").apellidos("Quinientos IT").build());
        vehiculo = vehiculoRepository.save(Vehiculo.builder()
                .matricula("S5" + sufijo.substring(sufijo.length() - 8)).categoria(CategoriaRecurso.VEHICULO)
                .tipo("Turismo").estado(EstadoRecurso.DISPONIBLE).activo(true).build());
        viat = viatRepository.save(Viat.builder().codigo("IT-500-" + sufijo).build());
        prestamo = prestamoRepository.save(Prestamo.builder()
                .tipoRecurso("VEHICULO").trabajador(trabajador).centroCoste(centro).tipoPrestamo("TEMPORAL")
                .fechaInicio(LocalDateTime.now().minusDays(2)).observaciones("o".repeat(480)).build());
        token = (String) restTemplate.postForEntity("/api/auth/oficina/login",
                Map.of("username", admin.getUsername(), "password", PASSWORD), Map.class).getBody().get("accessToken");
    }

    @AfterEach
    void borrarDatos() {
        jdbcTemplate.update("DELETE FROM auditoria_reclasificacion_tarjetas WHERE viat_id_dest = ?", viat.getId());
        prestamoRepository.findByTrabajadorId(trabajador.getId()).forEach(prestamoRepository::delete);
        tarifaRepository.findByProveedorIdOrderByVigenteDesdeDesc(proveedor.getId()).forEach(tarifaRepository::delete);
        viatRepository.findById(viat.getId()).ifPresent(viatRepository::delete);
        vehiculoRepository.deleteById(vehiculo.getId());
        trabajadorRepository.deleteById(trabajador.getId());
        centroCosteRepository.deleteById(centro.getId());
        proveedorRepository.deleteById(proveedor.getId());
        usuarioCampoRepository.deleteById(campo.getId());
        usuarioOficinaRepository.deleteById(admin.getId());
    }

    @Test
    @DisplayName("alta y edicion de usuarios con textos mas largos que su columna: 400")
    void usuariosConTextosLargos_400() {
        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(estado(HttpMethod.POST, "/api/usuarios/campo", altaCampo("nombre", "N".repeat(101))))
                .as("campo nombre 101").isEqualTo(400);
        soft.assertThat(estado(HttpMethod.POST, "/api/usuarios/campo", altaCampo("telefono", "6".repeat(21))))
                .as("campo telefono 21").isEqualTo(400);
        soft.assertThat(estado(HttpMethod.POST, "/api/usuarios/campo", altaCampo("dni", "1".repeat(21))))
                .as("campo dni 21").isEqualTo(400);
        soft.assertThat(estado(HttpMethod.PATCH, "/api/usuarios/campo/" + campo.getId(), Map.of("nombre", "N".repeat(101))))
                .as("editar campo nombre 101").isEqualTo(400);
        soft.assertThat(estado(HttpMethod.POST, "/api/usuarios/oficina", altaOficina("nombre", "Nombre " + "A".repeat(120))))
                .as("oficina nombre 127").isEqualTo(400);
        soft.assertThat(estado(HttpMethod.POST, "/api/usuarios/oficina", altaOficina("email", "e".repeat(140) + "@ejemplo.es")))
                .as("oficina email 151").isEqualTo(400);
        soft.assertThat(estado(HttpMethod.POST, "/api/usuarios/oficina", altaOficina("dni", "1".repeat(21))))
                .as("oficina dni 21").isEqualTo(400);
        soft.assertThat(estado(HttpMethod.POST, "/api/usuarios/oficina/invitaciones",
                        Map.of("nombre", "Invitado largo", "email", "a".repeat(60) + "@" + "b".repeat(25) + ".es")))
                .as("invitacion email 89").isEqualTo(400);
        soft.assertAll();
    }

    @Test
    @DisplayName("maestros con textos mas largos que su columna: 400")
    void maestrosConTextosLargos_400() {
        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(estado(HttpMethod.POST, "/api/vehiculos",
                        Map.of("matricula", "L" + sufijo.substring(sufijo.length() - 8), "categoria", "VEHICULO", "tipo", "T".repeat(31))))
                .as("vehiculo tipo 31").isEqualTo(400);
        soft.assertThat(estado(HttpMethod.PUT, "/api/vehiculos/" + vehiculo.getId(), Map.of("descripcion", "D".repeat(301))))
                .as("editar vehiculo descripcion 301").isEqualTo(400);
        soft.assertThat(estado(HttpMethod.POST, "/api/tarjetas",
                        Map.of("numeroTarjeta", "IT-ALIAS-" + sufijo, "alias", "A".repeat(101), "proveedorId", proveedor.getId())))
                .as("tarjeta alias 101").isEqualTo(400);
        soft.assertThat(estado(HttpMethod.PUT, "/api/centros-coste/" + centro.getId(), Map.of("nombre", "N".repeat(121))))
                .as("centro de coste nombre 121").isEqualTo(400);
        soft.assertAll();
    }

    @Test
    @DisplayName("devolver un prestamo con observaciones que, sumadas, pasan de 500: se guardan recortadas")
    void devolucionConObservacionesLargas_seRecortan() {
        assertThat(estado(HttpMethod.POST, "/api/prestamos/" + prestamo.getId() + "/devolucion",
                Map.of("observaciones", "d".repeat(30)))).isEqualTo(200);

        assertThat(prestamoRepository.findById(prestamo.getId()).orElseThrow().getObservaciones()).hasSize(500);
    }

    @Test
    @DisplayName("alta de prestamo con observaciones de mas de 500: 400 y el vehiculo sigue disponible")
    void altaPrestamoConObservacionesLargas_400() {
        Map<String, Object> body = new HashMap<>(Map.of(
                "tipoRecurso", "VEHICULO", "vehiculoId", vehiculo.getId(), "trabajadorId", trabajador.getId(),
                "centroCosteId", centro.getId(), "tipoPrestamo", "TEMPORAL", "fechaInicio", "2026-12-08T10:00:00"));
        body.put("observaciones", "o".repeat(501));

        assertThat(estado(HttpMethod.POST, "/api/prestamos", body)).isEqualTo(400);
        assertThat(vehiculoRepository.findById(vehiculo.getId()).orElseThrow().getEstado()).isEqualTo(EstadoRecurso.DISPONIBLE);
    }

    @Test
    @DisplayName("cambiar el estado sin indicar estado: 400")
    void cambiarEstadoSinEstado_400() {
        assertThat(estado(HttpMethod.PATCH, "/api/vehiculos/" + vehiculo.getId() + "/estado", Map.of())).isEqualTo(400);
        assertThat(estado(HttpMethod.PATCH, "/api/viats/" + viat.getId() + "/estado", Map.of())).isEqualTo(400);
    }

    @Test
    @DisplayName("tarifas solapadas: consultar la vigente y listarlas no da 500")
    void tarifasSolapadas_noDan500() {
        assertThat(estado(HttpMethod.POST, "/api/tarifas", tarifa("2031-01-01", "2031-12-31"))).isEqualTo(201);
        assertThat(estado(HttpMethod.POST, "/api/tarifas", tarifa("2031-06-01", null))).isEqualTo(201);

        ResponseEntity<String> vigente = peticion(HttpMethod.GET,
                "/api/tarifas/vigente?proveedorId=" + proveedor.getId() + "&fecha=2031-07-01", null);
        assertThat(vigente.getStatusCode().value()).isEqualTo(200);
        assertThat(vigente.getBody()).contains("2031-06-01");
        assertThat(estado(HttpMethod.GET, "/api/tarifas?proveedorId=" + proveedor.getId(), null)).isEqualTo(200);
        assertThat(estado(HttpMethod.POST, "/api/tarifas", tarifa("2031-07-01", null))).isEqualTo(201);
    }

    @Test
    @DisplayName("tarifa con un precio sin importes: 400")
    void tarifaConPrecioSinImportes_400() {
        Map<String, Object> body = new HashMap<>(tarifa("2032-01-01", null));
        body.put("precios", List.of(Map.of("producto", "GASOLEO A")));

        assertThat(estado(HttpMethod.POST, "/api/tarifas", body)).isEqualTo(400);
    }

    @Test
    @DisplayName("tarifa con un precio null en la lista: 400 al crear y al editar, no 500")
    void tarifaConPrecioNull_400() {
        Map<String, Object> body = new HashMap<>(tarifa("2033-01-01", null));
        body.put("precios", java.util.Collections.singletonList(null));
        assertThat(estado(HttpMethod.POST, "/api/tarifas", body)).isEqualTo(400);

        assertThat(estado(HttpMethod.POST, "/api/tarifas", tarifa("2033-01-01", null))).isEqualTo(201);
        Long id = tarifaRepository.findByProveedorIdOrderByVigenteDesdeDesc(proveedor.getId()).get(0).getId();
        assertThat(estado(HttpMethod.PUT, "/api/tarifas/" + id, body)).isEqualTo(400);
    }

    @Test
    @DisplayName("import por PDF sin la IA disponible: 400 con mensaje, no 500")
    void importPdfSinIa_400() {
        SoftAssertions soft = new SoftAssertions();
        for (String ruta : List.of("/api/admin/import/usuarios/pdf/preview",
                "/api/admin/import/tarjetas/pdf/preview", "/api/admin/import/vehiculos/pdf/preview")) {
            ResponseEntity<String> res = subirPdf(ruta);
            soft.assertThat(res.getStatusCode().value()).as(ruta).isEqualTo(400);
            soft.assertThat(res.getBody()).as(ruta).doesNotContain("Error interno");
        }
        soft.assertAll();
    }

    @Test
    @DisplayName("borrar de verdad un VIAT con historial de reclasificacion: 4xx sin SQL, no 500")
    void borrarViatConHistorial_4xx() {
        jdbcTemplate.update("INSERT INTO auditoria_reclasificacion_tarjetas "
                + "(tarjeta_id_origen, numero, viat_id_dest, total_operaciones, operaciones_peaje) VALUES (1, ?, ?, 0, 0)",
                "IT-" + sufijo, viat.getId());

        ResponseEntity<String> res = peticion(HttpMethod.DELETE, "/api/viats/" + viat.getId() + "?real=true", null);

        assertThat(res.getStatusCode().is4xxClientError()).as("status " + res.getStatusCode()).isTrue();
        assertThat(res.getBody()).doesNotContainIgnoringCase("constraint").doesNotContainIgnoringCase("auditoria_");
        assertThat(viatRepository.findById(viat.getId())).isPresent();
    }

    private Map<String, Object> altaCampo(String campoLargo, String valor) {
        Map<String, Object> body = new HashMap<>(Map.of(
                "username", "s5c_" + campoLargo + "_" + sufijo, "password", "Clave123x", "nombre", "Nombre"));
        body.put(campoLargo, valor);
        return body;
    }

    private Map<String, Object> altaOficina(String campoLargo, String valor) {
        Map<String, Object> body = new HashMap<>(Map.of(
                "username", "s5o_" + campoLargo + "_" + sufijo, "password", "Clave123x",
                "nombre", "Nombre Apellido", "rol", "GESTOR"));
        body.put(campoLargo, valor);
        return body;
    }

    private Map<String, Object> tarifa(String desde, String hasta) {
        Map<String, Object> body = new HashMap<>(Map.of(
                "proveedorId", proveedor.getId(), "codigoTarifa", "IT-" + desde, "vigenteDesde", desde,
                "precios", List.of(Map.of("producto", "GASOLEO A", "precioSinIva", 1.2, "precioConIva", 1.45))));
        if (hasta != null) body.put("vigenteHasta", hasta);
        return body;
    }

    private int estado(HttpMethod metodo, String ruta, Object body) {
        return peticion(metodo, ruta, body).getStatusCode().value();
    }

    private ResponseEntity<String> peticion(HttpMethod metodo, String ruta, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.exchange(ruta, metodo, new HttpEntity<>(body, headers), String.class);
    }

    private ResponseEntity<String> subirPdf(String ruta) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> partes = new LinkedMultiValueMap<>();
        partes.add("file", new ByteArrayResource("%PDF-1.4\n%sin contenido\n".getBytes(StandardCharsets.US_ASCII)) {
            @Override
            public String getFilename() {
                return "listado.pdf";
            }
        });
        return restTemplate.exchange(ruta, HttpMethod.POST, new HttpEntity<>(partes, headers), String.class);
    }
}
