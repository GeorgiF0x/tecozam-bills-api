package com.tecozam.bills.shared.infrastructure.storage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.matches;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileStorageServiceTest {

    private FileStorageService service(Path tempDir) {
        FileStorageService s = new FileStorageService();
        ReflectionTestUtils.setField(s, "storagePath", tempDir.toString());
        return s;
    }

    @Test
    @DisplayName("saveFactura con un PDF guarda el archivo con extension .pdf")
    void saveFactura_pdf_guardaConExtensionPdf(@TempDir Path tempDir) throws IOException {
        MockMultipartFile pdf = new MockMultipartFile("facturaPdf", "factura.pdf", "application/pdf", "contenido".getBytes());

        String ruta = service(tempDir).saveFactura(pdf, "REPSOL", "FA-001");

        assertThat(ruta).endsWith(".pdf");
    }

    @Test
    @DisplayName("saveFactura con un Excel (.xlsx) guarda el archivo con extension .xlsx, no .pdf")
    void saveFactura_excel_guardaConExtensionXlsx(@TempDir Path tempDir) throws IOException {
        MockMultipartFile excel = new MockMultipartFile("facturaPdf", "factura.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "contenido".getBytes());

        String ruta = service(tempDir).saveFactura(excel, "REPSOL", "FA-002");

        assertThat(ruta).endsWith(".xlsx");
    }

    @Test
    @DisplayName("leer devuelve los bytes de lo que se guardo, con la ruta que devolvio el guardado")
    void leer_loQueSeGuardo(@TempDir Path tempDir) throws IOException {
        FileStorageService almacen = service(tempDir);
        MockMultipartFile foto = new MockMultipartFile("foto", "f.jpg", "image/jpeg", new byte[]{4, 5, 6});

        String ruta = almacen.saveTicketFoto(foto, 7L, 0);

        assertThat(almacen.leer(ruta)).containsExactly(4, 5, 6);
        assertThat(almacen.existe(ruta)).isTrue();
    }

    @Test
    @DisplayName("leer una ruta que ya no esta en el almacen lanza IOException (la web la ve como 404)")
    void leer_rutaAusente_lanzaIOException(@TempDir Path tempDir) {
        FileStorageService almacen = service(tempDir);
        String ausente = tempDir.resolve("tickets/2026/10/no-esta.jpg").toString();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> almacen.leer(ausente)).isInstanceOf(IOException.class);
        assertThat(almacen.existe(ausente)).isFalse();
    }

    // ─── S3 (odd/tasks/almacen-archivos-s3.md, S3) ───────────────────────────

    private FileStorageService conS3(Path tempDir, AlmacenS3 s3) {
        FileStorageService almacen = service(tempDir);
        ReflectionTestUtils.setField(almacen, "s3", s3);
        return almacen;
    }

    @Test
    @DisplayName("con S3 configurado, la foto nueva va a S3 con la misma estructura de carpetas y nada al disco")
    void conS3_laFotoNuevaVaAS3(@TempDir Path tempDir) throws IOException {
        AlmacenS3 s3 = mock(AlmacenS3.class);
        when(s3.guardar(startsWith("tickets/"), any(), eq("image/jpeg"))).thenReturn("s3://b/tickets/2026/12/x.jpg");
        MockMultipartFile foto = new MockMultipartFile("foto", "f.jpg", "image/jpeg", new byte[]{1});

        String ruta = conS3(tempDir, s3).saveTicketFoto(foto, 7L, 0);

        assertThat(ruta).isEqualTo("s3://b/tickets/2026/12/x.jpg");
        verify(s3).guardar(matches("tickets/\\d{4}/\\d{2}/ticket_7_0_.+\\.jpg"), eq(new byte[]{1}), eq("image/jpeg"));
        assertThat(Files.exists(tempDir.resolve("tickets"))).isFalse();
    }

    @Test
    @DisplayName("con S3 configurado, las rutas de disco que ya hay en la BD se siguen leyendo del disco")
    void conS3_lasRutasDeDiscoSeLeenDelDisco(@TempDir Path tempDir) throws IOException {
        AlmacenS3 s3 = mock(AlmacenS3.class);
        Path antigua = Files.writeString(tempDir.resolve("antigua.jpg"), "x");
        when(s3.leer("s3://b/tickets/nueva.jpg")).thenReturn(new byte[]{9});
        FileStorageService almacen = conS3(tempDir, s3);

        assertThat(almacen.leer(antigua.toString())).containsExactly('x');
        assertThat(almacen.leer("s3://b/tickets/nueva.jpg")).containsExactly(9);
    }

    @Test
    @DisplayName("una ruta s3:// sin S3 configurado da IOException que dice que falta configurarlo")
    void rutaS3SinS3Configurado_ioException(@TempDir Path tempDir) {
        assertThatThrownBy(() -> service(tempDir).leer("s3://b/tickets/x.jpg"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("STORAGE_TIPO=s3");
    }

    @Test
    @DisplayName("copiarAS3 sube un archivo del disco con la clave relativa al almacén y su tipo, y no lo borra del disco")
    void copiarAS3_claveRelativaYTipo(@TempDir Path tempDir) throws IOException {
        AlmacenS3 s3 = mock(AlmacenS3.class);
        Path foto = Files.createDirectories(tempDir.resolve("tickets/2026/10")).resolve("ticket_1_0.png");
        Files.write(foto, new byte[]{7});
        when(s3.guardar("tickets/2026/10/ticket_1_0.png", new byte[]{7}, "image/png")).thenReturn("s3://b/tickets/2026/10/ticket_1_0.png");

        assertThat(conS3(tempDir, s3).copiarAS3(foto.toString())).isEqualTo("s3://b/tickets/2026/10/ticket_1_0.png");
        assertThat(Files.exists(foto)).isTrue();
    }

    @Test
    @DisplayName("copiarAS3 de un archivo fuera del almacén lo deja bajo migrados/ con su nombre")
    void copiarAS3_fueraDelAlmacen(@TempDir Path tempDir) throws IOException {
        AlmacenS3 s3 = mock(AlmacenS3.class);
        Path fuera = Files.writeString(Files.createTempFile("factura-", ".pdf"), "%PDF");
        try {
            conS3(tempDir.resolve("uploads"), s3).copiarAS3(fuera.toString());
            verify(s3).guardar(eq("migrados/" + fuera.getFileName()), any(), eq("application/pdf"));
        } finally {
            Files.deleteIfExists(fuera);
        }
    }

    @Test
    @DisplayName("con S3 configurado, la factura nueva va a S3 bajo facturas/proveedor/año/mes")
    void conS3_laFacturaVaAS3(@TempDir Path tempDir) throws IOException {
        AlmacenS3 s3 = mock(AlmacenS3.class);
        when(s3.guardar(anyString(), any(), any())).thenReturn("s3://b/f.pdf");
        MockMultipartFile pdf = new MockMultipartFile("facturaPdf", "factura.pdf", "application/pdf", "c".getBytes());

        conS3(tempDir, s3).saveFactura(pdf, "REPSOL", "FA-001");

        verify(s3).guardar(matches("facturas/repsol/\\d{4}/\\d{2}/.+_FA_001\\.pdf"), any(), eq("application/pdf"));
    }
}
