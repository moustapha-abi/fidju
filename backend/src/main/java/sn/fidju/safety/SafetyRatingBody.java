package sn.fidju.safety;

import java.util.UUID;

/**
 * Corps {@code RatingCreate} du contrat, tel que reçu, avant contrôle par {@link SafetyRatingRules#order}.
 *
 * <p>Le commentaire est un texte libre sur une personne : aucun {@code toString()} ne le montre.
 *
 * @param rideId course notée, obligatoire
 * @param score note de 1 à 5, obligatoire ({@code Integer} pour distinguer un champ absent)
 * @param comment commentaire facultatif, 1000 caractères au plus
 */
record SafetyRatingBody(UUID rideId, Integer score, String comment) {

    @Override
    public String toString() {
        return "SafetyRatingBody[rideId=" + rideId + ", commentaire masqué]";
    }
}
