package com.tecozam.bills.admin.application;

import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.shared.infrastructure.storage.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pasa a S3 las fotos de tickets y los PDF de facturas que siguen en disco (S4 de
 * odd/tasks/almacen-archivos-s3.md). Por defecto solo simula y cuenta. De verdad:
 * sube cada archivo, cambia su ruta en la base de datos solo si nadie la ha cambiado
 * entretanto, y no borra nada del disco. Sin transaccion: cada archivo queda hecho al
 * momento, y repetirla salta los que ya estan en S3.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MigracionAlmacenService {

    private static final int EJEMPLOS = 20;
    /** Con S3 caido cada archivo reintenta varias veces: tras tantos fallos seguidos se para. */
    private static final int FALLOS_SEGUIDOS_PARA_PARAR = 10;

    private final FileStorageService almacen;
    private final JdbcTemplate jdbc;

    record Fila(long id, String ruta) {}

    /** {@code detenida}: se paro tras {@value #FALLOS_SEGUIDOS_PARA_PARAR} fallos seguidos; se puede repetir. */
    public record Resultado(boolean simulado, int fotos, int facturas, int yaEnS3, int faltan, int errores,
                            boolean detenida, List<String> ejemplosQueFaltan, List<String> ejemplosDeErrores) {}

    public Resultado migrarAS3(boolean simular) {
        if (!almacen.s3Activo()) {
            throw new BusinessException("El almacén S3 no está activo: configurad STORAGE_TIPO=s3 y su bucket, "
                    + "reiniciad el backend y volved a intentarlo.");
        }
        Recuento r = new Recuento();
        int fotos = migrarTabla("ticket_lineas", "foto_url", simular, r);
        int facturas = migrarTabla("facturas", "ruta_pdf", simular, r);
        log.info("Migración a S3{}: {} fotos y {} facturas{}, {} ya en S3, {} faltan en el disco, {} errores{}",
                simular ? " (simulada)" : "", fotos, facturas, simular ? " por mover" : " movidas", r.yaEnS3, r.faltan,
                r.errores, r.detenida ? "; detenida tras " + FALLOS_SEGUIDOS_PARA_PARAR + " fallos seguidos" : "");
        return new Resultado(simular, fotos, facturas, r.yaEnS3, r.faltan, r.errores, r.detenida, r.queFaltan, r.deErrores);
    }

    /** Tabla y columna son constantes de esta clase, no vienen de fuera. */
    private int migrarTabla(String tabla, String columna, boolean simular, Recuento r) {
        List<Fila> filas = jdbc.query("SELECT id, " + columna + " FROM " + tabla + " WHERE " + columna + " IS NOT NULL",
                (rs, i) -> new Fila(rs.getLong(1), rs.getString(2)));
        int movidas = 0;
        for (Fila f : filas) {
            if (r.detenida) break;
            if (FileStorageService.esS3(f.ruta())) {
                r.yaEnS3++;
            } else if (!almacen.existe(f.ruta())) {
                r.faltan++;
                anotar(r.queFaltan, tabla + " " + f.id() + ": " + f.ruta());
            } else if (simular) {
                movidas++;
            } else {
                try {
                    // Las lineas de un ticket de varias fotos pueden compartir archivo: se sube una vez.
                    String nueva = r.subidas.containsKey(f.ruta()) ? r.subidas.get(f.ruta()) : almacen.copiarAS3(f.ruta());
                    r.subidas.put(f.ruta(), nueva);
                    r.fallosSeguidos = 0;
                    int cambiadas = jdbc.update("UPDATE " + tabla + " SET " + columna + " = ? WHERE id = ? AND "
                            + columna + " = ?", nueva, f.id(), f.ruta());
                    if (cambiadas == 1) {
                        movidas++;
                    } else {
                        // Alguien cambio o borro la fila mientras tanto: no se pisa, y el objeto subido queda sin usar.
                        r.errores++;
                        anotar(r.deErrores, tabla + " " + f.id() + ": la ruta cambió durante la migración, no se ha tocado");
                    }
                } catch (Exception e) {
                    r.errores++;
                    anotar(r.deErrores, tabla + " " + f.id() + ": " + e.getMessage());
                    log.warn("No se pudo pasar a S3 {} {} ({}): {}", tabla, f.id(), f.ruta(), e.getMessage());
                    r.detenida = ++r.fallosSeguidos >= FALLOS_SEGUIDOS_PARA_PARAR;
                }
            }
        }
        return movidas;
    }

    private static void anotar(List<String> ejemplos, String texto) {
        if (ejemplos.size() < EJEMPLOS) ejemplos.add(texto);
    }

    private static final class Recuento {
        int yaEnS3;
        int faltan;
        int errores;
        int fallosSeguidos;
        boolean detenida;
        final List<String> queFaltan = new ArrayList<>();
        final List<String> deErrores = new ArrayList<>();
        final Map<String, String> subidas = new HashMap<>();
    }
}
