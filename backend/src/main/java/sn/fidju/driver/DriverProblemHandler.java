package sn.fidju.driver;

import com.fasterxml.jackson.databind.JsonMappingException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

/**
 * Erreurs des routes du module au format Problem Details (RFC 9457), type {@code application/problem+json}, avec le
 * champ {@code code} du contrat. Les refus métier d'{@code openShift} et de {@code closeShift}, et ceux des écritures du
 * planning portant un en-tête {@code Idempotency-Key}, sont rendus (et mémorisés) par {@link ShiftIdempotency} ; ici,
 * les erreurs de lecture de la requête, les refus des listes et ceux des écritures du planning sans clé.
 *
 * <p>Le champ {@code detail} est un texte fixe du module, jamais le message d'une exception technique. Les refus
 * d'accès (401, 403) sont rendus par la sécurité du cœur ({@code sn.fidju.account.security}).
 */
@RestControllerAdvice(
        assignableTypes = {
            ShiftController.class,
            PlannedShiftController.class,
            DriverListController.class,
            CashHandoverController.class,
            DriverDocumentController.class,
            DriverSettingsController.class
        })
class DriverProblemHandler {

    @ExceptionHandler(DriverException.class)
    public ResponseEntity<Map<String, Object>> driverError(DriverException e, HttpServletRequest request) {
        if (e.code() == DriverErrorCode.WAVE_PAYMENT_PENDING) {
            return ResponseEntity.status(e.code().httpStatus())
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(DriverProblems.body(e, request.getRequestURI()));
        }
        return problem(e.code(), e.getMessage(), e.field(), request);
    }

    /**
     * Traitement d'image occupé au-delà de l'attente : {@code 503 DOCUMENT_PROCESSING_BUSY} avec {@code Retry-After}.
     * Rien n'est enregistré ni mémorisé sous la clé d'idempotence.
     */
    @ExceptionHandler(DriverDocumentImageGate.Busy.class)
    public ResponseEntity<Map<String, Object>> imageProcessingBusy(
            DriverDocumentImageGate.Busy e, HttpServletRequest request) {
        DriverErrorCode code = DriverErrorCode.DOCUMENT_PROCESSING_BUSY;
        return ResponseEntity.status(code.httpStatus())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()))
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(DriverProblems.body(
                        code,
                        "Une autre image est en cours de traitement. Renvoyez la pièce après le délai indiqué.",
                        null,
                        request.getRequestURI()));
    }

    /** {@code Idempotency-Key} absent (ou vide) sur une opération où il est obligatoire. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Map<String, Object>> missingHeader(
            MissingRequestHeaderException e, HttpServletRequest request) {
        if (ShiftController.IDEMPOTENCY_KEY.equalsIgnoreCase(e.getHeaderName())) {
            return problem(
                    DriverErrorCode.IDEMPOTENCY_KEY_MISSING,
                    "L'en-tête Idempotency-Key est obligatoire pour cette opération.",
                    null,
                    request);
        }
        return problem(
                DriverErrorCode.VALIDATION_ERROR,
                "L'en-tête " + e.getHeaderName() + " est obligatoire.",
                e.getHeaderName(),
                request);
    }

    /** Corps absent, JSON mal formé, ou champ d'un type invalide (texte à la place d'un nombre, date sans fuseau…). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(
            HttpMessageNotReadableException e, HttpServletRequest request) {
        String field = e.getCause() instanceof JsonMappingException mapping ? path(mapping) : null;
        String detail = field == null
                ? "Corps de requête absent ou illisible : un objet JSON est attendu."
                : "Le champ " + field + " n'a pas le type attendu.";
        return problem(DriverErrorCode.VALIDATION_ERROR, detail, field, request);
    }

    /**
     * Paramètre de chemin, de requête ou d'en-tête d'un type invalide. Un identifiant de chemin qui n'est pas un UUID
     * ne désigne aucune ressource : {@code 404 RESOURCE_NOT_FOUND}, comme un identifiant inconnu.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        if (e.getParameter().hasParameterAnnotation(PathVariable.class)) {
            return problem(DriverErrorCode.RESOURCE_NOT_FOUND, "Ressource inconnue.", null, request);
        }
        return problem(
                DriverErrorCode.VALIDATION_ERROR, "Le paramètre " + e.getName() + " est invalide.", e.getName(), request);
    }

    /** Fichier au-delà de la limite du conteneur ({@code spring.servlet.multipart}) : même refus que celui du module. */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> uploadTooLarge(
            MaxUploadSizeExceededException e, HttpServletRequest request) {
        return driverError(DriverDocumentRules.fileTooLarge(), request);
    }

    /** Envoi interrompu ou corps multipart illisible : rien n'est enregistré, l'envoi est à recommencer. */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<Map<String, Object>> incompleteUpload(MultipartException e, HttpServletRequest request) {
        return problem(
                DriverErrorCode.VALIDATION_ERROR,
                "Envoi du fichier interrompu ou illisible : aucune pièce n'est enregistrée, recommencer l'envoi.",
                null,
                request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> unsupportedMediaType(
            HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return problem(
                DriverErrorCode.VALIDATION_ERROR,
                "Type de contenu non accepté : le corps doit être en application/json.",
                null,
                request);
    }

    private static ResponseEntity<Map<String, Object>> problem(
            DriverErrorCode code, String detail, String field, HttpServletRequest request) {
        return ResponseEntity.status(code.httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(DriverProblems.body(code, detail, field, request.getRequestURI()));
    }

    /** Chemin du champ en notation pointée ({@code FieldError.field} du contrat), ou {@code null} s'il est inconnu. */
    static String path(JsonMappingException e) {
        StringBuilder path = new StringBuilder();
        for (JsonMappingException.Reference reference : e.getPath()) {
            if (reference.getFieldName() != null) {
                if (!path.isEmpty()) {
                    path.append('.');
                }
                path.append(reference.getFieldName());
            } else if (reference.getIndex() >= 0) {
                path.append('[').append(reference.getIndex()).append(']');
            }
        }
        return path.isEmpty() ? null : path.toString();
    }
}
