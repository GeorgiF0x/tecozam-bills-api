package com.tecozam.bills.vehiculo.application;

import com.tecozam.bills.vehiculo.dto.CreateMiVehiculoRequest;
import com.tecozam.bills.vehiculo.dto.VehiculoDTO;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * «No nos deja subir una matricula nueva» (03/12/2026): en una BD creada por
 * Flyway sigue la CHECK de tipo de V3 y el alta desde la PWA guarda «Sin
 * clasificar». En test el esquema lo crea Hibernate sin esa CHECK, asi que se
 * anade aqui (WITH NOCHECK, para no chocar con datos de desarrollo) y se
 * ejecuta V42 tal cual. @Transactional deshace la CHECK y los datos al terminar.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class VehiculoAltaCheckTipoIT {

    @Autowired private VehiculoService vehiculoService;
    @Autowired private EntityManager em;

    @BeforeEach
    void checkDeTipoComoEnFlyway() {
        em.createNativeQuery("IF OBJECT_ID('dbo.CK_vehiculos_tipo', 'C') IS NULL "
                + "ALTER TABLE [dbo].[vehiculos] WITH NOCHECK ADD CONSTRAINT [CK_vehiculos_tipo] "
                + "CHECK ([tipo] IN ('TURISMO', 'FURGONETA', 'CAMION', 'MAQUINARIA'))").executeUpdate();
    }

    private CreateMiVehiculoRequest altaDesdeLaPwa() {
        String matricula = "IT" + (System.nanoTime() % 1_000_000_000L);
        return new CreateMiVehiculoRequest(matricula, null, "VEHICULO", "Coche");
    }

    @Test
    @DisplayName("con la CHECK de tipo de V3 el alta desde la PWA falla (causa del 500)")
    void conLaCheckDeV3ElAltaFalla() {
        assertThatThrownBy(() -> vehiculoService.crearMiVehiculo(altaDesdeLaPwa()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("CK_vehiculos_tipo");
    }

    @Test
    @DisplayName("tras V42 el alta desde la PWA crea el vehiculo con tipo «Sin clasificar»")
    void conV42ElAltaFunciona() throws Exception {
        String v42 = new ClassPathResource("db/migration/V42__vehiculos_tipo_texto_libre.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        em.createNativeQuery(v42).executeUpdate();

        VehiculoDTO creado = vehiculoService.crearMiVehiculo(altaDesdeLaPwa());

        assertThat(creado.id()).isNotNull();
        assertThat(creado.tipo()).isEqualTo("Sin clasificar");
        assertThat(creado.creadoPorCampo()).isTrue();
    }
}
