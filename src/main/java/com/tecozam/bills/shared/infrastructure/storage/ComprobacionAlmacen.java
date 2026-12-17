package com.tecozam.bills.shared.infrastructure.storage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

/**
 * Al arrancar, deja en el log si el almacen de archivos (fotos de tickets y PDF de
 * facturas) se puede usar y si faltan archivos que la base de datos tiene apuntados.
 * Es lo que se mira al actualizar: tras la v1.0.24 el cliente no veia las fotos
 * porque no estaban en la carpeta del contenedor nuevo, y nada lo decia.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ComprobacionAlmacen {

    private static final String RUTAS_EN_BD = """
            SELECT foto_url FROM ticket_lineas WHERE foto_url IS NOT NULL
            UNION ALL
            SELECT ruta_pdf FROM facturas WHERE ruta_pdf IS NOT NULL""";

    private final FileStorageService fileStorageService;
    private final JdbcTemplate jdbc;

    @EventListener(ApplicationReadyEvent.class)
    public void alArrancar() {
        comprobar();
    }

    void comprobar() {
        try {
            log.info("Almacén de archivos: se puede escribir en {}", fileStorageService.comprobarEscritura());
        } catch (IOException | RuntimeException e) {
            log.error("Almacén de archivos: no se puede escribir en {} ({}). Las fotos de los tickets y los PDF de las "
                    + "facturas nuevos no se guardarán: {}.", fileStorageService.rutaConfigurada(), e.toString(),
                    fileStorageService.s3Activo()
                            ? "revisad el bucket, las credenciales y el endpoint (variables STORAGE_S3_*)"
                            : "revisad el volumen montado en /app/uploads y sus permisos");
        }
        try {
            List<String> rutas = jdbc.queryForList(RUTAS_EN_BD, String.class);
            // Las de S3 no se miran una a una: serían miles de peticiones al arrancar.
            List<String> enDisco = rutas.stream().filter(r -> !FileStorageService.esS3(r)).toList();
            if (enDisco.size() < rutas.size()) {
                log.info("Almacén de archivos: {} archivos están en S3", rutas.size() - enDisco.size());
            }
            long faltan = enDisco.stream().filter(r -> !fileStorageService.existe(r)).count();
            if (faltan == 0) {
                log.info("Almacén de archivos: están los {} archivos de disco que apunta la base de datos", enDisco.size());
            } else {
                log.error("Almacén de archivos: faltan {} de {} archivos de disco que apunta la base de datos (fotos de "
                        + "tickets y PDF de facturas). Si acabáis de actualizar, revisad que la copia de /app/uploads se "
                        + "haya devuelto al contenedor.", faltan, enDisco.size());
            }
        } catch (RuntimeException e) {
            // Base de datos caída o una ruta que no se puede ni interpretar: aviso, nunca tumbar el arranque.
            log.warn("No se pudo comprobar si faltan archivos en el almacén: {}", e.getMessage());
        }
    }
}
