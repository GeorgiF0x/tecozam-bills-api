package com.tecozam.bills.auth.application;

import com.tecozam.bills.auth.dto.CrearUsuarioCampoRequest;
import com.tecozam.bills.auth.dto.UsuarioCampoDTO;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.shared.infrastructure.exception.DuplicateResourceException;
import com.tecozam.bills.trabajador.domain.OrigenTrabajador;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * S10 de la v1.0.24: dos altas a la vez sobre la misma ficha. El alta A da de alta
 * al usuario y deja su transaccion abierta; el alta B tiene que esperar al bloqueo
 * de la ficha y, cuando A termina, ver su usuario: 409 si B eligio la ficha, o una
 * ficha nueva si la encontro por nombre. Nunca dos usuarios de la App en una ficha.
 */
@SpringBootTest
@ActiveProfiles("test")
class AltaUsuarioCampoConcurrenteIT {

    @Autowired private UsuarioCampoService service;
    @Autowired private UsuarioCampoRepository usuarioCampoRepository;
    @Autowired private TrabajadorRepository trabajadorRepository;
    @Autowired private PlatformTransactionManager txManager;

    private final List<Long> usuarios = new ArrayList<>();
    private final List<Long> fichas = new ArrayList<>();

    @AfterEach
    void limpiar() {
        usuarios.forEach(usuarioCampoRepository::deleteById);
        fichas.forEach(trabajadorRepository::deleteById);
    }

    private Trabajador ficha(String apellidos) {
        Trabajador t = trabajadorRepository.save(Trabajador.builder()
                .nombre("Concurrencia").apellidos(apellidos).origen(OrigenTrabajador.CAMPO).activo(true).build());
        fichas.add(t.getId());
        return t;
    }

    private CrearUsuarioCampoRequest alta(String username, String apellidos, Long trabajadorId) {
        return new CrearUsuarioCampoRequest(username, "Concurrencia123", "Concurrencia", apellidos, null, null, trabajadorId);
    }

    /** Ejecuta A en una transaccion que no termina hasta que B lleva un rato esperando; devuelve lo que obtuvo B. */
    private Object altaBMientrasAEstaAbierta(CrearUsuarioCampoRequest a, CrearUsuarioCampoRequest b) throws Exception {
        CountDownLatch aDentro = new CountDownLatch(1);
        CountDownLatch soltarA = new CountDownLatch(1);
        CompletableFuture<UsuarioCampoDTO> altaA = CompletableFuture.supplyAsync(() ->
                new TransactionTemplate(txManager).execute(tx -> {
                    UsuarioCampoDTO dto = service.crear(a);
                    aDentro.countDown();
                    try {
                        soltarA.await(20, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return dto;
                }));
        assertThat(aDentro.await(20, TimeUnit.SECONDS)).as("el alta A llega a dar de alta").isTrue();

        CompletableFuture<Object> altaB = CompletableFuture.supplyAsync(() -> {
            try {
                return service.crear(b);
            } catch (RuntimeException e) {
                return e;
            }
        });
        Thread.sleep(1500);
        assertThat(altaB.isDone()).as("B espera a que A suelte la ficha").isFalse();

        soltarA.countDown();
        usuarios.add(altaA.get(20, TimeUnit.SECONDS).id());
        Object resultadoB = altaB.get(20, TimeUnit.SECONDS);
        if (resultadoB instanceof UsuarioCampoDTO dto) {
            usuarios.add(dto.id());
            fichas.add(dto.trabajadorId());
        }
        return resultadoB;
    }

    private long usuariosEn(Long trabajadorId) {
        return usuarioCampoRepository.findAll().stream()
                .filter(u -> u.getTrabajador() != null && trabajadorId.equals(u.getTrabajador().getId()))
                .count();
    }

    @Test
    @DisplayName("dos altas a la vez eligiendo la misma ficha: la segunda espera y recibe 409")
    void mismaFichaElegida_laSegundaEsperaYRecibe409() throws Exception {
        Trabajador ficha = ficha("Elegida It");

        Object b = altaBMientrasAEstaAbierta(
                alta("concurrencia_it_a", "Elegida It", ficha.getId()),
                alta("concurrencia_it_b", "Elegida It", ficha.getId()));

        assertThat(b).isInstanceOf(DuplicateResourceException.class);
        assertThat(usuariosEn(ficha.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("dos altas a la vez con el mismo nombre: la segunda espera y se queda con una ficha nueva")
    void mismoNombre_laSegundaEsperaYTieneOtraFicha() throws Exception {
        Trabajador ficha = ficha("Nombre It");

        Object b = altaBMientrasAEstaAbierta(
                alta("concurrencia_it_c", "Nombre It", null),
                alta("concurrencia_it_d", "Nombre It", null));

        assertThat(b).isInstanceOf(UsuarioCampoDTO.class);
        assertThat(((UsuarioCampoDTO) b).trabajadorId()).isNotEqualTo(ficha.getId());
        assertThat(usuariosEn(ficha.getId())).isEqualTo(1);
    }
}
