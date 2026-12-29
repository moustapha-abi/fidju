package sn.fidju.payment;

import java.util.UUID;

/**
 * Passerelle vers le remboursement d'une session Checkout de Wave (L1-PAY-03). Aucune implémentation réelle : le
 * comportement de Wave reste à confirmer en recette avant l'ouverture du mode {@code PROVIDER} (contrat,
 * {@code createRefund}). Implémentations : {@link DisabledWaveRefundGateway} (par défaut, mode fermé) et
 * {@link FakeWaveRefundGateway} (développement et tests), choisies par {@link WaveRefundConfiguration}.
 */
interface WaveRefundGateway {

    /** Faux quand le mode {@code PROVIDER} est fermé : {@code 422 REFUND_PROVIDER_NOT_SUPPORTED}. */
    default boolean isAvailable() {
        return true;
    }

    /**
     * Demande le remboursement du paiement entier d'une session. Appelé hors de toute transaction.
     *
     * @param refundId identifiant du remboursement, dont dérive la clé d'idempotence envoyée à Wave
     * @param sessionId référence de la session Checkout du paiement
     * @return l'issue de la demande ; une exception est lue comme une issue inconnue
     */
    Outcome refund(UUID refundId, String sessionId);

    /** Issue d'une demande. Aucune ne porte le texte d'une réponse du fournisseur. */
    sealed interface Outcome {

        /** @param providerReference référence du remboursement chez Wave, {@code null} s'il n'en donne pas */
        record Succeeded(String providerReference) implements Outcome {
            @Override
            public String toString() {
                return "Succeeded[référence masquée]";
            }
        }

        /** Refus explicite. Jamais pour une session déjà remboursée. */
        record Refused() implements Outcome {}

        /** Il est certain que la demande n'est pas partie (échec de connexion avant l'envoi). */
        record NotSent() implements Outcome {}

        /** Résultat annoncé plus tard par notification. */
        record Deferred() implements Outcome {}

        /** Tout doute sur le départ ou le résultat. */
        record Unknown(RefundUnconfirmedReason reason) implements Outcome {}
    }
}
