package com.tecozam.bills.factura.infrastructure.web;

import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.dto.OperacionResumenDTO;
import com.tecozam.bills.factura.infrastructure.persistence.FacturaRepository;
import com.tecozam.bills.factura.infrastructure.persistence.OperacionRepository;
import com.tecozam.bills.factura.infrastructure.persistence.TarjetaResumenRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * S4 de odd/tasks/v1026-fotos-y-rendimiento.md: Gastos descargaba todas las operaciones para
 * sumarlas en el navegador. El resumen las suma en la BD y tiene que dar lo mismo que sumar las
 * filas que devuelve el listado con los mismos filtros. @Transactional lo deshace.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@WithMockUser(roles = "ADMIN")
class OperacionResumenIT {

    @Autowired private OperacionController operacionController;
    @Autowired private OperacionRepository operacionRepository;
    @Autowired private FacturaRepository facturaRepository;
    @Autowired private TarjetaResumenRepository tarjetaResumenRepository;
    @Autowired private ProveedorRepository proveedorRepository;
    @Autowired private EntityManager em;
    @Autowired private ObjectMapper objectMapper;

    private final String marca = "V1026RES" + System.nanoTime();

    @BeforeEach
    void preparar() {
        Proveedor proveedor = proveedorRepository.save(Proveedor.builder()
                .codigo("TEST-" + marca).nombre("Proveedor resumen V1026").activo(true).build());
        Factura factura = facturaRepository.save(Factura.builder().proveedor(proveedor)
                .numFactura("TEST-" + marca).build());
        // Mismo nombre con otras mayúsculas: la web los enseñaba como dos conductores distintos.
        TarjetaResumen juan = tarjeta(factura, "7078800000001", "Juan Resumen");
        TarjetaResumen juanMayusculas = tarjeta(factura, "7078800000002", "JUAN RESUMEN");
        TarjetaResumen sinConductor = tarjeta(factura, "7078800000003", null);
        operacion(juan, "DIESEL", "50.00", "30.00");
        operacion(juanMayusculas, "DIESEL", "20.10", "12.50");
        operacion(sinConductor, "PEAJE", "7.35", null);
        operacion(juan, "ADBLUE", null, "5.00");
        em.flush();
        em.clear();
    }

    @Test
    void sinFiltros_daLoMismoQueSumarElListado() {
        OperacionResumenDTO resumen = resumen(null, null);

        assertThat(normalizar(resumen)).isEqualTo(sumarListado(null, null));
    }

    @Test
    void conConceptoYBusqueda_daLoMismoQueSumarElListado() {
        for (String concepto : new String[]{null, "DIESEL", "PEAJE"}) {
            for (String q : new String[]{marca, marca.toLowerCase()}) {
                assertThat(normalizar(resumen(concepto, q))).as("concepto %s, q %s", concepto, q)
                        .isEqualTo(sumarListado(concepto, q));
            }
        }
    }

    @Test
    void conBusqueda_cifrasYGruposEsperados() throws Exception {
        OperacionResumenDTO todas = resumen(null, marca);
        assertThat(todas.operaciones()).isEqualTo(4);
        assertThat(todas.importeTotal()).isEqualByComparingTo("77.45");
        assertThat(todas.litros()).isEqualByComparingTo("47.50");
        Map<String, String> conductores = new HashMap<>();
        conductores.put("Juan Resumen", grupo(2, "50.00", "35.00"));
        conductores.put("JUAN RESUMEN", grupo(1, "20.10", "12.50"));
        conductores.put(null, grupo(1, "7.35", "0"));
        assertThat(porClave(todas.porConductor())).isEqualTo(conductores);
        assertThat(porClave(todas.porConcepto())).isEqualTo(Map.of(
                "DIESEL", grupo(2, "70.10", "42.50"), "PEAJE", grupo(1, "7.35", "0"), "ADBLUE", grupo(1, "0", "5.00")));
        assertThat(porClave(todas.porProveedor())).isEqualTo(Map.of("Proveedor resumen V1026", grupo(4, "77.45", "47.50")));
        // Lo que lee la web: importes como números y el grupo sin conductor, sin «clave».
        assertThat(objectMapper.writeValueAsString(todas)).contains(
                "\"operaciones\":4,\"importeTotal\":77.45,\"litros\":47.50,",
                "{\"clave\":\"JUAN RESUMEN\",\"operaciones\":1,\"importe\":20.10,\"litros\":12.50}",
                "{\"operaciones\":1,\"importe\":7.35,\"litros\":0}");

        OperacionResumenDTO diesel = resumen("DIESEL", marca);
        assertThat(diesel.operaciones()).isEqualTo(2);
        assertThat(diesel.importeTotal()).isEqualByComparingTo("70.10");
        assertThat(diesel.litros()).isEqualByComparingTo("42.50");
    }

    /** S14: sin el importe del surtidor, la web avisaría al vincular a mano la operación correcta (Moeve, -8,80 €). */
    @Test
    void elListadoTraeElImporteAntesDelDescuento() throws Exception {
        Operacion conDescuento = operacionRepository.findWithFiltersEager(null, "PEAJE", null, null, null, marca, null,
                null, null, null, null, Pageable.unpaged()).getContent().get(0);
        conDescuento.setImporteTotal(new BigDecimal("76.30"));
        conDescuento.setDtoTotal(new BigDecimal("-8.80"));
        em.flush();

        String json = objectMapper.writeValueAsString(operacionController.findAll(0, 50, null, null, null, null, null,
                marca, null, null, null, null, null).getContent());

        assertThat(json).contains("\"importeAntesDeDescuento\":85.10").containsOnlyOnce("importeAntesDeDescuento");
    }

    @Test
    @WithMockUser(roles = "TRABAJADOR")
    void sinRolDeOficina_noPuede() {
        assertThatThrownBy(() -> resumen(null, null)).isInstanceOf(AccessDeniedException.class);
    }

    // ─────────────────────────────────────────────────────────────────────────

    private OperacionResumenDTO resumen(String concepto, String q) {
        return operacionController.resumen(null, concepto, null, null, null, q, null, null, null, null, null);
    }

    /** Lo que sumaba la web: las filas del listado, con las mismas claves que su DTO. */
    private Map<String, Object> sumarListado(String concepto, String q) {
        List<Operacion> filas = operacionRepository.findWithFiltersEager(
                null, concepto, null, null, null, q, null, null, null, null, null, Pageable.unpaged()).getContent();
        Map<String, Object> esperado = new HashMap<>();
        esperado.put("total", grupo(filas.size(), suma(filas, Operacion::getImporteTotal), suma(filas, Operacion::getCantidad)));
        esperado.put("porConcepto", agrupar(filas, Operacion::getConceptoUnificado));
        esperado.put("porProveedor", agrupar(filas, o -> o.getTarjetaResumen().getFactura().getProveedor().getNombre()));
        esperado.put("porConductor", agrupar(filas, o -> o.getTarjetaResumen().getConductor()));
        return esperado;
    }

    private Map<String, Object> normalizar(OperacionResumenDTO r) {
        Map<String, Object> m = new HashMap<>();
        m.put("total", grupo(r.operaciones(), r.importeTotal(), r.litros()));
        m.put("porConcepto", porClave(r.porConcepto()));
        m.put("porProveedor", porClave(r.porProveedor()));
        m.put("porConductor", porClave(r.porConductor()));
        return m;
    }

    private static Map<String, String> agrupar(List<Operacion> filas, Function<Operacion, String> clave) {
        Map<String, List<Operacion>> grupos = new HashMap<>();
        for (Operacion o : filas) grupos.computeIfAbsent(clave.apply(o), k -> new ArrayList<>()).add(o);
        Map<String, String> m = new HashMap<>();
        grupos.forEach((k, ops) -> m.put(k, grupo(ops.size(), suma(ops, Operacion::getImporteTotal), suma(ops, Operacion::getCantidad))));
        return m;
    }

    private static Map<String, String> porClave(List<OperacionResumenDTO.Grupo> grupos) {
        Map<String, String> m = new HashMap<>();
        for (OperacionResumenDTO.Grupo g : grupos) m.put(g.clave(), grupo(g.operaciones(), g.importe(), g.litros()));
        assertThat(m).as("claves repetidas en %s", grupos).hasSize(grupos.size());
        return m;
    }

    private static BigDecimal suma(List<Operacion> ops, Function<Operacion, BigDecimal> campo) {
        return ops.stream().map(campo).map(v -> v != null ? v : BigDecimal.ZERO).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String grupo(long n, String importe, String litros) {
        return grupo(n, new BigDecimal(importe), new BigDecimal(litros));
    }

    private static String grupo(long n, BigDecimal importe, BigDecimal litros) {
        return n + " ops, " + importe.stripTrailingZeros().toPlainString() + " €, " + litros.stripTrailingZeros().toPlainString() + " L";
    }

    private TarjetaResumen tarjeta(Factura factura, String numTarjeta, String conductor) {
        return tarjetaResumenRepository.save(TarjetaResumen.builder()
                .factura(factura).numTarjeta(numTarjeta).conductor(conductor).build());
    }

    private void operacion(TarjetaResumen resumen, String concepto, String importe, String litros) {
        operacionRepository.save(Operacion.builder().tarjetaResumen(resumen).factura(resumen.getFactura())
                .establecimiento("E.S. " + marca).conceptoUnificado(concepto)
                .fechaHora(LocalDateTime.of(2034, 2, 1, 10, 0))
                .importeTotal(importe != null ? new BigDecimal(importe) : null)
                .cantidad(litros != null ? new BigDecimal(litros) : null).build());
    }
}
