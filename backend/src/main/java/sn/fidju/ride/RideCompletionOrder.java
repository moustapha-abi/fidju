package sn.fidju.ride;

import java.time.Instant;
import sn.fidju.shared.GeoPoint;

/**
 * Corps {@code RideCompletion} contrôlé par {@link RideRules#completion} ; un corps absent donne une fin de course sans
 * destination, sans position ni heure du geste.
 *
 * @param dropoff destination déjà contrôlée, ou {@code null} : enregistrée sur une course hélée ({@code HELEE}), où elle
 *     est obligatoire tant que la course n'a pas de destination ({@code 422 DROPOFF_REQUIRED}) ; sans effet sur le prix
 *     annoncé (ADR 0007, L1-RID-03). Pour une autre origine, la destination reste celle de la commande : celle du corps
 *     n'est pas enregistrée ({@link StoredRide#completed})
 * @param position position de l'appareil, ou {@code null} : contrôlée, sans colonne ni journal (minimisation, comme
 *     {@link RideTransitionOrder#position()}), elle entre seulement dans l'empreinte SHA-256 de la requête ; c'est une
 *     pseudonymisation, pas une anonymisation, supprimée avec la clé (#115)
 * @param occurredAt heure de l'action sur l'appareil, tronquée à la milliseconde, ou {@code null} ; information
 *     seulement (ADR 0015, point 6)
 */
record RideCompletionOrder(Place dropoff, GeoPoint position, Instant occurredAt) {

    /** Fin de course sans corps. */
    static final RideCompletionOrder EMPTY = new RideCompletionOrder(null, null, null);

    @Override
    public String toString() {
        return "RideCompletionOrder[destination et position masquées, occurredAt=" + occurredAt + "]";
    }
}
