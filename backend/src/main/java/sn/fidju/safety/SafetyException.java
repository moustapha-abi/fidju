package sn.fidju.safety;

/**
 * Refus d'une opération du module, avec son code du contrat. Le message est un texte fixe en français destiné au champ
 * {@code detail} d'une réponse d'erreur ; il ne contient aucune donnée personnelle, aucune coordonnée ni valeur reçue.
 */
class SafetyException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final SafetyErrorCode code;
    private final String field;

    SafetyException(SafetyErrorCode code, String detail) {
        this(code, null, detail);
    }

    SafetyException(SafetyErrorCode code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
    }

    static SafetyException invalid(String field, String detail) {
        return new SafetyException(SafetyErrorCode.VALIDATION_ERROR, field, detail);
    }

    /** Course inconnue ou dont l'appelant n'est pas une des personnes : même réponse, pour ne pas révéler son existence. */
    static SafetyException rideNotFound() {
        return new SafetyException(SafetyErrorCode.RESOURCE_NOT_FOUND, "Course inconnue.");
    }

    /** Aucun {@code updateSafetySettings} n'a jamais réussi. */
    static SafetyException settingsNotSet() {
        return new SafetyException(
                SafetyErrorCode.SAFETY_SETTINGS_NOT_SET, "Les paramètres d'escalade des alertes n'ont jamais été saisis.");
    }

    static SafetyException rideNotActive() {
        return new SafetyException(
                SafetyErrorCode.RIDE_NOT_ACTIVE,
                "La course n'est pas active : une alerte ne peut être déclenchée qu'après l'acceptation de la course et"
                        + " avant sa fin.");
    }

    static SafetyException rideNotFinished() {
        return new SafetyException(
                SafetyErrorCode.RIDE_NOT_FINISHED,
                "La course n'est pas terminée : elle ne peut être notée qu'une fois terminée.");
    }

    /** Course ni terminée, ni annulée après attribution : {@code reportRideIssue}. */
    static SafetyException rideNotReportable() {
        return new SafetyException(
                SafetyErrorCode.RIDE_NOT_FINISHED,
                "La course ne peut pas être signalée : elle doit être terminée, payée ou annulée après attribution.");
    }

    static SafetyException ratingAlreadySubmitted() {
        return new SafetyException(
                SafetyErrorCode.RATING_ALREADY_SUBMITTED, "Vous avez déjà noté cette course.");
    }

    SafetyErrorCode code() {
        return code;
    }

    /** Champ en cause pour {@link SafetyErrorCode#VALIDATION_ERROR}, sinon {@code null}. */
    String field() {
        return field;
    }
}
