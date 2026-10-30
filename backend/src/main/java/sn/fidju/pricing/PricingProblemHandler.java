package sn.fidju.pricing;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Erreurs des routes du module au format Problem Details (RFC 9457), type {@code application/problem+json}, avec le
 * champ {@code code} du contrat. Toutes sont des {@code 400 VALIDATION_ERROR} ; le champ {@code detail} est un texte
 * fixe du module, jamais le message d'une exception technique. Les refus d'accès (401, 403) sont rendus par la sécurité
 * du cœur ({@code sn.fidju.account.security}).
 */
@RestControllerAdvice(assignableTypes = FareController.class)
class PricingProblemHandler {

    static final String TYPE = "https://fidju.sn/problems/validation-error";
    static final String CODE = "VALIDATION_ERROR";

    @ExceptionHandler(PricingException.class)
    public ResponseEntity<Map<String, Object>> pricingError(PricingException e, HttpServletRequest request) {
        return problem(e.getMessage(), e.field(), request);
    }

    /** Corps absent, JSON mal formé, ou corps qui n'est pas un objet JSON. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(
            HttpMessageNotReadableException e, HttpServletRequest request) {
        return problem("Corps de requête absent ou illisible : un objet JSON est attendu.", null, request);
    }

    /** Paramètre {@code limit} qui n'est pas un entier, ou en-tête {@code Idempotency-Key} qui n'est pas un UUID. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        return problem("Le paramètre " + e.getName() + " est invalide.", e.getName(), request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> unsupportedMediaType(
            HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return problem("Type de contenu non accepté : le corps doit être en application/json.", null, request);
    }

    private static ResponseEntity<Map<String, Object>> problem(
            String detail, String field, HttpServletRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", TYPE);
        body.put("title", "Requête invalide");
        body.put("status", HttpStatus.BAD_REQUEST.value());
        body.put("detail", detail);
        body.put("instance", request.getRequestURI());
        body.put("code", CODE);
        if (field != null) {
            body.put("errors", List.of(Map.of("field", field, "message", detail)));
        }
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
