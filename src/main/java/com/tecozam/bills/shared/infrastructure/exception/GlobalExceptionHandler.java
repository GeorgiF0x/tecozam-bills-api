package com.tecozam.bills.shared.infrastructure.exception;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.apache.catalina.connector.ClientAbortException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleResourceNotFound(
            ResourceNotFoundException ex, WebRequest request) {
        return buildResponse(HttpStatus.NOT_FOUND, ex.getMessage(), request, null);
    }

    @ExceptionHandler(DuplicateResourceException.class)
    public ResponseEntity<ErrorResponse> handleDuplicateResource(
            DuplicateResourceException ex, WebRequest request) {
        Map<String, String> fieldErrors = null;
        if (ex.getField() != null) {
            fieldErrors = Map.of(ex.getField(), ex.getMessage());
        }
        return buildResponse(HttpStatus.CONFLICT, ex.getMessage(), request, fieldErrors);
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusiness(
            BusinessException ex, WebRequest request) {
        Map<String, String> fieldErrors = null;
        if (ex.getField() != null) {
            fieldErrors = Map.of(ex.getField(), ex.getMessage());
        }
        return buildResponse(HttpStatus.BAD_REQUEST, ex.getMessage(), request, fieldErrors);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(
            MethodArgumentNotValidException ex, WebRequest request) {

        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(error ->
                fieldErrors.put(error.getField(), error.getDefaultMessage()));

        return buildResponse(
                HttpStatus.BAD_REQUEST,
                "Error de validación",
                request,
                fieldErrors
        );
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> handleConstraintViolation(
            ConstraintViolationException ex, WebRequest request) {

        Map<String, String> fieldErrors = ex.getConstraintViolations().stream()
                .collect(Collectors.toMap(
                        v -> extractFieldName(v),
                        ConstraintViolation::getMessage,
                        (first, second) -> first,
                        LinkedHashMap::new
                ));

        return buildResponse(
                HttpStatus.BAD_REQUEST,
                "Error de validación de restricciones",
                request,
                fieldErrors
        );
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(
            AccessDeniedException ex, WebRequest request) {
        return buildResponse(HttpStatus.FORBIDDEN, "Acceso denegado", request, null);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleMaxUploadSize(
            MaxUploadSizeExceededException ex, WebRequest request) {
        return buildResponse(
                HttpStatus.PAYLOAD_TOO_LARGE,
                "El archivo excede el tamaño máximo permitido",
                request,
                null
        );
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(
            IllegalArgumentException ex, WebRequest request) {
        // Errores 400 con mensaje accionable para el usuario (BILLS-09)
        return buildResponse(HttpStatus.BAD_REQUEST, ex.getMessage(), request, null);
    }

    /** JSON mal formado, fecha con otro formato o valor de enumerado que no existe. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleNotReadable(
            HttpMessageNotReadableException ex, WebRequest request) {
        return buildResponse(HttpStatus.BAD_REQUEST,
                "La petición no tiene un formato válido: revisa las fechas, los números y los valores elegidos.",
                request, null);
    }

    /** Parametro de la URL con un tipo que no corresponde (p. ej. un texto donde va un numero). */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex, WebRequest request) {
        return buildResponse(HttpStatus.BAD_REQUEST,
                "El valor de «" + ex.getName() + "» no es válido.", request, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGeneric(
            Exception ex, WebRequest request) {
        String path = "";
        if (request instanceof ServletWebRequest servletRequest) {
            path = servletRequest.getRequest().getRequestURI();
        }
        // Clave unica, referencia o NOT NULL de la BD: 409 con un mensaje para el
        // usuario. El detalle (con el SQL) solo va al log.
        if (ex instanceof DataIntegrityViolationException) {
            log.warn("Conflicto con los datos guardados en {}: {}", path, ex.getMessage());
            return buildResponse(HttpStatus.CONFLICT,
                    "No se puede completar la operación: choca con otros datos ya guardados "
                            + "(un registro repetido o con historial asociado).",
                    request, null);
        }
        // El navegador cerró la conexión mientras se le enviaba la respuesta (cambió de
        // página, recargó o se cortó la red): no es un fallo del servidor y no hay a
        // quién responder. Aviso, no «Error no controlado» en los ficheros de errores.
        if (ex instanceof AsyncRequestNotUsableException || ex instanceof ClientAbortException) {
            log.warn("El navegador cerró la conexión en {} antes de recibir la respuesta: {}", path, ex.getMessage());
            return null;
        }
        // Excepciones de Spring MVC que ya traen su 4xx (ruta inexistente,
        // metodo no permitido, falta un parametro...): error del cliente, no 500
        if (ex instanceof org.springframework.web.ErrorResponse mvc && mvc.getStatusCode().is4xxClientError()) {
            HttpStatus status = HttpStatus.valueOf(mvc.getStatusCode().value());
            log.warn("Peticion no valida en {}: {}", path, ex.getMessage());
            return buildResponse(status, mensajeCliente(status), request, null);
        }
        // Sin este log, cualquier excepción no controlada era invisible en
        // producción: el body solo dice "Error interno del servidor" y no
        // quedaba rastro alguno en los logs del servidor.
        log.error("Error no controlado en {}: {}", path, ex.getMessage(), ex);
        return buildResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Error interno del servidor",
                request,
                null
        );
    }

    // ── Private helpers ──────────────────────────────────────────────

    private static String mensajeCliente(HttpStatus status) {
        return switch (status) {
            case NOT_FOUND -> "No existe lo que se ha pedido.";
            case METHOD_NOT_ALLOWED -> "Esta operación no está permitida aquí.";
            case UNSUPPORTED_MEDIA_TYPE -> "El tipo de archivo o de contenido no es válido.";
            default -> "La petición no es válida: falta un dato o tiene un valor no válido.";
        };
    }

    private ResponseEntity<ErrorResponse> buildResponse(
            HttpStatus status, String message, WebRequest request,
            Map<String, String> fieldErrors) {

        String path = "";
        if (request instanceof ServletWebRequest servletRequest) {
            path = servletRequest.getRequest().getRequestURI();
        }

        ErrorResponse body = ErrorResponse.builder()
                .timestamp(LocalDateTime.now())
                .status(status.value())
                .error(status.getReasonPhrase())
                .message(message)
                .path(path)
                .fieldErrors(fieldErrors)
                .build();

        return ResponseEntity.status(status).body(body);
    }

    private String extractFieldName(ConstraintViolation<?> violation) {
        String propertyPath = violation.getPropertyPath().toString();
        int lastDot = propertyPath.lastIndexOf('.');
        return lastDot >= 0 ? propertyPath.substring(lastDot + 1) : propertyPath;
    }
}
