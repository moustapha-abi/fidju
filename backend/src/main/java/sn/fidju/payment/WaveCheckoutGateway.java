package sn.fidju.payment;

import java.time.Instant;
import java.util.UUID;

/**
 * Passerelle vers le paiement en ligne de Wave (API Checkout) : création d'une session de paiement. Seul
 * l'environnement de test de Wave est visé (L1-PAY-02). Implémentations : {@link HttpWaveCheckoutGateway},
 * {@link FakeWaveCheckoutGateway} (développement et tests) et {@link DisabledWaveCheckoutGateway} (rien de configuré),
 * choisies par {@link WaveCheckoutConfiguration}.
 */
interface WaveCheckoutGateway {

    /** Faux quand aucun fournisseur n'est configuré : le paiement Wave en ligne n'est pas ouvert. */
    default boolean isAvailable() {
        return true;
    }

    /**
     * Crée une session de paiement chez Wave.
     *
     * @param paymentId identifiant interne du paiement, envoyé comme {@code client_reference} et comme clé d'idempotence
     * @param amountXof montant demandé, en francs CFA entiers
     * @throws PaymentProviderException Wave a refusé, n'a pas répondu dans le délai, ou a répondu de façon illisible
     */
    Session createSession(UUID paymentId, long amountXof);

    /**
     * Session créée.
     *
     * @param id identifiant de la session chez Wave
     * @param launchUrl adresse que l'app passager ouvre
     * @param expiresAt expiration donnée par le fournisseur, {@code null} s'il n'en donne pas de lisible : le cœur la
     *     fixe alors ({@link PaymentRules#sessionExpiry})
     */
    record Session(String id, String launchUrl, Instant expiresAt) {

        /** Ni l'adresse de paiement ni la référence : jamais dans un journal. */
        @Override
        public String toString() {
            return "Session[masquée]";
        }
    }
}
