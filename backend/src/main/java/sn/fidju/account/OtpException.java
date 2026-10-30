package sn.fidju.account;

import java.time.Duration;
import java.util.OptionalLong;

/**
 * Refus d'une demande ou d'une vérification de code SMS, avec son code du contrat. Le message est un texte en
 * français destiné au champ {@code detail} d'une réponse d'erreur ; il ne contient ni le code, ni le numéro de
 * téléphone.
 *
 * <p>Les refus {@code 429} portent le nombre de secondes avant un nouvel essai, arrondi à la seconde supérieure, pour
 * l'en-tête {@code Retry-After}.
 */
public class OtpException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final OtpErrorCode code;
    private final String field;
    private final Long retryAfterSeconds;

    private OtpException(OtpErrorCode code, String field, String detail, Long retryAfterSeconds) {
        super(detail);
        this.code = code;
        this.field = field;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    static OtpException invalidField(String field, String detail) {
        return new OtpException(OtpErrorCode.VALIDATION_ERROR, field, detail, null);
    }

    static OtpException of(OtpErrorCode code, String detail) {
        return new OtpException(code, null, detail, null);
    }

    static OtpException retryLater(OtpErrorCode code, String detail, Duration remaining) {
        return new OtpException(code, null, detail, seconds(remaining));
    }

    public OtpErrorCode code() {
        return code;
    }

    /** Champ en cause pour {@link OtpErrorCode#VALIDATION_ERROR}, sinon {@code null}. */
    public String field() {
        return field;
    }

    /** Secondes avant un nouvel essai (au moins 1), pour les refus {@code 429} ; vide sinon. */
    public OptionalLong retryAfterSeconds() {
        return retryAfterSeconds == null ? OptionalLong.empty() : OptionalLong.of(retryAfterSeconds);
    }

    /** Durée arrondie à la seconde supérieure, au moins une seconde. */
    static long seconds(Duration remaining) {
        long millis = Math.max(0, remaining.toMillis());
        return Math.max(1, (millis + 999) / 1000);
    }
}
