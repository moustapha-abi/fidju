package sn.fidju.dispatch;

import java.util.Objects;

/**
 * Requête refusée par le module, avec son code du contrat : {@code 400 VALIDATION_ERROR} et le champ en cause,
 * {@code 404 DISPATCH_SETTINGS_NOT_SET}, ou, pour les réponses à une proposition, {@code 404 RESOURCE_NOT_FOUND},
 * {@code 409 OFFER_EXPIRED}, {@code 409 OFFER_ALREADY_ANSWERED} et {@code 409 DRIVER_NOT_AVAILABLE}. Le message est un texte fixe en français, destiné au champ {@code detail} de la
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

    static DispatchException offerNotFound() {
        return new DispatchException(DispatchErrorCode.RESOURCE_NOT_FOUND, null, "Proposition inconnue.");
    }

    static DispatchException offerExpired() {
        return new DispatchException(
                DispatchErrorCode.OFFER_EXPIRED, null, "Le délai de réponse à cette proposition est dépassé.");
    }

    static DispatchException offerAlreadyAnswered() {
        return new DispatchException(
                DispatchErrorCode.OFFER_ALREADY_ANSWERED, null, "Cette proposition a déjà été traitée.");
    }

    static DispatchException driverNotAvailable() {
        return new DispatchException(
                DispatchErrorCode.DRIVER_NOT_AVAILABLE,
                null,
                "Vous n'êtes plus disponible pour cette course : service fermé, autre service ou course déjà en cours.");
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
