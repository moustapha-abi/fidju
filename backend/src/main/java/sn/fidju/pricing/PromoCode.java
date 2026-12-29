package sn.fidju.pricing;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Code promotionnel (schéma {@code PromoCode} du contrat, L1-PRC-02). Montant en {@code long} XOF, pourcentage entier.
 *
 * @param validUntil fin de validité, exclue ; {@code null} sans date de fin
 * @param maxTotalUses {@code null} : sans limite
 * @param maxUsesPerPassenger {@code null} : sans limite
 */
record PromoCode(
        UUID id,
        String code,
        String description,
        String discountType,
        Long discountAmountXof,
        Integer discountPercent,
        Instant validFrom,
        Instant validUntil,
        Integer maxTotalUses,
        Integer maxUsesPerPassenger,
        int usageCount,
        boolean active,
        FareRecord.Author createdBy,
        Instant createdAt) {

    /** Valeurs choisies par l'administrateur, telles qu'elles sont journalisées (avant, après). */
    State state() {
        return new State(
                code,
                description,
                discountType,
                discountAmountXof,
                discountPercent,
                validFrom,
                validUntil,
                maxTotalUses,
                maxUsesPerPassenger,
                active);
    }

    record State(
            String code,
            String description,
            String discountType,
            Long discountAmountXof,
            Integer discountPercent,
            Instant validFrom,
            Instant validUntil,
            Integer maxTotalUses,
            Integer maxUsesPerPassenger,
            boolean active) {}

    /** Schéma {@code PromoCodePage} du contrat. */
    record Page(List<PromoCode> items, String nextCursor) {

        Page {
            items = List.copyOf(items);
        }
    }
}
