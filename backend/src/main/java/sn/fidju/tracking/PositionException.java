package sn.fidju.tracking;

/**
 * Refus de {@code submitPositions}, avec son code du contrat. Le message est un texte fixe en français destiné au champ
 * {@code detail} d'une réponse d'erreur ; il ne recopie aucune valeur reçue (ni coordonnée, ni heure de mesure).
 */
class PositionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final PositionErrorCode code;
    private final String field;

    PositionException(PositionErrorCode code, String detail) {
        this(code, null, detail);
    }

    PositionException(PositionErrorCode code, String field, String detail) {
        super(detail);
        this.code = code;
        this.field = field;
    }

    static PositionException invalid(String field, String detail) {
        return new PositionException(PositionErrorCode.VALIDATION_ERROR, field, detail);
    }

    /** Aucun {@code updateTrackingSettings} n'a jamais réussi. */
    static PositionException settingsNotSet() {
        return new PositionException(
                PositionErrorCode.TRACKING_SETTINGS_NOT_SET, "Les paramètres de suivi n'ont jamais été saisis.");
    }

    PositionErrorCode code() {
        return code;
    }

    /** Champ en cause pour {@link PositionErrorCode#VALIDATION_ERROR}, sinon {@code null}. */
    String field() {
        return field;
    }
}
