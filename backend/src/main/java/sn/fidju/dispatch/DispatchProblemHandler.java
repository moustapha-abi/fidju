package sn.fidju.dispatch;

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
 * Erreurs des routes des paramètres d'attribution au format Problem Details (RFC 9457), type
 * {@code application/problem+json}, avec le champ {@code code} du contrat : {@code 400 VALIDATION_ERROR} (champ en
 * cause dans {@code errors[0].field}), {@code 400 IDEMPOTENCY_KEY_MISSING} et {@code 404 DISPATCH_SETTINGS_NOT_SET}.
 * Les refus des réponses à une proposition sont rendus, et mémorisés avec la clé, par {@link DispatchIdempotency}. Le champ {@code detail} est un texte
 * fixe du module, jamais le message d'une exception technique. Les refus d'accès (401, 403) sont rendus par la sécurité
 * du cœur ({@code sn.fidju.account.security}). Les {@code 409 IDEMPOTENCY_REQUEST_IN_PROGRESS} et
 * {@code 422 IDEMPOTENCY_KEY_REUSED} sont rendus par {@link DispatchIdempotency}, avec le même corps
 * ({@link DispatchProblems}).
 */
@RestControllerAdvice(assignableTypes = {DispatchSettingsController.class, DispatchOfferController.class})
class DispatchProblemHandler {

    static final String TYPE_BASE = DispatchProblems.TYPE_BASE;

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

    /** {@code Idempotency-Key} absent (ou vide) sur une opération où il est obligatoire. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Map<String, Object>> missingHeader(
            MissingRequestHeaderException e, HttpServletRequest request) {
        if (DispatchSettingsController.IDEMPOTENCY_KEY.equalsIgnoreCase(e.getHeaderName())) {
            return problem(
                    DispatchErrorCode.IDEMPOTENCY_KEY_MISSING,
                    "L'en-tête Idempotency-Key est obligatoire pour cette opération.",
                    null,
                    request);
        }
        return problem(
                DispatchErrorCode.VALIDATION_ERROR,
                "L'en-tête " + e.getHeaderName() + " est obligatoire.",
                e.getHeaderName(),
                request);
    }

    /** En-tête {@code Idempotency-Key} ou identifiant de proposition qui n'est pas un UUID. */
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
        return ResponseEntity.status(code.httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(DispatchProblems.body(code, detail, field, request.getRequestURI()));
    }
}
