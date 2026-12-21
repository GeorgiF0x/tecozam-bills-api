package com.tecozam.bills.dashboard;

import com.tecozam.bills.dashboard.application.DashboardService;
import com.tecozam.bills.dashboard.dto.DashboardStatsDTO;
import com.tecozam.bills.ticket.domain.Ticket;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * S4 de odd/tasks/v1026-fotos-y-rendimiento.md: Reportes descargaba todos los tickets solo para
 * contarlos por estado de cotejo. Las estadísticas traen ese conteo, con los mismos tickets que
 * la lista (los no borrados), y el % de cotejados sigue saliendo igual. @Transactional lo deshace.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class DashboardStatsIT {

    @Autowired private DashboardService dashboardService;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private EntityManager em;

    @Test
    void cuentaLosTicketsActivosPorEstado_comoLaLista() {
        Map<String, Long> antes = dashboardService.getStats().ticketsPorEstadoCotejo();

        ticket("COTEJADO");
        ticket("COTEJADO");
        ticket("PENDIENTE");
        ticket("INCIDENCIA");
        Ticket borrado = ticket("COTEJADO");
        borrado.softDelete();
        em.flush();
        em.clear();

        DashboardStatsDTO stats = dashboardService.getStats();
        Map<String, Long> lista = ticketRepository.findAllActivos().stream()
                .collect(Collectors.groupingBy(Ticket::getEstadoCotejo, Collectors.counting()));
        assertThat(stats.ticketsPorEstadoCotejo()).isEqualTo(lista);
        assertThat(stats.ticketsPorEstadoCotejo().get("COTEJADO")).isEqualTo(antes.getOrDefault("COTEJADO", 0L) + 2);
        assertThat(stats.ticketsPorEstadoCotejo().get("PENDIENTE")).isEqualTo(antes.getOrDefault("PENDIENTE", 0L) + 1);
        assertThat(stats.ticketsPorEstadoCotejo().get("INCIDENCIA")).isEqualTo(antes.getOrDefault("INCIDENCIA", 0L) + 1);

        // El % de cotejados de siempre: cotejados activos sobre todos los tickets, borrados incluidos.
        double porcentaje = ticketRepository.findByEstadoCotejo("COTEJADO").size() * 100.0 / ticketRepository.count();
        assertThat(stats.porcentajeCotejado()).isEqualTo(porcentaje);
    }

    private Ticket ticket(String estado) {
        return ticketRepository.save(Ticket.builder().origen("OCR").estacion("E.S. DASHBOARD V1026")
                .importeTotal(new BigDecimal("10.00")).estadoCotejo(estado).build());
    }
}
