package sn.fidju.pricing;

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
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Erreurs des routes de l'estimation et des codes promotionnels au format Problem Details (RFC 9457), type {@code application/problem+json},
 * avec le champ {@code code} du contrat. Les refus métier ({@code 422}) sont rendus et mémorisés par
 * {@link EstimateIdempotency} ; ici, les erreurs de lecture et de saisie de la requête, jamais mémorisées.
 *
 * <p>Le champ {@code detail} est un texte fixe du module, jamais le message d'une exception technique ni une valeur
 * reçue. Les refus d'accès (401, 403) sont rendus par la sécurité du cœur ({@code sn.fidju.account.security}).
 */
@RestControllerAdvice(assignableTypes = {EstimateController.class, PromoCodeController.class})
class EstimateProblemHandler {

    @ExceptionHandler(PricingException.class)
    public ResponseEntity<Map<String, Object>> pricingError(PricingException e, HttpServletRequest request) {
        return problem(e.code(), e.getMessage(), e.field(), request);
    }

    /** Limite d'essais de code promotionnel atteinte : {@code 429 RATE_LIMITED} avec {@code Retry-After}. */
    @ExceptionHandler(PromoCodeAttemptsExceededException.class)
    public ResponseEntity<Map<String, Object>> tooManyAttempts(
            PromoCodeAttemptsExceededException e, HttpServletRequest request) {
        PricingErrorCode code = PricingErrorCode.RATE_LIMITED;
        return ResponseEntity.status(code.httpStatus())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()))
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(PricingProblems.body(code, e.getMessage(), null, request.getRequestURI()));
    }

    /** {@code Idempotency-Key} absent (ou vide) : il est obligatoire sur cette opération. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Map<String, Object>> missingHeader(
            MissingRequestHeaderException e, HttpServletRequest request) {
        if (EstimateController.IDEMPOTENCY_KEY.equalsIgnoreCase(e.getHeaderName())) {
            return problem(
                    PricingErrorCode.IDEMPOTENCY_KEY_MISSING,
                    "L'en-tête Idempotency-Key est obligatoire pour cette opération.",
                    null,
                    request);
        }
        return problem(
                PricingErrorCode.VALIDATION_ERROR,
                "L'en-tête " + e.getHeaderName() + " est obligatoire.",
                e.getHeaderName(),
                request);
    }

    /** Corps absent, JSON mal formé, ou champ d'un type invalide (texte à la place d'un nombre…). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(
            HttpMessageNotReadableException e, HttpServletRequest request) {
        String field = e.getCause() instanceof JsonMappingException mapping ? path(mapping) : null;
        String detail = field == null
                ? "Corps de requête absent ou illisible : un objet JSON est attendu."
                : "Le champ " + field + " n'a pas le type attendu.";
        return problem(PricingErrorCode.VALIDATION_ERROR, detail, field, request);
    }

    /** En-tête {@code Idempotency-Key} qui n'est pas un UUID. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        return problem(
                PricingErrorCode.VALIDATION_ERROR,
                "Le paramètre " + e.getName() + " est invalide.",
                e.getName(),
                request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> unsupportedMediaType(
            HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return problem(
                PricingErrorCode.VALIDATION_ERROR,
                "Type de contenu non accepté : le corps doit être en application/json.",
                null,
                request);
    }

    private static ResponseEntity<Map<String, Object>> problem(
            PricingErrorCode code, String detail, String field, HttpServletRequest request) {
        return ResponseEntity.status(code.httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(PricingProblems.body(code, detail, field, request.getRequestURI()));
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
