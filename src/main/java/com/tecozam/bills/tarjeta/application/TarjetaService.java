package com.tecozam.bills.tarjeta.application;

import com.tecozam.bills.auditoria.application.AuditoriaPinService;
import com.tecozam.bills.auditoria.domain.MetodoPinAcceso;
import com.tecozam.bills.auditoria.domain.ResultadoPinAcceso;
import com.tecozam.bills.auth.domain.Usuario;
import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioRepository;
import com.tecozam.bills.auditoria.infrastructure.persistence.PinAccesoEventoRepository;
import com.tecozam.bills.factura.infrastructure.persistence.TarjetaResumenRepository;
import com.tecozam.bills.prestamo.infrastructure.persistence.PrestamoRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.domain.enums.EstadoRecurso;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.shared.infrastructure.exception.DuplicateResourceException;
import com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.tarjeta.domain.TarjetaNumeroNormalizer;
import com.tecozam.bills.tarjeta.domain.TarjetaAsignacion;
import com.tecozam.bills.tarjeta.dto.AsignarTarjetaRequest;
import com.tecozam.bills.tarjeta.dto.CreateTarjetaRequest;
import com.tecozam.bills.tarjeta.dto.MiTarjetaDTO;
import com.tecozam.bills.tarjeta.dto.SugerenciaTrabajadorDTO;
import com.tecozam.bills.tarjeta.dto.TarjetaAsignacionDTO;
import com.tecozam.bills.tarjeta.dto.TarjetaDTO;
import com.tecozam.bills.tarjeta.dto.UpdateTarjetaRequest;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaAsignacionRepository;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import com.tecozam.bills.vehiculo.domain.Vehiculo;
import com.tecozam.bills.vehiculo.infrastructure.persistence.VehiculoRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class TarjetaService {

    private final TarjetaRepository tarjetaRepository;
    private final TarjetaAsignacionRepository tarjetaAsignacionRepository;
    private final ProveedorRepository proveedorRepository;
    private final TrabajadorRepository trabajadorRepository;
    private final VehiculoRepository vehiculoRepository;
    private final UsuarioRepository usuarioRepository;
    private final UsuarioCampoRepository usuarioCampoRepository;
    private final AuditoriaPinService auditoriaPinService;
    private final TicketRepository ticketRepository;
    private final TarjetaResumenRepository tarjetaResumenRepository;
    private final PrestamoRepository prestamoRepository;
    private final PinAccesoEventoRepository pinAccesoEventoRepository;

    @Transactional(readOnly = true)
    public List<TarjetaDTO> findAll(boolean soloActivas) {
        List<Tarjeta> tarjetas = soloActivas
                ? tarjetaRepository.findByActivaTrueAndEliminadoEnIsNull()
                : tarjetaRepository.findByEliminadoEnIsNull();
        List<Trabajador> activos = trabajadoresParaSugerir(tarjetas);
        return tarjetas.stream()
                .map(t -> toDTO(t, activos))
                .toList();
    }

    /**
     * Tarjetas creadas al importar una factura que nadie ha revisado ni asignado,
     * con el trabajador sugerido: el aviso de la web (v1.0.24).
     */
    @Transactional(readOnly = true)
    public List<TarjetaDTO> findNuevas() {
        List<Tarjeta> nuevas = tarjetaRepository.findByCreadaDesdeFacturaTrueAndEliminadoEnIsNull();
        List<Trabajador> activos = trabajadoresParaSugerir(nuevas);
        return nuevas.stream().map(t -> toDTO(t, activos)).toList();
    }

    /** Alguien ha revisado la tarjeta nueva: deja de avisar. Lo que traia la factura se conserva. */
    public TarjetaDTO marcarRevisada(Long id) {
        Tarjeta tarjeta = tarjetaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Tarjeta", id));
        tarjeta.setCreadaDesdeFactura(false);
        tarjeta = tarjetaRepository.save(tarjeta);
        log.info("Tarjeta nueva {} marcada como revisada (id={})", tarjeta.getNumeroTarjeta(), id);
        return toDTO(tarjeta);
    }

    @Transactional(readOnly = true)
    public TarjetaDTO findById(Long id) {
        Tarjeta tarjeta = tarjetaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Tarjeta", id));
        return toDTO(tarjeta);
    }

    public TarjetaDTO create(CreateTarjetaRequest request) {
        Proveedor proveedor = proveedorRepository.findById(request.proveedorId())
                .orElseThrow(() -> new ResourceNotFoundException("Proveedor", request.proveedorId()));

        String numero = TarjetaNumeroNormalizer.canonicalSiSeConoce(request.numeroTarjeta(), proveedor.getCodigo());
        if (tarjetaRepository.existsByNumeroTarjeta(numero)) {
            throw new DuplicateResourceException("Tarjeta", "numeroTarjeta", numero);
        }

        Tarjeta tarjeta = Tarjeta.builder()
                .numeroTarjeta(numero)
                .alias(request.alias())
                .proveedor(proveedor)
                .estado(EstadoRecurso.DISPONIBLE)
                .activa(true)
                .build();

        tarjeta = tarjetaRepository.save(tarjeta);
        log.info("Tarjeta creada: {} (id={})", tarjeta.getNumeroTarjeta(), tarjeta.getId());

        return toDTO(tarjeta);
    }

    /**
     * Edita una tarjeta existente. Permite corregir el numero de tarjeta (p.ej.
     * un digito mal leido al importar el Excel), pero cambiarlo NO reprocesa
     * retroactivamente el cotejo de tickets/operaciones ya vinculados con el
     * numero anterior — mismo principio que con los parsers de factura.
     */
    public TarjetaDTO update(Long id, UpdateTarjetaRequest request) {
        Tarjeta tarjeta = tarjetaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Tarjeta", id));

        Proveedor proveedor = proveedorRepository.findById(request.proveedorId())
                .orElseThrow(() -> new ResourceNotFoundException("Proveedor", request.proveedorId()));

        String numero = TarjetaNumeroNormalizer.canonicalSiSeConoce(request.numeroTarjeta(), proveedor.getCodigo());
        if (!tarjeta.getNumeroTarjeta().equals(numero) && tarjetaRepository.existsByNumeroTarjeta(numero)) {
            throw new DuplicateResourceException("Tarjeta", "numeroTarjeta", numero);
        }

        tarjeta.setNumeroTarjeta(numero);
        tarjeta.setAlias(request.alias());
        tarjeta.setProveedor(proveedor);

        tarjeta = tarjetaRepository.save(tarjeta);
        log.info("Tarjeta {} actualizada (id={})", tarjeta.getNumeroTarjeta(), id);

        return toDTO(tarjeta);
    }

    /**
     * Borrado logico (por defecto) o fisico (real=true) de una tarjeta. Solo
     * ADMIN (verificado en el controller). El borrado real solo se permite si
     * la tarjeta no tiene ningun historial asociado (asignaciones, tickets,
     * resumenes de factura, prestamos o accesos a PIN); en caso contrario se
     * rechaza para no romper la trazabilidad de auditoria.
     */
    public void eliminar(Long id, boolean real) {
        Tarjeta tarjeta = tarjetaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Tarjeta", id));

        if (real) {
            eliminarFisicamente(tarjeta);
            log.info("Tarjeta {} eliminada (borrado fisico)", id);
        } else {
            tarjeta.softDelete();
            tarjetaRepository.save(tarjeta);
            log.info("Tarjeta {} eliminada (borrado logico)", id);
        }
    }

    /**
     * Borrado en masa (logico o real segun el parametro). Atomico: si algun id
     * no existe o no puede borrarse de forma real, no se elimina ninguno
     * (se propaga la excepcion y la transaccion revierte).
     */
    public void eliminarMasivo(List<Long> ids, boolean real) {
        for (Long id : ids) {
            Tarjeta tarjeta = tarjetaRepository.findById(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Tarjeta", id));
            if (real) {
                eliminarFisicamente(tarjeta);
            } else {
                tarjeta.softDelete();
                tarjetaRepository.save(tarjeta);
            }
        }
        log.info("Tarjetas {} eliminadas (borrado {} masivo)", ids, real ? "fisico" : "logico");
    }

    private void eliminarFisicamente(Tarjeta tarjeta) {
        if (tieneHistorial(tarjeta.getId())) {
            throw new BusinessException(
                    "No se puede eliminar permanentemente: esta tarjeta tiene historial asociado "
                            + "(asignaciones, tickets, facturas o prestamos). Usa el borrado logico en su lugar.");
        }
        tarjetaRepository.delete(tarjeta);
    }

    private boolean tieneHistorial(Long tarjetaId) {
        return tarjetaAsignacionRepository.existsByTarjetaId(tarjetaId)
                || ticketRepository.existsByTarjetaId(tarjetaId)
                || tarjetaResumenRepository.existsByTarjetaId(tarjetaId)
                || prestamoRepository.existsByTarjetaId(tarjetaId)
                || pinAccesoEventoRepository.existsByTarjetaId(tarjetaId);
    }

    public TarjetaDTO asignar(Long tarjetaId, AsignarTarjetaRequest request) {
        Tarjeta tarjeta = tarjetaRepository.findById(tarjetaId)
                .orElseThrow(() -> new ResourceNotFoundException("Tarjeta", tarjetaId));

        // Cierra asignación activa anterior si existe. Se cierra con fecha de
        // ayer (no hoy): la consulta "activa" es inclusiva (fechaHasta >= hoy),
        // asi que cerrar con la fecha de hoy dejaria la asignacion anterior
        // contando como activa durante el resto del dia.
        tarjetaAsignacionRepository.findActivaByTarjetaId(tarjetaId, LocalDate.now())
                .ifPresent(asignacion -> {
                    asignacion.setFechaHasta(LocalDate.now().minusDays(1));
                    tarjetaAsignacionRepository.save(asignacion);
                });

        Trabajador trabajador = trabajadorRepository.findById(request.trabajadorId())
                .orElseThrow(() -> new ResourceNotFoundException("Trabajador", request.trabajadorId()));

        Vehiculo vehiculo = null;
        if (request.vehiculoId() != null) {
            vehiculo = vehiculoRepository.findById(request.vehiculoId())
                    .orElseThrow(() -> new ResourceNotFoundException("Vehiculo", request.vehiculoId()));
        }

        TarjetaAsignacion nuevaAsignacion = TarjetaAsignacion.builder()
                .tarjeta(tarjeta)
                .trabajador(trabajador)
                .vehiculo(vehiculo)
                .fechaDesde(request.fechaDesde())
                .fechaHasta(request.fechaHasta())
                .build();

        tarjetaAsignacionRepository.save(nuevaAsignacion);

        tarjeta.setEstado(EstadoRecurso.PRESTADO);
        // Asignarla es revisarla: si era una tarjeta nueva de una factura, deja de avisar
        tarjeta.setCreadaDesdeFactura(false);
        tarjeta = tarjetaRepository.save(tarjeta);

        log.info("Tarjeta {} asignada al trabajador {} (id={})", tarjeta.getNumeroTarjeta(),
                trabajador.getNombre(), tarjetaId);

        return toDTO(tarjeta);
    }

    public TarjetaDTO devolver(Long tarjetaId) {
        Tarjeta tarjeta = tarjetaRepository.findById(tarjetaId)
                .orElseThrow(() -> new ResourceNotFoundException("Tarjeta", tarjetaId));

        // Si la ocupa un prestamo, devolverla aqui la dejaba DISPONIBLE con el
        // prestamo aun ACTIVO y se podia volver a prestar (doble prestamo).
        if (prestamoRepository.existsByTarjetaIdAndEstadoIn(tarjetaId, List.of("ACTIVO", "VENCIDO"))) {
            throw new BusinessException("La tarjeta tiene un préstamo activo: devuélvela desde Préstamos");
        }

        // Cierra asignación activa (ver comentario en asignar() sobre por que
        // se usa ayer y no hoy).
        tarjetaAsignacionRepository.findActivaByTarjetaId(tarjetaId, LocalDate.now())
                .ifPresent(asignacion -> {
                    asignacion.setFechaHasta(LocalDate.now().minusDays(1));
                    tarjetaAsignacionRepository.save(asignacion);
                });

        if (tarjeta.getEstado() == EstadoRecurso.PRESTADO) {
            tarjeta.setEstado(EstadoRecurso.DISPONIBLE);
        }
        tarjeta = tarjetaRepository.save(tarjeta);

        log.info("Tarjeta {} devuelta (id={})", tarjeta.getNumeroTarjeta(), tarjetaId);

        return toDTO(tarjeta);
    }

    @Transactional(readOnly = true)
    public List<TarjetaAsignacionDTO> getHistorial(Long tarjetaId) {
        if (!tarjetaRepository.existsById(tarjetaId)) {
            throw new ResourceNotFoundException("Tarjeta", tarjetaId);
        }
        return tarjetaAsignacionRepository.findByTarjetaIdOrderByFechaDesdeDesc(tarjetaId)
                .stream()
                .map(this::toAsignacionDTO)
                .toList();
    }

    /**
     * Guarda o actualiza el PIN de una tarjeta.
     * Solo el conductor con asignación activa puede guardar su propio PIN.
     * ADMIN puede para cualquier tarjeta.
     */
    public void guardarPin(Long tarjetaId, String pin, String username, String ip, String userAgent) {
        Tarjeta tarjeta = tarjetaRepository.findById(tarjetaId)
                .orElseThrow(() -> new ResourceNotFoundException("Tarjeta", tarjetaId));

        Trabajador trabajador = resolveTrabajador(username);
        boolean esAdmin = isAdmin();

        if (!esAdmin) {
            if (trabajador == null) {
                throw new BusinessException("El usuario no tiene un trabajador asociado", "usuario");
            }
            tarjetaAsignacionRepository
                    .findActivaByTarjetaIdAndTrabajadorId(tarjetaId, trabajador.getId(), LocalDate.now())
                    .orElseThrow(() -> new BusinessException(
                            "No tienes asignación activa para esta tarjeta", "tarjetaId"));
        }

        tarjeta.setPinEncrypted(pin);
        tarjetaRepository.save(tarjeta);
        log.info("PIN guardado para tarjeta id={} por usuario={}", tarjetaId, username);

        // Auditoría: registramos solo cuando el caller es un usuario CAMPO (no admin).
        UsuarioCampo campo = usuarioCampoRepository.findByUsername(username).orElse(null);
        if (campo != null) {
            auditoriaPinService.registrar(campo.getId(), tarjetaId,
                    MetodoPinAcceso.PIN_GUARDADO, ResultadoPinAcceso.OK, ip, userAgent);
        }
    }

    /** Backwards-compat: invoca la versión con ip/UA vacíos. */
    public void guardarPin(Long tarjetaId, String pin, String username) {
        guardarPin(tarjetaId, pin, username, "", "");
    }

    /**
     * Devuelve las tarjetas con asignación activa del trabajador del usuario autenticado.
     * Busca el usuario en usuarios_campo primero, luego en usuarios legacy.
     */
    @Transactional(readOnly = true)
    public List<MiTarjetaDTO> findMisTarjetas(String username) {
        Trabajador trabajador = resolveTrabajador(username);
        if (trabajador == null) {
            log.warn("Usuario {} no tiene trabajador asociado, devolviendo lista vacía", username);
            return List.of();
        }

        List<TarjetaAsignacion> asignaciones =
                tarjetaAsignacionRepository.findActivasByTrabajadorId(trabajador.getId(), LocalDate.now());

        return asignaciones.stream()
                .map(this::toMiTarjetaDTO)
                .toList();
    }

    /**
     * Resuelve el trabajador del usuario actual.
     * Prioriza usuarios_campo (operarios) sobre usuarios legacy (admin/gestor).
     */
    private Trabajador resolveTrabajador(String username) {
        // Buscar primero en usuarios_campo (operarios)
        UsuarioCampo campo = usuarioCampoRepository.findByUsername(username).orElse(null);
        if (campo != null) {
            return campo.getTrabajador();
        }
        // Fallback a usuarios legacy
        Usuario legacy = usuarioRepository.findByUsername(username).orElse(null);
        return legacy != null ? legacy.getTrabajador() : null;
    }

    /**
     * Por el rol de la sesion, no por la tabla heredada {@code usuarios}: un
     * operario con el mismo username que un ADMIN heredado se saltaba la
     * comprobacion de asignacion y guardaba el PIN de una tarjeta ajena.
     */
    private boolean isAdmin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    private MiTarjetaDTO toMiTarjetaDTO(TarjetaAsignacion asignacion) {
        Tarjeta tarjeta = asignacion.getTarjeta();
        String numero = tarjeta.getNumeroTarjeta();
        String ultimos4 = numero.length() >= 4 ? numero.substring(numero.length() - 4) : numero;
        Vehiculo vehiculo = asignacion.getVehiculo();
        return new MiTarjetaDTO(
                tarjeta.getId(),
                ultimos4,
                tarjeta.getAlias(),
                tarjeta.getProveedor().getNombre(),
                null,
                null,
                tarjeta.getPinEncrypted() != null,
                vehiculo != null ? vehiculo.getId() : null,
                vehiculo != null ? vehiculo.getMatricula() : null
        );
    }

    private TarjetaDTO toDTO(Tarjeta tarjeta) {
        return toDTO(tarjeta, trabajadoresParaSugerir(List.of(tarjeta)));
    }

    /** Los trabajadores activos se cargan una vez por listado, y solo si alguna tarjeta esta marcada. */
    private List<Trabajador> trabajadoresParaSugerir(List<Tarjeta> tarjetas) {
        return tarjetas.stream().anyMatch(Tarjeta::isCreadaDesdeFactura)
                ? trabajadorRepository.findByActivoTrueAndEliminadoEnIsNull()
                : List.of();
    }

    /**
     * El trabajador mas probable de una tarjeta nueva, por lo que trae la factura:
     * el conductor, si no el alias como nombre («T.GOUVEIA») y si no el alias como
     * matricula de un vehiculo asignado. La primera pista que da algun candidato
     * decide; con varios, null: mejor no sugerir que sugerir mal.
     */
    private SugerenciaTrabajadorDTO sugerir(Tarjeta tarjeta, List<Trabajador> activos) {
        String conductor = tarjeta.getConductorFactura();
        String alias = tarjeta.getAliasFactura();
        List<Trabajador> candidatos = CoincidenciaNombre.candidatos(conductor, activos);
        String motivo = "Conductor en la factura: " + conductor;
        if (candidatos.isEmpty()) {
            candidatos = CoincidenciaNombre.candidatos(alias, activos);
            motivo = "Matrícula o alias en la factura: " + alias;
        }
        if (candidatos.isEmpty()) {
            candidatos = porMatricula(alias, activos);
            motivo = "Tiene asignado el vehículo de la factura: " + alias;
        }
        if (candidatos.size() != 1) {
            return null;
        }
        Trabajador trabajador = candidatos.get(0);
        // Su tarjeta activa del mismo proveedor, si es una sola: la que la nueva sustituye
        List<Tarjeta> delMismoProveedor = tarjetaAsignacionRepository
                .findActivasByTrabajadorId(trabajador.getId(), LocalDate.now()).stream()
                .map(TarjetaAsignacion::getTarjeta)
                .filter(t -> !t.getId().equals(tarjeta.getId())
                        && t.getProveedor().getId().equals(tarjeta.getProveedor().getId()))
                .toList();
        Tarjeta anterior = delMismoProveedor.size() == 1 ? delMismoProveedor.get(0) : null;
        return new SugerenciaTrabajadorDTO(
                trabajador.getId(),
                trabajador.getNombre() + " " + trabajador.getApellidos(),
                motivo,
                anterior != null ? anterior.getId() : null,
                anterior != null ? anterior.getNumeroTarjeta() : null);
    }

    /** Trabajadores activos con una asignacion activa que lleva el vehiculo de esa matricula. */
    private List<Trabajador> porMatricula(String matricula, List<Trabajador> activos) {
        if (matricula == null || !matricula.matches(".*\\d.*")) {
            return List.of();
        }
        // Misma normalizacion que la consulta: "1234 abc", "1234-ABC" y "1234ABC" son la misma matricula
        String normalizada = matricula.replace(" ", "").replace("-", "").toUpperCase(Locale.ROOT);
        Set<Long> conEseVehiculo = vehiculoRepository.findActivosPorMatriculaNormalizada(normalizada).stream()
                .flatMap(v -> tarjetaAsignacionRepository.findActivasByVehiculoId(v.getId(), LocalDate.now()).stream())
                .map(a -> a.getTrabajador().getId())
                .collect(Collectors.toSet());
        return activos.stream().filter(t -> conEseVehiculo.contains(t.getId())).toList();
    }

    private TarjetaDTO toDTO(Tarjeta tarjeta, List<Trabajador> activos) {
        TarjetaAsignacionDTO asignacionActual = tarjetaAsignacionRepository
                .findActivaByTarjetaId(tarjeta.getId(), LocalDate.now())
                .map(this::toAsignacionDTO)
                .orElse(null);

        return new TarjetaDTO(
                tarjeta.getId(),
                tarjeta.getNumeroTarjeta(),
                tarjeta.getAlias(),
                tarjeta.getProveedor().getId(),
                tarjeta.getProveedor().getNombre(),
                tarjeta.getEstado().name(),
                tarjeta.isActiva(),
                tarjeta.getCreadoEn(),
                asignacionActual,
                tarjeta.isCreadaDesdeFactura(),
                tarjeta.getAliasFactura(),
                tarjeta.getConductorFactura(),
                tarjeta.isCreadaDesdeFactura() ? sugerir(tarjeta, activos) : null
        );
    }

    private TarjetaAsignacionDTO toAsignacionDTO(TarjetaAsignacion asignacion) {
        return new TarjetaAsignacionDTO(
                asignacion.getId(),
                asignacion.getTarjeta().getId(),
                asignacion.getTrabajador().getId(),
                asignacion.getTrabajador().getNombre() + " " + asignacion.getTrabajador().getApellidos(),
                asignacion.getVehiculo() != null ? asignacion.getVehiculo().getId() : null,
                asignacion.getVehiculo() != null ? asignacion.getVehiculo().getMatricula() : null,
                asignacion.getFechaDesde(),
                asignacion.getFechaHasta()
        );
    }
}
