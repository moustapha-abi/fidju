package sn.fidju.dispatch;

import java.util.Objects;

/**
 * Requête refusée par le module, avec son code du contrat : {@code 400 VALIDATION_ERROR} et le champ en cause, ou
 * {@code 404 DISPATCH_SETTINGS_NOT_SET}. Le message est un texte fixe en français, destiné au champ {@code detail} de la
 * réponse d'erreur ; il ne recopie aucune valeur reçue.
 */
class DispatchException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final DispatchErrorCode code;
    private final String field;

    private DispatchException(DispatchErrorCode code, String field, String detail) {
        super(detail);
        this.code = Objects.requireNonNull(code, "code");
        this.field = field;
    }

    static DispatchException invalid(String field, String detail) {
        return new DispatchException(DispatchErrorCode.VALIDATION_ERROR, field, detail);
    }

    static DispatchException settingsNotSet() {
        return new DispatchException(
                DispatchErrorCode.DISPATCH_SETTINGS_NOT_SET, null, "Les paramètres d'attribution n'ont jamais été saisis.");
    }

    DispatchErrorCode code() {
        return code;
    }

    /** Champ en cause, ou {@code null}. */
    String field() {
        return field;
    }
}
