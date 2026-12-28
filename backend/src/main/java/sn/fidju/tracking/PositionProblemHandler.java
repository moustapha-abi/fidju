package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonMappingException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Erreurs de {@code submitPositions}, de {@code reportHeldDriverActions} et des paramètres de suivi
 * ({@code getTrackingSettings}, {@code updateTrackingSettings}) au format Problem Details (RFC 9457), type {@code application/problem+json}, avec
 * le champ {@code code} du contrat. Les refus métier sont rendus (et mémorisés) par {@link PositionIdempotency} ; ici,
 * les erreurs de lecture de la requête et la forme du lot.
 *
 * <p>Le champ {@code detail} est un texte fixe du module, jamais le message d'une exception technique (qui pourrait
 * citer une coordonnée ou une heure de mesure). Rien n'est journalisé ici. Les refus d'accès (401, 403) sont rendus par
 * la sécurité du cœur ({@code sn.fidju.account.security}).
 */
@RestControllerAdvice(assignableTypes = {
    PositionController.class, TrackingSettingsController.class, HeldDriverActionsController.class
})
class PositionProblemHandler {

    @ExceptionHandler(PositionException.class)
    public ResponseEntity<Map<String, Object>> positionError(PositionException e, HttpServletRequest request) {
        return problem(e.code(), e.getMessage(), e.field(), request);
    }

    /** {@code Idempotency-Key} absent (ou vide) : il est obligatoire sur cette opération. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Map<String, Object>> missingHeader(
            MissingRequestHeaderException e, HttpServletRequest request) {
        if (PositionController.IDEMPOTENCY_KEY.equalsIgnoreCase(e.getHeaderName())) {
            return problem(
                    PositionErrorCode.IDEMPOTENCY_KEY_MISSING,
                    "L'en-tête Idempotency-Key est obligatoire pour cette opération.",
                    null,
                    request);
        }
        return problem(
                PositionErrorCode.VALIDATION_ERROR,
                "L'en-tête " + e.getHeaderName() + " est obligatoire.",
                e.getHeaderName(),
                request);
    }

    /**
     * Corps absent, JSON mal formé, ou champ d'un type invalide (texte à la place d'un nombre, date sans fuseau, source
     * inconnue…). Seul le chemin du champ est renvoyé, jamais la valeur reçue.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(
            HttpMessageNotReadableException e, HttpServletRequest request) {
        String field = e.getCause() instanceof JsonMappingException mapping ? path(mapping) : null;
        String detail = field == null
                ? "Corps de requête absent ou illisible : un objet JSON est attendu."
                : "Le champ " + field + " n'a pas le type attendu.";
        return problem(PositionErrorCode.VALIDATION_ERROR, detail, field, request);
    }

    /** En-tête d'un type invalide ({@code Idempotency-Key} qui n'est pas un UUID). */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        return problem(
                PositionErrorCode.VALIDATION_ERROR,
                "Le paramètre " + e.getName() + " est invalide.",
                e.getName(),
                request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> unsupportedMediaType(
            HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return problem(
                PositionErrorCode.VALIDATION_ERROR,
                "Type de contenu non accepté : le corps doit être en application/json.",
                null,
                request);
    }

    private static ResponseEntity<Map<String, Object>> problem(
            PositionErrorCode code, String detail, String field, HttpServletRequest request) {
        return ResponseEntity.status(code.httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(PositionProblems.body(code, detail, field, request.getRequestURI()));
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
