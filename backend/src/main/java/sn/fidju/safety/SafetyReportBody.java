package sn.fidju.safety;

import java.util.UUID;

/**
 * Corps {@code ReportCreate} du contrat, tel que reçu, avant contrôle par {@link SafetyReportRules#order}.
 *
 * <p>La description est un texte libre sur une personne : aucun {@code toString()} ne la montre.
 *
 * @param rideId course signalée, obligatoire
 * @param description description libre du problème, obligatoire, de 1 à 2000 caractères
 */
record SafetyReportBody(UUID rideId, String description) {

    @Override
    public String toString() {
        return "SafetyReportBody[rideId=" + rideId + ", description masquée]";
    }
}
