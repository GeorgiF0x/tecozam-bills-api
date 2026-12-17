package com.tecozam.bills.shared.infrastructure.storage;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Almacen de las fotos de los tickets y los PDF de las facturas. Por defecto, el disco
 * ({@code app.storage.path}); con {@code app.storage.tipo=s3}, los archivos nuevos van a
 * {@link AlmacenS3}. Lee y borra segun la ruta guardada en la base de datos, asi que las
 * rutas de disco y las {@code s3://} conviven.
 */
@Service
@Slf4j
public class FileStorageService {

    @Value("${app.storage.path:./storage}")
    private String storagePath;

    @Value("${app.storage.tipo:disco}")
    private String tipo;

    /** Solo existe con app.storage.tipo=s3. */
    @Autowired(required = false)
    private AlmacenS3 s3;

    /** Un STORAGE_TIPO mal escrito («aws», «minio») no puede acabar en disco sin que nadie lo note. */
    @PostConstruct
    void validarTipo() {
        String t = tipo == null ? "" : tipo.trim();
        if (!t.isEmpty() && !t.equalsIgnoreCase("disco") && !t.equalsIgnoreCase("s3")) {
            throw new IllegalStateException("STORAGE_TIPO vale «" + tipo + "»: tiene que ser «disco» (por defecto) o «s3».");
        }
    }

    public String saveFactura(MultipartFile file, String proveedor, String numFactura) throws IOException {
        LocalDate now = LocalDate.now();
        // Desde que la factura admite Excel ademas de PDF, la extension ya no
        // puede ser fija: el archivo guardado debe coincidir con su contenido real.
        String extension = extensionFromFilename(file.getOriginalFilename());
        String filename = UUID.randomUUID() + "_" + numFactura.replaceAll("[^a-zA-Z0-9]", "_") + extension;
        return guardar(file, filename, "Factura guardada: {}", "facturas", proveedor.toLowerCase(),
                String.valueOf(now.getYear()), String.format("%02d", now.getMonthValue()));
    }

    private String extensionFromFilename(String nombreOriginal) {
        if (nombreOriginal == null) return ".pdf";
        int puntoIdx = nombreOriginal.lastIndexOf('.');
        return puntoIdx >= 0 ? nombreOriginal.substring(puntoIdx).toLowerCase() : ".pdf";
    }

    /**
     * Guarda una foto de ticket (T3 de odd/tasks/ticket-multi-foto.md — antes
     * las fotos de ticket se descartaban tras el OCR). {@code indice} es el
     * índice de la foto dentro del conjunto subido para ese ticket, solo para
     * que el nombre de fichero sea legible.
     */
    public String saveTicketFoto(MultipartFile file, Long ticketId, int indice) throws IOException {
        LocalDate now = LocalDate.now();
        String filename = "ticket_" + ticketId + "_" + indice + "_" + UUID.randomUUID() + extensionFromMime(file.getContentType());
        return guardar(file, filename, "Foto de ticket guardada: {}", "tickets",
                String.valueOf(now.getYear()), String.format("%02d", now.getMonthValue()));
    }

    /** En S3, la clave reproduce las carpetas del disco: tickets/2026/12/..., facturas/repsol/2026/12/... */
    private String guardar(MultipartFile file, String filename, String mensaje, String... carpetas) throws IOException {
        if (s3 != null) {
            String ruta = s3.guardar(String.join("/", carpetas) + "/" + filename, file.getBytes(), file.getContentType());
            log.info(mensaje, ruta);
            return ruta;
        }
        Path dir = Paths.get(storagePath, carpetas);
        Files.createDirectories(dir);
        Path target = dir.resolve(filename);
        file.transferTo(target);
        log.info(mensaje, target);
        return target.toString();
    }

    private String extensionFromMime(String mimeType) {
        if (mimeType == null) return ".jpg";
        return switch (mimeType) {
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            default -> ".jpg";
        };
    }

    /**
     * Prueba a escribir y borrar un archivo en el almacen (en disco, crea la carpeta si
     * falta). Devuelve donde ha escrito; lanza IOException si no se puede.
     */
    public String comprobarEscritura() throws IOException {
        if (s3 != null) return s3.comprobar();
        Path dir = Paths.get(storagePath).toAbsolutePath().normalize();
        Files.createDirectories(dir);
        Files.delete(Files.createTempFile(dir, ".comprobacion-", ".tmp"));
        return dir.toString();
    }

    /** Los bytes del archivo que apunta la base de datos; IOException si no esta en el almacen. */
    public byte[] leer(String ruta) throws IOException {
        if (esS3(ruta)) return s3Para(ruta).leer(ruta);
        return Files.readAllBytes(Paths.get(ruta));
    }

    /** Donde guarda el almacen, para los mensajes del log. */
    public String rutaConfigurada() {
        return s3 != null ? s3.descripcion() : Paths.get(storagePath).toAbsolutePath().normalize().toString();
    }

    /** Si la ruta es de S3 ({@code s3://bucket/clave}) y no del disco. */
    public static boolean esS3(String ruta) {
        return AlmacenS3.esRuta(ruta);
    }

    /** Si el archivo que apunta la base de datos esta en el almacen. */
    public boolean existe(String ruta) {
        if (ruta == null || ruta.isBlank()) return false;
        if (esS3(ruta)) return s3 != null && s3.existe(ruta);
        return Files.isRegularFile(Paths.get(ruta));
    }

    /**
     * Borra el PDF de una factura (NEW-09). Es best-effort: si no existe o no se puede
     * borrar, se loggea como warn pero NO se lanza excepción — la fuente de verdad es la BD.
     */
    public void borrarFactura(String ruta) {
        if (ruta == null || ruta.isBlank()) return;
        if (esS3(ruta)) {
            if (s3 != null) s3.borrar(ruta);
            else log.warn("PDF de factura en S3 sin almacén S3 configurado, no se borra: {}", ruta);
            return;
        }
        try {
            Path path = Paths.get(ruta);
            boolean borrado = Files.deleteIfExists(path);
            if (borrado) {
                log.info("PDF de factura borrado: {}", path);
            } else {
                log.warn("PDF de factura no encontrado: {}", path);
            }
        } catch (IOException e) {
            log.warn("Error al borrar PDF '{}': {}", ruta, e.getMessage());
        }
    }

    /** Si los archivos nuevos van a S3 (app.storage.tipo=s3). */
    public boolean s3Activo() {
        return s3 != null;
    }

    /**
     * Sube a S3 un archivo del disco y devuelve su ruta {@code s3://}; el del disco no se
     * borra. La clave es la ruta relativa al almacén (tickets/2026/10/...), como los nuevos;
     * si estaba fuera del almacén, va a migrados/ con su nombre, que ya lleva un UUID.
     */
    public String copiarAS3(String rutaDisco) throws IOException {
        AlmacenS3 destino = s3Para(rutaDisco);
        Path archivo = Paths.get(rutaDisco).toAbsolutePath().normalize();
        Path raiz = Paths.get(storagePath).toAbsolutePath().normalize();
        String clave = archivo.startsWith(raiz)
                ? raiz.relativize(archivo).toString().replace('\\', '/')
                : "migrados/" + archivo.getFileName();
        return destino.guardar(clave, Files.readAllBytes(archivo), tipoDeContenido(clave));
    }

    private static String tipoDeContenido(String nombre) {
        String n = nombre.toLowerCase();
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (n.endsWith(".xls")) return "application/vnd.ms-excel";
        return "application/octet-stream";
    }

    private AlmacenS3 s3Para(String ruta) throws IOException {
        if (s3 == null) {
            throw new IOException("La ruta " + ruta + " está en S3, pero el almacén S3 no está configurado (STORAGE_TIPO=s3).");
        }
        return s3;
    }
}
