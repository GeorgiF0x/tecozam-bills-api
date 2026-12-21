package com.tecozam.bills.ticket.application;

import com.tecozam.bills.ticket.domain.Ticket;
import com.tecozam.bills.ticket.domain.TicketLinea;
import com.tecozam.bills.ticket.dto.TicketDTO;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * S2 de odd/tasks/v1026-fotos-y-rendimiento.md: al listar tickets, el trabajador de cada uno
 * se pedía en una consulta aparte. Con la carga por lotes, las consultas no crecen con los
 * tickets y los datos son los mismos. @Transactional lo deshace.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TicketListadoIT {

    @Autowired private TicketService ticketService;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private TrabajadorRepository trabajadorRepository;
    @Autowired private EntityManager em;

    @Test
    void listar_noPideCadaTrabajadorPorSeparado() {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            Trabajador trabajador = trabajadorRepository.save(Trabajador.builder()
                    .nombre("Listado" + i).apellidos("V1026 Prueba").build());
            Ticket ticket = Ticket.builder().origen("MANUAL").estacion("E.S. LISTADO V1026").estadoCotejo("PENDIENTE")
                    .trabajador(trabajador).fechaHora(LocalDateTime.of(2034, 2, 1 + i, 10, 0))
                    .importeTotal(new BigDecimal("40.00")).build();
            ticket.getLineas().add(TicketLinea.builder().ticket(ticket).importeTotal(new BigDecimal("40.00")).build());
            ids.add(ticketRepository.save(ticket).getId());
        }
        em.flush();
        em.clear();

        Statistics estadisticas = em.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        estadisticas.setStatisticsEnabled(true);
        estadisticas.clear();
        List<TicketDTO> tickets = ticketService.findAll(null);
        long consultas = estadisticas.getPrepareStatementCount();
        estadisticas.setStatisticsEnabled(false);

        List<TicketDTO> nuestros = tickets.stream().filter(t -> ids.contains(t.id())).toList();
        assertThat(nuestros).hasSize(8);
        assertThat(nuestros).allSatisfy(t -> {
            assertThat(t.trabajadorNombre()).startsWith("Listado").endsWith("V1026 Prueba");
            assertThat(t.lineas()).hasSize(1);
        });
        assertThat(consultas).as("consultas al listar tickets").isLessThanOrEqualTo(5);
    }

    /** S5: «Que salgan primero los más recientes», con y sin filtro de estado. */
    @Test
    void listar_losMasRecientesPrimero() {
        Trabajador trabajador = trabajadorRepository.save(Trabajador.builder()
                .nombre("Orden").apellidos("V1026 Prueba").build());
        LocalDateTime base = LocalDateTime.of(2034, 3, 1, 10, 0);
        // Guardados en otro orden que el de sus fechas: el id no sirve para ordenar
        Long viejo = guardar(trabajador, base);
        Long nuevo = guardar(trabajador, base.plusDays(5));
        Long medio = guardar(trabajador, base.plusDays(2));
        em.flush();
        em.clear();

        List<Long> nuestros = List.of(viejo, nuevo, medio);
        assertThat(ticketService.findAll(null)).extracting(TicketDTO::id).filteredOn(nuestros::contains)
                .containsExactly(nuevo, medio, viejo);
        assertThat(ticketService.findAll("PENDIENTE")).extracting(TicketDTO::id).filteredOn(nuestros::contains)
                .containsExactly(nuevo, medio, viejo);
    }

    private Long guardar(Trabajador trabajador, LocalDateTime fechaHora) {
        Ticket ticket = Ticket.builder().origen("MANUAL").estacion("E.S. ORDEN V1026").estadoCotejo("PENDIENTE")
                .trabajador(trabajador).fechaHora(fechaHora).importeTotal(new BigDecimal("20.00")).build();
        return ticketRepository.save(ticket).getId();
    }
}
