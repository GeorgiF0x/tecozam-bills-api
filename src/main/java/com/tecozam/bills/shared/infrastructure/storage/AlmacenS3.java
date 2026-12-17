package com.tecozam.bills.shared.infrastructure.storage;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.net.URI;
import java.nio.file.NoSuchFileException;
import java.util.UUID;

/**
 * Almacen de archivos en S3 o compatible (AWS, Cloudflare R2, MinIO...). Solo existe con
 * {@code app.storage.tipo=s3}; si no, todo va al disco como siempre. En la base de datos
 * queda {@code s3://bucket/clave}, y {@link FileStorageService} reparte por ese prefijo,
 * asi que las rutas de disco antiguas se siguen leyendo del disco.
 */
@Component
@ConditionalOnProperty(name = "app.storage.tipo", havingValue = "s3")
@Slf4j
public class AlmacenS3 {

    static final String PREFIJO = "s3://";

    private final S3Client cliente;
    private final String bucket;

    @Autowired
    public AlmacenS3(@Value("${app.storage.s3.bucket:}") String bucket,
                     @Value("${app.storage.s3.region:}") String region,
                     @Value("${app.storage.s3.endpoint:}") String endpoint,
                     @Value("${app.storage.s3.access-key:}") String accessKey,
                     @Value("${app.storage.s3.secret-key:}") String secretKey,
                     @Value("${app.storage.s3.path-style:false}") boolean pathStyle) {
        this(cliente(region, endpoint, accessKey, secretKey, pathStyle), bucket);
    }

    AlmacenS3(S3Client cliente, String bucket) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException("Con STORAGE_TIPO=s3 hace falta STORAGE_S3_BUCKET: "
                    + "el nombre del bucket donde guardar las fotos de los tickets y los PDF de las facturas.");
        }
        this.cliente = cliente;
        this.bucket = bucket.trim();
    }

    private static S3Client cliente(String region, String endpoint, String accessKey, String secretKey, boolean pathStyle) {
        AwsCredentialsProvider credenciales = accessKey == null || accessKey.isBlank()
                ? DefaultCredentialsProvider.builder().build()
                : StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey.trim(), secretKey));
        boolean compatible = endpoint != null && !endpoint.isBlank();
        var builder = S3Client.builder()
                .region(Region.of(region(region, endpoint)))
                .credentialsProvider(credenciales)
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(pathStyle)
                        // Cloudflare R2 rechaza la subida por trozos firmados (error de firma): su guia
                        // para el SDK Java v2 pide desactivarla. AWS no la necesita desactivada.
                        .chunkedEncodingEnabled(!compatible)
                        .build());
        if (compatible) {
            builder.endpointOverride(URI.create(endpoint.trim()))
                    // Las sumas de control nuevas por defecto (SDK >= 2.30) no las admiten todos los compatibles.
                    .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                    .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED);
        }
        return builder.build();
    }

    /**
     * Empty STORAGE_S3_REGION: "auto" for Cloudflare R2, which rejects any AWS region name,
     * and eu-south-2 (Madrid) otherwise. A region that is set is used as is.
     */
    static String region(String region, String endpoint) {
        if (region != null && !region.isBlank()) {
            return region.trim();
        }
        return endpoint != null && endpoint.contains(".r2.cloudflarestorage.com") ? "auto" : "eu-south-2";
    }

    static boolean esRuta(String ruta) {
        return ruta != null && ruta.startsWith(PREFIJO);
    }

    /** {@code s3://bucket}: para el log, sin credenciales. */
    String descripcion() {
        return PREFIJO + bucket;
    }

    public String guardar(String clave, byte[] datos, String contentType) {
        cliente.putObject(PutObjectRequest.builder().bucket(bucket).key(clave).contentType(contentType).build(),
                RequestBody.fromBytes(datos));
        return PREFIJO + bucket + "/" + clave;
    }

    public byte[] leer(String ruta) throws IOException {
        String[] bc = bucketYClave(ruta);
        try {
            return cliente.getObjectAsBytes(GetObjectRequest.builder().bucket(bc[0]).key(bc[1]).build()).asByteArray();
        } catch (NoSuchKeyException e) {
            throw new NoSuchFileException(ruta);
        } catch (SdkException e) {
            // Permisos, bucket o red: la web lo ve como foto no encontrada, asi que se deja rastro.
            log.warn("No se pudo leer {} de S3: {}", ruta, e.getMessage());
            throw new IOException("No se pudo leer " + ruta + ": " + e.getMessage(), e);
        }
    }

    public boolean existe(String ruta) {
        String[] bc = bucketYClave(ruta);
        try {
            cliente.headObject(HeadObjectRequest.builder().bucket(bc[0]).key(bc[1]).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) return false;
            throw e;
        }
    }

    /** Best-effort, como el borrado del disco: la fuente de verdad es la base de datos. */
    public void borrar(String ruta) {
        String[] bc = bucketYClave(ruta);
        try {
            cliente.deleteObject(DeleteObjectRequest.builder().bucket(bc[0]).key(bc[1]).build());
            log.info("Archivo borrado de S3: {}", ruta);
        } catch (SdkException e) {
            log.warn("No se pudo borrar {} de S3: {}", ruta, e.getMessage());
        }
    }

    /** Sube y borra un objeto de prueba: confirma el bucket, los permisos y las credenciales. */
    public String comprobar() throws IOException {
        String clave = ".comprobacion/" + UUID.randomUUID();
        try {
            cliente.putObject(PutObjectRequest.builder().bucket(bucket).key(clave).build(), RequestBody.fromString("ok"));
            cliente.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(clave).build());
            return descripcion();
        } catch (SdkException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static String[] bucketYClave(String ruta) {
        String resto = ruta.substring(PREFIJO.length());
        int barra = resto.indexOf('/');
        if (barra <= 0) throw new IllegalArgumentException("Ruta S3 no válida: " + ruta);
        return new String[]{resto.substring(0, barra), resto.substring(barra + 1)};
    }
}
