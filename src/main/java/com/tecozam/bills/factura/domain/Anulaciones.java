package com.tecozam.bills.factura.domain;

import com.tecozam.bills.shared.domain.enums.ConceptoUnificado;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Repsol incluye en la factura las anulaciones de un cargo: los mismos litros
 * con el importe en negativo, minutos despues del cargo (factura real
 * A260737025). Ni el cargo anulado ni su anulacion son un gasto real.
 */
public final class Anulaciones {

    private Anulaciones() {
    }

    /** Una anulacion llega minutos despues del cargo; mas alla de esto es otro cargo. */
    private static final long HORAS_MAX_CARGO_ANULACION = 24;

    /**
     * Empareja cada anulacion (importe negativo que no es un descuento) con el
     * cargo anterior mas cercano de la misma tarjeta, del mismo concepto, con el
     * mismo importe en positivo, los mismos litros (si vienen en los dos) y como
     * mucho {@value #HORAS_MAX_CARGO_ANULACION} h antes. Devuelve los dos
     * miembros de cada par. Un cargo bueno posterior a la anulacion no se
     * empareja; una anulacion sin cargo anterior (p. ej. de una factura previa)
     * tampoco.
     *
     * @param operaciones operaciones de UNA tarjeta (un TarjetaResumen)
     */
    public static Set<Operacion> emparejadas(Collection<Operacion> operaciones) {
        // Por identidad: Operacion es @Data y su equals/hashCode recorre las relaciones
        Set<Operacion> pares = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Operacion> ordenadas = operaciones.stream()
                .filter(o -> o.getImporteTotal() != null && o.getFechaHora() != null)
                // Desempate estable por id: el orden de la BD no esta garantizado
                .sorted(Comparator.comparing(Operacion::getFechaHora)
                        .thenComparing(Operacion::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        for (Operacion anulacion : ordenadas) {
            if (!esAnulacion(anulacion)) {
                continue;
            }
            ordenadas.stream()
                    .filter(cargo -> cargo != anulacion && !pares.contains(cargo)
                            && !cargo.getFechaHora().isAfter(anulacion.getFechaHora())
                            && !cargo.getFechaHora().isBefore(anulacion.getFechaHora().minusHours(HORAS_MAX_CARGO_ANULACION))
                            && anula(anulacion, cargo))
                    .reduce((anterior, siguiente) -> siguiente)
                    .ifPresent(cargo -> {
                        pares.add(cargo);
                        pares.add(anulacion);
                    });
        }
        return pares;
    }

    private static boolean esAnulacion(Operacion op) {
        return op.getImporteTotal().signum() < 0
                && !ConceptoUnificado.DESCUENTO.name().equals(op.getConceptoUnificado());
    }

    private static boolean anula(Operacion anulacion, Operacion cargo) {
        return cargo.getImporteTotal().compareTo(anulacion.getImporteTotal().negate()) == 0
                && java.util.Objects.equals(cargo.getConceptoUnificado(), anulacion.getConceptoUnificado())
                && mismosLitros(anulacion.getCantidad(), cargo.getCantidad());
    }

    // Solo se comparan si vienen en los dos (un parser puede no leerlos en una de
    // las filas), y en valor absoluto (o guardarlos en negativo en la anulacion)
    private static boolean mismosLitros(BigDecimal a, BigDecimal b) {
        return a == null || b == null || a.abs().compareTo(b.abs()) == 0;
    }
}
