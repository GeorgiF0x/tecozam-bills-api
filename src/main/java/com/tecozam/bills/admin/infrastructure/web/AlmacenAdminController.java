package com.tecozam.bills.admin.infrastructure.web;

import com.tecozam.bills.admin.application.MigracionAlmacenService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/almacen")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Almacén de archivos", description = "Fotos de tickets y PDF de facturas (solo ADMIN)")
public class AlmacenAdminController {

    private final MigracionAlmacenService migracion;

    @PostMapping("/migrar-a-s3")
    @Operation(summary = "Pasar a S3 los archivos que siguen en disco",
            description = "Por defecto solo simula y cuenta (simular=true). Con simular=false sube cada archivo, cambia "
                    + "su ruta en la base de datos y no borra nada del disco; se puede repetir.")
    public MigracionAlmacenService.Resultado migrarAS3(@RequestParam(defaultValue = "true") boolean simular) {
        return migracion.migrarAS3(simular);
    }
}
