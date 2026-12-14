package com.tecozam.bills.auth.application;

import com.tecozam.bills.auth.dto.CrearUsuarioCampoRequest;
import com.tecozam.bills.auth.dto.ImportUsuariosReportDTO;
import com.tecozam.bills.trabajador.domain.OrigenTrabajador;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Sondas del verificador de T10/T11 (S9 y S10, v1.0.24): avisos de la importacion y bloqueo de la ficha. */
@SpringBootTest
@ActiveProfiles("test")
class ImportUsuariosFichaParecidaProbeIT {

    @Autowired UsuarioImportService importService;
    @Autowired UsuarioCampoService campoService;
    @Autowired TrabajadorRepository fichas;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager tx;

    private static final List<String> APES = List.of("Imp Uno", "Imp Dos", "Imp", "ImpLibre", "ImpLock", "");

    @AfterEach
    void limpiar() {
        jdbc.update("DELETE FROM usuarios_campo WHERE username LIKE 'verif_t11_%'");
        jdbc.update("DELETE FROM trabajadores WHERE nombre IN ('Verifimp', 'Verifsin')");
    }

    private Trabajador ficha(String nombre, String apellidos) {
        return fichas.save(Trabajador.builder().nombre(nombre).apellidos(apellidos)
                .origen(OrigenTrabajador.IMPORTACION).activo(true).build());
    }

    private MockMultipartFile excel(String[][] filas) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet();
            Row header = sheet.createRow(0);
            String[] cab = {"Tipo", "Username", "Password", "Nombre", "Apellidos", "Email", "Dni", "Telefono", "Rol"};
            for (int i = 0; i < cab.length; i++) header.createCell(i).setCellValue(cab[i]);
            for (int r = 0; r < filas.length; r++) {
                Row row = sheet.createRow(r + 1);
                for (int i = 0; i < filas[r].length; i++) row.createCell(i).setCellValue(filas[r][i]);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return new MockMultipartFile("file", "u.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray());
        }
    }

    @Test
    void findByIdBloqueando_bloqueaAOtraTransaccion() throws Exception {
        Trabajador f = ficha("Verifimp", "ImpLock");
        CountDownLatch dentro = new CountDownLatch(1);
        CompletableFuture<Void> a = CompletableFuture.runAsync(() -> new TransactionTemplate(tx).executeWithoutResult(s -> {
            fichas.findByIdBloqueando(f.getId());
            dentro.countDown();
            try { Thread.sleep(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }));
        assertThat(dentro.await(20, TimeUnit.SECONDS)).isTrue();
        long t0 = System.nanoTime();
        new TransactionTemplate(tx).executeWithoutResult(s -> fichas.findByIdBloqueando(f.getId()));
        long ms = (System.nanoTime() - t0) / 1_000_000;
        // Una lectura normal no espera (UPDLOCK es compatible con S).
        CountDownLatch dentro2 = new CountDownLatch(1);
        CompletableFuture<Void> c = CompletableFuture.runAsync(() -> new TransactionTemplate(tx).executeWithoutResult(s -> {
            fichas.findByIdBloqueando(f.getId());
            dentro2.countDown();
            try { Thread.sleep(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }));
        a.get(20, TimeUnit.SECONDS);
        assertThat(dentro2.await(20, TimeUnit.SECONDS)).isTrue();
        long t1 = System.nanoTime();
        new TransactionTemplate(tx).executeWithoutResult(s -> fichas.findById(f.getId()));
        long msLectura = (System.nanoTime() - t1) / 1_000_000;
        c.get(20, TimeUnit.SECONDS);
        assertThat(ms).isGreaterThan(1500);
        assertThat(msLectura).isLessThan(1000);
    }

    @Test
    void avisoPlural_dosParecidas_yTextoExacto() throws Exception {
        ficha("Verifimp", "Imp Uno");
        ficha("Verifimp", "Imp Dos");
        ImportUsuariosReportDTO r = importService.importar(excel(new String[][]{
                {"CAMPO", "verif_t11_a", "Clave123x", "Verifimp", "Imp", "", "", "", ""}}));
        assertThat(r.avisos()).singleElement().asString()
                .startsWith("Usuario verif_t11_a: se ha creado una ficha de trabajador nueva para «Verifimp Imp», pero ya existen ")
                .contains("«Verifimp Imp Uno»").contains("«Verifimp Imp Dos»")
                .endsWith(". Si es la misma persona, fusiona las fichas en Datos maestros, Trabajadores.");
    }

    @Test
    void sinAviso_siReutilizaFichaLibreExacta_niConApellidosVacios() throws Exception {
        Trabajador libre = ficha("Verifimp", "ImpLibre");
        ficha("Verifimp", "ImpLibre Otro");
        ficha("Verifsin", "Algo");
        ImportUsuariosReportDTO r = importService.importar(excel(new String[][]{
                {"CAMPO", "verif_t11_b", "Clave123x", "Verifimp", "ImpLibre", "", "", "", ""},
                {"CAMPO", "verif_t11_c", "Clave123x", "Verifsin", "", "", "", "", ""}}));
        Long fichaB = jdbc.queryForObject("SELECT trabajador_id FROM usuarios_campo WHERE username='verif_t11_b'", Long.class);
        assertThat(fichaB).isEqualTo(libre.getId());
        assertThat(r.avisos()).isEmpty();
    }

    @Test
    void avisoCuandoLaExactaEstaOcupadaYHayParecidaLibre() throws Exception {
        Trabajador ocupada = ficha("Verifimp", "Imp Uno");
        campoService.crear(new CrearUsuarioCampoRequest("verif_t11_d", "Clave123x", "Verifimp", "Imp Uno", null, null, ocupada.getId()));
        ficha("Verifimp", "Imp Dos");
        ImportUsuariosReportDTO r = importService.importar(excel(new String[][]{
                {"CAMPO", "verif_t11_e", "Clave123x", "Verifimp", "Imp Uno", "", "", "", ""}}));
        Long fichaE = jdbc.queryForObject("SELECT trabajador_id FROM usuarios_campo WHERE username='verif_t11_e'", Long.class);
        assertThat(fichaE).isNotEqualTo(ocupada.getId());
        assertThat(r.avisos()).singleElement().asString().contains("pero ya existe «Verifimp Imp Dos». ");
    }
}
