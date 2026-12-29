package sn.fidju.account;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Refus d'une opération d'administration des comptes, avec son code du contrat. Le message est un texte fixe en
 * français destiné au champ {@code detail} d'une réponse d'erreur ; il ne contient aucune donnée personnelle ni valeur
 * reçue.
 */
class AccountException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    static final String TYPE_BASE = "https://fidju.sn/problems/";

    /** Codes {@code ErrorCode} du contrat rendus par les routes {@code /api/v1/admin/users} et par {@code verifyOtp}. */
    enum Code {
        VALIDATION_ERROR(400, "Requête invalide"),
        IDEMPOTENCY_KEY_MISSING(400, "Clé d'idempotence absente"),
        RESOURCE_NOT_FOUND(404, "Ressource introuvable"),
        IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "Requête en cours de traitement"),
        USER_ALREADY_EXISTS(409, "Compte déjà existant"),
        EMPLOYEE_NUMBER_ALREADY_EXISTS(409, "Matricule déjà utilisé"),
        RIDE_IN_PROGRESS(409, "Course en cours"),
        ACCOUNT_DELETION_IN_PROGRESS(409, "Suppression du compte déjà demandée"),
        ACCOUNT_DELETION_RIDE_IN_PROGRESS(409, "Course en cours"),
        ACCOUNT_DELETION_RIDE_UNPAID(409, "Course non payée"),
        IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence déjà utilisée"),
        DRIVER_PROFILE_REQUIRED(422, "Profil chauffeur obligatoire"),
        IDENTITY_PROVIDER_ERROR(502, "Service d'identité indisponible");

        private final int httpStatus;
        private final String title;

        Code(int httpStatus, String title) {
            this.httpStatus = httpStatus;
            this.title = title;
        }

        int httpStatus() {
            return httpStatus;
        }
    }

    private final Code code;
    private final String field;

    AccountException(Code code, String detail) {
        this(code, null, detail);
    }

    AccountException(Code code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
    }

    static AccountException invalid(String field, String detail) {
        return new AccountException(Code.VALIDATION_ERROR, field, detail);
    }

    static AccountException notFound() {
        return new AccountException(Code.RESOURCE_NOT_FOUND, "Compte inconnu.");
    }

    Code code() {
        return code;
    }

    /** Champ en cause pour {@link Code#VALIDATION_ERROR}, sinon {@code null}. */
    String field() {
        return field;
    }

    /** Corps Problem Details (RFC 9457) du refus, avec le champ {@code code} du contrat. */
    Map<String, Object> problem(String instance) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", TYPE_BASE + code.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        body.put("title", code.title);
        body.put("status", code.httpStatus);
        body.put("detail", getMessage());
        body.put("instance", instance);
        body.put("code", code.name());
        if (code == Code.VALIDATION_ERROR && field != null) {
            body.put("errors", List.of(Map.of("field", field, "message", getMessage())));
        }
        return body;
    }
}
