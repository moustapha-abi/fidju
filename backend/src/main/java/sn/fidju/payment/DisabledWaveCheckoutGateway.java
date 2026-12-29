package sn.fidju.payment;

import java.util.UUID;

/** Aucun fournisseur configuré : le paiement Wave en ligne est refusé, rien n'est appelé. */
final class DisabledWaveCheckoutGateway implements WaveCheckoutGateway {

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public Session createSession(UUID paymentId, long amountXof) {
        throw new IllegalStateException("Paiement Wave en ligne non configuré.");
    }
}
