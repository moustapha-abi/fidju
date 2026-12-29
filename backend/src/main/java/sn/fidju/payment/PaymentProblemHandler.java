package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonMappingException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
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
 * champ {@code code} du contrat. Les refus métier de {@code recordCashPayment} sont rendus (et mémorisés) par
 * {@link PaymentIdempotency} ; ici, les erreurs de lecture de la requête et les refus du contrôle du corps.
 *
 * <p>Le champ {@code detail} est un texte fixe du module, jamais le message d'une exception technique, qui pourrait
 * recopier une valeur reçue. Les refus d'accès (401, 403) sont rendus par la sécurité du cœur
 * ({@code sn.fidju.account.security}).
 */
@RestControllerAdvice(assignableTypes = {
    PaymentController.class,
    PaymentSettingsController.class,
    RefundController.class,
    WaveWebhookController.class
})
class PaymentProblemHandler {

    @ExceptionHandler(PaymentException.class)
    public ResponseEntity<Map<String, Object>> paymentError(PaymentException e, HttpServletRequest request) {
        return problem(e.code(), e.getMessage(), e.field(), request);
    }

    /** Refus ou silence du fournisseur : la transaction est annulée, rien n'est mémorisé avec la clé d'idempotence. */
    @ExceptionHandler(PaymentProviderException.class)
    public ResponseEntity<Map<String, Object>> providerError(
            PaymentProviderException e, HttpServletRequest request) {
        return problem(
                PaymentErrorCode.PAYMENT_PROVIDER_ERROR,
                "Le service de paiement n'a pas répondu comme attendu : réessayez ou payez en espèces.",
                null,
                request);
    }

    /** {@code Idempotency-Key} absent (ou vide) : obligatoire sur toutes les opérations du module réalisées. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Map<String, Object>> missingHeader(
            MissingRequestHeaderException e, HttpServletRequest request) {
        if (PaymentController.IDEMPOTENCY_KEY.equalsIgnoreCase(e.getHeaderName())) {
            return problem(
                    PaymentErrorCode.IDEMPOTENCY_KEY_MISSING,
                    "L'en-tête Idempotency-Key est obligatoire pour cette opération.",
                    null,
                    request);
        }
        return problem(
                PaymentErrorCode.VALIDATION_ERROR,
                "L'en-tête " + e.getHeaderName() + " est obligatoire.",
                e.getHeaderName(),
                request);
    }

    /** Corps absent, JSON mal formé, ou champ d'un type invalide (course qui n'est pas un UUID, date sans fuseau…). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(
            HttpMessageNotReadableException e, HttpServletRequest request) {
        String field = e.getCause() instanceof JsonMappingException mapping ? path(mapping) : null;
        String detail = field == null
                ? "Corps de requête absent ou illisible : un objet JSON est attendu."
                : "Le champ " + field + " n'a pas le type attendu.";
        return problem(PaymentErrorCode.VALIDATION_ERROR, detail, field, request);
    }

    /**
     * Paramètre d'un type invalide ({@code Idempotency-Key} qui n'est pas un UUID). Un identifiant de chemin qui n'est
     * pas un UUID ne désigne aucun paiement ni aucune course : {@code 404 RESOURCE_NOT_FOUND}, comme un identifiant
     * inconnu (même règle que {@code getRide}).
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidParameter(
            MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        if (e.getParameter().hasParameterAnnotation(PathVariable.class)) {
            PaymentException notFound = switch (e.getName()) {
                case "rideId" -> PaymentException.rideNotFound();
                case "refundId" -> PaymentException.refundNotFound();
                default -> PaymentException.paymentNotFound();
            };
            return problem(notFound.code(), notFound.getMessage(), null, request);
        }
        return problem(
                PaymentErrorCode.VALIDATION_ERROR,
                "Le paramètre " + e.getName() + " est invalide.",
                e.getName(),
                request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> unsupportedMediaType(
            HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return problem(
                PaymentErrorCode.VALIDATION_ERROR,
                "Type de contenu non accepté : le corps doit être en application/json.",
                null,
                request);
    }

    private static ResponseEntity<Map<String, Object>> problem(
            PaymentErrorCode code, String detail, String field, HttpServletRequest request) {
        return ResponseEntity.status(code.httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(PaymentProblems.body(code, detail, field, request.getRequestURI()));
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
