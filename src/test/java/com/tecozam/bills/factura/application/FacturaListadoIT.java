package com.tecozam.bills.factura.application;

import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.dto.FacturaDTO;
import com.tecozam.bills.factura.infrastructure.persistence.FacturaRepository;
import com.tecozam.bills.factura.infrastructure.persistence.OperacionRepository;
import com.tecozam.bills.factura.infrastructure.persistence.TarjetaResumenRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * S2 de odd/tasks/v1026-fotos-y-rendimiento.md: la lista de facturas contaba las tarjetas y
 * las operaciones cargándolas todas, factura a factura (1,85 s en la demo con 8.693
 * operaciones). Los conteos tienen que salir iguales que en el detalle de cada factura, con
 * un número de consultas que no crezca con las facturas. @Transactional lo deshace.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class FacturaListadoIT {

    @Autowired private FacturaService facturaService;
    @Autowired private FacturaRepository facturaRepository;
    @Autowired private TarjetaResumenRepository tarjetaResumenRepository;
    @Autowired private OperacionRepository operacionRepository;
    @Autowired private ProveedorRepository proveedorRepository;
    @Autowired private EntityManager em;

    private final List<Long> nuestras = new ArrayList<>();

    @BeforeEach
    void preparar() {
        Proveedor proveedor = proveedorRepository.save(Proveedor.builder()
                .codigo("TEST-V1026-" + System.nanoTime()).nombre("Proveedor listado V1026").build());
        for (int f = 0; f < 3; f++) {
            Factura factura = facturaRepository.save(Factura.builder().proveedor(proveedor)
                    .numFactura("TEST-V1026-" + f + "-" + System.nanoTime()).build());
            for (int t = 0; t < 2; t++) {
                TarjetaResumen resumen = tarjetaResumenRepository.save(TarjetaResumen.builder()
                        .factura(factura).numTarjeta("70788000000" + f + t).build());
                for (int o = 0; o < 3; o++) {
                    operacionRepository.save(Operacion.builder().tarjetaResumen(resumen).factura(factura)
                            .conceptoUnificado("DIESEL").fechaHora(LocalDateTime.of(2034, 1, 1 + o, 10, 0))
                            .importeTotal(new BigDecimal("50.00")).build());
                }
            }
            nuestras.add(factura.getId());
        }
        nuestras.add(facturaRepository.save(Factura.builder().proveedor(proveedor)
                .numFactura("TEST-V1026-VACIA-" + System.nanoTime()).build()).getId());
        em.flush();
        em.clear();
    }

    @Test
    void listar_daLosMismosConteosQueElDetalle_conPocasConsultas() {
        Statistics estadisticas = em.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        estadisticas.setStatisticsEnabled(true);
        estadisticas.clear();

        Map<Long, FacturaDTO> listadas = facturaService.findAll(null).stream()
                .collect(Collectors.toMap(FacturaDTO::id, Function.identity()));
        long consultas = estadisticas.getPrepareStatementCount();
        estadisticas.setStatisticsEnabled(false);

        assertThat(consultas).as("consultas al listar facturas").isLessThanOrEqualTo(4);
        em.clear();
        for (Long id : nuestras) {
            FacturaDTO detalle = facturaService.findById(id);
            assertThat(listadas.get(id)).as("factura %d", id).isNotNull();
            assertThat(listadas.get(id).numTarjetas()).as("tarjetas de la factura %d", id).isEqualTo(detalle.numTarjetas());
            assertThat(listadas.get(id).numOperaciones()).as("operaciones de la factura %d", id).isEqualTo(detalle.numOperaciones());
            assertThat(listadas.get(id).proveedorNombre()).isEqualTo("Proveedor listado V1026");
        }
        assertThat(listadas.get(nuestras.get(0)).numTarjetas()).isEqualTo(2);
        assertThat(listadas.get(nuestras.get(0)).numOperaciones()).isEqualTo(6);
        assertThat(listadas.get(nuestras.get(3)).numTarjetas()).isZero();
        assertThat(listadas.get(nuestras.get(3)).numOperaciones()).isZero();
    }
}
