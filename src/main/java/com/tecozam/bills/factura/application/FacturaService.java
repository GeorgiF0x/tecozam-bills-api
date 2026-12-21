package com.tecozam.bills.factura.application;

import com.tecozam.bills.admin.application.ConfiguracionImportService;
import com.tecozam.bills.admin.application.ReclasificarTarjetasAViatService;
import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import com.tecozam.bills.factura.dto.FacturaDTO;
import com.tecozam.bills.factura.dto.ImportarFacturaResponse;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParseResult;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParser;
import com.tecozam.bills.factura.infrastructure.parser.FacturaParserFactory;
import com.tecozam.bills.factura.infrastructure.persistence.FacturaRepository;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.proveedor.infrastructure.persistence.ProveedorRepository;
import com.tecozam.bills.shared.domain.Textos;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.shared.infrastructure.exception.DuplicateResourceException;
import com.tecozam.bills.shared.infrastructure.exception.ResourceNotFoundException;
import com.tecozam.bills.shared.infrastructure.storage.FileStorageService;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.tarjeta.domain.TarjetaNumeroNormalizer;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaAsignacionRepository;
import com.tecozam.bills.tarjeta.infrastructure.persistence.TarjetaRepository;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.ticket.application.TicketService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;

@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class FacturaService {

    private final FacturaRepository facturaRepository;
    private final ProveedorRepository proveedorRepository;
    private final TarjetaRepository tarjetaRepository;
    private final TarjetaAsignacionRepository tarjetaAsignacionRepository;
    private final FacturaParserFactory parserFactory;
    private final FileStorageService fileStorageService;
    private final TicketService ticketService;
    private final FacturaImportValidator facturaImportValidator;
    private final ConfiguracionImportService configuracionImportService;
    private final ReclasificarTarjetasAViatService reclasificarTarjetasAViatService;
    private final PlatformTransactionManager transactionManager;

    /**
     * Importa una factura (PDF o Excel) y opcionalmente un extracto PDF, para
     * un proveedor dado.
     *
     * @param proveedorId  ID del proveedor
     * @param facturaPdf   archivo de la factura (.pdf, .xlsx o .xls)
     * @param extractoPdf  archivo PDF del extracto (opcional, sólo MOEVE)
     * @return estadísticas de la importación
     */
    public ImportarFacturaResponse importar(Long proveedorId, MultipartFile facturaPdf,
            MultipartFile extractoPdf) {

        // 1. Verificar proveedor
        Proveedor proveedor = proveedorRepository.findById(proveedorId)
                .orElseThrow(() -> new ResourceNotFoundException("Proveedor", proveedorId));

        // 2. Validar formato (PDF o Excel; otros formatos como imagenes o Word
        // quedan fuera porque ni el parser determinista ni el LLM saben leerlos)
        if (facturaPdf == null || facturaPdf.isEmpty()) {
            throw new IllegalArgumentException("El archivo de factura es obligatorio");
        }
        String nombreArchivo = facturaPdf.getOriginalFilename() == null
                ? "" : facturaPdf.getOriginalFilename().toLowerCase();
        boolean esFormatoAceptado = nombreArchivo.endsWith(".pdf")
                || nombreArchivo.endsWith(".xlsx") || nombreArchivo.endsWith(".xls");
        if (!esFormatoAceptado) {
            throw new IllegalArgumentException("El archivo debe ser un PDF o un Excel (.xlsx, .xls)");
        }

        // 3. Validacion previa de extracto obligatorio para MOEVE/CEPSA
        String codigoUpper = proveedor.getCodigo() == null ? "" : proveedor.getCodigo().toUpperCase();
        boolean esCepsaMoeve = codigoUpper.contains("MOEVE") || codigoUpper.contains("CEPSA");
        boolean requiereExtracto = esCepsaMoeve;
        boolean tieneExtracto = extractoPdf != null && !extractoPdf.isEmpty();
        if (requiereExtracto && !tieneExtracto) {
            throw new BusinessException(
                    "Para facturas de " + proveedor.getNombre()
                            + " es obligatorio adjuntar el extracto (PDF o Excel) junto con la factura.");
        }

        // 4. Parsear
        boolean modoLlmActivo = configuracionImportService.obtener().modoLlmActivo();
        MultipartFile extracto = tieneExtracto ? extractoPdf : null;
        Lectura lectura = modoLlmActivo
                ? parsearConIaYRespaldo(proveedor, facturaPdf, extracto)
                : new Lectura(parsear(parserFactory.getParser(proveedor.getCodigo(), false), proveedor, facturaPdf, extracto), false);

        Factura factura = lectura.resultado().getFactura();
        factura.setProveedor(proveedor);
        factura.setNombreCliente("TECOZAM SERVICIOS Y CONSTRUCCIONES S.L.");

        // 4. Verificar que se pudo extraer el número de factura. Sin esto, el
        // INSERT posterior falla con una violación NOT NULL cruda (SQL Error
        // 515) que no dice nada útil al usuario y deja la transacción a medias
        // tras crear tarjetas nuevas en el maestro (rollback silencioso).
        if (factura.getNumFactura() == null || factura.getNumFactura().isBlank()) {
            throw new BusinessException(
                    "No se pudo leer el número de factura del PDF para " + proveedor.getNombre()
                            + ". Revisa que el archivo sea la factura correcta o contacta con soporte.");
        }

        // 4b. Verificar duplicado
        if (factura.getNumFactura() != null
                && facturaRepository.existsByNumFacturaAndProveedorId(factura.getNumFactura(), proveedorId)) {
            throw new DuplicateResourceException("Factura", "numFactura", factura.getNumFactura());
        }

        // 5. Guardar PDF físicamente
        try {
            String ruta = fileStorageService.saveFactura(facturaPdf, proveedor.getCodigo(),
                    factura.getNumFactura() != null ? factura.getNumFactura() : "sin_numero");
            factura.setRutaPdf(ruta);
        } catch (Exception e) {
            log.warn("[FacturaService] No se pudo guardar el PDF: {}", e.getMessage());
            // No es bloqueante — continuamos
        }

        // 6. Vincular tarjetas del maestro a los TarjetaResumen
        // Aplicamos TarjetaNumeroNormalizer para que el numero canonico sea el mismo
        // entre import de Excel y factura PDF (resuelve BILLS-11: duplicados por
        // normalizacion divergente).
        List<Tarjeta> tarjetasTocadas = new java.util.ArrayList<>();
        List<String> tarjetasNuevas = new java.util.ArrayList<>();
        for (TarjetaResumen tr : factura.getTarjetaResumenes()) {
            if (tr.getNumTarjeta() != null) {
                String canonico = TarjetaNumeroNormalizer.canonical(tr.getNumTarjeta(), proveedor.getCodigo());
                tr.setNumTarjeta(canonico);
                Tarjeta tarjeta = tarjetaRepository.findByNumeroTarjeta(canonico)
                        .map(this::restaurarSiEliminada)
                        .orElseGet(() -> {
                            tarjetasNuevas.add(canonico);
                            return crearTarjetaEnMaestro(canonico, tr, proveedor);
                        });
                tr.setTarjeta(tarjeta);
                tarjetasTocadas.add(tarjeta);

                // NEW-12: si la tarjeta tiene una asignación activa en el maestro,
                // copiamos el nombre del trabajador como conductor del resumen para
                // que se vea en el detalle de la factura sin tener que consultar el
                // maestro aparte.
                if (tr.getConductor() == null || tr.getConductor().isBlank()) {
                    tarjetaAsignacionRepository
                            .findActivaByTarjetaId(tarjeta.getId(), LocalDate.now())
                            .ifPresent(asig -> {
                                Trabajador t = asig.getTrabajador();
                                if (t != null) {
                                    String nombreCompleto = (t.getNombre() == null ? "" : t.getNombre())
                                            + " "
                                            + (t.getApellidos() == null ? "" : t.getApellidos());
                                    tr.setConductor(nombreCompleto.trim());
                                }
                            });
                }
            }
        }

        // 6b. Validar plausibilidad de los datos parseados. No bloquea la
        // importacion — un formato de factura no visto antes puede hacer que
        // el parser lea mal un campo EN SILENCIO (mismo patron que el bug real
        // de litros duplicados), y sin este chequeo ese dato entraria al
        // cotejo sin que nadie se entere hasta que un ticket real lo revela.
        List<String> avisos = facturaImportValidator.validar(factura);
        if (!avisos.isEmpty()) {
            factura.setAvisosImport(String.join("\n", avisos));
            avisos.forEach(a -> log.warn("[FacturaService] Aviso de plausibilidad: {}", a));

            // Con modo LLM, los avisos SI bloquean el cotejo automatico (ver
            // odd/tasks/import-llm-switch.md): la factura se persiste para que
            // no se pierda el trabajo de import, pero queda fuera de
            // OperacionRepository.findParaCotejo* hasta revision manual. En
            // modo regex (por defecto) el comportamiento no cambia: los avisos
            // siguen siendo solo informativos, tambien cuando en modo LLM se
            // acaba usando la lectura del lector propio.
            if (lectura.porIa()) {
                factura.setRequiereRevisionManual(true);
                log.warn("[FacturaService] Factura marcada para revision manual (modo LLM + avisos de plausibilidad)");
            }
        }

        // 7. Persistir
        factura = facturaRepository.save(factura);

        // Estadísticas
        int numTarjetas    = factura.getTarjetaResumenes().size();
        int numOperaciones = factura.getTarjetaResumenes().stream()
                .mapToInt(tr -> tr.getOperaciones().size())
                .sum();

        log.info("[FacturaService] Factura {} importada: {} tarjetas, {} operaciones, {} avisos",
                factura.getNumFactura(), numTarjetas, numOperaciones, avisos.size());

        // 7b. Reclasificación automática TARJETA->VIAT para Cepsa/Moeve, por
        // historial real de operaciones (3+ operaciones y 100% peaje — ver
        // odd/tasks/bugs-fecha-nan-y-reclasificacion-cepsa.md), limitada a las
        // tarjetas tocadas por ESTA factura, y 8. re-cotejo de los pendientes.
        // Las dos, despues del commit del import y cada una en su transaccion:
        // dentro de la del import, un fallo la dejaba rollback-only y se perdia
        // la factura entera con un 500 aunque aqui se capturase.
        List<Tarjeta> aReclasificar = esCepsaMoeve ? tarjetasTocadas : List.of();
        trasGuardarElImport(() -> {
            if (!aReclasificar.isEmpty()) {
                enTransaccionPropia("reclasificación automática TARJETA->VIAT", () -> reclasificarTarjetasAViatService
                        .reclasificarTarjetasTocadas(aReclasificar, false, "sistema (import automatico)"));
            }
            enTransaccionPropia("cotejo", ticketService::cotejarPendientes);
        });

        String mensaje = avisos.isEmpty()
                ? "Factura importada correctamente"
                : "Factura importada con " + avisos.size()
                        + " aviso(s) — revisa el detalle antes de confiar en el cotejo automático.";

        return new ImportarFacturaResponse(
                factura.getId(),
                factura.getNumFactura(),
                proveedor.getNombre(),
                numTarjetas,
                numOperaciones,
                factura.getRutaPdf(),
                mensaje,
                avisos,
                tarjetasNuevas
        );
    }

    private FacturaParseResult parsear(FacturaParser parser, Proveedor proveedor,
            MultipartFile facturaPdf, MultipartFile extracto) {
        try {
            return parser.parse(facturaPdf.getInputStream(), extracto != null ? extracto.getInputStream() : null);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("[FacturaService] Error parseando PDF para proveedor {}: {}", proveedor.getCodigo(), e.getMessage(), e);
            throw new BusinessException(
                    "No se pudo procesar el PDF de la factura. Verifica que el archivo sea correcto y vuelve a intentarlo."
                            + " Detalle tecnico: " + e.getMessage());
        }
    }

    /**
     * Modo IA con el lector propio del proveedor de respaldo. La IA sigue siendo
     * la lectura por defecto (aguanta los cambios de formato), pero una factura
     * grande no cabe en su respuesta: con la factura real A260737025 (41 paginas)
     * leyo 8 de 687 operaciones. Si su lectura no cuadra con el total impreso, se
     * prueba el lector propio y se usa si el si cuadra; si la IA falla, se usa el
     * lector propio si sabe leerla. Si el formato ha cambiado y el lector propio
     * no lo entiende, se queda la IA con sus avisos, como hasta ahora.
     */
    /** Lo leido y si lo leyo la IA (sus avisos bloquean el cotejo; los del lector propio, no). */
    private record Lectura(FacturaParseResult resultado, boolean porIa) {}

    private Lectura parsearConIaYRespaldo(Proveedor proveedor, MultipartFile facturaPdf,
            MultipartFile extracto) {
        FacturaParser lectorPropio = parserFactory.getParser(proveedor.getCodigo(), false);
        FacturaParseResult ia;
        try {
            ia = parsear(parserFactory.getParser(proveedor.getCodigo(), true), proveedor, facturaPdf, extracto);
        } catch (BusinessException errorIa) {
            FacturaParseResult propio = leerConLectorPropio(lectorPropio, facturaPdf, extracto);
            if (propio == null) {
                throw errorIa;
            }
            log.warn("[FacturaService] La IA no pudo leer la factura ({}); se usa el lector propio", errorIa.getMessage());
            return new Lectura(propio, false);
        }
        if (facturaImportValidator.cuadraConTotal(ia.getFactura())) {
            return new Lectura(ia, true);
        }
        FacturaParseResult propio = leerConLectorPropio(lectorPropio, facturaPdf, extracto);
        if (propio != null && facturaImportValidator.cuadraConTotal(propio.getFactura())) {
            log.warn("[FacturaService] La lectura de la IA de la factura {} no cuadra con el total; se usa el lector propio",
                    propio.getFactura().getNumFactura());
            return new Lectura(propio, false);
        }
        log.warn("[FacturaService] Ni la IA ni el lector propio cuadran con el total; se queda la lectura de la IA");
        return new Lectura(ia, true);
    }

    /** null si el lector propio no entiende el archivo (formato nuevo, Excel...). */
    private FacturaParseResult leerConLectorPropio(FacturaParser lectorPropio, MultipartFile facturaPdf,
            MultipartFile extracto) {
        try {
            return lectorPropio.parse(facturaPdf.getInputStream(), extracto != null ? extracto.getInputStream() : null);
        } catch (Exception e) {
            log.info("[FacturaService] El lector propio no puede leer esta factura: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Cotejo tras marcar una factura como revisada. Corre fuera de cualquier
     * transaccion: {@code TicketService.cotejarPendientes} abre la suya y, si
     * falla, solo se registra en el log, sin revertir el cambio ya guardado
     * por {@link #marcarRevisada}. (El import coteja tras su propio commit, ver
     * {@link #trasGuardarElImport}.)
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void recotejarPendientes() {
        cotejarPendientesAsync();
    }

    private void cotejarPendientesAsync() {
        try {
            ticketService.cotejarPendientes();
        } catch (Exception e) {
            log.warn("[FacturaService] Error en cotejo: {}", e.getMessage());
        }
    }

    /** Tras el commit de la transaccion en curso; sin transaccion (tests unitarios), ya. */
    private void trasGuardarElImport(Runnable tarea) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            tarea.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                tarea.run();
            }
        });
    }

    /** REQUIRES_NEW: despues de un commit la transaccion anterior sigue enlazada y no admite escrituras. */
    private void enTransaccionPropia(String que, Runnable accion) {
        try {
            TransactionTemplate transaccion = new TransactionTemplate(transactionManager);
            transaccion.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            transaccion.executeWithoutResult(estado -> accion.run());
        } catch (Exception e) {
            log.warn("[FacturaService] Error en {} tras importar (la factura ya está guardada): {}", que, e.getMessage(), e);
        }
    }

    /**
     * Lista facturas, opcionalmente filtradas por proveedor.
     */
    @Transactional(readOnly = true)
    public List<FacturaDTO> findAll(Long proveedorId) {
        List<Factura> facturas = proveedorId != null
                ? facturaRepository.findByProveedorIdOrderByFechaDesc(proveedorId)
                : facturaRepository.findAllConProveedor();
        // Contadas en la BD: cargar las operaciones de cada factura para contarlas tardaba segundos
        java.util.Map<Long, Long> tarjetas = porFactura(facturaRepository.contarTarjetasPorFactura());
        java.util.Map<Long, Long> operaciones = porFactura(facturaRepository.contarOperacionesPorFactura());
        return facturas.stream()
                .map(f -> toDTO(f, tarjetas.getOrDefault(f.getId(), 0L).intValue(),
                        operaciones.getOrDefault(f.getId(), 0L).intValue()))
                .toList();
    }

    private static java.util.Map<Long, Long> porFactura(List<Object[]> filas) {
        return filas.stream().collect(java.util.stream.Collectors.toMap(r -> (Long) r[0], r -> (Long) r[1]));
    }

    /**
     * Obtiene una factura por ID.
     */
    @Transactional(readOnly = true)
    public FacturaDTO findById(Long id) {
        Factura factura = facturaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Factura", id));
        return toDTO(factura);
    }

    /**
     * Una persona ha revisado los avisos de una factura importada en modo IA:
     * la devuelve al cotejo automatico (odd/tasks/paquete-cotejo-b.md, S3).
     * Solo guarda el flag, en su propia transaccion; el cotejo lo lanza el
     * controller despues con {@link #recotejarPendientes}, para que un fallo
     * del cotejo no revierta este cambio.
     */
    public FacturaDTO marcarRevisada(Long id) {
        Factura factura = facturaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Factura", id));
        factura.setRequiereRevisionManual(false);
        factura = facturaRepository.save(factura);
        log.info("[FacturaService] Factura {} marcada como revisada (id={})", factura.getNumFactura(), id);
        return toDTO(factura);
    }

    /**
     * Marca como revisadas varias facturas de golpe, desde la seleccion del
     * listado. Atomico como {@link #eliminarMasivo}: si un id no existe, no se
     * marca ninguna. Igual que {@link #marcarRevisada}, no coteja: el
     * controller lanza {@link #recotejarPendientes} una sola vez al final.
     */
    public void marcarRevisadas(List<Long> ids) {
        for (Long id : new java.util.LinkedHashSet<>(ids)) {
            marcarRevisada(id);
        }
    }

    /**
     * Elimina una factura junto con sus tarjetaResumenes, operaciones y conceptos
     * (cascade JPA). Los tickets que estaban cotejados contra operaciones de esta
     * factura se desvinculan y vuelven al estado PENDIENTE para que puedan
     * recotejarse contra una factura futura. El PDF físico también se borra
     * best-effort (si falla, la transacción no se revierte).
     */
    public void eliminar(Long id) {
        Factura factura = facturaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Factura", id));

        int ticketsDesvinculados = ticketService.desvincularPorFactura(id);
        if (ticketsDesvinculados > 0) {
            log.info("[FacturaService] {} tickets desvinculados de factura {}",
                    ticketsDesvinculados, id);
        }

        String rutaPdf = factura.getRutaPdf();
        facturaRepository.delete(factura);

        if (rutaPdf != null && !rutaPdf.isBlank()) {
            try {
                fileStorageService.borrarFactura(rutaPdf);
            } catch (Exception e) {
                log.warn("[FacturaService] No se pudo borrar el PDF '{}': {}", rutaPdf, e.getMessage());
            }
        }
        log.info("[FacturaService] Factura {} eliminada (id={})", factura.getNumFactura(), id);
    }

    /**
     * Borrado en lote de facturas. Atómico: hereda la transacción de clase, así
     * que si {@link #eliminar(Long)} lanza una excepción para cualquier id del
     * lote (ej. {@link ResourceNotFoundException}), se propaga sin capturarla y
     * la transacción entera revierte — no queda nada a medio borrar. Los ids
     * duplicados se deduplican antes de procesar, ya que un segundo intento de
     * borrar un id ya eliminado en el mismo lote lanzaría una excepción
     * espuria y revertiría el lote entero sin motivo real.
     */
    public void eliminarMasivo(List<Long> ids) {
        for (Long id : new java.util.LinkedHashSet<>(ids)) {
            eliminar(id);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // HELPERS
    // ─────────────────────────────────────────────────────────────────────────

    // Mismo bug ya corregido en ListadoTarjetasImportService: findByNumeroTarjeta
    // no filtra por eliminadoEn, asi que puede devolver una tarjeta soft-deleted.
    // Sin este restore() quedaria vinculada a la factura pero invisible en todos
    // los listados (que si filtran eliminadoEn IS NULL).
    private Tarjeta restaurarSiEliminada(Tarjeta tarjeta) {
        if (tarjeta.isEliminado()) {
            tarjeta.restore();
            return tarjetaRepository.save(tarjeta);
        }
        return tarjeta;
    }

    /**
     * Se sigue creando sola para no bloquear el import, pero marcada para que la
     * web avise y sugiera el trabajador por lo que trae su bloque de la factura
     * (v1.0.24, caso real: Repsol cambio la 3606 de un operario por la 4141).
     */
    private Tarjeta crearTarjetaEnMaestro(String numTarjeta, TarjetaResumen tr, Proveedor proveedor) {
        log.info("[FacturaService] Creando nueva tarjeta en maestro: {}", numTarjeta);
        String alias = Textos.recortar(tr.getAlias(), 100);
        Tarjeta tarjeta = Tarjeta.builder()
                .numeroTarjeta(numTarjeta)
                .alias(alias)
                .proveedor(proveedor)
                .activa(true)
                .creadaDesdeFactura(true)
                .aliasFactura(alias)
                .conductorFactura(Textos.recortar(tr.getConductor(), 200))
                .build();
        return tarjetaRepository.save(tarjeta);
    }

    private FacturaDTO toDTO(Factura f) {
        int numTarjetas = f.getTarjetaResumenes() != null ? f.getTarjetaResumenes().size() : 0;
        int numOperaciones = f.getTarjetaResumenes() != null
                ? f.getTarjetaResumenes().stream().mapToInt(tr -> tr.getOperaciones().size()).sum()
                : 0;
        return toDTO(f, numTarjetas, numOperaciones);
    }

    private FacturaDTO toDTO(Factura f, int numTarjetas, int numOperaciones) {
        return new FacturaDTO(
                f.getId(),
                f.getProveedor() != null ? f.getProveedor().getId() : null,
                f.getProveedor() != null ? f.getProveedor().getNombre() : null,
                f.getNumFactura(),
                f.getFecha(),
                f.getPeriodoDesde(),
                f.getPeriodoHasta(),
                f.getNumCuenta(),
                f.getNifCliente(),
                f.getNombreCliente(),
                f.getBaseImponible(),
                f.getTotalIva(),
                f.getTotalFactura(),
                f.getVencimiento(),
                f.getRutaPdf(),
                f.getCreadoEn(),
                f.getCreadoPor(),
                numTarjetas,
                numOperaciones,
                f.getAvisosImport() != null && !f.getAvisosImport().isBlank()
                        ? List.of(f.getAvisosImport().split("\n"))
                        : List.of(),
                f.isRequiereRevisionManual()
        );
    }
}
