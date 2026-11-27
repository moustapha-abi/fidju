package sn.fidju.safety;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Réglages techniques de la tâche d'envoi du SMS d'escalade (préfixe {@code fidju.safety.escalation}), voir
 * {@link SafetyEscalationRunner}. Ce ne sont pas des règles métier : le délai d'accusé de réception et les numéros sont
 * les paramètres d'escalade saisis par l'administrateur ({@code updateSafetySettings}).
 *
 * <p>Un intervalle nul ou négatif, ou un lot de moins de 1, empêche le cœur de démarrer, avec un message qui nomme la
 * propriété.
 *
 * @param pollInterval pause entre la fin d'une passe et le début de la suivante, durée ISO-8601 comme les autres tâches
 *     planifiées du cœur ({@code PT10S} pour 10 secondes) : l'envoi du SMS peut suivre l'échéance d'au plus cette durée,
 *     plus la durée d'une passe
 * @param batchSize nombre maximal d'échéances traitées par passe ; les suivantes le sont à la passe d'après
 * @param sendBudget durée globale au-delà de laquelle l'appel d'escalade d'une alerte ne démarre plus de nouvel envoi
 *     (durée ISO-8601, {@code PT10S} par défaut) : borne le temps pendant lequel le verrou de ligne de l'alerte est tenu
 *     pendant l'appel au fournisseur ; pire cas, ce budget plus un seul appel en cours
 * @param passBudget durée maximale d'une passe (durée ISO-8601, {@code PT30S} par défaut) : une fois écoulée, la passe
 *     n'ouvre plus de nouvelle alerte et s'arrête, la suivante reprend avec les échéances restantes ; l'alerte en cours
 *     va jusqu'au bout (son appel est borné par {@code sendBudget}). Borne le temps pendant lequel le fil dédié du module
 *     est occupé
 */
@ConfigurationProperties(SafetyEscalationProperties.PREFIX)
record SafetyEscalationProperties(
        @DefaultValue("PT10S") Duration pollInterval,
        @DefaultValue("20") int batchSize,
        @DefaultValue("PT10S") Duration sendBudget,
        @DefaultValue("PT30S") Duration passBudget) {

    static final String PREFIX = "fidju.safety.escalation";

    /** Valeur lue par {@code @Scheduled}, avec la même valeur par défaut que {@link #pollInterval()}. */
    static final String POLL_INTERVAL = "${" + PREFIX + ".poll-interval:PT10S}";

    SafetyEscalationProperties {
        if (pollInterval == null || pollInterval.isZero() || pollInterval.isNegative()) {
            throw new IllegalStateException(PREFIX + ".poll-interval doit être une durée strictement positive.");
        }
        if (batchSize < 1) {
            throw new IllegalStateException(PREFIX + ".batch-size doit être au moins 1.");
        }
        if (sendBudget == null || sendBudget.isZero() || sendBudget.isNegative()) {
            throw new IllegalStateException(PREFIX + ".send-budget doit être une durée strictement positive.");
        }
        if (passBudget == null || passBudget.isZero() || passBudget.isNegative()) {
            throw new IllegalStateException(PREFIX + ".pass-budget doit être une durée strictement positive.");
        }
    }
}
