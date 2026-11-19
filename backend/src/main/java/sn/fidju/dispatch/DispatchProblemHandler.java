package sn.fidju.dispatch;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Erreurs des routes des paramètres d'attribution au format Problem Details (RFC 9457), type
 * {@code application/problem+json}, avec le champ {@code code} du contrat : {@code 400 VALIDATION_ERROR} (champ en
 * cause dans {@code errors[0].field}) et {@code 404 DISPATCH_SETTINGS_NOT_SET}. Le champ {@code detail} est un texte
 * fixe du module, jamais le message d'une exception technique. Les refus d'accès (401, 403) sont rendus par la sécurité
 * du cœur ({@code sn.fidju.account.security}).
 */
@RestControllerAdvice(assignableTypes = DispatchSettingsController.class)
class DispatchProblemHandler {

    static final String TYPE_BASE = "https://fidju.sn/problems/";

    @ExceptionHandler(DispatchException.class)
    public ResponseEntity<Map<String, Object>> dispatchError(DispatchException e, HttpServletRequest request) {
        return problem(e.code(), e.getMessage(), e.field(), request);
    }

    /** Corps absent, JSON mal formé, ou corps qui n'est pas un objet JSON. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(
            HttpMessageNotReadableException e, HttpServletRequest request) {
        return problem(
                DispatchErrorCode.VALIDATION_ERROR,
                "Corps de requête absent ou illisible : un objet JSON est attendu.",
                null,
                request);
    }

    /** En-tête {@code Idempotency-Key} qui n'est pas un UUID. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        return problem(
                DispatchErrorCode.VALIDATION_ERROR, "Le paramètre " + e.getName() + " est invalide.", e.getName(), request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> unsupportedMediaType(
            HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return problem(
                DispatchErrorCode.VALIDATION_ERROR,
                "Type de contenu non accepté : le corps doit être en application/json.",
                null,
                request);
    }

    private static ResponseEntity<Map<String, Object>> problem(
            DispatchErrorCode code, String detail, String field, HttpServletRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", TYPE_BASE + code.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        body.put("title", code.title());
        body.put("status", code.httpStatus());
        body.put("detail", detail);
        body.put("instance", request.getRequestURI());
        body.put("code", code.name());
        if (code == DispatchErrorCode.VALIDATION_ERROR && field != null) {
            body.put("errors", List.of(Map.of("field", field, "message", detail)));
        }
        return ResponseEntity.status(code.httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }
}
