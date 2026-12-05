package sn.fidju.account;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
 * @param globalSmsLimit limite globale : nombre de SMS de code que la plateforme envoie au plus par {@code
 *     globalSmsWindow}, toutes adresses et tous numéros confondus ; sans valeur par défaut (question 10 du contrat). Elle
 *     va avec {@code globalSmsWindow} : les deux ou aucune. Sans elles, la route {@code requestOtp} reste fermée
 * @param globalSmsWindow fenêtre de la limite globale de SMS (durée strictement positive)
 * @param minResponseTime durée minimale d'une demande servie ou refusée pour une raison propre au numéro, pour que son
 *     temps de réponse ne dépende pas du rôle du numéro (aucun SMS n'est envoyé à un numéro de chauffeur ou du
 *     back-office) ; sans valeur par défaut, et condition d'ouverture de la route {@code requestOtp} ; 2 s décidées par
 *     l'ADR 0078 pour la recette, une fois l'envoi asynchrone ; avec le fournisseur LAfricaMobile, au moins 2 s
 *     ({@link OtpResponseTimeCheck})
 * @param sendThreads fils de l'exécuteur dédié à l'envoi des codes ({@link OtpSendDispatcher}) ; 4
 * @param sendQueueCapacity codes en attente d'envoi au plus ; file pleine, l'envoi est abandonné, journalisé et compté
 *     (jamais exécuté dans le fil de la requête) ; 100
 */
@ConfigurationProperties("fidju.account.otp")
record OtpProperties(
        @DefaultValue("6") int codeLength,
        @DefaultValue("5m") Duration validity,
        @DefaultValue("5") int maxFailedAttempts,
        @DefaultValue("15m") Duration lockDuration,
        @DefaultValue("3") int maxRequestsPerWindow,
        @DefaultValue("1h") Duration requestWindow,
        Duration resendDelay,
        Integer globalSmsLimit,
        Duration globalSmsWindow,
        Duration minResponseTime,
        @DefaultValue("4") int sendThreads,
        @DefaultValue("100") int sendQueueCapacity) {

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
        if (globalSmsLimit != null && globalSmsLimit < 1) {
            throw new IllegalArgumentException(
                    PREFIX + "global-sms-limit doit être strictement positif, reçu : " + globalSmsLimit);
        }
        if (globalSmsWindow != null) {
            requirePositive("global-sms-window", globalSmsWindow);
        }
        if (minResponseTime != null) {
            requirePositive("min-response-time", minResponseTime);
        }
        if (sendThreads < 1) {
            throw new IllegalArgumentException(
                    PREFIX + "send-threads doit être strictement positif, reçu : " + sendThreads);
        }
        if (sendQueueCapacity < 1) {
            throw new IllegalArgumentException(
                    PREFIX + "send-queue-capacity doit être strictement positif, reçu : " + sendQueueCapacity);
        }
    }

    /** Vrai si la limite globale de SMS est configurée (seuil et fenêtre). */
    boolean hasGlobalSmsLimit() {
        return globalSmsLimit != null && globalSmsWindow != null;
    }

    /**
     * Noms complets des propriétés dont l'absence ferme la route {@code requestOtp} : la limite globale de SMS et
     * {@code min-response-time} (temps de réponse indépendant du rôle du numéro).
     */
    List<String> missingRouteSettings() {
        List<String> names = missingGlobalSmsSettings();
        if (minResponseTime == null) {
            names.add(PREFIX + "min-response-time");
        }
        return names;
    }

    /** Noms complets des propriétés de la limite globale de SMS qui manquent. */
    List<String> missingGlobalSmsSettings() {
        List<String> names = new ArrayList<>();
        if (globalSmsLimit == null) {
            names.add(PREFIX + "global-sms-limit");
        }
        if (globalSmsWindow == null) {
            names.add(PREFIX + "global-sms-window");
        }
        return names;
    }

    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(PREFIX + name + " doit être une durée strictement positive, reçu : " + value);
        }
    }
}
