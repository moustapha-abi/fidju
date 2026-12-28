package sn.fidju.tracking;

import java.time.Instant;

/**
 * Cycle de l'alerte {@code HELD_DRIVER_ACTIONS} d'un téléphone et d'un chauffeur (contrat 3.28.0, description de
 * {@code AlertType} ; question 101, option B), sans accès à la base.
 */
final class HeldDriverActionsRules {

    private HeldDriverActionsRules() {}

    /** Actions encore gardées ; {@code since} est {@code null} si et seulement si {@code actions} est vide. */
    record Held(HeldDriverActionCounts actions, Instant since) {

        static final Held NOTHING = new Held(HeldDriverActionCounts.NONE, null);
    }

    /** Alerte non résolue du couple téléphone et chauffeur. */
    record Current(AlertStatus status, Held held, HeldDriverActionCounts expired) {}

    /** Ce que le signalement fait au registre. */
    sealed interface Change {}

    /** Rien à écrire. */
    record Unchanged() implements Change {}

    /** Aucune alerte non résolue : en ouvrir une. */
    record Open(Held held, HeldDriverActionCounts expired) implements Change {}

    /** Comptes de l'alerte non résolue mis à jour ; {@code resolve} : et elle se ferme. */
    record Update(Held held, HeldDriverActionCounts expired, boolean resolve) implements Change {}

    /** Suppression nouvelle sur une alerte accusée : elle se ferme telle quelle, une autre s'ouvre. */
    record Replace(Held held, HeldDriverActionCounts expired) implements Change {}

    /**
     * @param current alerte non résolue, {@code null} s'il n'y en a pas
     * @param reported actions gardées d'après le signalement, {@link Held#NOTHING} si le chauffeur n'y est plus ;
     *     {@code null} pour un signalement plus ancien que le dernier appliqué, qui ne change pas les actions gardées
     * @param newlyExpired suppressions jamais comptées (excédent des totaux)
     */
    static Change apply(Current current, Held reported, HeldDriverActionCounts newlyExpired) {
        if (current == null) {
            Held held = reported == null ? Held.NOTHING : reported;
            return held.actions().isEmpty() && newlyExpired.isEmpty()
                    ? new Unchanged()
                    : new Open(held, newlyExpired);
        }
        Held held = reported == null ? current.held() : reported;
        if (current.status() == AlertStatus.ACKNOWLEDGED && !newlyExpired.isEmpty()) {
            return new Replace(held, newlyExpired);
        }
        HeldDriverActionCounts expired = current.expired().plus(newlyExpired);
        // Sans suppression, fermée dès que plus rien n'est gardé ; avec suppression, seulement si elle est accusée.
        boolean resolve = reported != null && reported.actions().isEmpty()
                && (expired.isEmpty() || current.status() == AlertStatus.ACKNOWLEDGED);
        return !resolve && held.equals(current.held()) && expired.equals(current.expired())
                ? new Unchanged()
                : new Update(held, expired, resolve);
    }
}
