package com.tecozam.bills.auth.application;

import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.dto.CrearUsuarioCampoRequest;
import com.tecozam.bills.auth.dto.UsuarioCampoDTO;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRegistro;
import com.tecozam.bills.trabajador.application.TrabajadorService;
import com.tecozam.bills.trabajador.domain.OrigenTrabajador;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Sondas del verificador de T10 (S10, v1.0.24): una ficha, un usuario de la App vigente. */
@SpringBootTest
@ActiveProfiles("test")
class FichaUnicaUsuarioCampoProbeIT {

    @Autowired UsuarioCampoService service;
    @Autowired UsuarioCampoRepository usuarios;
    @Autowired TrabajadorRepository fichas;
    @Autowired TrabajadorService trabajadorService;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager tx;

    private final List<String> nombres = new ArrayList<>();

    @AfterEach
    void limpiar() {
        for (String ape : nombres) {
            jdbc.update("DELETE FROM usuarios_campo WHERE apellidos = ?", ape);
            jdbc.update("DELETE FROM trabajadores WHERE apellidos = ?", ape);
        }
    }

    private Trabajador ficha(String apellidos, String dni) {
        if (!nombres.contains(apellidos)) nombres.add(apellidos);
        return fichas.save(Trabajador.builder().nombre("Verif").apellidos(apellidos).dniNie(dni)
                .origen(OrigenTrabajador.IMPORTACION).activo(true).build());
    }

    private CrearUsuarioCampoRequest alta(String user, String ape, String dni, Long fichaId) {
        if (!nombres.contains(ape)) nombres.add(ape);
        return new CrearUsuarioCampoRequest(user, "Verif12345", "Verif", ape, dni, null, fichaId);
    }

    private long usuariosEn(Long fichaId) {
        Long n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM usuarios_campo WHERE trabajador_id = ? AND eliminado_en IS NULL", Long.class, fichaId);
        return n == null ? 0 : n;
    }

    /** Otra transaccion bloquea la ficha (UPDLOCK) sin haber insertado aun, y da de alta A al cabo de 2 s. */
    private record Carrera(long msB, Object resultadoB) {}

    private Carrera carrera(Long fichaId, CrearUsuarioCampoRequest a, CrearUsuarioCampoRequest b) throws Exception {
        CountDownLatch bloqueada = new CountDownLatch(1);
        CompletableFuture<Object> altaA = CompletableFuture.supplyAsync(() -> new TransactionTemplate(tx).execute(s -> {
            jdbc.queryForObject("SELECT id FROM trabajadores WITH (UPDLOCK, HOLDLOCK, ROWLOCK) WHERE id = ?", Long.class, fichaId);
            bloqueada.countDown();
            try { Thread.sleep(2500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            try { return service.crear(a); } catch (RuntimeException e) { return e; }
        }));
        assertThat(bloqueada.await(20, TimeUnit.SECONDS)).isTrue();
        long t0 = System.nanoTime();
        Object rb;
        try { rb = service.crear(b); } catch (RuntimeException e) { rb = e; }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        altaA.get(30, TimeUnit.SECONDS);
        return new Carrera(ms, rb);
    }

    @Test
    void carreraFichaElegida_BEsperaAlBloqueoYRecibe409() throws Exception {
        Trabajador f = ficha("ProbeElegida", null);
        Carrera c = carrera(f.getId(), alta("verif_t10_a", "ProbeElegida", null, f.getId()),
                alta("verif_t10_b", "ProbeElegida", null, f.getId()));
        assertThat(c.msB()).as("B espera al bloqueo de la ficha").isGreaterThan(1500);
        assertThat(c.resultadoB()).isInstanceOf(com.tecozam.bills.shared.infrastructure.exception.DuplicateResourceException.class);
        assertThat(usuariosEn(f.getId())).isEqualTo(1);
    }

    @Test
    void carreraPorNombre_BEsperaYSeQuedaConOtraFicha() throws Exception {
        Trabajador f = ficha("ProbeNombre", null);
        Carrera c = carrera(f.getId(), alta("verif_t10_c", "ProbeNombre", null, null),
                alta("verif_t10_d", "ProbeNombre", null, null));
        Long fichaB = c.resultadoB() instanceof UsuarioCampoDTO d ? d.trabajadorId() : null;
        assertThat(c.msB()).as("B espera al bloqueo de la ficha").isGreaterThan(1500);
        assertThat(fichaB).isNotNull().isNotEqualTo(f.getId());
        assertThat(usuariosEn(f.getId())).isEqualTo(1);
    }

    @Test
    void activar_conFichaDelMismoNombreOcupada_creaOtra() {
        Trabajador f = ficha("ProbeActivar", null);
        service.crear(alta("verif_t10_e", "ProbeActivar", null, null));
        UsuarioCampo pendiente = usuarios.save(UsuarioCampo.builder().username("verif_t10_f").password("x")
                .nombre("Verif").apellidos("ProbeActivar").estadoRegistro(EstadoRegistro.PENDIENTE).activo(false).build());
        UsuarioCampoDTO activado = service.activar(pendiente.getId());
        assertThat(activado.trabajadorId()).isNotEqualTo(f.getId());
        assertThat(usuariosEn(f.getId())).isEqualTo(1);
    }

    @Test
    void dosFichasExactas_unaOcupadaYOtraLibre_usaLaLibre() {
        Trabajador ocupada = ficha("ProbeDos", null);
        service.crear(alta("verif_t10_g", "ProbeDos", null, ocupada.getId()));
        Trabajador libre = ficha("ProbeDos", null);
        var parecidas = trabajadorService.parecidos("Verif", "ProbeDos", null);
        UsuarioCampoDTO nuevo = service.crear(alta("verif_t10_h", "ProbeDos", null, null));
        assertThat(parecidas).as("reutilizara la libre: sin aviso").isEmpty();
        assertThat(nuevo.trabajadorId()).as("usa la ficha libre del mismo nombre").isEqualTo(libre.getId());
    }

    @Test
    void dosFichasExactas_libreConMismoDni_usaLaLibre() {
        Trabajador ocupada = ficha("ProbeDni", null);
        service.crear(alta("verif_t10_i", "ProbeDni", null, ocupada.getId()));
        Trabajador libre = ficha("ProbeDni", "11111111H");
        UsuarioCampoDTO nuevo = service.crear(alta("verif_t10_j", "ProbeDni", "11111111H", null));
        assertThat(nuevo.trabajadorId()).as("usa la ficha libre con su mismo DNI").isEqualTo(libre.getId());
    }
}
