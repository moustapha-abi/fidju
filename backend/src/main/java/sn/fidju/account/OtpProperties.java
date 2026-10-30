package sn.fidju.account;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Paramètres du code SMS de connexion (préfixe {@code fidju.account.otp}). Valeurs par défaut : ADR 0031. Contrôlés
 * au démarrage : une valeur hors bornes empêche le cœur de démarrer, avec un message qui nomme la propriété.
 *
 * @param codeLength nombre de chiffres du code, de 4 à 8 (motif {@code OtpVerification.code} du contrat) ; 6
 * @param validity durée de validité du code ; 5 minutes
 * @param maxFailedAttempts essais erronés au plus par numéro ; le dernier bloque le numéro ; 5
 * @param lockDuration durée du blocage, fixe, jamais progressive ; 15 minutes
 * @param maxRequestsPerWindow demandes de code servies au plus par numéro sur la fenêtre glissante ; 3
 * @param requestWindow durée de la fenêtre glissante ; 1 heure
 * @param resendDelay délai minimal entre deux demandes du même numéro ; facultatif et sans valeur par défaut (aucune
 *     valeur décidée) : absent, aucun délai, seule la limite par fenêtre s'applique
 */
@ConfigurationProperties("fidju.account.otp")
record OtpProperties(
        @DefaultValue("6") int codeLength,
        @DefaultValue("5m") Duration validity,
        @DefaultValue("5") int maxFailedAttempts,
        @DefaultValue("15m") Duration lockDuration,
        @DefaultValue("3") int maxRequestsPerWindow,
        @DefaultValue("1h") Duration requestWindow,
        Duration resendDelay) {

    static final String PREFIX = "fidju.account.otp.";
    static final int MIN_CODE_LENGTH = 4;
    static final int MAX_CODE_LENGTH = 8;

    OtpProperties {
        if (codeLength < MIN_CODE_LENGTH || codeLength > MAX_CODE_LENGTH) {
            throw new IllegalArgumentException(
                    PREFIX + "code-length doit être compris entre 4 et 8 (motif du contrat), reçu : " + codeLength);
        }
        requirePositive("validity", validity);
        if (maxFailedAttempts < 1) {
            throw new IllegalArgumentException(
                    PREFIX + "max-failed-attempts doit être strictement positif, reçu : " + maxFailedAttempts);
        }
        requirePositive("lock-duration", lockDuration);
        if (maxRequestsPerWindow < 1) {
            throw new IllegalArgumentException(
                    PREFIX + "max-requests-per-window doit être strictement positif, reçu : " + maxRequestsPerWindow);
        }
        requirePositive("request-window", requestWindow);
        if (resendDelay != null) {
            requirePositive("resend-delay", resendDelay);
        }
    }

    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(PREFIX + name + " doit être une durée strictement positive, reçu : " + value);
        }
    }
}
