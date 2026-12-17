package com.tecozam.bills.admin.application;

import com.tecozam.bills.admin.application.MigracionAlmacenService.Fila;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.shared.infrastructure.storage.FileStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** S4 de odd/tasks/almacen-archivos-s3.md: pasar a S3 lo que ya esta en disco. */
class MigracionAlmacenServiceTest {

    private static final String FOTO = "./uploads/tickets/2026/10/ticket_1_0.jpg";
    private static final String FOTO_PERDIDA = "./uploads/tickets/2026/10/ticket_3_0.jpg";
    private static final String FOTO_S3 = "s3://b/tickets/2026/12/ticket_2_0.jpg";
    private static final String PDF = "./uploads/facturas/repsol/2026/10/f_A1.pdf";

    private final FileStorageService almacen = mock(FileStorageService.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final MigracionAlmacenService migracion = new MigracionAlmacenService(almacen, jdbc);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(almacen.s3Activo()).thenReturn(true);
        when(jdbc.query(contains("FROM ticket_lineas"), any(RowMapper.class)))
                .thenReturn(List.of(new Fila(1L, FOTO), new Fila(2L, FOTO_S3), new Fila(3L, FOTO_PERDIDA)));
        when(jdbc.query(contains("FROM facturas"), any(RowMapper.class))).thenReturn(List.of(new Fila(9L, PDF)));
        when(almacen.existe(FOTO)).thenReturn(true);
        when(almacen.existe(FOTO_PERDIDA)).thenReturn(false);
        when(almacen.existe(PDF)).thenReturn(true);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
    }

    @Test
    void rutaCambiadaPorOtroDuranteLaMigracion_noCuentaComoMovida() throws Exception {
        // Verificador: el UPDATE condicionado no pisaba, pero se contaba como movida.
        when(almacen.copiarAS3(FOTO)).thenReturn("s3://b/tickets/2026/10/ticket_1_0.jpg");
        when(almacen.copiarAS3(PDF)).thenReturn("s3://b/f.pdf");
        when(jdbc.update(contains("ticket_lineas"), any(Object[].class))).thenReturn(0);

        var r = migracion.migrarAS3(false);

        assertThat(r.fotos()).isZero();
        assertThat(r.errores()).isEqualTo(1);
        assertThat(r.ejemplosDeErrores()).singleElement().asString().contains("ticket_lineas 1").contains("cambió");
        assertThat(r.facturas()).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void siS3DejaDeResponder_seParaTrasDiezFallosSeguidos() throws Exception {
        List<Fila> muchas = java.util.stream.LongStream.rangeClosed(1, 12)
                .mapToObj(i -> new Fila(i, "./uploads/tickets/2026/10/t_" + i + ".jpg")).toList();
        when(jdbc.query(contains("FROM ticket_lineas"), any(RowMapper.class))).thenReturn(muchas);
        when(almacen.existe(anyString())).thenReturn(true);
        when(almacen.copiarAS3(anyString())).thenThrow(new IOException("Connection refused"));

        var r = migracion.migrarAS3(false);

        assertThat(r.detenida()).isTrue();
        assertThat(r.errores()).isEqualTo(10);
        verify(almacen, org.mockito.Mockito.times(10)).copiarAS3(anyString());
    }

    @Test
    void sinS3Activo_noHaceNadaYDiceQueActivar() {
        when(almacen.s3Activo()).thenReturn(false);

        assertThatThrownBy(() -> migracion.migrarAS3(false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("STORAGE_TIPO=s3");
    }

    @Test
    void simulacion_cuentaPeroNoSubeNiCambiaNada() throws Exception {
        var r = migracion.migrarAS3(true);

        assertThat(r.simulado()).isTrue();
        assertThat(r.fotos()).isEqualTo(1);
        assertThat(r.facturas()).isEqualTo(1);
        assertThat(r.yaEnS3()).isEqualTo(1);
        assertThat(r.faltan()).isEqualTo(1);
        assertThat(r.ejemplosQueFaltan()).containsExactly("ticket_lineas " + 3 + ": " + FOTO_PERDIDA);
        verify(almacen, never()).copiarAS3(anyString());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void deVerdad_subeYCambiaLaRutaSoloSiNoHaCambiado() throws Exception {
        when(almacen.copiarAS3(FOTO)).thenReturn("s3://b/tickets/2026/10/ticket_1_0.jpg");
        when(almacen.copiarAS3(PDF)).thenReturn("s3://b/facturas/repsol/2026/10/f_A1.pdf");

        var r = migracion.migrarAS3(false);

        assertThat(r.simulado()).isFalse();
        assertThat(r.fotos()).isEqualTo(1);
        assertThat(r.facturas()).isEqualTo(1);
        verify(jdbc).update("UPDATE ticket_lineas SET foto_url = ? WHERE id = ? AND foto_url = ?",
                "s3://b/tickets/2026/10/ticket_1_0.jpg", 1L, FOTO);
        verify(jdbc).update("UPDATE facturas SET ruta_pdf = ? WHERE id = ? AND ruta_pdf = ?",
                "s3://b/facturas/repsol/2026/10/f_A1.pdf", 9L, PDF);
        verify(almacen, never()).copiarAS3(FOTO_S3);
        verify(almacen, never()).copiarAS3(FOTO_PERDIDA);
    }

    @Test
    @SuppressWarnings("unchecked")
    void lineasQueCompartenFoto_seSubeUnaVezYSeCambianTodas() throws Exception {
        when(jdbc.query(contains("FROM ticket_lineas"), any(RowMapper.class)))
                .thenReturn(List.of(new Fila(1L, FOTO), new Fila(4L, FOTO)));
        when(almacen.copiarAS3(FOTO)).thenReturn("s3://b/tickets/2026/10/ticket_1_0.jpg");
        when(almacen.copiarAS3(PDF)).thenReturn("s3://b/f.pdf");

        var r = migracion.migrarAS3(false);

        assertThat(r.fotos()).isEqualTo(2);
        verify(almacen, org.mockito.Mockito.times(1)).copiarAS3(FOTO);
        verify(jdbc).update("UPDATE ticket_lineas SET foto_url = ? WHERE id = ? AND foto_url = ?",
                "s3://b/tickets/2026/10/ticket_1_0.jpg", 4L, FOTO);
    }

    @Test
    void siUnArchivoNoSePuedeSubir_loCuentaComoErrorYSigueConLosDemas() throws Exception {
        when(almacen.copiarAS3(FOTO)).thenThrow(new IOException("S3 no responde"));
        when(almacen.copiarAS3(PDF)).thenReturn("s3://b/facturas/repsol/2026/10/f_A1.pdf");

        var r = migracion.migrarAS3(false);

        assertThat(r.errores()).isEqualTo(1);
        assertThat(r.ejemplosDeErrores()).singleElement().asString().contains("ticket_lineas 1").contains("S3 no responde");
        assertThat(r.fotos()).isZero();
        assertThat(r.facturas()).isEqualTo(1);
        verify(jdbc, never()).update(contains("ticket_lineas"), any(Object[].class));
    }
}
