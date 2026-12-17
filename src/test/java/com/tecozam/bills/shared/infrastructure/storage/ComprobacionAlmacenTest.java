package com.tecozam.bills.shared.infrastructure.storage;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * S2 de odd/tasks/almacen-archivos-s3.md: al arrancar, el log dice si el almacen de
 * archivos se puede usar y si faltan archivos de los que la base de datos tiene
 * apuntados. Caso real: tras actualizar a la v1.0.24 el cliente no veia las fotos.
 */
class ComprobacionAlmacenTest {

    @TempDir Path almacen;

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final FileStorageService fileStorageService = new FileStorageService();
    private ListAppender<ILoggingEvent> log;
    private Logger logger;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(ComprobacionAlmacen.class);
        log = new ListAppender<>();
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(log);
    }

    private ComprobacionAlmacen comprobacion(Path ruta, List<String> rutasEnBd) {
        ReflectionTestUtils.setField(fileStorageService, "storagePath", ruta.toString());
        when(jdbc.queryForList(anyString(), eq(String.class))).thenReturn(rutasEnBd);
        return new ComprobacionAlmacen(fileStorageService, jdbc);
    }

    private List<String> mensajes(String nivel) {
        return log.list.stream().filter(e -> e.getLevel().toString().equals(nivel)).map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void almacenEscribibleYConTodosLosArchivos_soloAvisosInformativos() throws Exception {
        Path foto = Files.createDirectories(almacen.resolve("tickets/2026/12")).resolve("ticket_1_0.jpg");
        Files.writeString(foto, "x");

        comprobacion(almacen, List.of(foto.toString())).comprobar();

        assertThat(mensajes("ERROR")).isEmpty();
        assertThat(mensajes("INFO")).anySatisfy(m -> assertThat(m).contains("se puede escribir"))
                .anySatisfy(m -> assertThat(m).contains("los 1 archivos"));
    }

    @Test
    void faltanArchivosEnElAlmacen_errorConCuantosFaltanYQueRevisar() throws Exception {
        Path foto = Files.createDirectories(almacen.resolve("tickets/2026/12")).resolve("ticket_1_0.jpg");
        Files.writeString(foto, "x");
        String perdida = almacen.resolve("tickets/2026/11/ticket_2_0.jpg").toString();

        comprobacion(almacen, List.of(foto.toString(), perdida)).comprobar();

        assertThat(mensajes("ERROR")).singleElement().asString()
                .contains("faltan 1 de 2")
                .contains("/app/uploads");
    }

    @Test
    void noSePuedeEscribirEnElAlmacen_errorClaro() throws Exception {
        // Un archivo donde deberia estar la carpeta: no se puede crear ni escribir dentro.
        Path noEsCarpeta = Files.writeString(almacen.resolve("uploads"), "no soy una carpeta");

        comprobacion(noEsCarpeta, List.of()).comprobar();

        assertThat(mensajes("ERROR")).anySatisfy(m -> assertThat(m)
                .contains("no se puede escribir")
                .contains(noEsCarpeta.toString())
                .contains("no se guardarán"));
    }

    @Test
    void conS3QueNoResponde_elErrorHablaDelBucketYNoDelVolumen() throws Exception {
        // Verificador (B1): con S3 decia «revisad el volumen montado en /app/uploads».
        AlmacenS3 s3 = mock(AlmacenS3.class);
        when(s3.comprobar()).thenThrow(new java.io.IOException("The specified bucket does not exist"));
        when(s3.descripcion()).thenReturn("s3://no-existe");
        ReflectionTestUtils.setField(fileStorageService, "s3", s3);

        comprobacion(almacen, List.of()).comprobar();

        assertThat(mensajes("ERROR")).singleElement().asString()
                .contains("s3://no-existe")
                .contains("STORAGE_S3_")
                .doesNotContain("/app/uploads");
    }

    @Test
    void unaRutaRaraEnLaBd_noRompeElArranque() {
        comprobacion(almacen, List.of("ruta\u0000con-nulo")).comprobar();

        assertThat(mensajes("WARN")).anySatisfy(m -> assertThat(m).contains("No se pudo comprobar"));
    }

    @Test
    void sinBaseDeDatos_noRompeElArranque() {
        ReflectionTestUtils.setField(fileStorageService, "storagePath", almacen.toString());
        when(jdbc.queryForList(anyString(), eq(String.class))).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("sin conexion"));

        new ComprobacionAlmacen(fileStorageService, jdbc).comprobar();

        assertThat(mensajes("WARN")).anySatisfy(m -> assertThat(m).contains("No se pudo comprobar"));
    }
}
