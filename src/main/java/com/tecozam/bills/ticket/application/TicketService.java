package com.tecozam.bills.ticket.application;

import com.tecozam.bills.admin.application.ConfiguracionImportService;
import com.tecozam.bills.auth.domain.Usuario;
import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioRepository;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.infrastructure.persistence.OperacionRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException;
import com.tecozam.bills.shared.infrastructure.storage.FileStorageService;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.tarjeta.domain.TarjetaAsignacion;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaAsignacionRepository;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.ticket.domain.FamiliaProducto;
import com.tecozam.bills.ticket.domain.Ticket;
import com.tecozam.bills.ticket.domain.TicketLinea;
import com.tecozam.bills.ticket.domain.TipoGasto;
import com.tecozam.bills.shared.domain.enums.ConceptoUnificado;
import com.tecozam.bills.ticket.dto.ActualizarTicketPropioRequest;
import com.tecozam.bills.ticket.dto.CotejoResultDTO;
import com.tecozam.bills.ticket.dto.CreateTicketManualRequest;
import com.tecozam.bills.ticket.dto.CreateTicketOcrValidadoRequest;
import com.tecozam.bills.ticket.dto.LineaOcrDTO;
import com.tecozam.bills.ticket.dto.TicketDTO;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketLineaRepository;
import com.tecozam.bills.ticket.infrastructure.persistence.TicketRepository;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.trabajador.infrastructure.persistence.TrabajadorRepository;
import com.tecozam.bills.vehiculo.domain.CategoriaRecurso;
import com.tecozam.bills.vehiculo.domain.Vehiculo;
import com.tecozam.bills.vehiculo.infrastructure.persistence.VehiculoRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class TicketService {

    /** Las facturas son mensuales: pasado este umbral sin cotejar, es un problema real, no falta de factura. */
    private static final long DIAS_LIMITE_SIN_COTEJAR = 30;

    /** Ventana para detectar fotos repetidas de la misma compra (ver {@link #verificarNoEsDuplicado}). */
    private static final long DUPLICADO_VENTANA_MINUTOS = 5;

    private final TicketRepository ticketRepository;
    private final OperacionRepository operacionRepository;
    private final ProveedorRepository proveedorRepository;
    private final TrabajadorRepository trabajadorRepository;
    private final TarjetaRepository tarjetaRepository;
    private final TarjetaAsignacionRepository tarjetaAsignacionRepository;
    private final VehiculoRepository vehiculoRepository;
    private final UsuarioRepository usuarioRepository;
    private final com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository usuarioCampoRepository;
    private final FileStorageService fileStorageService;
    private final TicketLineaPlausibilidadValidator plausibilidadValidator;
    private final TicketLineaRepository ticketLineaRepository;
    private final ConfiguracionImportService configuracionImportService;

    // Los más recientes primero: sin orden, SQL Server los devolvía del más antiguo al más reciente
    private static final Comparator<Ticket> MAS_RECIENTES_PRIMERO = Comparator
            .comparing(Ticket::getFechaHora, Comparator.nullsLast(Comparator.<LocalDateTime>reverseOrder()))
            .thenComparing(Ticket::getId, Comparator.reverseOrder());

    @Transactional(readOnly = true)
    public List<TicketDTO> findAll(String estadoCotejo) {
        List<Ticket> tickets = estadoCotejo != null
                ? ticketRepository.findByEstadoCotejo(estadoCotejo)
                : ticketRepository.findAllActivos();
        return tickets.stream().sorted(MAS_RECIENTES_PRIMERO).map(this::toDTO).toList();
    }

    /**
     * Candidatos para "vincular a ticket" manual desde una operación: cualquier
     * ticket activo que todavia no tiene operacionCotejada, sea cual sea su
     * estadoCotejo (PENDIENTE, SIN_COINCIDENCIA, MULTIPLE o INCIDENCIA sin
     * vincular — por ejemplo escalado por {@link #escalarTicketsAntiguos()}).
     * Antes el picker solo pedia PENDIENTE, asi que un ticket ya escalado a
     * INCIDENCIA por llevar mas de un mes sin cotejar (el caso justo donde mas
     * falta hace poder vincularlo a mano) no aparecia nunca en el buscador.
     */
    @Transactional(readOnly = true)
    public List<TicketDTO> candidatosParaVincular() {
        return ticketRepository.findSinOperacionVinculada().stream().map(this::toDTO).toList();
    }

    /**
     * Borrado logico (no fisico): conserva el ticket para auditoria pero deja
     * de aparecer en los listados normales. Solo ADMIN (verificado en el
     * controller).
     */
    public void eliminar(Long id) {
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", id));
        ticket.softDelete();
        ticketRepository.save(ticket);
        log.info("Ticket {} eliminado (borrado logico)", id);
    }

    /**
     * Borrado logico en masa. Atomico: si algun id no existe, no se elimina
     * ninguno (se propaga ResourceNotFoundException y la transaccion revierte).
     */
    @Transactional
    public void eliminarMasivo(List<Long> ids) {
        for (Long id : ids) {
            Ticket ticket = ticketRepository.findById(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Ticket", id));
            ticket.softDelete();
            ticketRepository.save(ticket);
        }
        log.info("Tickets {} eliminados (borrado logico masivo)", ids);
    }

    @Transactional(readOnly = true)
    public TicketDTO findById(Long id) {
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", id));
        return toDTO(ticket);
    }

    @Transactional(readOnly = true)
    public List<TicketDTO> findMisTickets(String username) {
        Trabajador trabajador = resolveTrabajadorByUsername(username);
        if (trabajador == null) {
            log.warn("Usuario {} sin trabajador asociado, devolviendo lista vacía", username);
            return List.of();
        }
        return ticketRepository.findByTrabajadorId(trabajador.getId()).stream()
                .map(this::toDTO)
                .toList();
    }

    /**
     * Ticket propio y PENDIENTE, u BusinessException. Usado por las acciones
     * de autoservicio del operario (editar/eliminar su propio error antes de
     * que lo cotejemos) — a partir de ahi solo ADMIN puede tocarlo.
     */
    private Ticket obtenerPropioPendiente(String username, Long id) {
        Trabajador trabajador = resolveTrabajadorByUsername(username);
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", id));
        if (trabajador == null || ticket.getTrabajador() == null
                || !trabajador.getId().equals(ticket.getTrabajador().getId())) {
            throw new BusinessException("Este ticket no es tuyo", "ticket");
        }
        if (!"PENDIENTE".equals(ticket.getEstadoCotejo())) {
            throw new BusinessException("Solo puedes editar o eliminar tickets pendientes", "estadoCotejo");
        }
        return ticket;
    }

    @Transactional
    public void eliminarPropio(String username, Long id) {
        Ticket ticket = obtenerPropioPendiente(username, id);
        ticket.softDelete();
        ticketRepository.save(ticket);
        log.info("Ticket {} eliminado por su propio trabajador (borrado logico)", id);
    }

    @Transactional
    public TicketDTO actualizarPropio(String username, Long id, ActualizarTicketPropioRequest req) {
        Ticket ticket = obtenerPropioPendiente(username, id);
        ticket.setEstacion(req.estacion());
        ticket.setFechaHora(req.fechaHora());
        ticket.setImporteTotal(req.importeTotal());
        ticket.setLitros(req.litros());
        ticket.setPrecioLitro(req.precioLitro());
        ticket.setTipoGasto(req.tipoGasto().name());
        ticket = ticketRepository.save(ticket);
        log.info("Ticket {} actualizado por su propio trabajador", id);
        return toDTO(ticket);
    }

    private Trabajador resolveTrabajadorByUsername(String username) {
        UsuarioCampo campo = usuarioCampoRepository.findByUsername(username).orElse(null);
        if (campo != null) {
            return campo.getTrabajador();
        }
        Usuario legacy = usuarioRepository.findByUsername(username).orElse(null);
        return legacy != null ? legacy.getTrabajador() : null;
    }

    public record FotoLinea(byte[] bytes, String contentType) {}

    /**
     * Foto de una línea de ticket (ver TicketLinea.fotoUrl — es una ruta en
     * disco, no una URL servible; este es el único punto que la lee). Mismo
     * criterio de autorización que obtenerPropioPendiente: dueño del ticket
     * o ADMIN/GESTOR/CONSULTA (comprobado por el caller vía esAdmin).
     */
    @Transactional(readOnly = true)
    public FotoLinea obtenerFotoLinea(Long lineaId, String username, boolean esAdmin) {
        TicketLinea linea = ticketLineaRepository.findById(lineaId)
                .orElseThrow(() -> new ResourceNotFoundException("TicketLinea", lineaId));

        if (!esAdmin) {
            Trabajador trabajador = resolveTrabajadorByUsername(username);
            Trabajador dueno = linea.getTicket().getTrabajador();
            if (trabajador == null || dueno == null || !trabajador.getId().equals(dueno.getId())) {
                throw new BusinessException("Esta foto no es tuya", "lineaId");
            }
        }

        if (linea.getFotoUrl() == null) {
            throw new ResourceNotFoundException("Foto", lineaId);
        }

        byte[] bytes;
        try {
            bytes = fileStorageService.leer(linea.getFotoUrl());
        } catch (IOException e) {
            throw new ResourceNotFoundException("Foto", lineaId);
        }
        return new FotoLinea(bytes, contentTypeFromPath(linea.getFotoUrl()));
    }

    private String contentTypeFromPath(String path) {
        String lower = path.toLowerCase();
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }

    public TicketDTO createManual(CreateTicketManualRequest req) {
        verificarNoEsDuplicado(req.numTarjeta4ultimos(), req.fechaHora(), req.importeTotal());

        Ticket.TicketBuilder builder = Ticket.builder()
                .origen("MANUAL")
                .estadoCotejo("PENDIENTE")
                .estacion(req.estacion())
                .fechaHora(req.fechaHora())
                .importeTotal(req.importeTotal())
                .litros(req.litros())
                .precioLitro(req.precioLitro())
                .kms(req.kms())
                .concepto(req.concepto())
                .tipoGasto((req.tipoGasto() != null ? req.tipoGasto() : TipoGasto.COMBUSTIBLE).name())
                .observaciones(req.observaciones())
                .numTarjeta4ultimos(req.numTarjeta4ultimos())
                .matricula(req.matricula())
                .nifEstacion(req.nifEstacion())
                .direccion(req.direccion());

        if (req.proveedorId() != null) {
            Proveedor proveedor = proveedorRepository.findById(req.proveedorId())
                    .orElseThrow(() -> new ResourceNotFoundException("Proveedor", req.proveedorId()));
            builder.proveedor(proveedor);
        }

        if (req.trabajadorId() != null) {
            Trabajador trabajador = trabajadorRepository.findById(req.trabajadorId())
                    .orElseThrow(() -> new ResourceNotFoundException("Trabajador", req.trabajadorId()));
            builder.trabajador(trabajador);
        }

        if (req.tarjetaId() != null) {
            Tarjeta tarjeta = tarjetaRepository.findById(req.tarjetaId())
                    .orElseThrow(() -> new ResourceNotFoundException("Tarjeta", req.tarjetaId()));
            builder.tarjeta(tarjeta);
        }

        if (req.vehiculoId() != null) {
            Vehiculo vehiculo = vehiculoRepository.findById(req.vehiculoId())
                    .orElseThrow(() -> new ResourceNotFoundException("Vehiculo", req.vehiculoId()));
            builder.vehiculo(vehiculo);
        }

        Ticket ticket = ticketRepository.save(builder.build());
        log.info("Ticket manual creado: id={}", ticket.getId());
        return toDTO(ticket);
    }

    /**
     * NEW-09: desvincula los tickets que estaban cotejados contra una factura
     * que se va a eliminar. Los tickets quedan en estado PENDIENTE y sin
     * operacion_cotejada para que vuelvan al cotejo automático con futuras
     * facturas. También los enlaces de sus líneas (v1.0.24, S5): si no, la FK
     * impediría borrar las operaciones.
     *
     * @return número de tickets afectados
     */
    public int desvincularPorFactura(Long facturaId) {
        List<Ticket> afectados = ticketRepository.findByOperacionCotejadaFacturaId(facturaId);
        for (Ticket t : afectados) {
            if ("INCIDENCIA".equals(t.getEstadoCotejo()) && !esObservacionAutomatica(t.getObservaciones())) {
                // Marcada a mano (p. ej. un fraude): reimportar la factura no puede dejarla COTEJADA
                soltarOperaciones(t);
            } else {
                volverAPendiente(t);
            }
        }
        ticketRepository.saveAll(afectados);
        return afectados.size();
    }

    /**
     * «Desvincular» desde la web: quita la operacion y devuelve el ticket al cotejo
     * automatico, sin la incidencia que hubiera puesto el sistema.
     */
    public TicketDTO desvincular(Long id) {
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", id));
        volverAPendiente(ticket);
        Ticket saved = ticketRepository.save(ticket);
        log.info("Ticket {} desvinculado a mano de su operacion", id);
        return toDTO(saved);
    }

    /** Quita la operación del ticket y las de sus líneas. */
    private void soltarOperaciones(Ticket ticket) {
        ticket.setOperacionCotejada(null);
        ticket.getLineas().forEach(l -> l.setOperacionCotejada(null));
    }

    private void volverAPendiente(Ticket ticket) {
        soltarOperaciones(ticket);
        ticket.setEstadoCotejo("PENDIENTE");
        limpiarIncidenciaAutomatica(ticket);
        ticket.setResueltoEn(null);
        // Sin incidencia no queda nada que atender. La marcada a mano no pasa por aqui al borrar la factura y conserva el suyo
        ticket.setAsignadoA(null);
    }

    /**
     * Coteja los tickets PENDIENTE y, ademas, reintenta los SIN_COINCIDENCIA y
     * las INCIDENCIA puestas por el propio cotejo por falta de operacion (ver
     * {@link #esReintentable}). Asi un ticket cuya operacion llega en una
     * factura posterior se coteja solo al importarla (caso real ticket #508,
     * odd/tasks/paquete-cotejo-b.md S1). El respaldo por litros en otra tarjeta
     * (v1.0.24, S2) va al final, cuando cada tarjeta ya se ha quedado con lo suyo;
     * por eso los TARJETA_DISTINTA automaticos sueltan antes la operacion que tienen.
     */
    public CotejoResultDTO cotejarPendientes() {
        List<Ticket> pendientes = ticketRepository.findByEstadoCotejo("PENDIENTE");
        // Las lineas, ya y por lotes (@BatchSize): tras el flush que hace cada consulta del cotejo se cargarian de una en una
        pendientes.forEach(t -> t.getLineas().size());
        // Se cargan antes de procesar los PENDIENTE: los que este mismo cotejo
        // deje en SIN_COINCIDENCIA/INCIDENCIA no se reintentan en la misma pasada.
        List<Ticket> candidatos = ticketRepository.findByEstadoCotejoIn(List.of("SIN_COINCIDENCIA", "INCIDENCIA", "MULTIPLE"))
                .stream().filter(this::esReintentable).toList();
        candidatos.forEach(t -> t.getLineas().size());
        List<Soltado> tarjetasDistintas = soltarTarjetasDistintas(candidatos);
        List<Ticket> reintentables = candidatos.stream()
                .filter(t -> !"TARJETA_DISTINTA".equals(t.getTipoIncidencia())).toList();
        Usuario gestorDefault = findGestorDefault();
        int margen = margenImportePct();

        int cotejados = 0;
        int sinCoincidencia = 0;
        int multiples = 0;
        int incidencias = 0;

        List<Ticket> pendientesSinCandidatas = new ArrayList<>();
        for (Ticket ticket : pendientes) {
            switch (cotejar(ticket, gestorDefault, margen, false)) {
                case ENLAZADO -> {
                    if ("COTEJADO".equals(ticket.getEstadoCotejo())) {
                        cotejados++;
                    } else {
                        incidencias++;
                    }
                }
                case MULTIPLE -> {
                    // Varias candidatas y ninguna claramente mejor que las demas:
                    // ambiguo de verdad, requiere revision manual.
                    ticket.setEstadoCotejo("MULTIPLE");
                    multiples++;
                }
                case SIN_CANDIDATAS -> pendientesSinCandidatas.add(ticket);
            }
        }

        // Reintento: solo la busqueda estricta (+-2h) y solo cambia algo si hay
        // candidata. Sin candidata el ticket no se toca (nunca empeora).
        List<Ticket> aGuardar = new ArrayList<>(pendientes);
        List<Ticket> reintentablesSinCandidatas = new ArrayList<>();
        for (Ticket ticket : reintentables) {
            Resultado resultado = cotejar(ticket, responsableDe(ticket, gestorDefault), margen, false);
            if (resultado == Resultado.SIN_CANDIDATAS) {
                reintentablesSinCandidatas.add(ticket);
                continue;
            }
            if (resultado == Resultado.MULTIPLE) {
                if (ticket.getOperacionCotejada() != null) {
                    continue; // ya tiene operacion: «ambiguo» no es mejor que lo que hay
                }
                ticket.setEstadoCotejo("MULTIPLE");
                limpiarIncidenciaAutomatica(ticket);
                multiples++;
            } else if ("COTEJADO".equals(ticket.getEstadoCotejo())) {
                limpiarIncidenciaAutomatica(ticket);
                cotejados++;
            } else {
                incidencias++;
            }
            aGuardar.add(ticket);
        }

        // Despues de que cada tarjeta haya buscado lo suyo y antes del respaldo por litros de los demas
        for (Ticket ticket : recotejarSoltados(tarjetasDistintas, gestorDefault, margen)) {
            switch (ticket.getEstadoCotejo()) {
                case "COTEJADO" -> cotejados++;
                case "MULTIPLE" -> multiples++;
                case "SIN_COINCIDENCIA" -> sinCoincidencia++;
                case "PENDIENTE" -> { } // sigue esperando su factura
                default -> incidencias++;
            }
            aGuardar.add(ticket);
        }

        for (Ticket ticket : pendientesSinCandidatas) {
            if (cotejar(ticket, gestorDefault, margen, true) == Resultado.ENLAZADO) {
                incidencias++; // TARJETA_DISTINTA: nunca COTEJADO directo
                continue;
            }
            if (ticket.getResueltoEn() != null) {
                // Resuelto a mano sin operacion («pagado en efectivo»): no se reabre; solo cambia si aparece su operacion
                continue;
            }
            if (esperaSuFactura(ticket)) {
                continue; // sigue PENDIENTE: «Operación no existe» seria falso mientras falte su factura
            }
            if (sinOperacion(ticket, gestorDefault)) {
                incidencias++;
            } else {
                sinCoincidencia++;
            }
        }

        for (Ticket ticket : reintentablesSinCandidatas) {
            if (cotejar(ticket, responsableDe(ticket, gestorDefault), margen, true) == Resultado.ENLAZADO) {
                incidencias++;
                aGuardar.add(ticket);
            }
        }

        // Incidencias de precio puestas por el cotejo antes de comparar con el importe antes
        // del descuento (Moeve, v1.0.22) o con un margen menor (v1.0.24, S1): si ya cuadran, cotejadas
        for (Ticket ticket : ticketRepository.findIncidenciasPrecioNoConcuerda()) {
            if (ticket.getResueltoEn() != null || !esObservacionAutomatica(ticket.getObservaciones())
                    || ticket.getLineas().size() > 1) { // las de varias lineas ya se han re-cotejado arriba
                continue;
            }
            Objetivo objetivo = Objetivo.delTicket(ticket);
            String discrepancia = detectarDiscrepancia(objetivo, ticket.getOperacionCotejada(), margen);
            if (discrepancia == null) {
                ticket.setEstadoCotejo("COTEJADO");
                limpiarIncidenciaAutomatica(ticket);
                cotejados++;
                aGuardar.add(ticket);
            } else if (!"PRECIO_NO_CONCUERDA".equals(discrepancia)) {
                // El precio ya cuadra pero falla otra cosa (litros, hora): esa es ahora la incidencia
                abrirIncidenciaAutomatica(ticket, discrepancia,
                        describeDiscrepancia(discrepancia, objetivo, ticket.getOperacionCotejada(), margen), null);
                aGuardar.add(ticket);
            }
        }

        ticketRepository.saveAll(aGuardar);
        log.info("Cotejo completado: cotejados={}, sinCoincidencia={}, multiples={}, incidencias={}",
                cotejados, sinCoincidencia, multiples, incidencias);

        return new CotejoResultDTO(cotejados, 0, sinCoincidencia, incidencias, multiples);
    }

    /**
     * Sin operacion en ±2 h: busqueda ampliada (±24h) con la misma prioridad tarjeta>importe
     * que la estricta (antes ignoraba la tarjeta y podia etiquetar SIN_COINCIDENCIA por una
     * operacion de OTRA tarjeta que caia cerca). Si hay algo, SIN_COINCIDENCIA; si no,
     * incidencia OPERACION_NO_EXISTE, que sigue siendo reintentable. true si abre incidencia.
     */
    private boolean sinOperacion(Ticket ticket, Usuario responsable) {
        LocalDateTime desde = ticket.getFechaHora().minusHours(24);
        LocalDateTime hasta = ticket.getFechaHora().plusHours(24);
        Objetivo objetivo = Objetivo.delTicket(ticket);
        if (!buscarCandidatas(ticket, objetivo, desde, hasta).isEmpty()) {
            ticket.setEstadoCotejo("SIN_COINCIDENCIA");
            return false;
        }
        boolean soloAnuladas = !buscarPorNiveles(ticket, objetivo, desde, hasta, lista -> lista).isEmpty();
        abrirIncidenciaAutomatica(ticket, "OPERACION_NO_EXISTE", soloAnuladas
                ? "en ±24h la factura solo tiene cargos anulados o anulaciones, ningún cargo real"
                : esPeaje(ticket)
                        ? "no se encontró el peaje en ±24h: puede faltar la factura de peajes de esas fechas o haberse pagado con un Vía-T"
                        : "no se encontró operación coincidente en ±24h", responsable);
        return true;
    }

    private static boolean esPeaje(Ticket ticket) {
        return TipoGasto.PEAJE.name().equals(ticket.getTipoGasto());
    }

    /**
     * v1.0.26, S9 y S13: mientras la tarjeta no tenga cargos despues de la ventana de ±24 h, su
     * factura no esta importada y no se puede decir que la operacion no existe. Peajes y repostajes
     * se miran por separado: suelen venir en facturas distintas.
     */
    private boolean esperaSuFactura(Ticket ticket) {
        String numero = ticket.getTarjeta() != null ? ticket.getTarjeta().getNumeroTarjeta() : null;
        String ultimos4 = ticket.getNumTarjeta4ultimos();
        String tarjeta = numero != null && !numero.isBlank() ? numero.trim()
                : ultimos4 != null && !ultimos4.isBlank() ? "%" + ultimos4.trim() : null;
        return operacionRepository.countPosteriores(esPeaje(ticket), ticket.getFechaHora().plusHours(24), tarjeta) == 0;
    }

    /** Un TARJETA_DISTINTA soltado y la operacion que tenia por litros. */
    private record Soltado(Ticket ticket, Operacion anterior) {}

    /**
     * Un TARJETA_DISTINTA automatico solo retiene la operacion hasta que la reclama su tarjeta
     * (lo que promete {@link #esReintentable}): se suelta antes de cotejar y luego se re-coteja
     * con {@link #recotejarSoltados}. Solo la que cogio por litros (la del ticket y la de las
     * lineas que la comparten): las lineas vinculadas a mano a otra operacion se quedan con ella.
     */
    private List<Soltado> soltarTarjetasDistintas(List<Ticket> tickets) {
        List<Soltado> soltados = tickets.stream()
                .filter(t -> "TARJETA_DISTINTA".equals(t.getTipoIncidencia()) && esReintentable(t))
                .map(t -> new Soltado(t, t.getOperacionCotejada()))
                .toList();
        for (Soltado s : soltados) {
            s.ticket().setOperacionCotejada(null);
            s.ticket().getLineas().stream().filter(l -> l.getOperacionCotejada() == s.anterior())
                    .forEach(l -> l.setOperacionCotejada(null));
        }
        return soltados;
    }

    /**
     * Primero los que aun pueden recuperar la suya: si no, uno cuya operacion ha reclamado su
     * duena le quitaria por litros la de otro con los mismos litros. Devuelve los tickets.
     */
    private List<Ticket> recotejarSoltados(List<Soltado> soltados, Usuario gestorDefault, int margen) {
        java.util.Map<Boolean, List<Ticket>> porLibre = soltados.stream().collect(java.util.stream.Collectors.partitioningBy(
                s -> s.anterior() != null && ticketRepository.findByOperacionCotejadaIdActivos(s.anterior().getId()).isEmpty(),
                java.util.stream.Collectors.mapping(Soltado::ticket, java.util.stream.Collectors.toList())));
        List<Ticket> enOrden = new ArrayList<>(porLibre.get(true));
        enOrden.addAll(porLibre.get(false));
        enOrden.forEach(t -> recotejarTarjetaDistinta(t, gestorDefault, margen));
        return enOrden;
    }

    /**
     * Re-coteja un TARJETA_DISTINTA soltado: su tarjeta y, si no, el respaldo por litros, que
     * le devuelve la operacion si nadie la ha reclamado. Si ya es de su duena, queda como
     * cualquier ticket sin operacion.
     */
    private void recotejarTarjetaDistinta(Ticket ticket, Usuario gestorDefault, int margen) {
        Usuario responsable = responsableDe(ticket, gestorDefault);
        Resultado resultado = cotejar(ticket, responsable, margen, false);
        if (resultado == Resultado.SIN_CANDIDATAS) {
            resultado = cotejar(ticket, responsable, margen, true);
        }
        if (resultado == Resultado.MULTIPLE) {
            ticket.setEstadoCotejo("MULTIPLE");
            limpiarIncidenciaAutomatica(ticket);
        } else if (resultado == Resultado.SIN_CANDIDATAS) {
            limpiarIncidenciaAutomatica(ticket);
            if (esperaSuFactura(ticket)) {
                ticket.setEstadoCotejo("PENDIENTE"); // perdio el cargo de la otra tarjeta y su factura aun no esta
            } else {
                sinOperacion(ticket, responsable);
            }
        } else if ("COTEJADO".equals(ticket.getEstadoCotejo())) {
            limpiarIncidenciaAutomatica(ticket);
        }
    }

    /**
     * Subida: la operacion de su tarjeta puede tenerla un TARJETA_DISTINTA automatico y, como
     * en el lote, gana la de su tarjeta. Solo se tocan los que tienen una operacion de esta
     * tarjeta en su ventana; si algo falla a medias, todos quedan como estaban.
     */
    private Resultado reclamarDeTarjetasDistintas(Ticket ticket, Usuario gestorDefault, int margen) {
        Tarjeta tarjeta = ticket.getTarjeta();
        LocalDateTime ultima = ticket.getLineas().stream().map(TicketLinea::getFechaHora).filter(java.util.Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(ticket.getFechaHora());
        List<Ticket> deSuTarjeta = tarjeta == null ? List.of() : ticketRepository.findTarjetasDistintasConOperacionDe(
                tarjeta.getNumeroTarjeta(), tarjeta.getId(), ticket.getFechaHora().minusHours(2), ultima.plusHours(2));
        if (deSuTarjeta.isEmpty()) {
            return Resultado.SIN_CANDIDATAS;
        }
        List<Copia> copias = java.util.stream.Stream.concat(java.util.stream.Stream.of(ticket), deSuTarjeta.stream())
                .map(Copia::de).toList();
        try {
            List<Soltado> soltados = soltarTarjetasDistintas(deSuTarjeta);
            Resultado resultado = cotejar(ticket, gestorDefault, margen, false);
            recotejarSoltados(soltados, gestorDefault, margen);
            ticketRepository.saveAll(deSuTarjeta);
            return resultado;
        } catch (RuntimeException e) {
            copias.forEach(Copia::restaurar);
            throw e;
        }
    }

    /** Como estaba un ticket antes de que el cotejo lo toque, para dejarlo igual si falla a medias. */
    private record Copia(Ticket ticket, Operacion operacion, List<Operacion> deLineas, String estado, String tipo,
                         String observaciones, Usuario asignadoA) {

        static Copia de(Ticket t) {
            return new Copia(t, t.getOperacionCotejada(), t.getLineas().stream().map(TicketLinea::getOperacionCotejada).toList(),
                    t.getEstadoCotejo(), t.getTipoIncidencia(), t.getObservaciones(), t.getAsignadoA());
        }

        void restaurar() {
            ticket.setOperacionCotejada(operacion);
            for (int i = 0; i < deLineas.size(); i++) {
                ticket.getLineas().get(i).setOperacionCotejada(deLineas.get(i));
            }
            ticket.setEstadoCotejo(estado);
            ticket.setTipoIncidencia(tipo);
            ticket.setObservaciones(observaciones);
            ticket.setAsignadoA(asignadoA);
        }
    }

    /** No deshacer una reasignacion humana: el responsable actual manda. */
    private Usuario responsableDe(Ticket ticket, Usuario gestorDefault) {
        return ticket.getAsignadoA() != null ? ticket.getAsignadoA() : gestorDefault;
    }

    private int margenImportePct() {
        return configuracionImportService.obtener().margenImportePct();
    }

    /**
     * Ticket que el cotejo puede volver a intentar sin pisar trabajo humano:
     * SIN_COINCIDENCIA, MULTIPLE (solo lo pone el cotejo; p. ej. un cargo anulado
     * que empataba con el bueno antes de la v1.0.21), o INCIDENCIA puesta por el
     * propio cotejo ("Auto-detectado" y sin resolver): sin operacion, por falta de
     * ella (OPERACION_NO_EXISTE o SIN_COTEJAR_1_MES); con operacion, si es de otra
     * tarjeta (TARJETA_DISTINTA: gana la de la suya) o si el ticket tiene varias
     * lineas (se re-coteja linea a linea, v1.0.24). Las incidencias marcadas o
     * resueltas por una persona no cumplen esto y nunca se tocan.
     */
    private boolean esReintentable(Ticket ticket) {
        if ("SIN_COINCIDENCIA".equals(ticket.getEstadoCotejo()) || "MULTIPLE".equals(ticket.getEstadoCotejo())) {
            return ticket.getOperacionCotejada() == null;
        }
        if (!"INCIDENCIA".equals(ticket.getEstadoCotejo()) || !esObservacionAutomatica(ticket.getObservaciones())
                || ticket.getResueltoEn() != null) {
            return false;
        }
        if (ticket.getOperacionCotejada() == null) {
            return "OPERACION_NO_EXISTE".equals(ticket.getTipoIncidencia())
                    || "SIN_COTEJAR_1_MES".equals(ticket.getTipoIncidencia());
        }
        return "TARJETA_DISTINTA".equals(ticket.getTipoIncidencia()) || ticket.getLineas().size() > 1;
    }

    /** Ya hay candidata: "la operacion no existe" deja de ser cierto. */
    private void limpiarIncidenciaAutomatica(Ticket ticket) {
        ticket.setTipoIncidencia(null);
        ticket.setObservaciones(observacionHumana(ticket.getObservaciones()));
    }

    /**
     * Incidencia puesta por el cotejo. Su motivo va en la primera linea, delante del
     * texto que ya tuviera el ticket (del gestor, o del OCR: «Recibo: N | Revisar: …»),
     * que se conserva: antes se sobrescribia y se perdia.
     */
    private void abrirIncidenciaAutomatica(Ticket ticket, String tipo, String motivo, Usuario responsable) {
        String humana = observacionHumana(ticket.getObservaciones());
        ticket.setEstadoCotejo("INCIDENCIA");
        ticket.setTipoIncidencia(tipo);
        ticket.setObservaciones("Auto-detectado: " + motivo + (humana != null ? "\n" + humana : ""));
        // Incidencia nueva del sistema: si se resolvio otra antes, que el reintento y la reevaluacion la vean
        ticket.setResueltoEn(null);
        if (responsable != null) ticket.setAsignadoA(responsable);
    }

    /** La observacion sin la linea que puso el cotejo; null si solo tenia esa. */
    private String observacionHumana(String observaciones) {
        if (!esObservacionAutomatica(observaciones)) {
            return observaciones;
        }
        int salto = observaciones.indexOf('\n');
        return salto < 0 ? null : observaciones.substring(salto + 1);
    }

    private boolean esObservacionAutomatica(String observaciones) {
        return observaciones != null && observaciones.startsWith("Auto-detectado");
    }

    /**
     * Escala a incidencia los tickets que llevan más de {@link #DIAS_LIMITE_SIN_COTEJAR}
     * días sin cotejarse (PENDIENTE o SIN_COINCIDENCIA). Como las facturas son
     * mensuales, si ha pasado más de un mes desde la fecha de la operación sin
     * que aparezca una factura que la cubra, lo probable es un problema real
     * (tarjeta equivocada, factura de ese periodo nunca importada...), no que
     * "todavía no ha llegado la factura".
     */
    public int escalarTicketsAntiguos() {
        List<Ticket> candidatos = ticketRepository.findByEstadoCotejoIn(List.of("PENDIENTE", "SIN_COINCIDENCIA"));

        Usuario gestorDefault = usuarioRepository.findAll().stream()
                .filter(u -> u.isActivo() && "GESTOR".equals(u.getRol().name()))
                .findFirst()
                .orElse(null);

        LocalDateTime ahora = LocalDateTime.now();
        List<Ticket> escalados = new ArrayList<>();

        for (Ticket ticket : candidatos) {
            long dias = ChronoUnit.DAYS.between(ticket.getFechaHora(), ahora);
            // Uno resuelto a mano sin operacion no se reabre cada mañana
            if (dias > DIAS_LIMITE_SIN_COTEJAR && ticket.getResueltoEn() == null) {
                abrirIncidenciaAutomatica(ticket, "SIN_COTEJAR_1_MES", "han pasado más de " + DIAS_LIMITE_SIN_COTEJAR
                        + " días desde la operación sin encontrar una factura que la cubra", gestorDefault);
                escalados.add(ticket);
            }
        }

        ticketRepository.saveAll(escalados);
        log.info("Escalado de tickets antiguos completado: {} tickets escalados a INCIDENCIA", escalados.size());
        return escalados.size();
    }

    /**
     * Umbral de discrepancia de fecha. Debe ser MENOR que la ventana de
     * busqueda de candidatas (+-2h = 120 min): con un umbral >=120 min este
     * chequeo era codigo muerto, nunca podia saltar porque toda candidata
     * encontrada ya estaba, por definicion de la busqueda, a <=120 min del
     * ticket (bug real: el umbral original era de 240 min).
     */
    private static final long MINUTOS_LIMITE_DIFERENCIA_FECHA = 90;

    /**
     * Detects discrepancies between a ticket (or one of its lines) and a matched operation.
     * Returns the tipo_incidencia or null if everything matches.
     */
    private String detectarDiscrepancia(Objetivo objetivo, Operacion operacion, int margenPct) {
        // Price check: > margen configurable (5 % por defecto, v1.0.24 S1). Se divide por el VALOR ABSOLUTO del
        // importe de la operacion (no por el importe con signo): si algun
        // dia una operacion individual trae importe negativo (nota de
        // credito), dividir por un numero negativo invierte el signo de la
        // fraccion entera y el chequeo nunca saltaba pasase lo que pasase
        // (bug real, no detectado en datos actuales pero posible).
        // El ticket puede traer el importe antes del descuento de flota (Moeve
        // factura el de despues): basta con que cuadre con uno de los dos.
        if (objetivo.importe() != null && operacion.getImporteTotal() != null
                && difiereMas(objetivo.importe(), operacion.getImporteTotal(), margenPct)
                && difiereMas(objetivo.importe(), operacion.importeAntesDeDescuento(), margenPct)) {
            return "PRECIO_NO_CONCUERDA";
        }

        // Liters check: >10% difference. Mismo razonamiento que el importe.
        if (objetivo.litros() != null && operacion.getCantidad() != null) {
            double ticketL = objetivo.litros().doubleValue();
            double opL = operacion.getCantidad().doubleValue();
            if (opL != 0 && Math.abs(ticketL - opL) / Math.abs(opL) > 0.10) {
                return "LITROS_NO_COINCIDEN";
            }
        }

        // Date check
        if (objetivo.fechaHora() != null && operacion.getFechaHora() != null) {
            long diffMinutes = Math.abs(
                    java.time.Duration.between(objetivo.fechaHora(), operacion.getFechaHora()).toMinutes());
            if (diffMinutes > MINUTOS_LIMITE_DIFERENCIA_FECHA) {
                return "FECHA_INCORRECTA";
            }
        }

        return null; // No discrepancy
    }

    /** Mas del margen (%) sobre el importe de la operacion; sin importe de la operacion no se puede descartar. */
    private static boolean difiereMas(BigDecimal importeTicket, BigDecimal importeOperacion, int margenPct) {
        if (importeOperacion == null) {
            return true;
        }
        double opAmt = importeOperacion.doubleValue();
        return opAmt != 0 && Math.abs(importeTicket.doubleValue() - opAmt) / Math.abs(opAmt) > margenPct / 100.0;
    }

    /**
     * Vincula el ticket a la operacion candidata y decide COTEJADO vs
     * INCIDENCIA segun detectarDiscrepancia. Usado tanto por el cotejo por
     * lote como por el cotejo inmediato al subir un ticket (createOcrValidado)
     * — antes este segundo, al encontrar una discrepancia, se quedaba callado
     * dejando el ticket en PENDIENTE sin vincular nada hasta que alguien
     * pulsara "Re-cotejar" a mano (bug real).
     */
    private void aplicarResultadoCotejo(Ticket ticket, Operacion operacion, Usuario gestorDefault, int margenPct) {
        ticket.setOperacionCotejada(operacion);
        Objetivo objetivo = Objetivo.delTicket(ticket);
        String discrepancia = detectarDiscrepancia(objetivo, operacion, margenPct);
        if (discrepancia != null) {
            abrirIncidenciaAutomatica(ticket, discrepancia,
                    describeDiscrepancia(discrepancia, objetivo, operacion, margenPct), gestorDefault);
        } else {
            ticket.setEstadoCotejo("COTEJADO");
        }
    }

    /** Lo que se coteja contra una operacion: el ticket entero o una de sus lineas (v1.0.24, S5). */
    private record Objetivo(BigDecimal importe, BigDecimal litros, LocalDateTime fechaHora, FamiliaProducto familia) {

        /** La familia, de su unica linea o del producto del ticket: el respaldo por litros solo vale para combustible. */
        static Objetivo delTicket(Ticket t) {
            String producto = t.getLineas().size() == 1 ? t.getLineas().get(0).getProducto() : null;
            return new Objetivo(t.getImporteTotal(), t.getLitros(), t.getFechaHora(),
                    FamiliaProducto.reconocer(producto != null ? producto : t.getProducto()));
        }

        static Objetivo deLinea(TicketLinea l, Ticket t) {
            FamiliaProducto familia = FamiliaProducto.reconocer(l.getProducto());
            // AdBlue en garrafa (ECO BLUE 1 × 18,00 €): el ticket cuenta unidades y la factura litros
            boolean porUnidades = familia == FamiliaProducto.ADBLUE && l.getLitros() != null
                    && l.getLitros().compareTo(BigDecimal.ONE) <= 0;
            return new Objetivo(l.getImporteTotal(), porUnidades ? null : l.getLitros(),
                    l.getFechaHora() != null ? l.getFechaHora() : t.getFechaHora(), familia);
        }
    }

    private enum Resultado { ENLAZADO, MULTIPLE, SIN_CANDIDATAS }

    /**
     * Operacion elegida para una linea, o ninguna; {@code ambigua} si habia varias y ninguna claramente mejor;
     * {@code conservada} si es la que ya tenia y la busqueda no la encuentra.
     */
    private record Enlace(Objetivo objetivo, Operacion operacion, boolean ambigua, boolean conservada) {}

    /**
     * Busca la operacion del ticket en ±2 h y, si la encuentra, lo vincula y decide COTEJADO o INCIDENCIA.
     * Un ticket de varias lineas se coteja linea a linea (v1.0.24, S5). Con {@code porLitros}, solo el
     * respaldo de S2: la de cualquier tarjeta con los mismos litros (en un peaje, la de un Vía-T, S12 de
     * la v1.0.26), y entonces nunca queda COTEJADO.
     * MULTIPLE y SIN_CANDIDATAS no tocan el ticket.
     */
    private Resultado cotejar(Ticket ticket, Usuario responsable, int margenPct, boolean porLitros) {
        if (ticket.getLineas().size() > 1) {
            return cotejarPorLineas(ticket, responsable, margenPct, porLitros);
        }
        Objetivo objetivo = Objetivo.delTicket(ticket);
        if (porLitros) {
            Operacion aOtraHora = buscarAOtraHora(ticket, objetivo);
            if (aOtraHora != null) {
                ticket.setOperacionCotejada(aOtraHora);
                abrirIncidenciaAutomatica(ticket, "FECHA_INCORRECTA",
                        describeDiscrepancia("FECHA_INCORRECTA", objetivo, aOtraHora, margenPct), responsable);
                return Resultado.ENLAZADO;
            }
            List<Operacion> deOtraTarjeta = buscarEnOtraTarjeta(ticket, objetivo);
            if (deOtraTarjeta.size() != 1) {
                return Resultado.SIN_CANDIDATAS; // varias: no se sabe cual es, como hasta ahora
            }
            ticket.setOperacionCotejada(deOtraTarjeta.get(0));
            abrirIncidenciaAutomatica(ticket, "TARJETA_DISTINTA",
                    describeTarjetaDistinta(ticket, objetivo, deOtraTarjeta.get(0), margenPct), responsable);
            return Resultado.ENLAZADO;
        }
        List<Operacion> candidatas = buscarCandidatas(ticket, objetivo,
                ticket.getFechaHora().minusHours(2), ticket.getFechaHora().plusHours(2));
        if (candidatas.isEmpty()) {
            return Resultado.SIN_CANDIDATAS;
        }
        Operacion mejor = elegirMejorCandidata(candidatas, objetivo);
        if (mejor == null) {
            return Resultado.MULTIPLE;
        }
        aplicarResultadoCotejo(ticket, mejor, responsable, margenPct);
        return Resultado.ENLAZADO;
    }

    /**
     * v1.0.24, S5: la factura separa un repostaje en una operacion por producto
     * (gasoleo + AdBlue, misma referencia y hora en Repsol), asi que cada linea se
     * coteja con la suya: misma familia de producto, en ±2 h de su hora, eligiendo
     * por litros, importe y hora. Las de combustible eligen primero. COTEJADO si
     * todas tienen operacion y ninguna discrepa, o si una sola operacion cuadra con el
     * total (ver {@link #operacionDelTotal}); si no, INCIDENCIA diciendo que lineas
     * fallan. El ticket se queda con la operacion de la linea principal. Una linea que ya
     * tenia operacion y la busqueda no encuentra (p. ej. vinculada a mano a otra tarjeta) la
     * conserva; si la busqueda no encuentra nada nuevo, el ticket no se toca.
     */
    private Resultado cotejarPorLineas(Ticket ticket, Usuario responsable, int margenPct, boolean porLitros) {
        List<TicketLinea> lineas = ticket.getLineas();
        Enlace[] enlaces = new Enlace[lineas.size()];
        // Por identidad: Operacion es @Data y dos distintas pueden ser equals
        java.util.Set<Operacion> usadas = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        boolean conservaEnlaces = false;
        int nuevas = 0;
        for (int i : ordenPrincipalPrimero(lineas)) {
            Objetivo objetivo = Objetivo.deLinea(lineas.get(i), ticket);
            List<Operacion> candidatas = (porLitros
                    ? buscarEnOtraTarjeta(ticket, objetivo)
                    : buscarCandidatas(ticket, objetivo,
                            objetivo.fechaHora().minusHours(2), objetivo.fechaHora().plusHours(2)))
                    .stream().filter(op -> !usadas.contains(op) && compatibles(objetivo, op)).toList();
            Operacion elegida = porLitros
                    ? (candidatas.size() == 1 ? candidatas.get(0) : null)
                    : elegirMejorCandidata(candidatas, objetivo);
            Operacion actual = lineas.get(i).getOperacionCotejada();
            boolean conservada = elegida == null && actual != null && !usadas.contains(actual);
            if (conservada) {
                elegida = actual;
                conservaEnlaces = true;
            } else if (elegida != null) {
                nuevas++;
            }
            if (elegida != null) {
                usadas.add(elegida);
            }
            enlaces[i] = new Enlace(objetivo, elegida, !porLitros && elegida == null && !candidatas.isEmpty(), conservada);
        }

        String tipo = porLitros ? "TARJETA_DISTINTA" : null;
        List<String> fallos = new ArrayList<>();
        for (int i = 0; i < enlaces.length; i++) {
            Enlace e = enlaces[i];
            String tipoLinea;
            String motivo;
            if (e.operacion() == null) {
                tipoLinea = "OPERACION_NO_EXISTE";
                motivo = e.ambigua() ? "hay varias operaciones posibles, vincúlala a mano"
                        : String.format("no se encontró su operación de %.2f€ en ±2h", e.objetivo().importe());
            } else if (porLitros && !e.conservada()) {
                tipoLinea = "TARJETA_DISTINTA";
                motivo = describeTarjetaDistinta(ticket, e.objetivo(), e.operacion(), margenPct);
            } else {
                tipoLinea = detectarDiscrepancia(e.objetivo(), e.operacion(), margenPct);
                motivo = tipoLinea == null ? null : describeDiscrepancia(tipoLinea, e.objetivo(), e.operacion(), margenPct);
            }
            if (tipoLinea != null) {
                tipo = tipo != null ? tipo : tipoLinea;
                String producto = lineas.get(i).getProducto();
                fallos.add(String.format("Línea %d (%s): %s", i + 1,
                        producto == null || producto.isBlank() ? "sin producto" : producto.trim(), motivo));
            }
        }

        if (!porLitros && !fallos.isEmpty() && !conservaEnlaces) {
            Operacion delTotal = operacionDelTotal(ticket, margenPct);
            if (delTotal != null) {
                lineas.forEach(l -> l.setOperacionCotejada(delTotal));
                ticket.setOperacionCotejada(delTotal);
                ticket.setEstadoCotejo("COTEJADO");
                return Resultado.ENLAZADO;
            }
        }
        if (nuevas == 0) {
            return java.util.Arrays.stream(enlaces).anyMatch(Enlace::ambigua) ? Resultado.MULTIPLE : Resultado.SIN_CANDIDATAS;
        }
        for (int i = 0; i < enlaces.length; i++) {
            lineas.get(i).setOperacionCotejada(enlaces[i].operacion());
        }
        ticket.setOperacionCotejada(operacionPrincipal(ticket));
        if (fallos.isEmpty()) {
            ticket.setEstadoCotejo("COTEJADO");
        } else {
            abrirIncidenciaAutomatica(ticket, tipo, String.join("; ", fallos), responsable);
        }
        return Resultado.ENLAZADO;
    }

    /**
     * Varias fotos de una misma compra (p. ej. un gasoleo partido en dos) son UNA operacion por
     * el total del ticket. Solo si todas las lineas son del mismo producto conocido: con una de
     * AdBlue o de tienda, el total cabria en el margen de la del gasoleo y esa linea sin operacion
     * pasaria por cotejada (S5). Si una sola candidata de esa familia (su tarjeta, ±2 h) cuadra
     * con el ticket entero, es esa, como en la v1.0.23; si cuadran varias o ninguna, null.
     */
    private Operacion operacionDelTotal(Ticket ticket, int margenPct) {
        java.util.Set<FamiliaProducto> familias = ticket.getLineas().stream()
                .map(l -> FamiliaProducto.reconocer(l.getProducto()))
                .collect(java.util.stream.Collectors.toSet());
        FamiliaProducto familia = familias.size() == 1 ? familias.iterator().next() : null;
        if (familia == null) {
            return null;
        }
        Objetivo total = Objetivo.delTicket(ticket);
        List<Operacion> cuadran = buscarCandidatas(ticket, total,
                total.fechaHora().minusHours(2), total.fechaHora().plusHours(2)).stream()
                .filter(op -> FamiliaProducto.deConcepto(op.getConceptoUnificado()) == familia
                        && detectarDiscrepancia(total, op, margenPct) == null)
                .toList();
        return cuadran.size() == 1 ? cuadran.get(0) : null;
    }

    /** Indices de las lineas, las de combustible primero y de mayor a menor importe: la primera es la principal. */
    private static List<Integer> ordenPrincipalPrimero(List<TicketLinea> lineas) {
        return java.util.stream.IntStream.range(0, lineas.size()).boxed()
                .sorted(Comparator.comparing((Integer i) -> !esCombustible(lineas.get(i)))
                        .thenComparing(i -> lineas.get(i).getImporteTotal() != null
                                ? lineas.get(i).getImporteTotal() : BigDecimal.ZERO, Comparator.reverseOrder()))
                .toList();
    }

    private static boolean esCombustible(TicketLinea linea) {
        FamiliaProducto familia = FamiliaProducto.reconocer(linea.getProducto());
        return familia != null && familia.esCombustible();
    }

    /**
     * La de la linea principal (la de combustible de mas importe) o, si no tiene, la
     * de la siguiente: la web y los informes siguen leyendo Ticket.operacionCotejada.
     */
    private static Operacion operacionPrincipal(Ticket ticket) {
        List<TicketLinea> lineas = ticket.getLineas();
        return ordenPrincipalPrimero(lineas).stream()
                .map(i -> lineas.get(i).getOperacionCotejada())
                .filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
    }

    /** Linea sin producto reconocido u operacion sin concepto: cualquiera; si no, de la misma familia. */
    private static boolean compatibles(Objetivo objetivo, Operacion op) {
        FamiliaProducto deLaOperacion = FamiliaProducto.deConcepto(op.getConceptoUnificado());
        return objetivo.familia() == null || deLaOperacion == null || objetivo.familia() == deLaOperacion;
    }

    private static final BigDecimal MARGEN_LITROS = new BigDecimal("0.02");

    private static boolean mismosLitros(Operacion op, BigDecimal litros) {
        return litros != null && op.getCantidad() != null
                && op.getCantidad().subtract(litros).abs().compareTo(MARGEN_LITROS) <= 0;
    }

    /**
     * v1.0.26, S13: la hora del ticket esta mal (caso #560, 06:59 frente a 09:38), pero su tarjeta tiene en
     * ±24 h un unico cargo con los mismos litros y el mismo importe. null si no hay ninguno o hay varios.
     */
    private Operacion buscarAOtraHora(Ticket ticket, Objetivo objetivo) {
        if (ticket.getResueltoEn() != null || ticket.getTarjeta() == null || objetivo.litros() == null
                || objetivo.litros().signum() <= 0) {
            return null;
        }
        List<Operacion> iguales = buscarCandidatas(ticket, objetivo,
                objetivo.fechaHora().minusHours(24), objetivo.fechaHora().plusHours(24)).stream()
                .filter(op -> mismosLitros(op, objetivo.litros()) && diffImporte(op, objetivo).compareTo(MARGEN_IMPORTE) < 0)
                .toList();
        return iguales.size() == 1 ? iguales.get(0) : null;
    }

    private List<Operacion> buscarEnOtraTarjeta(Ticket ticket, Objetivo objetivo) {
        return esPeaje(ticket) ? buscarPeajeDeViat(ticket, objetivo) : buscarPorLitros(ticket, objetivo);
    }

    /** Con ±15 min, el 90 % de los cargos de Vía-T de noviembre de 2026 no tiene otro igual; con ±2 h, el 74 %. */
    private static final int MINUTOS_VIAT = 15;

    /**
     * v1.0.26, S12: el operario elige su tarjeta de combustible, pero el peaje lo paga el Vía-T
     * del vehiculo. Mismo importe y ±15 min; solo vale si queda uno.
     */
    private List<Operacion> buscarPeajeDeViat(Ticket ticket, Objetivo objetivo) {
        if (ticket.getResueltoEn() != null || objetivo.importe() == null || objetivo.importe().signum() <= 0) {
            return List.of();
        }
        return sinAnulaciones(operacionRepository.findPeajesDeViatParaCotejo(
                objetivo.fechaHora().minusMinutes(MINUTOS_VIAT), objetivo.fechaHora().plusMinutes(MINUTOS_VIAT),
                objetivo.importe(), ticket.getId()));
    }

    /**
     * v1.0.24, S2, respaldo: la tarjeta del ticket no tiene nada en ±2 h (el operario
     * eligio otra, caso #537) o el ticket no tiene tarjeta. Operaciones de combustible
     * de cualquier tarjeta con los mismos litros (±0,02 L); solo vale si queda una.
     * Solo para combustible (o producto desconocido) y contra su misma familia: 20 L
     * de AdBlue no son 20 L de gasoleo. Un ticket resuelto a mano sin operacion no se
     * reabre por esto.
     */
    private List<Operacion> buscarPorLitros(Ticket ticket, Objetivo objetivo) {
        if (ticket.getResueltoEn() != null || objetivo.litros() == null || objetivo.litros().signum() <= 0
                || (objetivo.familia() != null && !objetivo.familia().esCombustible())) {
            return List.of();
        }
        return sinAnulaciones(operacionRepository.findParaCotejoPorLitros(
                objetivo.fechaHora().minusHours(2), objetivo.fechaHora().plusHours(2),
                objetivo.litros().subtract(MARGEN_LITROS), objetivo.litros().add(MARGEN_LITROS), ticket.getId()))
                .stream()
                .filter(op -> {
                    FamiliaProducto familia = FamiliaProducto.deConcepto(op.getConceptoUnificado());
                    return familia != null && familia.esCombustible() && compatibles(objetivo, op);
                })
                .toList();
    }

    private String describeTarjetaDistinta(Ticket ticket, Objetivo objetivo, Operacion op, int margenPct) {
        String elegida = ticket.getTarjeta() != null ? ultimos4(ticket.getTarjeta().getNumeroTarjeta())
                : ultimos4(ticket.getNumTarjeta4ultimos());
        String deLaFactura = op.getTarjetaResumen() != null ? ultimos4(op.getTarjetaResumen().getNumTarjeta()) : null;
        if (esPeaje(ticket)) {
            return String.format("Pagado con Vía-T: %s, pero la factura carga un peaje igual (%.2f€, %tH:%<tM) "
                            + "en el Vía-T acabado en %s; confírmalo si es el suyo",
                    elegida != null ? "el peaje no está en la tarjeta acabada en " + elegida : "el ticket no tiene tarjeta",
                    objetivo.importe(), op.getFechaHora(), deLaFactura != null ? deLaFactura : "?");
        }
        String texto = String.format("Tarjeta distinta: %s, pero la factura carga esta operación (mismos litros: %.2f L) "
                        + "en la tarjeta acabada en %s",
                elegida != null ? "el operario eligió la tarjeta acabada en " + elegida : "el ticket no tiene tarjeta",
                op.getCantidad(), deLaFactura != null ? deLaFactura : "?");
        String discrepancia = detectarDiscrepancia(objetivo, op, margenPct);
        return discrepancia == null ? texto
                : texto + "; además, " + describeDiscrepancia(discrepancia, objetivo, op, margenPct);
    }

    private static String ultimos4(String numero) {
        if (numero == null || numero.isBlank()) {
            return null;
        }
        String limpio = numero.trim();
        return limpio.substring(Math.max(0, limpio.length() - 4));
    }

    private Usuario findGestorDefault() {
        return usuarioRepository.findAll().stream()
                .filter(u -> u.isActivo() && "GESTOR".equals(u.getRol().name()))
                .findFirst()
                .orElse(null);
    }

    /**
     * Evita crear un ticket duplicado de una compra ya subida antes: un
     * reenvio accidental del MISMO ticket (p.ej. doble pulsacion de
     * "Enviar", o re-subir el mismo recibo otro dia por error).
     *
     * Desde que un ticket puede componerse de varias fotos (ver
     * odd/tasks/ticket-multi-foto.md, T1-T3), {@link #createOcrValidado}
     * llama a este metodo UNA sola vez por ticket, con el importe y la
     * fecha ya AGREGADOS de todas sus lineas — no una vez por foto. Esto ya
     * evita por diseno el problema que motivo originalmente este check
     * (varias fotos de UN MISMO ticket disparandose duplicado entre si): al
     * no haber ya una llamada por foto, no hay forma de que eso ocurra.
     * Verificado con test real en {@code TicketServiceCreateOcrValidadoIT}
     * (T4): un ticket de 2 fotos se crea sin excepcion, y un reenvio
     * completo del mismo ticket si se rechaza.
     *
     * Solo se activa si se conoce la tarjeta (sin tarjeta no hay señal fuerte
     * para distinguir un duplicado real de dos compras distintas parecidas).
     */
    private void verificarNoEsDuplicado(String ultimos4, LocalDateTime fechaHora, java.math.BigDecimal importeTotal) {
        if (ultimos4 == null || ultimos4.isBlank() || fechaHora == null || importeTotal == null) {
            return;
        }
        List<Ticket> duplicados = ticketRepository.findPosiblesDuplicados(
                ultimos4,
                fechaHora.minusMinutes(DUPLICADO_VENTANA_MINUTOS),
                fechaHora.plusMinutes(DUPLICADO_VENTANA_MINUTOS),
                importeTotal);
        if (!duplicados.isEmpty()) {
            throw new BusinessException(
                    "Ya existe un ticket con la misma tarjeta, fecha e importe — parece una foto repetida de la misma compra",
                    "duplicado");
        }
    }

    /**
     * Busca operaciones candidatas para el ticket en la ventana de fecha dada,
     * en orden de preferencia: tarjeta completa (exacta, sin riesgo de
     * colision de ultimos 4 digitos) > tarjeta por ultimos 4 (LIKE, cuando el
     * ticket no tiene una Tarjeta formal vinculada, o cuando la tiene pero el
     * numero exacto no encuentra nada, p.ej. porque el numero cambio en el
     * maestro tras importar; solo acepta operaciones de esa misma Tarjeta) > importe (si no hay ninguna tarjeta
     * conocida). Se reutiliza tanto para la busqueda estricta (+-2h) como para
     * la ampliada (+-24h) para que ambas respeten la misma prioridad de señal.
     * Con varias candidatas por ultimos 4, desempata {@link #elegirMejorCandidata}.
     * {@code objetivo} es el ticket o, al cotejar por lineas, la linea.
     */
    private List<Operacion> buscarCandidatas(Ticket ticket, Objetivo objetivo, LocalDateTime desde, LocalDateTime hasta) {
        return buscarPorNiveles(ticket, objetivo, desde, hasta, this::sinAnulaciones);
    }

    /**
     * El cargo de otro producto en la misma franja no es el del ticket (S12 y S13: un peaje con el repostaje,
     * o una gasolina con el lavado, caso #560), salvo que cuadren el importe o los litros: entonces lo que
     * esta mal leido es el producto y se coteja como siempre.
     */
    private List<Operacion> sinProductosAjenos(Ticket ticket, Objetivo objetivo, List<Operacion> candidatas) {
        return candidatas.stream()
                .filter(op -> (esPeaje(ticket)
                                ? op.getConceptoUnificado() == null || ConceptoUnificado.PEAJE.name().equals(op.getConceptoUnificado())
                                : compatibles(objetivo, op))
                        || mismosLitros(op, objetivo.litros())
                        || diffImporte(op, objetivo).compareTo(MARGEN_IMPORTE) < 0)
                .toList();
    }

    /**
     * Un cargo anulado y su anulacion no son un gasto real: nunca son candidatas.
     * El par se busca entre TODAS las operaciones de la tarjeta en esa factura,
     * no solo en la ventana, porque la anulacion puede caer fuera de ella.
     */
    private List<Operacion> sinAnulaciones(List<Operacion> candidatas) {
        java.util.Map<Long, java.util.Set<Long>> anuladasPorResumen = new java.util.HashMap<>();
        return candidatas.stream()
                .filter(op -> op.getTarjetaResumen() == null || op.getTarjetaResumen().getId() == null
                        || op.getFactura() == null
                        || !anuladasPorResumen
                                .computeIfAbsent(op.getTarjetaResumen().getId(),
                                        trId -> idsAnuladas(op.getFactura().getId(), trId))
                                .contains(op.getId()))
                .toList();
    }

    private java.util.Set<Long> idsAnuladas(Long facturaId, Long tarjetaResumenId) {
        return com.tecozam.bills.factura.domain.Anulaciones
                .emparejadas(operacionRepository.findByFacturaIdAndTarjetaResumenId(facturaId, tarjetaResumenId)).stream()
                .map(Operacion::getId)
                .collect(java.util.stream.Collectors.toSet());
    }

    /** Busqueda por niveles de señal; {@code filtro} se aplica a cada nivel antes de decidir si pasar al siguiente. */
    private List<Operacion> buscarPorNiveles(Ticket ticket, Objetivo objetivo, LocalDateTime desde, LocalDateTime hasta,
            java.util.function.UnaryOperator<List<Operacion>> filtroNivel) {
        java.util.function.UnaryOperator<List<Operacion>> filtro =
                lista -> sinProductosAjenos(ticket, objetivo, filtroNivel.apply(lista));
        Tarjeta tarjeta = ticket.getTarjeta();
        String numTarjetaCompleto = tarjeta != null ? tarjeta.getNumeroTarjeta() : null;
        if (numTarjetaCompleto != null && !numTarjetaCompleto.isBlank()) {
            List<Operacion> exactas = filtro.apply(
                    operacionRepository.findParaCotejoConTarjetaExacta(desde, hasta, numTarjetaCompleto, ticket.getId()));
            if (!exactas.isEmpty()) {
                return exactas;
            }
            // Fallback: los ultimos 4 salen de la Tarjeta, no del numTarjeta4ultimos
            // escrito a mano (createManual los rellena por separado).
            String limpio = numTarjetaCompleto.trim();
            String ultimos4 = limpio.substring(Math.max(0, limpio.length() - 4));
            // El LIKE por sufijo puede traer operaciones de otras tarjetas con el
            // mismo final: solo valen las del resumen vinculado a ESTA Tarjeta. Un
            // resumen sin Tarjeta solo existe tras reclasificar a VIAT (peajes).
            return filtro.apply(operacionRepository.findParaCotejoConTarjeta(desde, hasta, ultimos4, ticket.getId()).stream()
                    .filter(op -> esDeLaTarjeta(op, tarjeta))
                    .toList());
        }
        if (ticket.getNumTarjeta4ultimos() != null && !ticket.getNumTarjeta4ultimos().isBlank()) {
            return filtro.apply(operacionRepository.findParaCotejoConTarjeta(desde, hasta, ticket.getNumTarjeta4ultimos(), ticket.getId()));
        }
        return filtro.apply(operacionRepository.findParaCotejo(desde, hasta, objetivo.importe(), ticket.getId()));
    }

    private boolean esDeLaTarjeta(Operacion op, Tarjeta tarjeta) {
        Tarjeta delResumen = op.getTarjetaResumen() != null ? op.getTarjetaResumen().getTarjeta() : null;
        return delResumen != null && java.util.Objects.equals(delResumen.getId(), tarjeta.getId());
    }

    /**
     * Elige la candidata a cotejar cuando la busqueda por tarjeta+fecha devuelve
     * mas de una operacion (p.ej. diesel + AdBlue repostados casi a la vez, misma
     * tarjeta). Se desempata por cercania de importe: si la mas cercana lo esta
     * claramente mas que la segunda (al menos el doble de cerca), se elige esa;
     * si estan empatadas o demasiado cerca entre si, es ambiguo de verdad y se
     * deja para revision manual (MULTIPLE) en vez de arriesgar un cotejo erroneo.
     * Si varias cuadran con el importe del ticket (a menos de 0,10 €), gana la
     * mas cercana en hora. Antes que todo eso, los litros (v1.0.24, S2): si solo
     * una coincide a ±0,02 L, es esa; si coinciden varias, se desempata entre ellas.
     */
    private Operacion elegirMejorCandidata(List<Operacion> candidatas, Objetivo ticket) {
        if (candidatas.isEmpty()) {
            return null;
        }
        if (candidatas.size() == 1) {
            return candidatas.get(0);
        }
        List<Operacion> mismosLitros = candidatas.stream().filter(op -> mismosLitros(op, ticket.litros())).toList();
        if (mismosLitros.size() == 1) {
            return mismosLitros.get(0);
        }
        if (mismosLitros.size() > 1) {
            candidatas = mismosLitros;
        }

        List<Operacion> ordenadas = candidatas.stream()
                .sorted(Comparator.comparing(op -> diffImporte(op, ticket)))
                .toList();

        BigDecimal mejorDiff = diffImporte(ordenadas.get(0), ticket);
        BigDecimal segundaDiff = diffImporte(ordenadas.get(1), ticket);

        if (segundaDiff.compareTo(MARGEN_IMPORTE) < 0) {
            // Varias cuadran con el importe (dos prepagos de 50 € con la misma tarjeta): decide la hora
            return masCercanaEnHora(ordenadas.stream()
                    .filter(op -> diffImporte(op, ticket).compareTo(MARGEN_IMPORTE) < 0).toList(), ticket);
        }
        if (mejorDiff.compareTo(segundaDiff) == 0) {
            return null; // empate real, no hay forma de saber cual es
        }
        boolean claramenteMejor = segundaDiff.compareTo(mejorDiff.multiply(BigDecimal.valueOf(2))) >= 0;
        return claramenteMejor ? ordenadas.get(0) : null;
    }

    /** Misma tolerancia que OperacionRepository.findParaCotejo. */
    private static final BigDecimal MARGEN_IMPORTE = new BigDecimal("0.10");

    /** La mas cercana en hora al ticket y, si empatan, la de importe mas cercano; null si empatan en las dos. */
    private Operacion masCercanaEnHora(List<Operacion> candidatas, Objetivo ticket) {
        Comparator<Operacion> cercania = Comparator.<Operacion, java.time.Duration>comparing(op -> distanciaEnHora(op, ticket))
                .thenComparing(op -> diffImporte(op, ticket));
        List<Operacion> porHora = candidatas.stream().sorted(cercania).toList();
        return cercania.compare(porHora.get(0), porHora.get(1)) < 0 ? porHora.get(0) : null;
    }

    private java.time.Duration distanciaEnHora(Operacion op, Objetivo ticket) {
        return java.time.Duration.between(ticket.fechaHora(), op.getFechaHora()).abs();
    }

    private BigDecimal diffImporte(Operacion op, Objetivo ticket) {
        if (op.getImporteTotal() == null || ticket.importe() == null) {
            return BigDecimal.valueOf(Long.MAX_VALUE);
        }
        BigDecimal diff = op.getImporteTotal().subtract(ticket.importe()).abs();
        BigDecimal antesDeDescuento = op.importeAntesDeDescuento();
        return antesDeDescuento == null ? diff : diff.min(antesDeDescuento.subtract(ticket.importe()).abs());
    }

    private String describeDiscrepancia(String tipo, Objetivo ticket, Operacion op, int margenPct) {
        return switch (tipo) {
            case "PRECIO_NO_CONCUERDA" -> String.format(
                    "Importe ticket: %.2f€ vs operación: %.2f€ (diferencia >%d%%)",
                    ticket.importe(), op.getImporteTotal(), margenPct);
            case "LITROS_NO_COINCIDEN" -> String.format(
                    "Litros ticket: %.2f vs operación: %.2f (diferencia >10%%)",
                    ticket.litros(), op.getCantidad());
            case "FECHA_INCORRECTA" -> String.format(
                    "Fecha ticket: %s vs operación: %s (diferencia >%d min)",
                    ticket.fechaHora(), op.getFechaHora(), MINUTOS_LIMITE_DIFERENCIA_FECHA);
            default -> tipo;
        };
    }

    public TicketDTO marcarIncidencia(Long id, String observaciones, String tipoIncidencia, Long asignadoAId) {
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", id));
        ticket.setEstadoCotejo("INCIDENCIA");
        if (observaciones != null && !observaciones.isBlank()) {
            ticket.setObservaciones(observaciones);
        } else if (esObservacionAutomatica(ticket.getObservaciones())) {
            // La marca una persona: el cotejo ya no debe reintentarla ni reevaluarla sola
            ticket.setObservaciones("Revisada a mano. " + ticket.getObservaciones());
        }
        if (tipoIncidencia != null && !tipoIncidencia.isBlank()) {
            ticket.setTipoIncidencia(tipoIncidencia);
        }
        if (asignadoAId != null) {
            Usuario usuario = usuarioRepository.findById(asignadoAId)
                    .orElseThrow(() -> new ResourceNotFoundException("Usuario", asignadoAId));
            ticket.setAsignadoA(usuario);
        }
        Ticket saved = ticketRepository.save(ticket);
        log.info("Ticket marcado como incidencia: id={}", id);
        return toDTO(saved);
    }

    /**
     * Vinculo manual. Sin {@code lineaId}, el ticket (y en uno de varias lineas, su
     * linea principal) y COTEJADO, como siempre. Con {@code lineaId}, solo esa linea
     * (v1.0.24, S5): el ticket queda COTEJADO cuando todas sus lineas tienen operacion.
     */
    public TicketDTO vincularOperacion(Long id, Long operacionId, Long lineaId) {
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", id));
        TicketLinea linea = lineaId == null ? null : ticket.getLineas().stream()
                .filter(l -> lineaId.equals(l.getId())).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("TicketLinea", lineaId));
        Operacion actual = linea != null ? linea.getOperacionCotejada() : ticket.getOperacionCotejada();
        if (actual != null && !actual.getId().equals(operacionId)) {
            throw new BusinessException(linea != null
                    ? "Esta línea ya está vinculada a otra operación — desvincula el ticket primero si quieres cambiarla"
                    : "Este ticket ya está vinculado a otra operación — desvincúlalo primero si quieres cambiarla",
                    "operacionId");
        }
        Operacion operacion = operacionRepository.findById(operacionId)
                .orElseThrow(() -> new ResourceNotFoundException("Operacion", operacionId));

        boolean yaVinculadaAOtroTicket = ticketRepository.findByOperacionCotejadaIdActivos(operacionId).stream()
                .anyMatch(t -> !t.getId().equals(id));
        if (yaVinculadaAOtroTicket) {
            throw new BusinessException(
                    "Esta operación ya está vinculada a otro ticket — desvincúlala primero si quieres reasignarla",
                    "operacionId");
        }

        if (linea == null) {
            ticket.setOperacionCotejada(operacion);
            if (ticket.getLineas().size() > 1) {
                ticket.getLineas().get(ordenPrincipalPrimero(ticket.getLineas()).get(0)).setOperacionCotejada(operacion);
            }
            ticket.setEstadoCotejo("COTEJADO");
        } else {
            boolean enOtraLinea = ticket.getLineas().stream().anyMatch(l -> l != linea
                    && l.getOperacionCotejada() != null && operacionId.equals(l.getOperacionCotejada().getId()));
            if (enOtraLinea) {
                throw new BusinessException("Esta operación ya está vinculada a otra línea de este ticket", "operacionId");
            }
            linea.setOperacionCotejada(operacion);
            ticket.setOperacionCotejada(operacionPrincipal(ticket));
            if (ticket.getLineas().stream().allMatch(l -> l.getOperacionCotejada() != null)) {
                ticket.setEstadoCotejo("COTEJADO");
            }
        }
        Ticket saved = ticketRepository.save(ticket);
        log.info("Ticket {} vinculado manualmente a operacion {}{}", id, operacionId,
                linea != null ? " (linea " + lineaId + ")" : "");
        return toDTO(saved);
    }

    public TicketDTO resolverIncidencia(Long id, String notasResolucion) {
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket", id));
        if (notasResolucion != null && !notasResolucion.isBlank()) {
            ticket.setNotasResolucion(notasResolucion);
        }
        ticket.setResueltoEn(LocalDateTime.now());
        ticket.setEstadoCotejo(ticket.getOperacionCotejada() != null ? "COTEJADO" : "PENDIENTE");
        Ticket saved = ticketRepository.save(ticket);
        log.info("Incidencia resuelta en ticket: id={}", id);
        return toDTO(saved);
    }

    /**
     * Crea un ticket validado con PIN a partir de datos OCR ya extraídos.
     * Valida la asignación activa de tarjeta, el PIN y la categoría del recurso.
     * Intenta cotejo automático si el importe coincide con una operación pendiente.
     *
     * @param username     username del usuario autenticado
     * @param request      parámetros de validación (tarjetaId, pin, vehiculoId, etc.)
     * @param estacion     nombre de la estación detectado por OCR
     * @param fechaHora    fecha/hora detectada por OCR
     * @param importeTotal importe total detectado por OCR
     * @param litros       litros detectados por OCR (puede ser null)
     * @param precioLitro  precio por litro detectado por OCR (puede ser null)
     * @param producto     producto detectado por OCR (puede ser null)
     * @param numRecibo    número de recibo detectado por OCR (puede ser null)
     * @return TicketDTO del ticket creado
     */
    /**
     * Valida que el usuario tenga una asignacion activa de la tarjeta SIN crear ticket.
     * Se usa antes del OCR preview para evitar gastar OpenAI si la tarjeta no le corresponde.
     *
     * <p>FLEET-01: el PIN de la tarjeta ya no se valida en el flujo de subida de
     * tickets. El PIN existe unicamente a efectos de consulta para el operario.
     */
    @Transactional(readOnly = true)
    public void validarAsignacion(String username, Long tarjetaId) {
        Trabajador trabajador = usuarioCampoRepository.findByUsername(username)
                .map(u -> u.getTrabajador())
                .orElseGet(() -> usuarioRepository.findByUsername(username)
                        .map(Usuario::getTrabajador)
                        .orElse(null));
        if (trabajador == null) {
            throw new BusinessException("El usuario no tiene un trabajador asociado", "usuario");
        }

        tarjetaRepository.findById(tarjetaId)
                .orElseThrow(() -> new ResourceNotFoundException("Tarjeta", tarjetaId));

        tarjetaAsignacionRepository
                .findActivaByTarjetaIdAndTrabajadorId(tarjetaId, trabajador.getId(), LocalDate.now())
                .orElseThrow(() -> new BusinessException(
                        "No tienes asignación activa para esta tarjeta", "tarjetaId"));
    }

    public TicketDTO createOcrValidado(
            String username,
            CreateTicketOcrValidadoRequest request,
            List<LineaOcrDTO> lineas,
            List<MultipartFile> fotos) {

        if (lineas == null || lineas.isEmpty()) {
            throw new BusinessException("Se necesita al menos una línea de ticket", "lineas");
        }

        // Resolve trabajador del usuario actual (busca primero en usuarios_campo, luego legacy)
        Trabajador trabajador = usuarioCampoRepository.findByUsername(username)
                .map(u -> u.getTrabajador())
                .orElseGet(() -> usuarioRepository.findByUsername(username)
                        .map(Usuario::getTrabajador)
                        .orElse(null));
        if (trabajador == null) {
            throw new BusinessException("El usuario no tiene un trabajador asociado", "usuario");
        }

        // Verify tarjeta assignment (FLEET-01: ya no se valida PIN en el flujo de subida)
        Tarjeta tarjeta = tarjetaRepository.findById(request.tarjetaId())
                .orElseThrow(() -> new ResourceNotFoundException("Tarjeta", request.tarjetaId()));

        tarjetaAsignacionRepository
                .findActivaByTarjetaIdAndTrabajadorId(request.tarjetaId(), trabajador.getId(), LocalDate.now())
                .orElseThrow(() -> new BusinessException(
                        "No tienes asignación activa para esta tarjeta", "tarjetaId"));

        // Verify vehículo
        Vehiculo vehiculo = vehiculoRepository.findById(request.vehiculoId())
                .orElseThrow(() -> new ResourceNotFoundException("Vehiculo", request.vehiculoId()));

        if (CategoriaRecurso.VEHICULO.equals(request.categoriaRecurso())) {
            if (vehiculo.getMatricula() == null || vehiculo.getMatricula().isBlank()) {
                throw new BusinessException("El vehículo seleccionado no tiene matrícula", "vehiculoId");
            }
        } else if (CategoriaRecurso.INDUSTRIAL_MAQUINARIA.equals(request.categoriaRecurso())) {
            if (vehiculo.getCodigoObra() == null || vehiculo.getCodigoObra().isBlank()) {
                throw new BusinessException("El recurso industrial no tiene código de obra", "vehiculoId");
            }
        }

        // ── Agregados a nivel de Ticket, calculados a partir de las N lineas.
        // Un ticket de una linea se coteja con estos escalares; uno de varias,
        // linea a linea (v1.0.24, S5: la factura trae una operacion por
        // producto). importeTotal/litros se SUMAN (son cantidades); el resto
        // se toma de la primera linea.
        String estacion = lineas.get(0).estacion();
        LocalDateTime fechaHora = lineas.stream()
                .map(LineaOcrDTO::fechaHora)
                .filter(java.util.Objects::nonNull)
                .min(LocalDateTime::compareTo)
                // Sin fecha no se inventa: la hora de subida (UTC en el servidor) no es la del repostaje y no cotejaria
                .orElseThrow(() -> new BusinessException(
                        "El ticket no tiene fecha y hora: escríbelas antes de enviarlo", "fechaHora"));
        BigDecimal importeTotal = lineas.stream()
                .map(LineaOcrDTO::importeTotal)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal litros = lineas.stream()
                .map(LineaOcrDTO::litros)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (litros.compareTo(BigDecimal.ZERO) == 0 && lineas.stream().allMatch(l -> l.litros() == null)) {
            litros = null;
        }
        BigDecimal precioLitro = lineas.stream()
                .map(LineaOcrDTO::precioLitro)
                .filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
        String producto = lineas.stream()
                .map(LineaOcrDTO::producto)
                .filter(p -> p != null && !p.isBlank())
                .findFirst().orElse(null);
        String numRecibo = lineas.stream()
                .map(LineaOcrDTO::numRecibo)
                .filter(r -> r != null && !r.isBlank())
                .findFirst().orElse(null);

        // Build and save ticket
        String observacionesTicket = "OCR validado con PIN"
                + (numRecibo != null && !numRecibo.isBlank() ? " — Recibo: " + numRecibo : "");

        TipoGasto tipoGasto = request.tipoGasto() != null ? request.tipoGasto() : TipoGasto.COMBUSTIBLE;
        List<String> avisosPlausibilidad = plausibilidadValidator.validar(lineas, tipoGasto);
        boolean requiereRevisionManual = !avisosPlausibilidad.isEmpty();
        if (requiereRevisionManual) {
            observacionesTicket += " | Revisar: " + String.join(" / ", avisosPlausibilidad);
        }

        String ultimos4 = tarjeta.getNumeroTarjeta();
        if (ultimos4 != null && ultimos4.length() >= 4) {
            ultimos4 = ultimos4.substring(ultimos4.length() - 4);
        }

        verificarNoEsDuplicado(ultimos4, fechaHora, importeTotal);

        Ticket ticket = Ticket.builder()
                .origen("OCR_VALIDADO")
                .estadoCotejo("PENDIENTE")
                .trabajador(trabajador)
                .tarjeta(tarjeta)
                .vehiculo(vehiculo)
                .estacion(estacion == null || estacion.isBlank() ? "OCR" : estacion)
                .fechaHora(fechaHora)
                .importeTotal(importeTotal)
                .litros(litros)
                .precioLitro(precioLitro)
                .kms(request.kilometros())
                .concepto(producto)
                .tipoGasto(tipoGasto.name())
                .observaciones(observacionesTicket)
                .numTarjeta4ultimos(ultimos4)
                .requiereRevisionManual(requiereRevisionManual)
                .build();

        for (LineaOcrDTO l : lineas) {
            TicketLinea linea = TicketLinea.builder()
                    .ticket(ticket)
                    .estacion(l.estacion())
                    .fechaHora(l.fechaHora())
                    .producto(l.producto())
                    .numRecibo(l.numRecibo())
                    .matricula(l.matricula())
                    .kms(l.kms())
                    .litros(l.litros())
                    .precioLitro(l.precioLitro())
                    .importeTotal(l.importeTotal() != null ? l.importeTotal() : BigDecimal.ZERO)
                    .fotoIndice(l.fotoIndice())
                    .build();
            ticket.getLineas().add(linea);
        }

        ticket = ticketRepository.save(ticket);
        log.info("[OCR-VALIDADO] Ticket creado: id={} tarjeta={} trabajador={} lineas={}", ticket.getId(),
                request.tarjetaId(), trabajador.getId(), ticket.getLineas().size());

        guardarFotos(ticket, fotos);

        // Attempt auto-cotejo: mismo cotejo que el del lote (por lineas y con el respaldo por litros)
        try {
            Usuario gestorDefault = findGestorDefault();
            int margen = margenImportePct();
            Resultado resultado = cotejar(ticket, gestorDefault, margen, false);
            if (resultado == Resultado.SIN_CANDIDATAS) {
                resultado = reclamarDeTarjetasDistintas(ticket, gestorDefault, margen);
            }
            if (resultado == Resultado.SIN_CANDIDATAS) {
                resultado = cotejar(ticket, gestorDefault, margen, true);
            }
            if (resultado == Resultado.ENLAZADO) {
                ticket = ticketRepository.save(ticket);
                log.info("[OCR-VALIDADO] Cotejo automático: ticket={} operacion={} estado={}",
                        ticket.getId(), ticket.getOperacionCotejada().getId(), ticket.getEstadoCotejo());
            }
        } catch (Exception e) {
            log.warn("[OCR-VALIDADO] Error en cotejo automático para ticket={}: {}", ticket.getId(), e.getMessage());
        }

        return toDTO(ticket);
    }

    /**
     * Persiste cada foto subida (antes se descartaban tras el OCR) y enlaza
     * su ruta a TODAS las lineas que vinieron de esa foto (`fotoIndice`
     * coincide con la posicion dentro de {@code fotos}). Best-effort: un
     * fallo al guardar una foto concreta se loggea pero no aborta la
     * creacion del ticket (ya se guardo, y la foto no es la fuente de verdad
     * de los datos — ya estan en TicketLinea).
     */
    private void guardarFotos(Ticket ticket, List<MultipartFile> fotos) {
        if (fotos == null || fotos.isEmpty()) {
            return;
        }
        List<String> fallos = new java.util.ArrayList<>();
        for (int i = 0; i < fotos.size(); i++) {
            int indice = i;
            boolean usada = ticket.getLineas().stream()
                    .anyMatch(l -> l.getFotoIndice() != null && l.getFotoIndice() == indice);
            if (!usada) {
                continue;
            }
            try {
                String url = fileStorageService.saveTicketFoto(fotos.get(indice), ticket.getId(), indice);
                ticket.getLineas().stream()
                        .filter(l -> l.getFotoIndice() != null && l.getFotoIndice() == indice)
                        .forEach(l -> l.setFotoUrl(url));
            } catch (Exception e) {
                // Error y nota en el ticket: en silencio, los tickets quedaban sin foto y nadie lo veía (producción, 21/12)
                String motivo = e.getClass().getSimpleName() + ": " + e.getMessage();
                log.error("[OCR-VALIDADO] No se pudo guardar la foto {} del ticket {}: {}", indice, ticket.getId(), motivo);
                fallos.add("foto " + (indice + 1) + ", " + motivo);
            }
        }
        if (!fallos.isEmpty()) {
            ticket.setObservaciones(ticket.getObservaciones()
                    + " | Foto no guardada en el servidor (" + String.join("; ", fallos) + ")");
        }
        ticketRepository.save(ticket);
    }

    private TicketDTO toDTO(Ticket t) {
        return new TicketDTO(
                t.getId(),
                t.getOrigen(),
                t.getProveedor() != null ? t.getProveedor().getId() : null,
                t.getProveedor() != null ? t.getProveedor().getNombre() : null,
                t.getTrabajador() != null ? t.getTrabajador().getId() : null,
                t.getTrabajador() != null ? t.getTrabajador().getNombre() + " " + t.getTrabajador().getApellidos() : null,
                t.getTarjeta() != null ? t.getTarjeta().getId() : null,
                t.getVehiculo() != null ? t.getVehiculo().getId() : null,
                t.getEstacion(),
                t.getDireccion(),
                t.getFechaHora(),
                t.getNumTarjeta4ultimos(),
                t.getMatricula(),
                t.getKms(),
                t.getProducto(),
                t.getLitros(),
                t.getPrecioLitro(),
                t.getImporteTotal(),
                t.getNumRecibo(),
                t.getNifEstacion(),
                t.getImagenUrl(),
                t.getConcepto(),
                t.getTipoGasto(),
                t.getObservaciones(),
                t.getEstadoCotejo(),
                t.getOperacionCotejada() != null ? t.getOperacionCotejada().getId() : null,
                t.getTipoIncidencia(),
                t.getAsignadoA() != null ? t.getAsignadoA().getId() : null,
                t.getAsignadoA() != null ? t.getAsignadoA().getUsername() : null,
                t.getNotasResolucion(),
                t.getResueltoEn(),
                t.getCreadoEn(),
                t.isRequiereRevisionManual(),
                t.getLineas().stream().map(this::toLineaDTO).toList()
        );
    }

    private TicketDTO.TicketLineaDTO toLineaDTO(TicketLinea l) {
        Operacion op = l.getOperacionCotejada();
        return new TicketDTO.TicketLineaDTO(
                l.getId(),
                l.getFotoIndice(),
                l.getEstacion(),
                l.getFechaHora(),
                l.getProducto(),
                l.getLitros(),
                l.getPrecioLitro(),
                l.getImporteTotal(),
                l.getNumRecibo(),
                l.getMatricula(),
                // fotoUrl en TicketLinea es una ruta en disco (ver obtenerFotoLinea);
                // al cliente le exponemos el endpoint que la sirve, no la ruta cruda.
                l.getFotoUrl() != null ? "/api/tickets/lineas/" + l.getId() + "/foto" : null,
                op != null ? op.getId() : null,
                op != null ? new TicketDTO.OperacionResumenDTO(op.getImporte(), op.getImporteTotal(), op.getCantidad(),
                        op.getFechaHora(), op.getConceptoOriginal()) : null
        );
    }
}
