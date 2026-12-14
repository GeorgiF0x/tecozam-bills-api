package com.tecozam.bills.ticket.infrastructure.web;

import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.domain.UsuarioOficina;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioOficinaRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRegistro;
import com.tecozam.bills.shared.domain.enums.Rol;
import com.tecozam.bills.ticket.domain.Ticket;
import com.tecozam.bills.ticket.domain.TicketLinea;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Roles de los endpoints de cotejo, tickets y facturas (auditoria final, B14 y B16;
 * mismo patron que SecurityAccessControlIT). Cada caso es una peticion HTTP real con
 * el token de cada rol; lo que crea se borra al final.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class TicketCotejoControlAccesoIT {

    private static final String PASSWORD = "CotejoTest123x";

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private UsuarioOficinaRepository usuarioOficinaRepository;
    @Autowired private UsuarioCampoRepository usuarioCampoRepository;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    private Long consultaId;
    private Long gestorId;
    private Long adminId;
    private Long campoId;
    private Long ticketId;
    private String consulta;
    private String gestor;
    private String admin;
    private String campo;

    @BeforeEach
    void crearUsuariosYEntrar() {
        consultaId = oficina("cotejo_consulta_it", Rol.CONSULTA);
        gestorId = oficina("cotejo_gestor_it", Rol.GESTOR);
        adminId = oficina("cotejo_admin_it", Rol.ADMIN);
        campoId = usuarioCampoRepository.save(UsuarioCampo.builder()
                .username("cotejo_campo_it").password(passwordEncoder.encode(PASSWORD))
                .activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build()).getId();

        consulta = login("/api/auth/oficina/login", "cotejo_consulta_it");
        gestor = login("/api/auth/oficina/login", "cotejo_gestor_it");
        admin = login("/api/auth/oficina/login", "cotejo_admin_it");
        campo = login("/api/auth/campo/login", "cotejo_campo_it");
    }

    @AfterEach
    void borrar() {
        if (ticketId != null) {
            ticketRepository.deleteById(ticketId);
        }
        usuarioOficinaRepository.deleteById(consultaId);
        usuarioOficinaRepository.deleteById(gestorId);
        usuarioOficinaRepository.deleteById(adminId);
        usuarioCampoRepository.deleteById(campoId);
    }

    // ── B16: CONSULTA ve Inicio, Gastos, Facturas y Reportes, que leen estos GET ──

    @Test
    @DisplayName("B16: CONSULTA puede listar los tickets (Inicio, Gastos y Reportes)")
    void consultaPuedeListarTickets() {
        assertThat(peticion(HttpMethod.GET, "/api/tickets", consulta).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("B16: CONSULTA puede listar las operaciones")
    void consultaPuedeListarOperaciones() {
        assertThat(peticion(HttpMethod.GET, "/api/operaciones", consulta).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("B16: CONSULTA puede ver las operaciones de una factura (detalle de Facturas)")
    void consultaPuedeVerLasOperacionesDeUnaFactura() {
        assertThat(peticion(HttpMethod.GET, "/api/operaciones/factura/999999", consulta).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("CONSULTA no puede escribir nada: 403 al cotejar, vincular, desvincular, resolver, marcar incidencias, borrar tickets o facturas y marcar facturas revisadas")
    void consultaNoPuedeEscribir() {
        List<Object[]> escrituras = List.of(
                new Object[]{HttpMethod.PATCH, "/api/tickets/999999/vincular/1", "{}"},
                new Object[]{HttpMethod.PATCH, "/api/tickets/999999/desvincular", "{}"},
                new Object[]{HttpMethod.PATCH, "/api/tickets/999999/resolver", "{}"},
                new Object[]{HttpMethod.PATCH, "/api/tickets/999999/incidencia", "{}"},
                new Object[]{HttpMethod.POST, "/api/tickets/cotejar", "{}"},
                new Object[]{HttpMethod.DELETE, "/api/tickets/999999", null},
                new Object[]{HttpMethod.DELETE, "/api/tickets", "[999999]"},
                new Object[]{HttpMethod.PATCH, "/api/facturas/999999/revisada", "{}"},
                new Object[]{HttpMethod.PATCH, "/api/facturas/revisadas", "[999999]"},
                new Object[]{HttpMethod.DELETE, "/api/facturas/999999", null},
                new Object[]{HttpMethod.DELETE, "/api/facturas", "[999999]"});
        for (Object[] e : escrituras) {
            assertThat(peticion((HttpMethod) e[0], (String) e[1], (String) e[2], consulta).getStatusCode())
                    .as("CONSULTA %s %s", e[0], e[1]).isEqualTo(HttpStatus.FORBIDDEN);
        }
        // POST /api/tickets valida el cuerpo (@Valid) antes que @PreAuthorize: con «{}» da 400, pero nunca 2xx
        assertThat(peticion(HttpMethod.POST, "/api/tickets", "{}", consulta).getStatusCode().is2xxSuccessful()).isFalse();
    }

    @Test
    @DisplayName("CONSULTA no ve el detalle de un ticket ni los candidatos para vincular, que la web no le pide")
    void consultaNoVeDetalleNiCandidatos() {
        assertThat(peticion(HttpMethod.GET, "/api/tickets/999999", consulta).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(peticion(HttpMethod.GET, "/api/tickets/candidatos-vincular", consulta).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("B16: la App (CAMPO) sigue sin poder listar tickets ni operaciones")
    void campoNoPuedeListarTicketsNiOperaciones() {
        assertThat(peticion(HttpMethod.GET, "/api/tickets", campo).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(peticion(HttpMethod.GET, "/api/operaciones", campo).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(peticion(HttpMethod.GET, "/api/operaciones/factura/999999", campo).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("la App (CAMPO) no ve el detalle de un ticket ni los candidatos para vincular, pero sí sus propios tickets")
    void campoNoVeDetalleNiCandidatos_siSusTickets() {
        assertThat(peticion(HttpMethod.GET, "/api/tickets/999999", campo).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(peticion(HttpMethod.GET, "/api/tickets/candidatos-vincular", campo).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(peticion(HttpMethod.GET, "/api/tickets/mis-tickets", campo).getStatusCode())
                .isNotEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("Las facturas no tenian rol: un token de la App (CAMPO) las listaba. Ahora 403; CONSULTA si las ve")
    void facturasSoloParaLaOficina() {
        assertThat(peticion(HttpMethod.GET, "/api/facturas", campo).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(peticion(HttpMethod.GET, "/api/facturas/999999", campo).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(peticion(HttpMethod.GET, "/api/facturas", consulta).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    // ── B14: PATCH /api/tickets/{id}/desvincular, solo ADMIN/GESTOR ──

    @Test
    @DisplayName("B14: desvincular es solo de ADMIN/GESTOR: CAMPO y CONSULTA reciben 403")
    void desvincularSoloAdminOGestor() {
        assertThat(peticion(HttpMethod.PATCH, "/api/tickets/999999/desvincular", campo).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(peticion(HttpMethod.PATCH, "/api/tickets/999999/desvincular", consulta).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(peticion(HttpMethod.PATCH, "/api/tickets/999999/desvincular", gestor).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("B14: el GESTOR desvincula: el ticket vuelve a PENDIENTE sin operacion ni incidencia automatica y se devuelve el TicketDTO")
    void gestorDesvinculaYRecibeElTicket() {
        ticketId = ticketRepository.save(Ticket.builder().origen("MANUAL").estacion("TEST B14")
                .fechaHora(LocalDateTime.of(2031, 11, 2, 8, 30)).importeTotal(new BigDecimal("33.10"))
                .estadoCotejo("INCIDENCIA").tipoIncidencia("OPERACION_NO_EXISTE")
                .observaciones("Auto-detectado: no se encontró operación coincidente en ±24h\nvehículo prestado")
                .build()).getId();

        ResponseEntity<Map> res = restTemplate.exchange("/api/tickets/" + ticketId + "/desvincular", HttpMethod.PATCH,
                new HttpEntity<>(cabeceras(gestor)), Map.class);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        // Jackson omite los null (default-property-inclusion: non_null)
        assertThat(res.getBody()).containsEntry("id", ticketId.intValue())
                .containsEntry("estadoCotejo", "PENDIENTE")
                .containsEntry("observaciones", "vehículo prestado")
                .doesNotContainKeys("operacionCotejadaId", "tipoIncidencia", "resueltoEn");
        assertThat(ticketRepository.findById(ticketId).orElseThrow().getEstadoCotejo()).isEqualTo("PENDIENTE");
    }

    @Test
    @DisplayName("el ADMIN también desvincula: 200 y el ticket vuelve a PENDIENTE")
    void adminDesvincula() {
        ticketId = ticketRepository.save(Ticket.builder().origen("MANUAL").estacion("TEST DESVINCULAR ADMIN")
                .fechaHora(LocalDateTime.of(2035, 1, 1, 10, 0)).importeTotal(new BigDecimal("9.99"))
                .estadoCotejo("SIN_COINCIDENCIA").build()).getId();

        ResponseEntity<Map> res = restTemplate.exchange("/api/tickets/" + ticketId + "/desvincular", HttpMethod.PATCH,
                new HttpEntity<>(cabeceras(admin)), Map.class);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).containsEntry("estadoCotejo", "PENDIENTE");
        assertThat(ticketRepository.findById(ticketId).orElseThrow().getEstadoCotejo()).isEqualTo("PENDIENTE");
    }

    // ── v1.0.24, S1: margen de importe del cotejo en la configuración ──

    @Test
    @DisplayName("S1: el margen de importe lo leen los roles de oficina (no la App) y solo el ADMIN lo cambia, entre el 1 y el 15 %")
    void margenDeImporte_leeLaOficinaYSoloElAdminLoCambia() {
        String ruta = "/api/admin/configuracion-import";
        ResponseEntity<Map> leido = restTemplate.exchange(ruta, HttpMethod.GET, new HttpEntity<>(cabeceras(consulta)), Map.class);
        assertThat(leido.getStatusCode()).isEqualTo(HttpStatus.OK);
        Object margenInicial = leido.getBody().get("margenImportePct");
        Object llmInicial = leido.getBody().get("modoLlmActivo");
        assertThat(margenInicial).isEqualTo(5);
        assertThat(peticion(HttpMethod.GET, ruta, campo).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(peticion(HttpMethod.PUT, ruta, "{\"margenImportePct\": 8}", gestor).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(peticion(HttpMethod.PUT, ruta, "{\"margenImportePct\": 16}", admin).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(peticion(HttpMethod.PUT, ruta, "{\"margenImportePct\": 0}", admin).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        try {
            ResponseEntity<Map> cambiado = restTemplate.exchange(ruta, HttpMethod.PUT,
                    new HttpEntity<>("{\"margenImportePct\": 8}", cabeceras(admin)), Map.class);
            assertThat(cambiado.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(cambiado.getBody()).containsEntry("margenImportePct", 8).containsEntry("modoLlmActivo", llmInicial);
        } finally {
            peticion(HttpMethod.PUT, ruta, "{\"margenImportePct\": " + margenInicial + "}", admin);
        }
    }

    // ── Foto de la linea: CONSULTA ya lista los tickets, asi que tambien ve sus fotos ──

    @Test
    @DisplayName("la foto de una linea: CONSULTA y GESTOR la ven; la App (CAMPO) no ve la de un ticket ajeno")
    void fotoDeLinea_consultaLaVe_campoNoLaAjena() throws Exception {
        Path foto = Files.createTempFile("foto-consulta-it", ".png");
        Files.write(foto, new byte[]{1, 2, 3});
        try {
            Ticket ticket = Ticket.builder().origen("MANUAL").estacion("TEST FOTO")
                    .fechaHora(LocalDateTime.of(2031, 11, 3, 9, 0)).importeTotal(new BigDecimal("20.00"))
                    .estadoCotejo("PENDIENTE").build();
            ticket.getLineas().add(TicketLinea.builder().ticket(ticket)
                    .importeTotal(new BigDecimal("20.00")).fotoUrl(foto.toString()).build());
            ticket = ticketRepository.save(ticket);
            ticketId = ticket.getId();
            String ruta = "/api/tickets/lineas/" + ticket.getLineas().get(0).getId() + "/foto";

            assertThat(peticion(HttpMethod.GET, ruta, consulta).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(peticion(HttpMethod.GET, ruta, gestor).getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(peticion(HttpMethod.GET, ruta, campo).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        } finally {
            Files.deleteIfExists(foto);
        }
    }

    private Long oficina(String username, Rol rol) {
        return usuarioOficinaRepository.save(UsuarioOficina.builder()
                .username(username).password(passwordEncoder.encode(PASSWORD)).rol(rol)
                .activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build()).getId();
    }

    private String login(String path, String username) {
        ResponseEntity<Map> res = restTemplate.postForEntity(path, Map.of("username", username, "password", PASSWORD), Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) res.getBody().get("accessToken");
    }

    private HttpHeaders cabeceras(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        return headers;
    }

    private ResponseEntity<String> peticion(HttpMethod metodo, String path, String token) {
        return peticion(metodo, path, metodo == HttpMethod.GET ? null : "{}", token);
    }

    private ResponseEntity<String> peticion(HttpMethod metodo, String path, String cuerpo, String token) {
        return restTemplate.exchange(path, metodo, new HttpEntity<>(cuerpo, cabeceras(token)), String.class);
    }
}
