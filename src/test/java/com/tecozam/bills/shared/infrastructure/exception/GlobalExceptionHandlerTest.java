package com.tecozam.bills.shared.infrastructure.exception;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private ListAppender<ILoggingEvent> logAppender;
    private Logger logger;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        logAppender = new ListAppender<>();
        logAppender.start();
        logger.addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logAppender);
    }

    @Test
    void handleGeneric_registraLaExcepcionOriginalEnElLog() {
        RuntimeException ex = new RuntimeException("fallo inesperado en un servicio interno");
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest("POST", "/api/facturas/importar"));

        var response = handler.handleGeneric(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(logAppender.list).hasSize(1);
        ILoggingEvent event = logAppender.list.get(0);
        assertThat(event.getLevel().toString()).isEqualTo("ERROR");
        assertThat(event.getThrowableProxy().getMessage()).isEqualTo("fallo inesperado en un servicio interno");
        assertThat(event.getFormattedMessage()).contains("/api/facturas/importar");
    }

    @Test
    void handleGeneric_violacionDeIntegridad_da409SinElSql() {
        var ex = new org.springframework.dao.DataIntegrityViolationException(
                "could not execute statement [The DELETE statement conflicted with the REFERENCE constraint "
                        + "\"FK_aud_reclasif_tarjetas_viat\"] [delete from viats where id=?]");
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest("DELETE", "/api/viats/7"));

        var response = handler.handleGeneric(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().message())
                .doesNotContainIgnoringCase("constraint")
                .doesNotContainIgnoringCase("delete")
                .doesNotContain("FK_");
    }

    // S8 de la revision del cliente: el navegador cierra la conexion mientras se le envia la
    // respuesta (cambia de pagina o recarga). No es un fallo del servidor: aviso, sin traza,
    // para que no salga como «Error no controlado» en el fichero de errores de las actualizaciones.
    @Test
    void handleGeneric_elNavegadorCierraLaConexion_esUnAvisoSinRespuesta() {
        var ex = new org.springframework.web.context.request.async.AsyncRequestNotUsableException(
                "ServletOutputStream failed to write: java.io.IOException: Connection reset by peer",
                new java.io.IOException("Connection reset by peer"));
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest("GET", "/api/operaciones"));

        var response = handler.handleGeneric(ex, request);

        assertThat(response).as("la conexion ya esta cerrada: no se escribe respuesta").isNull();
        assertThat(logAppender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel().toString()).isEqualTo("WARN");
            assertThat(event.getFormattedMessage())
                    .contains("/api/operaciones")
                    .contains("navegador cerró la conexión")
                    .doesNotContain("Error no controlado");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test
    void handleGeneric_clientAbortDeTomcat_tambienEsUnAviso() {
        var ex = new org.apache.catalina.connector.ClientAbortException(new java.io.IOException("Broken pipe"));
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest("GET", "/api/facturas"));

        var response = handler.handleGeneric(ex, request);

        assertThat(response).isNull();
        assertThat(logAppender.list).singleElement()
                .satisfies(event -> assertThat(event.getLevel().toString()).isEqualTo("WARN"));
    }
}
