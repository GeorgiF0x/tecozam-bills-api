package com.tecozam.bills.tarjeta.application;

import com.tecozam.bills.admin.application.ConfiguracionImportService;
import com.tecozam.bills.admin.dto.ConfiguracionImportDTO;
import com.tecozam.bills.factura.application.FacturaService;
import com.tecozam.bills.factura.dto.ImportarFacturaResponse;
import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParseResult;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParserFactory;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.infrastructure.storage.FileStorageService;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.tarjeta.domain.TarjetaAsignacion;
import com.tecozam.bills.tarjeta.dto.AsignarTarjetaRequest;
import com.tecozam.bills.tarjeta.dto.TarjetaDTO;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaAsignacionRepository;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * v1.0.24 S3 contra la BD de Flyway: la migracion V44, la marca que pone el
 * import de una factura a las tarjetas que crea y la sugerencia del trabajador.
 * Caso real: Repsol cambio la 3606 de Tiago por la 4141, que se creo sola y sin
 * asignar. Con @Transactional el cotejo de despues del commit no llega a correr.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TarjetasNuevasFacturaIT {

    @Autowired private FacturaService facturaService;
    @Autowired private TarjetaService tarjetaService;
    @Autowired private TarjetaRepository tarjetaRepository;
    @Autowired private TarjetaAsignacionRepository tarjetaAsignacionRepository;
    @Autowired private TrabajadorRepository trabajadorRepository;
    @Autowired private ProveedorRepository proveedorRepository;
    @Autowired private JdbcTemplate jdbc;

    // Las mismas que FacturaImportCotejoIT: reutiliza su contexto
    @MockitoBean private FacturaParserFactory parserFactory;
    @MockitoBean private ConfiguracionImportService configuracionImportService;
    @MockitoBean private FileStorageService fileStorageService;

    private Proveedor repsol;

    @BeforeEach
    void preparar() {
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(false, null, null));
        repsol = proveedorRepository.findByCodigo("REPSOL").orElseGet(() ->
                proveedorRepository.save(Proveedor.builder().codigo("REPSOL").nombre("Repsol").activo(true).build()));
    }

    @Test
    @DisplayName("V44: columnas con las longitudes de tarjeta_resumenes y una tarjeta dada de alta sin ellas queda sin marca")
    void migracion_columnasYTarjetasExistentesSinMarca() {
        assertThat(longitud("alias_factura")).isEqualTo(100);
        assertThat(longitud("conductor_factura")).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE TABLE_NAME = 'tarjetas' AND COLUMN_NAME = 'creada_desde_factura'", String.class)).isEqualTo("NO");

        String numero = numeroUnico();
        jdbc.update("INSERT INTO tarjetas (numero_tarjeta, proveedor_id) VALUES (?, ?)", numero, repsol.getId());

        Map<String, Object> fila = fila(numero);
        assertThat(fila.get("creada_desde_factura")).isEqualTo(false);
        assertThat(fila.get("alias_factura")).isNull();
        assertThat(fila.get("conductor_factura")).isNull();
    }

    @Test
    @DisplayName("importar una factura marca solo la tarjeta que crea, con su alias y conductor, y sugiere el trabajador y la tarjeta que sustituye")
    void importar_marcaLaNueva_yLaSugiere() throws Exception {
        Trabajador tiago = trabajadorRepository.save(Trabajador.builder()
                .nombre("Tiaguito André").apellidos("Gouveiaz Pereira").activo(true).build());
        Tarjeta anterior = tarjetaRepository.save(Tarjeta.builder().numeroTarjeta(numeroUnico()).proveedor(repsol).build());
        tarjetaAsignacionRepository.save(TarjetaAsignacion.builder()
                .tarjeta(anterior).trabajador(tiago).fechaDesde(LocalDate.now().minusMonths(6)).build());
        String nueva = numeroUnico();
        lectorDevuelve(factura(
                resumen(anterior.getNumeroTarjeta(), "OTRO ALIAS", "OTRO CONDUCTOR"),
                resumen(nueva, "T.GOUVEIAZ", "TIAGUITO GOUVEIAZ")));

        ImportarFacturaResponse respuesta = facturaService.importar(repsol.getId(), pdf(), null);
        tarjetaRepository.flush();

        // S6 de la v1.0.26: la respuesta dice qué tarjetas ha creado, para que la web avise al importar
        assertThat(respuesta.tarjetasNuevas()).containsExactly(nueva);
        Map<String, Object> creada = fila(nueva);
        assertThat(creada.get("creada_desde_factura")).isEqualTo(true);
        assertThat(creada.get("alias_factura")).isEqualTo("T.GOUVEIAZ");
        assertThat(creada.get("conductor_factura")).isEqualTo("TIAGUITO GOUVEIAZ");
        Map<String, Object> existente = fila(anterior.getNumeroTarjeta());
        assertThat(existente.get("creada_desde_factura")).isEqualTo(false);
        assertThat(existente.get("alias_factura")).isNull();
        assertThat(existente.get("conductor_factura")).isNull();

        TarjetaDTO aviso = tarjetaService.findNuevas().stream()
                .filter(t -> t.numeroTarjeta().equals(nueva)).findFirst().orElseThrow();
        assertThat(aviso.creadaDesdeFactura()).isTrue();
        assertThat(aviso.sugerencia()).isNotNull();
        assertThat(aviso.sugerencia().trabajadorId()).isEqualTo(tiago.getId());
        assertThat(aviso.sugerencia().nombre()).isEqualTo("Tiaguito André Gouveiaz Pereira");
        assertThat(aviso.sugerencia().tarjetaAnteriorId()).isEqualTo(anterior.getId());
        assertThat(tarjetaService.findNuevas()).extracting(TarjetaDTO::numeroTarjeta)
                .doesNotContain(anterior.getNumeroTarjeta());
    }

    @Test
    @DisplayName("asignar la tarjeta nueva le quita la marca en la BD y deja de salir en el aviso")
    void asignar_quitaLaMarca() {
        Trabajador trabajador = trabajadorRepository.save(Trabajador.builder()
                .nombre("Asignado").apellidos("Prueba IT").activo(true).build());
        Tarjeta marcada = tarjetaRepository.save(Tarjeta.builder().numeroTarjeta(numeroUnico()).proveedor(repsol)
                .creadaDesdeFactura(true).conductorFactura("ASIGNADO PRUEBA").build());

        tarjetaService.asignar(marcada.getId(), new AsignarTarjetaRequest(trabajador.getId(), null, LocalDate.now(), null));
        tarjetaRepository.flush();

        assertThat(fila(marcada.getNumeroTarjeta()).get("creada_desde_factura")).isEqualTo(false);
        assertThat(fila(marcada.getNumeroTarjeta()).get("conductor_factura")).isEqualTo("ASIGNADO PRUEBA");
        assertThat(tarjetaService.findNuevas()).extracting(TarjetaDTO::id).doesNotContain(marcada.getId());
    }

    private Integer longitud(String columna) {
        return jdbc.queryForObject("SELECT CHARACTER_MAXIMUM_LENGTH FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE TABLE_NAME = 'tarjetas' AND COLUMN_NAME = ?", Integer.class, columna);
    }

    private Map<String, Object> fila(String numero) {
        return jdbc.queryForMap("SELECT creada_desde_factura, alias_factura, conductor_factura FROM tarjetas "
                + "WHERE numero_tarjeta = ?", numero);
    }

    /** 15 digitos como los de Repsol, sin el prefijo 0007 que quita el normalizador. */
    private static String numeroUnico() {
        return "70788" + String.format("%010d", System.nanoTime() % 10_000_000_000L);
    }

    private void lectorDevuelve(FacturaParseResult resultado) throws Exception {
        when(parserFactory.getParser(anyString(), anyBoolean())).thenReturn((pdf, extracto) -> resultado);
    }

    private static TarjetaResumen resumen(String numero, String alias, String conductor) {
        return TarjetaResumen.builder().numTarjeta(numero).alias(alias).conductor(conductor)
                .operaciones(new ArrayList<>()).build();
    }

    private static FacturaParseResult factura(TarjetaResumen... resumenes) {
        Factura factura = Factura.builder().numFactura("TEST-V44-" + System.nanoTime())
                .totalFactura(new BigDecimal("10.00")).build();
        for (TarjetaResumen r : resumenes) {
            r.setFactura(factura);
            r.getOperaciones().add(Operacion.builder().tarjetaResumen(r).factura(factura)
                    .fechaHora(LocalDateTime.of(2031, 11, 27, 14, 50)).conceptoUnificado("DIESEL")
                    .establecimiento("E.S. TEST V44").cantidad(new BigDecimal("5.00"))
                    .importeTotal(new BigDecimal("5.00")).build());
            factura.getTarjetaResumenes().add(r);
        }
        return FacturaParseResult.builder().factura(factura).conceptos(List.of())
                .tarjetaResumenes(List.of(resumenes)).build();
    }

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("factura", "factura.pdf", "application/pdf", "%PDF-test".getBytes());
    }
}
