package com.tecozam.bills.tarjeta.application;

import com.tecozam.bills.trabajador.domain.Trabajador;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Trabajadores cuyo nombre encaja con el que trae una factura para una tarjeta
 * («TIAGO GOUVEIA» o «T.GOUVEIA» frente a «Tiago André Gouveia Pereira»). La
 * factura abrevia y quita palabras, asi que no se compara nombre con nombre:
 * cada palabra de la factura tiene que estar en el nombre completo del
 * trabajador, en cualquier orden, sin tildes ni mayusculas; una inicial suelta
 * vale por cualquier palabra que empiece por ella. Asi da igual como partiera
 * {@code NombreApellidosSplitter} los nombres compuestos.
 */
final class CoincidenciaNombre {

    /** «Ribeiro da Silva» puede venir como «RIBEIRO SILVA». */
    private static final Set<String> PARTICULAS = Set.of("DE", "DEL", "LA", "LAS", "LOS", "DA", "DO", "DAS", "DOS");

    private CoincidenciaNombre() { }

    /**
     * Todos los que encajan (quien llama decide que hacer con varios). Vacio si
     * el texto no parece un nombre: trae digitos (es una matricula) o solo iniciales.
     */
    static List<Trabajador> candidatos(String textoFactura, List<Trabajador> activos) {
        if (textoFactura == null || textoFactura.matches(".*\\d.*")) {
            return List.of();
        }
        List<String> buscadas = palabras(textoFactura);
        if (buscadas.stream().noneMatch(p -> p.length() > 1)) {
            return List.of();
        }
        return activos.stream()
                .filter(t -> encaja(buscadas, palabras(t.getNombre() + " " + t.getApellidos())))
                .toList();
    }

    private static boolean encaja(List<String> buscadas, List<String> delTrabajador) {
        return buscadas.stream().allMatch(b -> b.length() == 1
                ? delTrabajador.stream().anyMatch(p -> p.startsWith(b))
                : delTrabajador.contains(b));
    }

    // Tildes fuera igual que NombreApellidosSplitter y los lectores de Excel
    private static List<String> palabras(String texto) {
        String sinTildes = Normalizer.normalize(texto, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .toUpperCase(Locale.ROOT);
        return Arrays.stream(sinTildes.split("[^A-Z]+"))
                .filter(p -> !p.isEmpty() && !PARTICULAS.contains(p))
                .toList();
    }
}
