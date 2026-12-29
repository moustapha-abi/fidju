package sn.fidju.payment;

import java.util.UUID;

/** Bouchon du développement et des tests : aucune requête ne sort du cœur, aucun argent n'est rendu. */
final class FakeWaveRefundGateway implements WaveRefundGateway {

    static final String REFERENCE_PREFIX = "fake-rf-";

    @Override
    public Outcome refund(UUID refundId, String sessionId) {
        return new Outcome.Succeeded(REFERENCE_PREFIX + refundId);
    }
}
