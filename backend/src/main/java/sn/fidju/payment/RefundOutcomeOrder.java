package sn.fidju.payment;

import java.util.UUID;

/**
 * Saisie dont la forme est contrôlée. Le commentaire est un texte libre : {@link #toString()} ne le montre pas, ni la
 * référence du fournisseur.
 *
 * @param providerReference {@code null} si elle n'est pas donnée
 */
record RefundOutcomeOrder(UUID refundId, RefundRecordedOutcome outcome, String comment, String providerReference) {

    @Override
    public String toString() {
        return "RefundOutcomeOrder[refundId=" + refundId + ", outcome=" + outcome + ", commentaire masqué]";
    }
}
