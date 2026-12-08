package com.tecozam.bills.factura.application;

import com.tecozam.bills.admin.application.ConfiguracionImportService;
import com.tecozam.bills.admin.dto.ConfiguracionImportDTO;
import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.dto.ImportarFacturaResponse;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParseResult;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParserFactory;
import com.tecozam.bills.factura.infrastructure.persistence.FacturaRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.infrastructure.storage.FileStorageService;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.ticket.domain.Ticket;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * B9 (odd/tasks/auditoria-final-y-regresion.md): el cotejo y la reclasificacion que
 * siguen a un import no pueden llevarse por delante la factura. Sin @Transactional en
 * el test: lo que se prueba es justo el commit del import. Lo que crea se borra al final.
 */
@SpringBootTest
@ActiveProfiles("test")
class FacturaImportCotejoIT {

    @Autowired private FacturaService facturaService;
    @Autowired private FacturaRepository facturaRepository;
    @Autowired private ProveedorRepository proveedorRepository;
    @Autowired private TarjetaRepository tarjetaRepository;
    @Autowired private TicketRepository ticketRepository;

    @MockitoBean private FacturaParserFactory parserFactory;
    @MockitoBean private ConfiguracionImportService configuracionImportService;
    @MockitoBean private FileStorageService fileStorageService;

    private Proveedor repsol;
    private Long proveedorCreado;
    private final List<Long> tickets = new ArrayList<>();
    private final List<Long> facturas = new ArrayList<>();
    private final List<String> numerosTarjeta = new ArrayList<>();

    @BeforeEach
    void preparar() {
        when(configuracionImportService.obtener()).thenReturn(new ConfiguracionImportDTO(false, null, null));
        repsol = proveedorRepository.findByCodigo("REPSOL").orElseGet(() -> {
            Proveedor p = proveedorRepository.save(Proveedor.builder().codigo("REPSOL").nombre("Repsol").activo(true).build());
            proveedorCreado = p.getId();
            return p;
        });
    }

    @AfterEach
    void limpiar() {
        tickets.forEach(ticketRepository::deleteById);
        facturas.forEach(facturaRepository::deleteById);
        numerosTarjeta.forEach(n -> tarjetaRepository.findByNumeroTarjeta(n).ifPresent(tarjetaRepository::delete));
        if (proveedorCreado != null) {
            proveedorRepository.deleteById(proveedorCreado);
        }
    }

    @Test
    @DisplayName("B9: si el cotejo falla despues de importar, la factura queda guardada — antes la transaccion quedaba rollback-only y se perdia toda la importacion con un 500")
    void cotejoFallido_noSeLlevaLaFactura() throws Exception {
        // Disparador real: tickets.fecha_hora admite NULL (V5) y el cotejo falla con un PENDIENTE sin fecha
        tickets.add(ticketRepository.save(Ticket.builder().origen("MANUAL").estacion("TEST B9 SIN FECHA")
                .importeTotal(new BigDecimal("10.00")).estadoCotejo("PENDIENTE").build()).getId());
        lectorDevuelve(factura(LocalDateTime.of(2031, 9, 14, 11, 7), "41.37"));

        ImportarFacturaResponse respuesta = facturaService.importar(repsol.getId(), pdf(), null);
        facturas.add(respuesta.facturaId());

        assertThat(facturaRepository.findById(respuesta.facturaId())).isPresent();
    }

    @Test
    @DisplayName("B9: el cotejo sigue corriendo tras el import y guarda su resultado: un ticket PENDIENTE queda COTEJADO con la operacion recien importada")
    void cotejoTrasElImport_cotejaYGuarda() throws Exception {
        LocalDateTime fecha = LocalDateTime.of(2031, 10, 3, 9, 41);
        Ticket ticket = ticketRepository.save(Ticket.builder().origen("MANUAL").estacion("TEST B9")
                .fechaHora(fecha).importeTotal(new BigDecimal("41.38")).estadoCotejo("PENDIENTE").build());
        tickets.add(ticket.getId());
        lectorDevuelve(factura(fecha.plusMinutes(1), "41.38"));

        facturas.add(facturaService.importar(repsol.getId(), pdf(), null).facturaId());

        Ticket guardado = ticketRepository.findById(ticket.getId()).orElseThrow();
        assertThat(guardado.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(guardado.getOperacionCotejada()).isNotNull();
    }

    private void lectorDevuelve(FacturaParseResult resultado) throws Exception {
        when(parserFactory.getParser(anyString(), anyBoolean())).thenReturn((pdf, extracto) -> resultado);
    }

    private FacturaParseResult factura(LocalDateTime fecha, String importe) {
        String numero = "70788" + String.format("%011d", System.nanoTime() % 100_000_000_000L);
        numerosTarjeta.add(numero);
        Factura factura = Factura.builder().numFactura("TEST-B9-" + System.nanoTime())
                .totalFactura(new BigDecimal(importe)).build();
        TarjetaResumen resumen = TarjetaResumen.builder().numTarjeta(numero).factura(factura)
                .operaciones(new ArrayList<>()).build();
        resumen.getOperaciones().add(Operacion.builder().tarjetaResumen(resumen).factura(factura)
                .fechaHora(fecha).conceptoUnificado("DIESEL").establecimiento("E.S. TEST B9")
                .cantidad(new BigDecimal("25.00")).importeTotal(new BigDecimal(importe)).build());
        factura.getTarjetaResumenes().add(resumen);
        return FacturaParseResult.builder().factura(factura).conceptos(List.of()).tarjetaResumenes(List.of(resumen)).build();
    }

    private MockMultipartFile pdf() {
        return new MockMultipartFile("factura", "factura.pdf", "application/pdf", "%PDF-test".getBytes());
    }
}
