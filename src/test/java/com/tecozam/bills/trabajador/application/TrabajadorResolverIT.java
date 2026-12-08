package com.tecozam.bills.trabajador.application;

import com.tecozam.bills.trabajador.domain.OrigenTrabajador;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Con DNI, el resolver enlazaba por nombre y apellidos sin mirar el DNI, y
 * tambien con trabajadores borrados: un operario nuevo que se llamase igual que
 * otro quedaba vinculado al Trabajador ajeno y veia sus tarjetas y su PIN
 * (auditoria 08/12/2026). @Transactional deshace los datos al terminar.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TrabajadorResolverIT {

    @Autowired private TrabajadorResolver resolver;
    @Autowired private TrabajadorRepository trabajadorRepository;

    @Test
    @DisplayName("mismo nombre y DNI distinto: crea otro trabajador, no reutiliza el ajeno")
    void mismoNombreConDniDistinto_creaOtro() {
        Trabajador existente = guardar("Juan", "Garcia Resolver IT", "11111111H");

        Trabajador resuelto = resolver.resolver("Juan", "Garcia Resolver IT", null, "22222222J", OrigenTrabajador.CAMPO);

        assertThat(resuelto.getId()).isNotEqualTo(existente.getId());
        assertThat(resuelto.getDniNie()).isEqualTo("22222222J");
    }

    @Test
    @DisplayName("mismo nombre y mismo DNI: reutiliza el trabajador (como antes)")
    void mismoNombreYMismoDni_reutiliza() {
        Trabajador existente = guardar("Juan", "Garcia Resolver IT", "11111111H");

        assertThat(resolver.resolver("juan", "garcia resolver it", null, "11111111h", OrigenTrabajador.CAMPO).getId())
                .isEqualTo(existente.getId());
    }

    @Test
    @DisplayName("mismo nombre y mismo DNI con otro formato (guion): reutiliza el trabajador")
    void mismoDniConOtroFormato_reutiliza() {
        Trabajador existente = guardar("Juan", "Formato Resolver IT", "12345678-A");
        assertThat(resolver.resolver("Juan", "Formato Resolver IT", null, "12345678a", OrigenTrabajador.CAMPO).getId())
                .isEqualTo(existente.getId());
    }

    @Test
    @DisplayName("mismo nombre y el existente sin DNI: reutiliza el trabajador (como antes)")
    void mismoNombreExistenteSinDni_reutiliza() {
        Trabajador existente = guardar("Luis", "Sin Dni Resolver IT", null);

        assertThat(resolver.resolver("Luis", "Sin Dni Resolver IT", null, "33333333P", OrigenTrabajador.CAMPO).getId())
                .isEqualTo(existente.getId());
        assertThat(resolver.resolver("Luis", "Sin Dni Resolver IT", null, null, OrigenTrabajador.CAMPO).getId())
                .isEqualTo(existente.getId());
    }

    @Test
    @DisplayName("un trabajador borrado no se reutiliza")
    void trabajadorBorrado_noSeReutiliza() {
        Trabajador borrado = guardar("Ana", "Borrada Resolver IT", null);
        borrado.softDelete();
        trabajadorRepository.save(borrado);

        assertThat(resolver.resolver("Ana", "Borrada Resolver IT", null, null, OrigenTrabajador.CAMPO).getId())
                .isNotEqualTo(borrado.getId());
    }

    private Trabajador guardar(String nombre, String apellidos, String dni) {
        return trabajadorRepository.save(Trabajador.builder()
                .nombre(nombre).apellidos(apellidos).dniNie(dni).build());
    }
}
