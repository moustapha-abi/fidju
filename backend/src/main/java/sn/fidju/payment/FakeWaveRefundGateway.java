package sn.fidju.payment;

import java.util.UUID;

/**
 * Bouchon du développement et des tests : aucune requête ne sort du cœur, aucun argent n'est rendu. Seule une session du
 * faux fournisseur de paiement est « remboursée » ; pour toute autre, la demande est rendue non partie, et le
 * remboursement passe {@code FAILED}.
 */
final class FakeWaveRefundGateway implements WaveRefundGateway {

    static final String REFERENCE_PREFIX = "fake-rf-";

    @Override
    public Outcome refund(UUID refundId, String sessionId) {
        if (sessionId == null || !sessionId.startsWith(FakeWaveCheckoutGateway.SESSION_PREFIX)) {
            return new Outcome.NotSent();
        }
        return new Outcome.Succeeded(REFERENCE_PREFIX + refundId);
    }
}
