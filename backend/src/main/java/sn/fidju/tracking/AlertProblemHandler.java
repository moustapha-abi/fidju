package sn.fidju.tracking;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Erreurs des routes des alertes au format Problem Details (RFC 9457), type {@code application/problem+json}, avec le
 * champ {@code code} du contrat, comme les autres routes du module. Le {@code detail} est un texte fixe du module. Rien
 * n'est journalisé ici. Les refus d'accès (401, 403) sont rendus par la sécurité du cœur
 * ({@code sn.fidju.account.security}).
 */
@RestControllerAdvice(assignableTypes = AlertController.class)
class AlertProblemHandler {

    @ExceptionHandler(AlertException.class)
    public ResponseEntity<Map<String, Object>> alertError(AlertException e, HttpServletRequest request) {
        return problem(e, request.getRequestURI());
    }

    /**
     * Paramètre d'un type invalide. Un identifiant de chemin qui n'est pas un UUID ne désigne aucune alerte :
     * {@code 404 RESOURCE_NOT_FOUND}, comme un identifiant inconnu. Un paramètre de requête invalide ({@code status},
     * {@code type}, {@code vehicleId}, {@code limit}) : {@code 400 VALIDATION_ERROR} sur ce paramètre.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        if (e.getParameter().hasParameterAnnotation(PathVariable.class)) {
            return problem(AlertException.notFound(), request.getRequestURI());
        }
        return problem(
                AlertException.invalid(e.getName(), "Le paramètre " + e.getName() + " est invalide."),
                request.getRequestURI());
    }

    static ResponseEntity<Map<String, Object>> problem(AlertException e, String instance) {
        return ResponseEntity.status(e.code().httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body(e, instance));
    }

    static Map<String, Object> body(AlertException e, String instance) {
        AlertException.Code code = e.code();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", PositionProblems.TYPE_BASE + code.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        body.put("title", code.title());
        body.put("status", code.httpStatus());
        body.put("detail", e.getMessage());
        body.put("instance", instance);
        body.put("code", code.name());
        if (code == AlertException.Code.VALIDATION_ERROR && e.field() != null) {
            body.put("errors", List.of(Map.of("field", e.field(), "message", e.getMessage())));
        }
        return body;
    }
}
