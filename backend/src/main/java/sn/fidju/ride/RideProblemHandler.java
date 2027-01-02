package sn.fidju.ride;

import com.fasterxml.jackson.databind.JsonMappingException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Erreurs des routes du module au format Problem Details (RFC 9457), type {@code application/problem+json}, avec le
 * champ {@code code} du contrat. Les refus métier de {@code createHailedRide} sont rendus (et mémorisés) par
 * {@link RideIdempotency} ; ici, les erreurs de lecture de la requête et les refus de {@code getRide}, des listes et de
 * {@code listLandmarks} ({@link LandmarkController}).
 *
 * <p>Le champ {@code detail} est un texte fixe du module, jamais le message d'une exception technique, qui pourrait
 * recopier une coordonnée reçue. Les refus d'accès (401, 403) sont rendus par la sécurité du cœur
 * ({@code sn.fidju.account.security}).
 */
@RestControllerAdvice(
        assignableTypes = {
            RideController.class,
            OperatorDispatchController.class,
            LandmarkController.class,
            RideShareLinkController.class,
            SharedRideController.class
        })
class RideProblemHandler {

    @ExceptionHandler(RideException.class)
    public ResponseEntity<Map<String, Object>> rideError(RideException e, HttpServletRequest request) {
        return problem(e.code(), e.getMessage(), e.field(), request);
    }

    /** {@code 429 RATE_LIMITED}, avec {@code Retry-After} quand le délai est connu. */
    @ExceptionHandler(RideRateLimitedException.class)
    public ResponseEntity<Map<String, Object>> rateLimited(RideRateLimitedException e, HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> response = problem(e.code(), e.getMessage(), null, request);
        if (e.retryAfterSeconds() == null) {
            return response;
        }
        return ResponseEntity.status(response.getStatusCode())
                .headers(response.getHeaders())
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()))
                .body(response.getBody());
    }

    /** {@code Idempotency-Key} absent (ou vide) sur une opération où il est obligatoire. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Map<String, Object>> missingHeader(
            MissingRequestHeaderException e, HttpServletRequest request) {
        if (RideController.IDEMPOTENCY_KEY.equalsIgnoreCase(e.getHeaderName())) {
            return problem(
                    RideErrorCode.IDEMPOTENCY_KEY_MISSING,
                    "L'en-tête Idempotency-Key est obligatoire pour cette opération.",
                    null,
                    request);
        }
        return problem(
                RideErrorCode.VALIDATION_ERROR,
                "L'en-tête " + e.getHeaderName() + " est obligatoire.",
                e.getHeaderName(),
                request);
    }

    /** Corps absent, JSON mal formé, ou champ d'un type invalide (texte à la place d'un nombre, date sans fuseau…). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(
            HttpMessageNotReadableException e, HttpServletRequest request) {
        String field = e.getCause() instanceof JsonMappingException mapping ? path(mapping) : null;
        String detail = field == null
                ? "Corps de requête absent ou illisible : un objet JSON est attendu."
                : "Le champ " + field + " n'a pas le type attendu.";
        return problem(RideErrorCode.VALIDATION_ERROR, detail, field, request);
    }

    /**
     * Paramètre de chemin ou d'en-tête d'un type invalide. Un identifiant de chemin qui n'est pas un UUID ne désigne
     * aucune course : {@code 404 RESOURCE_NOT_FOUND}, comme un identifiant inconnu.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        if (e.getParameter().hasParameterAnnotation(PathVariable.class)) {
            RideException notFound = RideException.notFound();
            return problem(notFound.code(), notFound.getMessage(), null, request);
        }
        return problem(
                RideErrorCode.VALIDATION_ERROR, "Le paramètre " + e.getName() + " est invalide.", e.getName(), request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> unsupportedMediaType(
            HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return problem(
                RideErrorCode.VALIDATION_ERROR,
                "Type de contenu non accepté : le corps doit être en application/json.",
                null,
                request);
    }

    private static ResponseEntity<Map<String, Object>> problem(
            RideErrorCode code, String detail, String field, HttpServletRequest request) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(code.httpStatus());
        if (code == RideErrorCode.SHARE_LINK_NOT_FOUND) {
            response.cacheControl(CacheControl.noStore());
        }
        return response
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(RideProblems.body(code, detail, field, request.getRequestURI()));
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
