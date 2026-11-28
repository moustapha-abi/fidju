package sn.fidju.tracking;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Erreurs des routes de la vue « Flotte en direct » au format Problem Details (RFC 9457), type
 * {@code application/problem+json}, avec le champ {@code code} du contrat, comme les autres routes du module
 * ({@link ZoneProblemHandler}). Le {@code detail} est un texte fixe du module. Rien n'est journalisé ici. Les refus
 * d'accès (401, 403) sont rendus par la sécurité du cœur ({@code sn.fidju.account.security}).
 */
@RestControllerAdvice(assignableTypes = LiveStatusController.class)
class LiveStatusProblemHandler {

    @ExceptionHandler(LiveStatusException.class)
    public ResponseEntity<Map<String, Object>> liveStatusError(LiveStatusException e, HttpServletRequest request) {
        return problem(e.code(), e.getMessage(), e.field(), request);
    }

    /**
     * Paramètre d'un type invalide. Un identifiant de chemin qui n'est pas un UUID ne désigne aucun véhicule :
     * {@code 404 RESOURCE_NOT_FOUND}, comme un identifiant inconnu (même règle que la flotte et les zones). Un
     * {@code limit} qui n'est pas un entier : {@code 400 VALIDATION_ERROR} sur {@code limit}.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        if (e.getParameter().hasParameterAnnotation(PathVariable.class)) {
            return problem(
                    LiveStatusException.Code.RESOURCE_NOT_FOUND, LiveStatusException.VEHICLE_NOT_FOUND, null, request);
        }
        return problem(
                LiveStatusException.Code.VALIDATION_ERROR,
                "Le paramètre " + e.getName() + " est invalide.",
                e.getName(),
                request);
    }

    private static ResponseEntity<Map<String, Object>> problem(
            LiveStatusException.Code code, String detail, String field, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(code.httpStatus());
        Map<String, Object> body = new LinkedHashMap<>();
        String slug = code.name().toLowerCase(Locale.ROOT).replace('_', '-');
        body.put("type", ZoneProblemHandler.PROBLEM_TYPE_BASE + slug);
        body.put("title", code.title());
        body.put("status", status.value());
        body.put("detail", detail);
        body.put("instance", request.getRequestURI());
        body.put("code", code.name());
        if (field != null && code == LiveStatusException.Code.VALIDATION_ERROR) {
            body.put("errors", List.of(Map.of("field", field, "message", detail)));
        }
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
