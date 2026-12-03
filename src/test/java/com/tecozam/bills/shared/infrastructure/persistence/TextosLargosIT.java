package com.tecozam.bills.shared.infrastructure.persistence;

import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.infrastructure.persistence.FacturaRepository;
import com.tecozam.bills.factura.infrastructure.persistence.OperacionRepository;
import com.tecozam.bills.factura.infrastructure.persistence.TarjetaResumenRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Textos que vienen de fuera (OCR del ticket, IA o lector de la factura) mas
 * largos que su columna: en la BD del cliente (creada por Flyway) el INSERT
 * daba 500 «String or binary data would be truncated» (ticket real por OCR,
 * 03/12/2026). Se recortan a la longitud de la columna. @Transactional deshace
 * los datos al terminar.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TextosLargosIT {

    private static final String LARGO = "X".repeat(300);

    @Autowired private TicketRepository ticketRepository;
    @Autowired private OperacionRepository operacionRepository;
    @Autowired private FacturaRepository facturaRepository;
    @Autowired private TarjetaResumenRepository tarjetaResumenRepository;
    @Autowired private ProveedorRepository proveedorRepository;

    @Test
    @DisplayName("un ticket con estacion, concepto y producto mas largos que su columna se guarda recortado")
    void ticketConTextosLargos_seGuardaRecortado() {
        Ticket ticket = ticketRepository.saveAndFlush(Ticket.builder()
                .origen("OCR_VALIDADO")
                .estacion(LARGO).concepto(LARGO).producto(LARGO).numRecibo(LARGO)
                .fechaHora(LocalDateTime.of(2031, 7, 1, 10, 0))
                .importeTotal(new BigDecimal("59.48"))
                .estadoCotejo("PENDIENTE")
                .build());

        assertThat(ticket.getEstacion()).hasSize(150);
        assertThat(ticket.getConcepto()).hasSize(150);
        assertThat(ticket.getProducto()).hasSize(100);
        assertThat(ticket.getNumRecibo()).hasSize(50);
    }

    @Test
    @DisplayName("una operacion y su resumen con textos mas largos que su columna se guardan recortados")
    void operacionConTextosLargos_seGuardaRecortada() {
        Proveedor proveedor = proveedorRepository.save(Proveedor.builder()
                .codigo("TEST-LARGO-" + System.nanoTime()).nombre("Proveedor test textos largos").activo(true).build());
        Factura factura = facturaRepository.save(Factura.builder()
                .proveedor(proveedor).numFactura("TEST-LARGO").nifCliente(LARGO).nombreCliente(LARGO).build());
        TarjetaResumen resumen = tarjetaResumenRepository.save(TarjetaResumen.builder()
                .factura(factura).numTarjeta("708011008099990009").alias(LARGO).conductor(LARGO).build());
        Operacion op = operacionRepository.saveAndFlush(Operacion.builder()
                .tarjetaResumen(resumen).factura(factura)
                .referencia(LARGO).conceptoOriginal(LARGO).establecimiento(LARGO).observaciones(LARGO)
                .fechaHora(LocalDateTime.of(2031, 7, 1, 10, 0))
                .importeTotal(new BigDecimal("55.95"))
                .build());
        facturaRepository.flush();
        tarjetaResumenRepository.flush();

        assertThat(op.getEstablecimiento()).hasSize(200);
        assertThat(op.getConceptoOriginal()).hasSize(200);
        assertThat(op.getReferencia()).hasSize(100);
        assertThat(op.getObservaciones()).hasSize(100);
        assertThat(resumen.getAlias()).hasSize(100);
        assertThat(resumen.getConductor()).hasSize(200);
        assertThat(factura.getNifCliente()).hasSize(20);
        assertThat(factura.getNombreCliente()).hasSize(200);
    }
}
