package com.tecozam.bills.trabajador.application;

import com.tecozam.bills.shared.util.NombreApellidosSplitter;
import com.tecozam.bills.trabajador.domain.OrigenTrabajador;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Punto único de resolución de Trabajadores (BILLS-10).
 *
 * <p>Toda vía que cree un Trabajador (importación de tarjetas, importación de
 * facturas, alta de usuario de oficina o de campo) debe pasar por aquí en lugar
 * de instanciar {@code Trabajador.builder()} directamente. La política de
 * deduplicación es:
 *
 * <ol>
 *   <li>Si la entrada tiene DNI/NIE no vacío y existe ya un Trabajador con el
 *       mismo nombre y apellidos y ese DNI/NIE (o sin DNI) → se reusa.</li>
 *   <li>Si no, si la entrada tiene email no vacío y existe ya un Trabajador con
 *       ese email → se reusa.</li>
 *   <li>Si no, se busca por (nombre, apellidos) case-insensitive → si existe se
 *       reusa. Nunca un Trabajador borrado ni uno con otro DNI.</li>
 *   <li>Si nada matchea, se crea un Trabajador nuevo con el {@code origen}
 *       pasado.</li>
 * </ol>
 *
 * <p>Cuando se reusa un Trabajador existente, NO se sobrescribe su {@code origen}
 * — la primera vía que registró a la persona se queda como su origen canónico.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TrabajadorResolver {

    private final TrabajadorRepository trabajadorRepository;

    /**
     * Resuelve (busca o crea) un Trabajador para una persona dada.
     *
     * @param nombre   nombre simple, sin apellidos
     * @param apellidos apellidos
     * @param email    correo (opcional, puede ser null/blank)
     * @param dniNie   DNI o NIE (opcional, puede ser null/blank)
     * @param origen   origen del registro si hay que crear uno nuevo
     * @return Trabajador persistido (puede ser ya existente o recién creado)
     */
    public Trabajador resolver(
            String nombre,
            String apellidos,
            String email,
            String dniNie,
            OrigenTrabajador origen) {

        return buscar(nombre, apellidos, email, dniNie)
                .orElseGet(() -> crearNuevo(nombre, apellidos, email, dniNie, origen));
    }

    /**
     * Crea una ficha sin buscar antes. El alta de la App la usa cuando la ficha
     * del mismo nombre ya tiene un usuario: compartirla le enseñaria al nuevo
     * operario las tarjetas y el PIN del otro.
     */
    public Trabajador crearNuevo(
            String nombre,
            String apellidos,
            String email,
            String dniNie,
            OrigenTrabajador origen) {
        Trabajador nuevo = Trabajador.builder()
                .nombre(safe(nombre))
                .apellidos(safe(apellidos))
                .email(email != null && !email.isBlank() ? email.trim() : null)
                .dniNie(dniNie != null && !dniNie.isBlank() ? dniNie.trim() : null)
                .activo(true)
                .origen(origen != null ? origen : OrigenTrabajador.IMPORTACION)
                .build();
        nuevo = trabajadorRepository.save(nuevo);
        log.info("Trabajador creado por TrabajadorResolver: {} {} (id={}, origen={})",
                nuevo.getNombre(), nuevo.getApellidos(), nuevo.getId(), nuevo.getOrigen());
        return nuevo;
    }

    /**
     * El Trabajador que {@link #resolver} reutilizaria, sin crear nada; vacio si
     * crearia uno nuevo. El import lo usa para contar la fila como existente o creada.
     */
    public Optional<Trabajador> buscar(String nombre, String apellidos, String email, String dniNie) {
        String dni = dniNie != null && !dniNie.isBlank() ? dniNie.trim() : null;
        if (dni != null) {
            Optional<Trabajador> match = porNombre(nombre, apellidos, dni);
            if (match.isPresent()) return match;
        }

        if (email != null && !email.isBlank()) {
            Optional<Trabajador> byEmail = trabajadorRepository.findByEmail(email.trim());
            if (byEmail.isPresent()) return byEmail;
        }

        return porNombre(nombre, apellidos, dni);
    }

    /**
     * Variante que recibe un "nombre completo" sin separar y lo divide via
     * {@link NombreApellidosSplitter}.
     */
    public Trabajador resolverDesdeNombreCompleto(
            String nombreCompleto, String email, String dniNie, OrigenTrabajador origen) {
        String[] partes = NombreApellidosSplitter.split(nombreCompleto);
        return resolver(partes[0], partes[1], email, dniNie, origen);
    }

    /**
     * Trabajador no borrado con el mismo nombre y apellidos. Si los dos tienen DNI
     * y no coincide, son personas distintas: antes se enlazaba al ajeno y el
     * operario nuevo veia sus tarjetas y su PIN. El DNI esta cifrado en BD
     * (AesEncryptorConverter), asi que se compara ya descifrado, en memoria.
     */
    private Optional<Trabajador> porNombre(String nombre, String apellidos, String dni) {
        return trabajadorRepository
                .findByNombreIgnoreCaseAndApellidosIgnoreCaseAndEliminadoEnIsNull(safe(nombre), safe(apellidos))
                .stream()
                .filter(t -> dniCompatible(dni, t.getDniNie()))
                .findFirst();
    }

    /**
     * Todas las fichas no borradas con el mismo nombre y apellidos y un DNI compatible:
     * primero las del mismo DNI, despues por id (orden estable para bloquearlas). El alta
     * de la App recorre la lista y se queda con la primera sin usuario.
     */
    public List<Trabajador> candidatosPorNombre(String nombre, String apellidos, String dniNie) {
        String dni = dniNie != null && !dniNie.isBlank() ? dniNie.trim() : null;
        return trabajadorRepository
                .findByNombreIgnoreCaseAndApellidosIgnoreCaseAndEliminadoEnIsNull(safe(nombre), safe(apellidos))
                .stream()
                .filter(t -> dniCompatible(dni, t.getDniNie()))
                .sorted(Comparator.comparing((Trabajador t) -> dni == null || t.getDniNie() == null || t.getDniNie().isBlank())
                        .thenComparing(Trabajador::getId))
                .toList();
    }

    /** Pueden ser la misma persona: el mismo DNI, o alguno de los dos sin DNI. */
    public static boolean dniCompatible(String a, String b) {
        return a == null || a.isBlank() || b == null || b.isBlank() || normalizarDni(a).equals(normalizarDni(b));
    }

    /** «12345678-A» y «12345678a» son el mismo DNI: sin separadores y en mayusculas. */
    private static String normalizarDni(String dni) {
        return dni.replaceAll("[^A-Za-z0-9]", "").toUpperCase();
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
