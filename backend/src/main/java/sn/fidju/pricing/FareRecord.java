package sn.fidju.pricing;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Version du tarif dans l'historique (schéma {@code FareRecord} du contrat). Montant en {@code long} : jamais de type
 * flottant pour l'argent.
 *
 * @param effectiveUntil fin de validité, {@code null} pour le tarif en vigueur
 * @param createdBy auteur de la version
 */
record FareRecord(
        UUID id, long priceXof, String currency, Instant effectiveFrom, Instant effectiveUntil, Author createdBy) {

    /** Tarif en vigueur sans son historique (schéma {@code Fare} du contrat). */
    Fare toFare() {
        return new Fare(id, priceXof, currency, effectiveFrom);
    }

    /** Schéma {@code Fare} du contrat. */
    record Fare(UUID id, long priceXof, String currency, Instant effectiveFrom) {}

    /**
     * Schéma {@code Actor} du contrat.
     *
     * @param userId identifiant technique du compte ({@code sub} Keycloak), {@code null} pour le système
     * @param role {@code ADMIN} ou {@code SYSTEM}
     * @param displayName nom de l'auteur : {@code null}, le module ne le connaît pas
     */
    record Author(UUID userId, String role, String displayName) {}

    /** Schéma {@code FareRecordPage} du contrat. */
    record Page(List<FareRecord> items, String nextCursor) {

        Page {
            items = List.copyOf(items);
        }
    }
}
