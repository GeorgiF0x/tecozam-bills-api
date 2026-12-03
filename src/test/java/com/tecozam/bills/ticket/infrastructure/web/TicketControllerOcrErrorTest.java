package com.tecozam.bills.ticket.infrastructure.web;

import com.tecozam.bills.ticket.application.TicketService;
import com.tecozam.bills.ticket.dto.CreateTicketOcrValidadoRequest;
import com.tecozam.bills.ticket.dto.LineaOcrDTO;
import com.tecozam.bills.ticket.infrastructure.parser.LlmTicketParser;
import com.tecozam.bills.vehiculo.domain.CategoriaRecurso;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Un fallo inesperado al guardar un ticket por OCR no debe enseñar el SQL a la App (03/12/2026). */
class TicketControllerOcrErrorTest {

    private final TicketService ticketService = mock(TicketService.class);
    private final TicketController controller = new TicketController(ticketService, mock(LlmTicketParser.class));

    @Test
    @DisplayName("ocr-validado: un error inesperado devuelve 500 con un mensaje generico, sin el detalle tecnico")
    void ocrValidado_errorInesperado_noDevuelveElDetalle() {
        when(ticketService.createOcrValidado(anyString(), any(), anyList(), anyList()))
                .thenThrow(new RuntimeException("could not execute statement [insert into tickets (concepto) values (?)]"));
        var params = new CreateTicketOcrValidadoRequest(1L, null, CategoriaRecurso.VEHICULO, 2L, 1L, null, null,
                List.of(new LineaOcrDTO(0, "E.S. LOESSA I", LocalDateTime.of(2026, 11, 5, 19, 20), "DIESEL STAR",
                        null, null, null, null, null, new BigDecimal("59.48"))));
        MultipartFile[] imagenes = { new MockMultipartFile("imagenes", "t.png", "image/png", new byte[] {1}) };

        var respuesta = controller.ocrValidado(imagenes, params, new UsernamePasswordAuthenticationToken("campo1", null));

        assertThat(respuesta.getStatusCode().value()).isEqualTo(500);
        assertThat(respuesta.getBody()).isNotNull();
        assertThat(String.valueOf(respuesta.getBody().get("error")))
                .doesNotContain("insert into")
                .contains("No se pudo guardar el ticket");
    }
}
