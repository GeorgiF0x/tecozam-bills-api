package com.tecozam.bills.auth.application;

import com.tecozam.bills.auth.dto.CrearUsuarioCampoRequest;
import com.tecozam.bills.auth.dto.CrearUsuarioOficinaRequest;
import com.tecozam.bills.auth.dto.ImportUsuariosReportDTO;
import com.tecozam.bills.auth.infrastructure.import_.FilaUsuarioImportada;
import com.tecozam.bills.auth.infrastructure.import_.UsuarioXlsxRowParser;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioOficinaRepository;
import com.tecozam.bills.shared.infrastructure.exception.BusinessException;
import com.tecozam.bills.trabajador.application.TrabajadorService;
import com.tecozam.bills.trabajador.dto.TrabajadorDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.Optional;

/**
 * Orquestador del import masivo de Excel para Usuarios (oficina y campo en
 * el mismo archivo, columna Tipo) — mismo patron que
 * {@code VehiculoImportService}, ver odd/tasks/maestros-import-masivo.md T5.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UsuarioImportService {

    private final UsuarioXlsxRowParser parser;
    private final UsuarioOficinaRepository usuarioOficinaRepository;
    private final UsuarioCampoRepository usuarioCampoRepository;
    private final UsuarioOficinaService usuarioOficinaService;
    private final UsuarioCampoService usuarioCampoService;
    private final TrabajadorService trabajadorService;

    @Transactional
    public ImportUsuariosReportDTO importar(MultipartFile file) {
        long inicio = System.currentTimeMillis();
        validarArchivo(file);

        int creados = 0;
        int existentes = 0;
        List<String> errores = new ArrayList<>();
        List<String> avisos = new ArrayList<>();

        try (InputStream in = file.getInputStream();
             Workbook wb = WorkbookFactory.create(in)) {
            Sheet hoja = wb.getSheetAt(0);
            Map<String, Integer> headers = parser.leerCabeceras(hoja);
            for (Row row : hoja) {
                if (row.getRowNum() == 0) continue;
                Optional<FilaUsuarioImportada> parsed = parser.parse(row, headers);
                if (parsed.isEmpty()) continue;
                FilaUsuarioImportada fila = parsed.get();

                if (!fila.esValida()) {
                    errores.add("Usuario " + fila.username() + " — " + fila.errorValidacion());
                    continue;
                }

                if (procesarFilaValidada(fila, avisos)) {
                    existentes++;
                } else {
                    creados++;
                }
            }
        } catch (IOException e) {
            throw new BusinessException("Excel inválido o ilegible", e);
        }

        long duracion = System.currentTimeMillis() - inicio;
        log.info("Import usuarios: creados={}, existentes={}, errores={}, duracion={}ms",
                creados, existentes, errores.size(), duracion);
        return new ImportUsuariosReportDTO(creados, existentes, errores, duracion, avisos);
    }

    /**
     * Procesa una fila YA VALIDADA (cuenta como existente o crea el
     * usuario). Extraido para que el import PDF+IA de usuarios pueda
     * reusarlo tras su propia pantalla de revision, sin duplicar dedupe/alta.
     *
     * @param avisos recibe el aviso si el operario se crea con una ficha nueva
     *               habiendo fichas parecidas (posible ficha duplicada)
     * @return true si la fila ya existia (no se creo nada nuevo)
     */
    public boolean procesarFilaValidada(FilaUsuarioImportada fila, List<String> avisos) {
        if (existeYa(fila)) {
            return true;
        }
        crear(fila, avisos);
        return false;
    }

    private boolean existeYa(FilaUsuarioImportada fila) {
        return "OFICINA".equals(fila.tipo())
                ? usuarioOficinaRepository.existsByUsername(fila.username())
                : usuarioCampoRepository.existsByUsername(fila.username());
    }

    private void crear(FilaUsuarioImportada fila, List<String> avisos) {
        if ("OFICINA".equals(fila.tipo())) {
            usuarioOficinaService.crear(new CrearUsuarioOficinaRequest(
                    fila.username(), fila.password(), blankToNull(fila.email()),
                    fila.nombre(), blankToNull(fila.dni()), fila.rol()));
        } else {
            // Se miran antes del alta: si el alta crea una ficha nueva habiendo parecidas, el informe lo avisa (caso Jorge Espadas).
            List<TrabajadorDTO> parecidas = trabajadorService.parecidos(
                    fila.nombre(), blankToNull(fila.apellidos()), blankToNull(fila.dni()));
            usuarioCampoService.crear(new CrearUsuarioCampoRequest(
                    fila.username(), fila.password(), fila.nombre(),
                    blankToNull(fila.apellidos()), blankToNull(fila.dni()), blankToNull(fila.telefono()), null));
            if (!parecidas.isEmpty()) avisos.add(avisoFichaParecida(fila, parecidas));
        }
    }

    private static String avisoFichaParecida(FilaUsuarioImportada fila, List<TrabajadorDTO> parecidas) {
        String nueva = (fila.nombre() + " " + (fila.apellidos() != null ? fila.apellidos() : "")).trim();
        String existentes = parecidas.stream()
                .map(t -> "«" + (t.nombre() + " " + t.apellidos()).trim() + "»")
                .collect(Collectors.joining(", "));
        return "Usuario " + fila.username() + ": se ha creado una ficha de trabajador nueva para «" + nueva + "», pero ya "
                + (parecidas.size() == 1 ? "existe " : "existen ") + existentes
                + ". Si es la misma persona, fusiona las fichas en Datos maestros, Trabajadores.";
    }

    private String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s;
    }

    private void validarArchivo(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("El archivo es obligatorio");
        }
        if (file.getSize() > 10L * 1024 * 1024) {
            throw new BusinessException("El archivo no puede superar 10 MB");
        }
    }
}
