package com.tecozam.bills.tarjeta.infrastructure.web;

import com.tecozam.bills.auditoria.domain.PinAccesoEvento;
import com.tecozam.bills.auditoria.infrastructure.persistence.PinAccesoEventoRepository;
import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRegistro;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.tarjeta.domain.TarjetaAsignacion;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaAsignacionRepository;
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

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La IP de la auditoria del PIN sale de X-Forwarded-For, que manda el cliente:
 * con mas de 45 caracteres (o un User-Agent de mas de 500) el INSERT en
 * auditoria_pin_acceso fallaba y guardar el PIN daba 500 (auditoria 08/12/2026).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PinAuditoriaIT {

    private static final String PASSWORD = "PinAudTest123x";

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private ProveedorRepository proveedorRepository;
    @Autowired private TarjetaRepository tarjetaRepository;
    @Autowired private TarjetaAsignacionRepository tarjetaAsignacionRepository;
    @Autowired private TrabajadorRepository trabajadorRepository;
    @Autowired private UsuarioCampoRepository usuarioCampoRepository;
    @Autowired private PinAccesoEventoRepository pinAccesoEventoRepository;

    private Proveedor proveedor;
    private Tarjeta tarjeta;
    private Trabajador trabajador;
    private UsuarioCampo campo;
    private TarjetaAsignacion asignacion;

    @BeforeEach
    void operarioConTarjetaAsignada() {
        String sufijo = String.valueOf(System.nanoTime());
        proveedor = proveedorRepository.save(Proveedor.builder()
                .codigo("IT-PIN-" + sufijo).nombre("Proveedor PIN IT").activo(true).build());
        tarjeta = tarjetaRepository.save(Tarjeta.builder().numeroTarjeta("IT-PIN-" + sufijo).proveedor(proveedor).build());
        trabajador = trabajadorRepository.save(Trabajador.builder().nombre("Pin").apellidos("Auditoria IT").build());
        campo = usuarioCampoRepository.save(UsuarioCampo.builder()
                .username("pinaud_" + sufijo).password(passwordEncoder.encode(PASSWORD))
                .activo(true).estadoRegistro(EstadoRegistro.ACTIVO).trabajador(trabajador).build());
        asignacion = tarjetaAsignacionRepository.save(TarjetaAsignacion.builder()
                .tarjeta(tarjeta).trabajador(trabajador).fechaDesde(LocalDate.now().minusDays(1)).build());
    }

    @AfterEach
    void borrarDatos() {
        pinAccesoEventoRepository.deleteAll(pinAccesoEventoRepository.findByTarjetaIdOrderByTimestampDesc(tarjeta.getId()));
        tarjetaAsignacionRepository.deleteById(asignacion.getId());
        usuarioCampoRepository.deleteById(campo.getId());
        tarjetaRepository.deleteById(tarjeta.getId());
        trabajadorRepository.deleteById(trabajador.getId());
        proveedorRepository.deleteById(proveedor.getId());
    }

    @Test
    @DisplayName("guardar el PIN con X-Forwarded-For y User-Agent larguisimos: 200 y auditoria recortada")
    void cabecerasLargas_seRecortanEnLaAuditoria() {
        ResponseEntity<Map> login = restTemplate.postForEntity("/api/auth/campo/login",
                Map.of("username", campo.getUsername(), "password", PASSWORD), Map.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth((String) login.getBody().get("accessToken"));
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Forwarded-For", "9".repeat(60) + ", 10.0.0.1");
        headers.set("User-Agent", "U".repeat(600));

        ResponseEntity<String> res = restTemplate.exchange("/api/tarjetas/" + tarjeta.getId() + "/pin",
                HttpMethod.POST, new HttpEntity<>(Map.of("pin", "1234"), headers), String.class);

        assertThat(res.getStatusCode().value()).isEqualTo(200);
        List<PinAccesoEvento> eventos = pinAccesoEventoRepository.findByTarjetaIdOrderByTimestampDesc(tarjeta.getId());
        assertThat(eventos).hasSize(1);
        assertThat(eventos.get(0).getIp()).hasSize(45);
        assertThat(eventos.get(0).getUserAgent()).hasSize(500);
    }
}
