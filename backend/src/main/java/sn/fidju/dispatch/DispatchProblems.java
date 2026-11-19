package sn.fidju.dispatch;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.MediaType;

/**
 * Corps d'erreur du module au format Problem Details (RFC 9457), type {@code application/problem+json}, avec le champ
 * {@code code} du contrat (schéma {@code Problem}). Le champ {@code detail} est toujours un texte fixe du module.
 * Partagé par {@link DispatchProblemHandler} et {@link DispatchIdempotency}.
 */
final class DispatchProblems {

    static final String TYPE_BASE = "https://fidju.sn/problems/";

    private DispatchProblems() {}

    static Map<String, Object> body(DispatchErrorCode code, String detail, String field, String instance) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", TYPE_BASE + code.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        body.put("title", code.title());
        body.put("status", code.httpStatus());
        body.put("detail", detail);
        body.put("instance", instance);
        body.put("code", code.name());
        if (code == DispatchErrorCode.VALIDATION_ERROR && field != null) {
            body.put("errors", List.of(Map.of("field", field, "message", detail)));
        }
        return body;
    }

    static MediaType contentType(int status) {
        return status >= 400 ? MediaType.APPLICATION_PROBLEM_JSON : MediaType.APPLICATION_JSON;
    }
}
