package com.tecozam.bills.tarjeta.application;

import com.tecozam.bills.trabajador.domain.Trabajador;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CoincidenciaNombreTest {

    private static final Trabajador TIAGO = trabajador(1L, "TIAGO ANDRE", "GOUVEIA PEREIRA");
    private static final Trabajador JOAO = trabajador(2L, "João Pedro", "Carvas Matela");
    private static final Trabajador SERGIO = trabajador(3L, "Sérgio Miguel", "Ribeiro da Silva");
    private static final List<Trabajador> ACTIVOS = List.of(TIAGO, JOAO, SERGIO);

    @Test
    @DisplayName("caso real: «TIAGO GOUVEIA» de la factura es «TIAGO ANDRE GOUVEIA PEREIRA»")
    void conductorDeLaFactura_conNombreIncompleto() {
        assertThat(CoincidenciaNombre.candidatos("TIAGO GOUVEIA", ACTIVOS)).containsExactly(TIAGO);
    }

    @Test
    @DisplayName("una inicial con punto («T.GOUVEIA») vale por el nombre")
    void inicialConPunto() {
        assertThat(CoincidenciaNombre.candidatos("T.GOUVEIA", ACTIVOS)).containsExactly(TIAGO);
    }

    @Test
    @DisplayName("sin tildes en la factura y con tildes en la ficha (João, Sérgio)")
    void tildes() {
        assertThat(CoincidenciaNombre.candidatos("JOAO CARVAS", ACTIVOS)).containsExactly(JOAO);
        assertThat(CoincidenciaNombre.candidatos("SERGIO RIBEIRO", ACTIVOS)).containsExactly(SERGIO);
    }

    @Test
    @DisplayName("las partículas portuguesas y castellanas sobran: «SERGIO SILVA» y «SERGIO DE SILVA»")
    void particulas() {
        assertThat(CoincidenciaNombre.candidatos("SERGIO SILVA", ACTIVOS)).containsExactly(SERGIO);
        assertThat(CoincidenciaNombre.candidatos("SERGIO DE SILVA", ACTIVOS)).containsExactly(SERGIO);
    }

    @Test
    @DisplayName("una palabra que el trabajador no tiene descarta al trabajador")
    void palabraQueNoEsta() {
        assertThat(CoincidenciaNombre.candidatos("TIAGO MARTINS", ACTIVOS)).isEmpty();
    }

    @Test
    @DisplayName("devuelve todos los que encajan: con dos, quien llama no sugiere")
    void variosCandidatos() {
        Trabajador otroTiago = trabajador(4L, "Tiago", "Gouveia Santos");
        assertThat(CoincidenciaNombre.candidatos("TIAGO GOUVEIA", List.of(TIAGO, otroTiago)))
                .containsExactlyInAnyOrder(TIAGO, otroTiago);
    }

    @Test
    @DisplayName("una matrícula (trae dígitos), un texto vacío o solo iniciales no son un nombre")
    void noEsUnNombre() {
        assertThat(CoincidenciaNombre.candidatos("1234-ABC", ACTIVOS)).isEmpty();
        assertThat(CoincidenciaNombre.candidatos(null, ACTIVOS)).isEmpty();
        assertThat(CoincidenciaNombre.candidatos("  ", ACTIVOS)).isEmpty();
        assertThat(CoincidenciaNombre.candidatos("T.G.", ACTIVOS)).isEmpty();
    }

    private static Trabajador trabajador(Long id, String nombre, String apellidos) {
        Trabajador t = Trabajador.builder().nombre(nombre).apellidos(apellidos).build();
        t.setId(id);
        return t;
    }
}
