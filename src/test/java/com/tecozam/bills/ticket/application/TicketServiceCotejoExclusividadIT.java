package com.tecozam.bills.ticket.application;

import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.infrastructure.persistence.FacturaRepository;
import com.tecozam.bills.factura.infrastructure.persistence.OperacionRepository;
import com.tecozam.bills.factura.infrastructure.persistence.TarjetaResumenRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.ticket.domain.Ticket;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * odd/tasks/paquete-cotejo-b.md, S1: los PENDIENTE y los reintentados se
 * cotejan en la misma transaccion. La exclusividad (una operacion, un ticket)
 * depende de que Hibernate vuelque el ticket recien vinculado antes de cada
 * findParaCotejo* (su NOT EXISTS sobre Ticket). Se comprueba contra el SQL
 * Server real; @Transactional deshace todos los datos al terminar.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TicketServiceCotejoExclusividadIT {

    @Autowired private TicketService ticketService;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private OperacionRepository operacionRepository;
    @Autowired private FacturaRepository facturaRepository;
    @Autowired private TarjetaResumenRepository tarjetaResumenRepository;
    @Autowired private TarjetaRepository tarjetaRepository;
    @Autowired private ProveedorRepository proveedorRepository;

    @Test
    @DisplayName("un PENDIENTE y un SIN_COINCIDENCIA de la misma tarjeta y ventana con UNA sola operacion: solo uno queda vinculado")
    void unaOperacionSoloSeVinculaAUnTicketEnLaMismaPasada() {
        // Fecha lejana y tarjeta unica: ningun dato de desarrollo compite por la operacion
        LocalDateTime fecha = LocalDateTime.of(2031, 3, 10, 10, 0);
        String numero = "70801199" + String.format("%010d", System.nanoTime() % 10_000_000_000L);

        Proveedor proveedor = proveedorRepository.save(Proveedor.builder()
                .codigo("TEST-EXCL-" + System.nanoTime()).nombre("Proveedor test exclusividad").activo(true).build());
        Tarjeta tarjeta = tarjetaRepository.save(Tarjeta.builder()
                .numeroTarjeta(numero).alias("TARJETA TEST EXCLUSIVIDAD").proveedor(proveedor).build());
        Factura factura = facturaRepository.save(Factura.builder()
                .proveedor(proveedor).numFactura("TEST-EXCL").build());
        TarjetaResumen resumen = tarjetaResumenRepository.save(TarjetaResumen.builder()
                .factura(factura).numTarjeta(numero).tarjeta(tarjeta).build());
        Operacion operacion = operacionRepository.save(Operacion.builder()
                .tarjetaResumen(resumen).factura(factura)
                .establecimiento("ESTACION TEST EXCLUSIVIDAD")
                .fechaHora(fecha)
                .importeTotal(new BigDecimal("40.00")).cantidad(new BigDecimal("20.00"))
                .build());

        Ticket pendiente = ticketRepository.save(ticket("PENDIENTE", tarjeta, fecha.plusMinutes(5)));
        Ticket sinCoincidencia = ticketRepository.save(ticket("SIN_COINCIDENCIA", tarjeta, fecha.plusMinutes(10)));

        ticketService.cotejarPendientes();

        assertThat(Stream.of(pendiente, sinCoincidencia).filter(t -> t.getOperacionCotejada() != null))
                .hasSize(1);
        assertThat(ticketRepository.findByOperacionCotejadaIdActivos(operacion.getId())).hasSize(1);
    }

    @Test
    @DisplayName("con un cargo anulado y el cargo bueno del mismo importe, el ticket se coteja con el bueno (factura real A260737025) — antes quedaba MULTIPLE")
    void cargoAnuladoNoCompiteConElCargoBueno() {
        LocalDateTime fecha = LocalDateTime.of(2031, 4, 12, 12, 6);
        String numero = "70801198" + String.format("%010d", System.nanoTime() % 10_000_000_000L);

        Proveedor proveedor = proveedorRepository.save(Proveedor.builder()
                .codigo("TEST-ANUL-" + System.nanoTime()).nombre("Proveedor test anulaciones").activo(true).build());
        Tarjeta tarjeta = tarjetaRepository.save(Tarjeta.builder()
                .numeroTarjeta(numero).alias("TARJETA TEST ANULACIONES").proveedor(proveedor).build());
        Factura factura = facturaRepository.save(Factura.builder()
                .proveedor(proveedor).numFactura("TEST-ANUL").build());
        TarjetaResumen resumen = tarjetaResumenRepository.save(TarjetaResumen.builder()
                .factura(factura).numTarjeta(numero).tarjeta(tarjeta).build());
        operacionRepository.save(operacion(resumen, factura, fecha, "40.00"));
        operacionRepository.save(operacion(resumen, factura, fecha.plusMinutes(1), "-40.00"));
        Operacion bueno = operacionRepository.save(operacion(resumen, factura, fecha.plusMinutes(2), "40.00"));

        Ticket ticket = ticketRepository.save(ticket("PENDIENTE", tarjeta, fecha.plusMinutes(2)));

        ticketService.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getOperacionCotejada()).isEqualTo(bueno);
    }

    /** Operacion Moeve real (factura BA72400000032674): 59,48 antes del descuento LIS -3,527, final 55,95. */
    private Operacion operacionMoeve(LocalDateTime fecha, String prefijoTarjeta) {
        String numero = prefijoTarjeta + String.format("%010d", System.nanoTime() % 10_000_000_000L);
        Proveedor proveedor = proveedorRepository.save(Proveedor.builder()
                .codigo("TEST-MOEVE-" + System.nanoTime()).nombre("Proveedor test Moeve").activo(true).build());
        Factura factura = facturaRepository.save(Factura.builder()
                .proveedor(proveedor).numFactura("TEST-MOEVE").build());
        TarjetaResumen resumen = tarjetaResumenRepository.save(TarjetaResumen.builder()
                .factura(factura).numTarjeta(numero).build());
        return operacionRepository.save(Operacion.builder()
                .tarjetaResumen(resumen).factura(factura)
                .establecimiento("E.S. LOESSA I")
                .conceptoUnificado("DIESEL")
                .fechaHora(fecha)
                .cantidad(new BigDecimal("36.36"))
                .dtoTotal(new BigDecimal("-3.527"))
                .importeTotal(new BigDecimal("55.95"))
                .build());
    }

    private Ticket ticketMoeve(String estado, LocalDateTime fechaHora) {
        return Ticket.builder()
                .origen("MANUAL")
                .estacion("E.S. LOESSA I")
                .fechaHora(fechaHora)
                .importeTotal(new BigDecimal("59.48"))
                .estadoCotejo(estado)
                .build();
    }

    @Test
    @DisplayName("un ticket sin tarjeta se coteja por importe aunque la factura Moeve traiga el importe tras el descuento (busqueda por importe contra SQL Server real)")
    void ticketSinTarjetaCotejaConElImporteAntesDelDescuento() {
        LocalDateTime fecha = LocalDateTime.of(2031, 5, 4, 19, 19, 43);
        Operacion operacion = operacionMoeve(fecha, "70801197");
        Ticket ticket = ticketRepository.save(ticketMoeve("PENDIENTE", fecha.plusSeconds(27)));

        ticketService.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
    }

    @Test
    @DisplayName("un ticket sin tarjeta se coteja por importe con una operacion Repsol que guarda el descuento en positivo (caso real ticket #554: 78,18 frente a 72,57)")
    void ticketSinTarjetaCotejaConRepsolDescuentoPositivo() {
        LocalDateTime fecha = LocalDateTime.of(2031, 8, 9, 15, 40);
        Operacion operacion = operacionMoeve(fecha, "70788336516");
        operacion.setDtoTotal(new BigDecimal("5.61"));
        operacion.setImporteTotal(new BigDecimal("72.57"));
        operacion.setCantidad(new BigDecimal("40.09"));
        operacion = operacionRepository.saveAndFlush(operacion);
        Ticket ticket = ticketMoeve("PENDIENTE", fecha);
        ticket.setImporteTotal(new BigDecimal("78.18"));
        ticket = ticketRepository.save(ticket);

        ticketService.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
    }

    @Test
    @DisplayName("una incidencia automatica 'precio no concuerda' que ya cuadra con el importe antes del descuento pasa a COTEJADO al re-cotejar")
    void incidenciaDePrecioAutomaticaSeReevalua() {
        LocalDateTime fecha = LocalDateTime.of(2031, 6, 4, 19, 19, 43);
        Operacion operacion = operacionMoeve(fecha, "70801196");
        Ticket ticket = ticketMoeve("INCIDENCIA", fecha.plusSeconds(27));
        ticket.setTipoIncidencia("PRECIO_NO_CONCUERDA");
        ticket.setObservaciones("Auto-detectado: Importe ticket: 59,48€ vs operación: 55,95€ (diferencia >5%)");
        ticket.setOperacionCotejada(operacion);
        ticket = ticketRepository.save(ticket);

        ticketService.cotejarPendientes();

        assertThat(ticket.getEstadoCotejo()).isEqualTo("COTEJADO");
        assertThat(ticket.getTipoIncidencia()).isNull();
        assertThat(ticket.getOperacionCotejada()).isEqualTo(operacion);
    }

    private Operacion operacion(TarjetaResumen resumen, Factura factura, LocalDateTime fecha, String importe) {
        return Operacion.builder()
                .tarjetaResumen(resumen).factura(factura)
                .establecimiento("ESTACION TEST ANULACIONES")
                .conceptoUnificado("DIESEL")
                .fechaHora(fecha)
                .importeTotal(new BigDecimal(importe)).cantidad(new BigDecimal("20.00"))
                .build();
    }

    private Ticket ticket(String estado, Tarjeta tarjeta, LocalDateTime fechaHora) {
        return Ticket.builder()
                .origen("MANUAL")
                .estacion("ESTACION TEST EXCLUSIVIDAD")
                .fechaHora(fechaHora)
                .importeTotal(new BigDecimal("40.00"))
                .litros(new BigDecimal("20.00"))
                .tarjeta(tarjeta)
                .estadoCotejo(estado)
                .build();
    }
}
