package sn.fidju.account;

import com.fasterxml.jackson.databind.JsonMappingException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Erreurs des routes {@code /api/v1/admin/users} au format Problem Details (RFC 9457), type
 * {@code application/problem+json}, avec le champ {@code code} du contrat. Les refus d'une création portant un en-tête
 * {@code Idempotency-Key} sont rendus (et mémorisés) par {@link AccountIdempotency} ; ici, les erreurs de lecture de la
 * requête et les autres refus.
 *
 * <p>Le champ {@code detail} est un texte fixe du module, jamais le message d'une exception technique. Les refus
 * d'accès (401, 403) sont rendus par la sécurité du cœur ({@code sn.fidju.account.security}). Un échec de Keycloak
 * ({@link KeycloakAdminException}, ou {@link IncompleteOperationException} pour une désactivation inachevée) n'est pas
 * traduit ici : c'est une erreur serveur, jamais mémorisée.
 */
@RestControllerAdvice(assignableTypes = StaffUserController.class)
class AccountProblemHandler {

    @ExceptionHandler(AccountException.class)
    public ResponseEntity<Map<String, Object>> accountError(AccountException e, HttpServletRequest request) {
        return problem(e, request);
    }

    /** Corps absent, JSON mal formé, ou champ d'un type invalide. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(
            HttpMessageNotReadableException e, HttpServletRequest request) {
        String field = e.getCause() instanceof JsonMappingException mapping ? path(mapping) : null;
        String detail = field == null
                ? "Corps de requête absent ou illisible : un objet JSON est attendu."
                : "Le champ " + field + " n'a pas le type attendu.";
        return problem(AccountException.invalid(field, detail), request);
    }

    /**
     * Paramètre de chemin, de requête ou d'en-tête d'un type invalide. Un identifiant de chemin qui n'est pas un UUID
     * ne désigne aucun compte : {@code 404 RESOURCE_NOT_FOUND}, comme un identifiant inconnu.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        if (e.getParameter().hasParameterAnnotation(PathVariable.class)) {
            return problem(AccountException.notFound(), request);
        }
        return problem(
                AccountException.invalid(e.getName(), "Le paramètre " + e.getName() + " est invalide."), request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> unsupportedMediaType(
            HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return problem(
                AccountException.invalid(null, "Type de contenu non accepté : le corps doit être en application/json."),
                request);
    }

    private static ResponseEntity<Map<String, Object>> problem(AccountException e, HttpServletRequest request) {
        return ResponseEntity.status(e.code().httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(e.problem(request.getRequestURI()));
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
