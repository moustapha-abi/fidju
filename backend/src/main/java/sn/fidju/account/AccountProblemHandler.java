package sn.fidju.account;

import com.fasterxml.jackson.databind.JsonMappingException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpHeaders;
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
 * Erreurs des routes {@code /api/v1/admin/users} et de {@code requestOtp} au format Problem Details (RFC 9457), type
 * {@code application/problem+json}, avec le champ {@code code} du contrat. Les refus d'une création portant un en-tête
 * {@code Idempotency-Key} sont rendus (et mémorisés) par {@link AccountIdempotency} ; ici, les erreurs de lecture de la
 * requête et les autres refus.
 *
 * <p>Le champ {@code detail} est un texte fixe du module, jamais le message d'une exception technique. Les refus
 * d'accès (401, 403) sont rendus par la sécurité du cœur ({@code sn.fidju.account.security}). Un échec de Keycloak
 * ({@link KeycloakAdminException}, ou {@link IncompleteOperationException} pour une désactivation inachevée) n'est pas
 * traduit ici : c'est une erreur serveur, jamais mémorisée.
 */
@RestControllerAdvice(assignableTypes = {StaffUserController.class, OtpRequestController.class})
class AccountProblemHandler {

    @ExceptionHandler(AccountException.class)
    public ResponseEntity<Map<String, Object>> accountError(AccountException e, HttpServletRequest request) {
        return problem(e, request);
    }

    /**
     * Refus du code SMS ({@code requestOtp}) : {@code 400 VALIDATION_ERROR}, ou {@code 429} ({@code OTP_LOCKED},
     * {@code OTP_RESEND_TOO_SOON}, {@code RATE_LIMITED}) avec {@code Retry-After}. Le détail est celui de l'exception,
     * sans code ni numéro.
     */
    @ExceptionHandler(OtpException.class)
    public ResponseEntity<Map<String, Object>> otpError(OtpException e, HttpServletRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", AccountException.TYPE_BASE + e.code().name().toLowerCase(Locale.ROOT).replace('_', '-'));
        body.put("title", otpTitle(e.code()));
        body.put("status", e.code().httpStatus());
        body.put("detail", e.getMessage());
        body.put("instance", request.getRequestURI());
        body.put("code", e.code().name());
        if (e.field() != null) {
            body.put("errors", List.of(Map.of("field", e.field(), "message", e.getMessage())));
        }
        ResponseEntity.BodyBuilder response =
                ResponseEntity.status(e.code().httpStatus()).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        e.retryAfterSeconds().ifPresent(seconds -> response.header(HttpHeaders.RETRY_AFTER, Long.toString(seconds)));
        return response.body(body);
    }

    /**
     * Code non envoyé ({@code requestOtp}) : échec ou refus du fournisseur SMS, ou numéro hors de la liste fermée de la
     * recette (ADR 0062, décision 4). Même réponse dans les deux cas, texte fixe : rien ne dit lequel s'applique, ni si
     * le numéro est connu. Jamais mémorisée (5xx).
     *
     * <p>Écart au contrat 3.17.0 : {@code requestOtp} ne déclare aucune réponse {@code 5xx} et {@code ErrorCode} n'a
     * aucun code pour cet échec ; {@code 503} et {@code SMS_PROVIDER_ERROR} sont à confirmer par l'architecte.
     */
    @ExceptionHandler(OtpSendException.class)
    public ResponseEntity<Map<String, Object>> otpNotSent(OtpSendException e, HttpServletRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", AccountException.TYPE_BASE + "sms-provider-error");
        body.put("title", "Envoi du SMS impossible");
        body.put("status", HttpStatus.SERVICE_UNAVAILABLE.value());
        body.put("detail", "Le code n'a pas pu être envoyé : réessayer plus tard.");
        body.put("instance", request.getRequestURI());
        body.put("code", "SMS_PROVIDER_ERROR");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }

    private static String otpTitle(OtpErrorCode code) {
        return switch (code) {
            case VALIDATION_ERROR -> "Requête invalide";
            case OTP_INVALID -> "Code incorrect";
            case OTP_EXPIRED -> "Code expiré";
            case OTP_LOCKED -> "Numéro bloqué";
            case OTP_RESEND_TOO_SOON -> "Nouveau code demandé trop tôt";
            case RATE_LIMITED -> "Trop de requêtes";
        };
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
