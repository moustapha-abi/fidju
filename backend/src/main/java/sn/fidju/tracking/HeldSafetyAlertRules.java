package sn.fidju.tracking;

import java.time.Instant;

/**
 * Cycle de l'alerte {@code HELD_SAFETY_ALERT} en cours d'un téléphone et d'un chauffeur d'après un signalement (ADR
 * 0093, décisions 5, 6 et 7), sans accès à la base. Une alerte en attente d'accusé n'entre pas ici : aucun signalement
 * ne la change.
 */
final class HeldSafetyAlertRules {

    private HeldSafetyAlertRules() {}

    /** Alertes de sécurité encore gardées ; {@code since} est {@code null} si le téléphone ne l'a pas envoyée. */
    record Held(int count, Instant since) {

        static final Held NOTHING = new Held(0, null);
    }

    /** Alerte en cours : ni résolue, ni pourvue d'une issue. */
    record Current(AlertStatus status, Held held) {}

    /** Ce que le signalement fait au registre. */
    sealed interface Change {}

    /** Rien à écrire. */
    record Unchanged() implements Change {}

    /** Aucune alerte en cours : en ouvrir une. */
    record Open(Held held) implements Change {}

    /** Nombre ou heure de l'alerte en cours mis à jour. */
    record Update(Held held) implements Change {}

    /** Alerte gardée perdue, alerte {@code OPEN} : elle prend son issue et attend l'accusé. */
    record Lose(HeldSafetyAlertOutcome outcome) implements Change {}

    /** Perte d'une alerte déjà accusée : elle se ferme avec son issue, une autre attend l'accusé. */
    record Replace(HeldSafetyAlertOutcome outcome) implements Change {}

    /**
     * @param current alerte en cours, {@code null} s'il n'y en a pas
     * @param reported alertes gardées d'après un signalement appliqué, {@link Held#NOTHING} si le chauffeur n'y est plus
     * @param newlyExpired suppressions de {@code SAFETY_ALERT} jamais comptées, apportées par ce signalement
     */
    static Change apply(Current current, Held reported, int newlyExpired) {
        if (current == null) {
            return reported.count() == 0 ? new Unchanged() : new Open(reported);
        }
        if (reported.count() > 0) {
            return reported.equals(current.held()) ? new Unchanged() : new Update(reported);
        }
        HeldSafetyAlertOutcome outcome = newlyExpired > 0
                ? HeldSafetyAlertOutcome.EXPIRED_ON_PHONE
                : HeldSafetyAlertOutcome.NO_LONGER_HELD;
        return current.status() == AlertStatus.ACKNOWLEDGED ? new Replace(outcome) : new Lose(outcome);
    }
}
