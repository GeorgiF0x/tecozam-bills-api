package com.tecozam.bills.shared.infrastructure.storage;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.nio.file.NoSuchFileException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** S3 de odd/tasks/almacen-archivos-s3.md: el almacen S3, con el cliente de AWS simulado. */
class AlmacenS3Test {

    private final S3Client cliente = mock(S3Client.class);
    private final AlmacenS3 s3 = new AlmacenS3(cliente, "tecozam-fotos");

    @Test
    void guardar_subeAlBucketYDevuelveLaRutaS3() {
        String ruta = s3.guardar("tickets/2026/12/ticket_7_0.jpg", new byte[]{1, 2}, "image/jpeg");

        ArgumentCaptor<PutObjectRequest> peticion = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(cliente).putObject(peticion.capture(), any(RequestBody.class));
        assertThat(peticion.getValue().bucket()).isEqualTo("tecozam-fotos");
        assertThat(peticion.getValue().key()).isEqualTo("tickets/2026/12/ticket_7_0.jpg");
        assertThat(peticion.getValue().contentType()).isEqualTo("image/jpeg");
        assertThat(ruta).isEqualTo("s3://tecozam-fotos/tickets/2026/12/ticket_7_0.jpg");
    }

    @Test
    void leer_traeLosBytesDelBucketYLaClaveDeLaRuta() throws Exception {
        when(cliente.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), new byte[]{3, 4}));

        assertThat(s3.leer("s3://otro-bucket/tickets/2026/12/t.jpg")).containsExactly(3, 4);

        ArgumentCaptor<GetObjectRequest> peticion = ArgumentCaptor.forClass(GetObjectRequest.class);
        verify(cliente).getObjectAsBytes(peticion.capture());
        assertThat(peticion.getValue().bucket()).isEqualTo("otro-bucket");
        assertThat(peticion.getValue().key()).isEqualTo("tickets/2026/12/t.jpg");
    }

    @Test
    void leer_unaClaveQueNoEsta_NoSuchFileException() {
        when(cliente.getObjectAsBytes(any(GetObjectRequest.class))).thenThrow(NoSuchKeyException.builder().build());

        assertThatThrownBy(() -> s3.leer("s3://tecozam-fotos/tickets/no-esta.jpg")).isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void existe_falsoSiElBucketResponde404() {
        when(cliente.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(404).build());

        assertThat(s3.existe("s3://tecozam-fotos/tickets/no-esta.jpg")).isFalse();
    }

    @Test
    void borrar_borraLaClaveDeLaRuta() {
        s3.borrar("s3://tecozam-fotos/facturas/repsol/2026/12/f.pdf");

        ArgumentCaptor<DeleteObjectRequest> peticion = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(cliente).deleteObject(peticion.capture());
        assertThat(peticion.getValue().key()).isEqualTo("facturas/repsol/2026/12/f.pdf");
    }

    // ─── Configuracion (verificador B2 y R2) ─────────────────────────────────

    private final org.springframework.boot.test.context.runner.ApplicationContextRunner contexto =
            new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                    .withUserConfiguration(FileStorageService.class, AlmacenS3.class);

    @Test
    void tipoDesconocido_noArrancaYDiceLosValoresValidos() {
        contexto.withPropertyValues("app.storage.tipo=aws", "app.storage.s3.bucket=b").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).rootCause()
                    .hasMessageContaining("STORAGE_TIPO")
                    .hasMessageContaining("disco")
                    .hasMessageContaining("s3");
        });
    }

    @Test
    void tipoVacioODisco_vaADiscoSinS3() {
        contexto.run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean(AlmacenS3.class));
        contexto.withPropertyValues("app.storage.tipo=disco").run(ctx ->
                assertThat(ctx).hasNotFailed().doesNotHaveBean(AlmacenS3.class));
    }

    @Test
    void tipoS3EnMayusculas_activaS3() {
        contexto.withPropertyValues("app.storage.tipo=S3", "app.storage.s3.bucket=b",
                        "app.storage.s3.endpoint=http://localhost:9", "app.storage.s3.access-key=a", "app.storage.s3.secret-key=b")
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(AlmacenS3.class));
    }

    @Test
    void regionVacia_usaLaDePorDefectoEnVezDeNoArrancar() {
        contexto.withPropertyValues("app.storage.tipo=s3", "app.storage.s3.bucket=b", "app.storage.s3.region=",
                        "app.storage.s3.endpoint=http://localhost:9", "app.storage.s3.access-key=a", "app.storage.s3.secret-key=b")
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(AlmacenS3.class));
    }

    @Test
    void regionVacia_conCloudflareR2UsaAuto() {
        // R2 de verdad rechaza eu-south-2: «Must be one of: wnam, enam, weur, eeur, apac, oc, auto».
        assertThat(AlmacenS3.region("", "https://abc.eu.r2.cloudflarestorage.com")).isEqualTo("auto");
        assertThat(AlmacenS3.region(null, "https://abc.r2.cloudflarestorage.com/")).isEqualTo("auto");
    }

    @Test
    void regionVaciaSinR2_siguiendoMadrid_yUnaRegionIndicadaSeRespeta() {
        assertThat(AlmacenS3.region(" ", "")).isEqualTo("eu-south-2");
        assertThat(AlmacenS3.region("", "http://localhost:9000")).isEqualTo("eu-south-2");
        assertThat(AlmacenS3.region(" weur ", "https://abc.eu.r2.cloudflarestorage.com")).isEqualTo("weur");
        assertThat(AlmacenS3.region("eu-west-1", "")).isEqualTo("eu-west-1");
    }

    @Test
    void sinBucket_noArrancaYDiceQueVariableFalta() {
        assertThatThrownBy(() -> new AlmacenS3(cliente, " "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("STORAGE_S3_BUCKET");
    }
}
