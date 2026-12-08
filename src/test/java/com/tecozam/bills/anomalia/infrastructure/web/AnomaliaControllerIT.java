package com.tecozam.bills.anomalia.infrastructure.web;

import com.tecozam.bills.auth.domain.UsuarioOficina;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioOficinaRepository;
import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.infrastructure.persistence.FacturaRepository;
import com.tecozam.bills.factura.infrastructure.persistence.OperacionRepository;
import com.tecozam.bills.factura.infrastructure.persistence.TarjetaResumenRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Anomalias lee la tarjeta de cada operacion, que se carga en diferido, con
 * open-in-view desactivado: se sospechaba un LazyInitializationException (500)
 * en la pantalla de Anomalias (auditoria 08/12/2026). Se prueba con una
 * operacion real de fin de semana, de punta a punta.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AnomaliaControllerIT {

    private static final String PASSWORD = "AnomTest123x";

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private UsuarioOficinaRepository usuarioOficinaRepository;
    @Autowired private ProveedorRepository proveedorRepository;
    @Autowired private FacturaRepository facturaRepository;
    @Autowired private TarjetaResumenRepository tarjetaResumenRepository;
    @Autowired private OperacionRepository operacionRepository;

    private UsuarioOficina gestor;
    private Proveedor proveedor;
    private Factura factura;
    private TarjetaResumen resumen;
    private Operacion operacion;

    @BeforeEach
    void operacionDeFinDeSemana() {
        String sufijo = String.valueOf(System.nanoTime());
        gestor = usuarioOficinaRepository.save(UsuarioOficina.builder()
                .username("anomtest_" + sufijo).password(passwordEncoder.encode(PASSWORD))
                .rol(Rol.GESTOR).activo(true).estadoRegistro(EstadoRegistro.ACTIVO).build());
        proveedor = proveedorRepository.save(Proveedor.builder()
                .codigo("IT-ANOM-" + sufijo).nombre("Proveedor anomalias IT").activo(true).build());
        factura = facturaRepository.save(Factura.builder().proveedor(proveedor).numFactura("IT-ANOM-" + sufijo).build());
        resumen = tarjetaResumenRepository.save(TarjetaResumen.builder()
                .factura(factura).numTarjeta("IT-ANOM-" + sufijo).conductor("Conductor IT").build());
        operacion = operacionRepository.save(Operacion.builder()
                .tarjetaResumen(resumen).factura(factura)
                .fechaHora(LocalDateTime.of(2031, 8, 2, 23, 30)) // sabado por la noche
                .importeTotal(new BigDecimal("40.00"))
                .build());
    }

    @AfterEach
    void borrarDatos() {
        operacionRepository.deleteById(operacion.getId());
        tarjetaResumenRepository.deleteById(resumen.getId());
        facturaRepository.deleteById(factura.getId());
        proveedorRepository.deleteById(proveedor.getId());
        usuarioOficinaRepository.deleteById(gestor.getId());
    }

    @Test
    @DisplayName("horario sospechoso y consumo excesivo con operaciones reales: 200, no 500")
    void anomaliasConOperaciones_200() {
        String token = (String) restTemplate.postForEntity("/api/auth/oficina/login",
                Map.of("username", gestor.getUsername(), "password", PASSWORD), Map.class).getBody().get("accessToken");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        ResponseEntity<String> horario = restTemplate.exchange("/api/anomalias/horario-sospechoso",
                HttpMethod.GET, new HttpEntity<>(headers), String.class);
        ResponseEntity<String> consumo = restTemplate.exchange("/api/anomalias/consumo-excesivo",
                HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertThat(horario.getStatusCode().value()).isEqualTo(200);
        assertThat(horario.getBody()).contains(resumen.getNumTarjeta());
        assertThat(consumo.getStatusCode().value()).isEqualTo(200);
        assertThat(consumo.getBody()).contains(resumen.getNumTarjeta());
    }
}
