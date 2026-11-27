package sn.fidju.safety;

import java.util.Objects;
import java.util.UUID;

/**
 * Notation d'une course contrôlée ({@link SafetyRatingRules#order}). Le commentaire est un texte libre sur une
 * personne : {@link #toString()} ne montre que la course.
 *
 * @param rideId course notée
 * @param score note de 1 à 5
 * @param comment commentaire, ou {@code null} s'il est absent ou vide
 */
record SafetyRatingOrder(UUID rideId, int score, String comment) {

    SafetyRatingOrder {
        Objects.requireNonNull(rideId, "rideId");
    }

    @Override
    public String toString() {
        return "SafetyRatingOrder[rideId=" + rideId + ", note et commentaire masqués]";
    }
}
