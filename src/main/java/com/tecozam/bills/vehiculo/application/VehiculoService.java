package com.tecozam.bills.vehiculo.application;

import com.tecozam.bills.prestamo.infrastructure.persistence.PrestamoRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRecurso;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.shared.infrastructure.exception.DuplicateResourceException;
import com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException;
import com.tecozam.bills.tarjeta.domain.TarjetaAsignacion;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaAsignacionRepository;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import com.tecozam.bills.vehiculo.domain.CategoriaRecurso;
import com.tecozam.bills.vehiculo.domain.Vehiculo;
import com.tecozam.bills.vehiculo.dto.CreateMiVehiculoRequest;
import com.tecozam.bills.vehiculo.dto.CreateVehiculoRequest;
import com.tecozam.bills.vehiculo.dto.UpdateVehiculoRequest;
import com.tecozam.bills.vehiculo.dto.VehiculoArchivadoDTO;
import com.tecozam.bills.vehiculo.dto.VehiculoDTO;
import com.tecozam.bills.vehiculo.infrastructure.persistence.VehiculoRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class VehiculoService {

    private final VehiculoRepository vehiculoRepository;
    private final PrestamoRepository prestamoRepository;
    private final TarjetaAsignacionRepository tarjetaAsignacionRepository;
    private final TicketRepository ticketRepository;

    @Transactional(readOnly = true)
    public List<VehiculoDTO> findAll(boolean soloActivos, String categoriaStr) {
        List<Vehiculo> vehiculos;
        if (categoriaStr == null || categoriaStr.isBlank()) {
            vehiculos = soloActivos
                    ? vehiculoRepository.findByActivoTrueAndEliminadoEnIsNull()
                    : vehiculoRepository.findByEliminadoEnIsNull();
        } else {
            CategoriaRecurso categoria = parseCategoria(categoriaStr);
            vehiculos = soloActivos
                    ? vehiculoRepository.findByCategoriaAndActivoTrueAndEliminadoEnIsNull(categoria)
                    : vehiculoRepository.findByCategoriaAndEliminadoEnIsNull(categoria);
        }
        return vehiculos.stream()
                .map(this::toDTO)
                .toList();
    }

    /**
     * Vehiculos borrados logicamente que todavia tienen un vinculo activo
     * (tarjeta asignada o prestamo sin devolver) para que el gestor pueda
     * localizarlos y revisar si hay que desvincularlos.
     */
    @Transactional(readOnly = true)
    public List<VehiculoArchivadoDTO> findArchivados() {
        return vehiculoRepository.findByEliminadoEnIsNotNull().stream()
                .map(this::toArchivadoDTO)
                .toList();
    }

    private VehiculoArchivadoDTO toArchivadoDTO(Vehiculo vehiculo) {
        List<String> vinculos = new ArrayList<>();
        for (TarjetaAsignacion asignacion : tarjetaAsignacionRepository.findActivasByVehiculoId(vehiculo.getId(), LocalDate.now())) {
            vinculos.add("Tarjeta asignada a " + asignacion.getTrabajador().getNombre());
        }
        for (var prestamo : prestamoRepository.findByVehiculoIdAndEstadoIn(vehiculo.getId(), List.of("ACTIVO", "VENCIDO"))) {
            vinculos.add("Préstamo activo de " + prestamo.getTrabajador().getNombre());
        }
        return new VehiculoArchivadoDTO(
                vehiculo.getId(),
                vehiculo.getMatricula(),
                vehiculo.getCodigoObra(),
                vehiculo.getTipo(),
                vehiculo.getDescripcion(),
                vehiculo.getEliminadoEn(),
                vinculos
        );
    }

    @Transactional(readOnly = true)
    public VehiculoDTO findById(Long id) {
        Vehiculo vehiculo = vehiculoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Vehiculo", id));
        return toDTO(vehiculo);
    }

    public VehiculoDTO create(CreateVehiculoRequest request) {
        CategoriaRecurso categoria = parseCategoria(request.categoria());

        if (categoria == CategoriaRecurso.VEHICULO) {
            if (request.matricula() == null || request.matricula().isBlank()) {
                throw new BusinessException("La matrícula es obligatoria para la categoría VEHICULO");
            }
            if (vehiculoRepository.existsByMatriculaAndEliminadoEnIsNull(request.matricula())) {
                throw new DuplicateResourceException("Vehiculo", "matricula", request.matricula());
            }
        } else {
            if (request.codigoObra() == null || request.codigoObra().isBlank()) {
                throw new BusinessException("El código de obra es obligatorio para la categoría INDUSTRIAL_MAQUINARIA");
            }
        }

        Vehiculo vehiculo = Vehiculo.builder()
                .matricula(request.matricula())
                .codigoObra(request.codigoObra())
                .categoria(categoria)
                .tipo(request.tipo())
                .descripcion(request.descripcion())
                .estado(EstadoRecurso.DISPONIBLE)
                .activo(true)
                .build();

        vehiculo = vehiculoRepository.save(vehiculo);
        log.info("Vehiculo creado: {} (id={})", vehiculo.getMatricula(), vehiculo.getId());

        return toDTO(vehiculo);
    }

    /**
     * Alta self-service desde la PWA de un vehiculo de sustitucion o una
     * maquinaria/recurso industrial subcontratado que no esta en la flota
     * registrada (p.ej. un vehiculo de alquiler, o maquinaria de un
     * subcontratista sin codigo de obra propio). Queda marcado con
     * creadoPorCampo=true para que el gestor lo revise despues (ver
     * marcarRevisado/eliminar).
     */
    public VehiculoDTO crearMiVehiculo(CreateMiVehiculoRequest request) {
        CategoriaRecurso categoria = parseCategoria(request.categoria());

        if (categoria == CategoriaRecurso.VEHICULO) {
            if (request.matricula() == null || request.matricula().isBlank()) {
                throw new BusinessException("La matrícula es obligatoria", "matricula");
            }
            // Misma normalizacion que la consulta: "1234 abc", "1234-ABC" y "1234ABC" son la misma matricula
            String matriculaNormalizada = request.matricula().replace(" ", "").replace("-", "").toUpperCase(Locale.ROOT);
            List<Vehiculo> registrados = vehiculoRepository.findActivosPorMatriculaNormalizada(matriculaNormalizada);
            if (!registrados.isEmpty()) {
                // El operario no puede asignarse un vehiculo de otro (p.ej. prestado): que sepa por que y a quien acudir
                Vehiculo existente = registrados.get(0);
                throw new DuplicateResourceException(
                        "La matrícula %s ya está registrada (estado: %s). Avisa a tu gestor para que te la asigne."
                                .formatted(existente.getMatricula(), existente.getEstado().getDescripcion()),
                        "matricula");
            }
        } else {
            if (request.codigoObra() == null || request.codigoObra().isBlank()) {
                throw new BusinessException("El código de obra es obligatorio", "codigoObra");
            }
            if (vehiculoRepository.existsByCodigoObraAndEliminadoEnIsNull(request.codigoObra())) {
                throw new DuplicateResourceException("Vehiculo", "codigoObra", request.codigoObra());
            }
        }

        Vehiculo vehiculo = Vehiculo.builder()
                .matricula(request.matricula())
                .codigoObra(request.codigoObra())
                .categoria(categoria)
                .tipo("Sin clasificar")
                .descripcion(request.descripcion())
                .estado(EstadoRecurso.DISPONIBLE)
                .activo(true)
                .creadoPorCampo(true)
                .build();

        vehiculo = vehiculoRepository.save(vehiculo);
        String identificador = categoria == CategoriaRecurso.VEHICULO ? vehiculo.getMatricula() : vehiculo.getCodigoObra();
        log.info("Vehiculo/maquinaria de sustitucion creado por operario: {} (id={})", identificador, vehiculo.getId());

        return toDTO(vehiculo);
    }

    /** El gestor confirma que un vehiculo autoregistrado por un operario queda incorporado a la flota. */
    public VehiculoDTO marcarRevisado(Long id) {
        Vehiculo vehiculo = vehiculoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Vehiculo", id));
        vehiculo.setCreadoPorCampo(false);
        vehiculo = vehiculoRepository.save(vehiculo);
        log.info("Vehiculo {} marcado como revisado", id);
        return toDTO(vehiculo);
    }

    public VehiculoDTO update(Long id, UpdateVehiculoRequest request) {
        Vehiculo vehiculo = vehiculoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Vehiculo", id));

        if (request.descripcion() != null) {
            vehiculo.setDescripcion(request.descripcion());
        }

        if (request.estado() != null && !request.estado().isBlank()) {
            EstadoRecurso nuevoEstado = parseEstado(request.estado());
            vehiculo.setEstado(nuevoEstado);
        }

        if (request.activo() != null) {
            vehiculo.setActivo(request.activo());
        }

        vehiculo = vehiculoRepository.save(vehiculo);
        log.info("Vehiculo actualizado: {} (id={})", vehiculo.getMatricula(), vehiculo.getId());

        return toDTO(vehiculo);
    }

    /**
     * Borrado logico (por defecto) o fisico (real=true) de un vehiculo. El
     * borrado real solo se permite si el vehiculo no tiene ningun historial
     * asociado (prestamos, asignaciones de tarjeta o tickets).
     */
    public void eliminar(Long id, boolean real) {
        Vehiculo vehiculo = vehiculoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Vehiculo", id));

        if (real) {
            eliminarFisicamente(vehiculo);
            log.info("Vehiculo {} eliminado (borrado fisico)", id);
        } else {
            vehiculo.softDelete();
            vehiculoRepository.save(vehiculo);
            log.info("Vehiculo {} eliminado (borrado logico)", id);
        }
    }

    public void eliminarMasivo(List<Long> ids, boolean real) {
        for (Long id : ids) {
            Vehiculo vehiculo = vehiculoRepository.findById(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Vehiculo", id));
            if (real) {
                eliminarFisicamente(vehiculo);
            } else {
                vehiculo.softDelete();
                vehiculoRepository.save(vehiculo);
            }
        }
        log.info("Vehiculos {} eliminados (borrado {} masivo)", ids, real ? "fisico" : "logico");
    }

    private void eliminarFisicamente(Vehiculo vehiculo) {
        if (tieneHistorial(vehiculo.getId())) {
            throw new BusinessException(
                    "No se puede eliminar permanentemente: este vehículo tiene historial asociado "
                            + "(préstamos, asignaciones de tarjeta o tickets). Usa el borrado lógico en su lugar.");
        }
        vehiculoRepository.delete(vehiculo);
    }

    private boolean tieneHistorial(Long vehiculoId) {
        return prestamoRepository.existsByVehiculoId(vehiculoId)
                || tarjetaAsignacionRepository.existsByVehiculoId(vehiculoId)
                || ticketRepository.existsByVehiculoId(vehiculoId);
    }

    public void cambiarEstado(Long id, String estadoStr) {
        EstadoRecurso nuevoEstado = parseEstado(estadoStr);

        Vehiculo vehiculo = vehiculoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Vehiculo", id));

        vehiculo.setEstado(nuevoEstado);
        vehiculoRepository.save(vehiculo);

        log.info("Estado del Vehiculo {} cambiado a {}", id, nuevoEstado.name());
    }

    private EstadoRecurso parseEstado(String estadoStr) {
        if (estadoStr == null) {
            throw new BusinessException("Falta el estado. Valores permitidos: DISPONIBLE, PRESTADO, BLOQUEADO, BAJA");
        }
        try {
            return EstadoRecurso.valueOf(estadoStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(
                    "Estado inválido: " + estadoStr + ". Valores permitidos: DISPONIBLE, PRESTADO, BLOQUEADO, BAJA");
        }
    }

    private CategoriaRecurso parseCategoria(String categoriaStr) {
        if (categoriaStr == null || categoriaStr.isBlank()) {
            return CategoriaRecurso.VEHICULO;
        }
        try {
            return CategoriaRecurso.valueOf(categoriaStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(
                    "Categoría inválida: " + categoriaStr + ". Valores permitidos: VEHICULO, INDUSTRIAL_MAQUINARIA");
        }
    }

    private VehiculoDTO toDTO(Vehiculo vehiculo) {
        return new VehiculoDTO(
                vehiculo.getId(),
                vehiculo.getMatricula(),
                vehiculo.getCodigoObra(),
                vehiculo.getCategoria() != null ? vehiculo.getCategoria().name() : null,
                vehiculo.getTipo(),
                vehiculo.getDescripcion(),
                vehiculo.getEstado().name(),
                vehiculo.isActivo(),
                vehiculo.isCreadoPorCampo(),
                vehiculo.getCreadoEn()
        );
    }
}
