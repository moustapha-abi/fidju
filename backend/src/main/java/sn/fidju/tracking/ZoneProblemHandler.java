package sn.fidju.tracking;

import com.fasterxml.jackson.databind.JsonMappingException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Erreurs des routes des zones au format Problem Details (RFC 9457), type {@code application/problem+json}, avec le
 * champ {@code code} du contrat. Le champ {@code detail} est un texte fixe du module, jamais le message d'une exception
 * technique (qui pourrait citer une coordonnée). Rien n'est journalisé ici. Les refus d'accès (401, 403) sont rendus
 * par la sécurité du cœur ({@code sn.fidju.account.security}).
 *
 * <p>{@code errors} porte le champ en cause pour {@code VALIDATION_ERROR} et pour {@code ZONE_GEOMETRY_INVALID}
 * (anneau ou position concernés, ou {@code geometry} pour un polygone refusé par PostGIS).
 */
@RestControllerAdvice(assignableTypes = ZoneController.class)
class ZoneProblemHandler {

    static final String PROBLEM_TYPE_BASE = "https://fidju.sn/problems/";

    @ExceptionHandler(ZoneException.class)
    public ResponseEntity<Map<String, Object>> zoneError(ZoneException e, HttpServletRequest request) {
        return problem(e.code(), e.getMessage(), e.field(), request);
    }

    /** Corps absent, JSON mal formé, ou champ d'un type invalide (type de zone inconnu…). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(
            HttpMessageNotReadableException e, HttpServletRequest request) {
        String field = e.getCause() instanceof JsonMappingException mapping ? path(mapping) : null;
        String detail = field == null
                ? "Corps de requête absent ou illisible : un objet JSON est attendu."
                : "Le champ " + field + " n'a pas le type attendu.";
        return problem(ZoneErrorCode.VALIDATION_ERROR, detail, field, request);
    }

    /**
     * Paramètre de chemin, de requête ou d'en-tête d'un type invalide. Un identifiant de chemin qui n'est pas un UUID ne
     * désigne aucune zone : {@code 404 RESOURCE_NOT_FOUND}, comme un identifiant inconnu (même règle que la flotte).
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        if (e.getParameter().hasParameterAnnotation(PathVariable.class)) {
            return problem(ZoneErrorCode.RESOURCE_NOT_FOUND, "Zone inconnue.", null, request);
        }
        return problem(
                ZoneErrorCode.VALIDATION_ERROR, "Le paramètre " + e.getName() + " est invalide.", e.getName(), request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> unsupportedMediaType(
            HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return problem(
                ZoneErrorCode.VALIDATION_ERROR,
                "Type de contenu non accepté : le corps doit être en application/json.",
                null,
                request);
    }

    private static ResponseEntity<Map<String, Object>> problem(
            ZoneErrorCode code, String detail, String field, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(code.httpStatus());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", PROBLEM_TYPE_BASE + code.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        body.put("title", code.title());
        body.put("status", status.value());
        body.put("detail", detail);
        body.put("instance", request.getRequestURI());
        body.put("code", code.name());
        if (field != null && code != ZoneErrorCode.RESOURCE_NOT_FOUND) {
            body.put("errors", List.of(Map.of("field", field, "message", detail)));
        }
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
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
