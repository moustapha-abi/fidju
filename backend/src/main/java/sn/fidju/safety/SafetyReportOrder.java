package sn.fidju.safety;

import java.util.Objects;
import java.util.UUID;

/**
 * Signalement contrôlé ({@link SafetyReportRules#order}). La description est un texte libre sur une personne :
 * {@link #toString()} ne montre que la course.
 *
 * @param rideId course signalée
 * @param description description libre, de 1 à 2000 caractères, telle que reçue
 */
record SafetyReportOrder(UUID rideId, String description) {

    SafetyReportOrder {
        Objects.requireNonNull(rideId, "rideId");
        Objects.requireNonNull(description, "description");
    }

    @Override
    public String toString() {
        return "SafetyReportOrder[rideId=" + rideId + ", description masquée]";
    }
}
