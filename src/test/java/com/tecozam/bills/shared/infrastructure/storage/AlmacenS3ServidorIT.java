package com.tecozam.bills.shared.infrastructure.storage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.NoSuchFileException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * S3 de odd/tasks/almacen-archivos-s3.md contra un servidor S3 de verdad. Solo con
 * S3_TEST_ENDPOINT (y S3_TEST_BUCKET, que ya exista); por ejemplo, con S3Mock en local:
 * {@code docker run -d -p 9090:9090 -e COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS=tecozam-fotos adobe/s3mock}
 * y {@code S3_TEST_ENDPOINT=http://localhost:9090 S3_TEST_BUCKET=tecozam-fotos}.
 * Para Cloudflare R2: S3_TEST_REGION=auto. Sin S3_TEST_REGION se usa la región por defecto
 * de AlmacenS3, igual que en producción con STORAGE_S3_REGION vacía.
 */
@EnabledIfEnvironmentVariable(named = "S3_TEST_ENDPOINT", matches = ".+")
class AlmacenS3ServidorIT {

    private FileStorageService almacen;
    private AlmacenS3 s3;

    @BeforeEach
    void setUp() {
        s3 = new AlmacenS3(System.getenv("S3_TEST_BUCKET"), valor("S3_TEST_REGION", ""), System.getenv("S3_TEST_ENDPOINT"),
                valor("S3_TEST_ACCESS_KEY", "prueba"), valor("S3_TEST_SECRET_KEY", "prueba"), true);
        almacen = new FileStorageService();
        ReflectionTestUtils.setField(almacen, "storagePath", "no-se-usa");
        ReflectionTestUtils.setField(almacen, "s3", s3);
    }

    private static String valor(String variable, String porDefecto) {
        String v = System.getenv(variable);
        return v == null || v.isBlank() ? porDefecto : v;
    }

    @Test
    void comprobarEscritura_subeYBorraUnObjetoDePrueba() throws Exception {
        assertThat(almacen.comprobarEscritura()).isEqualTo("s3://" + System.getenv("S3_TEST_BUCKET"));
    }

    @Test
    void fotoDeTicket_seGuardaSeLeeYSeBorraEnElServidor() throws Exception {
        byte[] contenido = {(byte) 0xFF, (byte) 0xD8, 1, 2, 3};
        String ruta = almacen.saveTicketFoto(new MockMultipartFile("f", "f.jpg", "image/jpeg", contenido), 99L, 0);

        assertThat(ruta).startsWith("s3://" + System.getenv("S3_TEST_BUCKET") + "/tickets/");
        assertThat(almacen.existe(ruta)).isTrue();
        assertThat(almacen.leer(ruta)).containsExactly(contenido);

        s3.borrar(ruta);
        assertThat(almacen.existe(ruta)).isFalse();
        assertThatThrownBy(() -> almacen.leer(ruta)).isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void factura_seGuardaYSeBorraConBorrarFactura() throws Exception {
        String ruta = almacen.saveFactura(
                new MockMultipartFile("f", "factura.pdf", "application/pdf", "%PDF-1.4".getBytes()), "REPSOL", "FA-1");

        assertThat(ruta).contains("/facturas/repsol/");
        assertThat(almacen.existe(ruta)).isTrue();

        almacen.borrarFactura(ruta);
        assertThat(almacen.existe(ruta)).isFalse();
    }
}
