package sn.fidju.payment;

import java.util.UUID;

/** Remboursement par Wave fermé : rien n'est configuré. */
final class DisabledWaveRefundGateway implements WaveRefundGateway {

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public Outcome refund(UUID refundId, String sessionId) {
        throw new IllegalStateException("Remboursement par Wave fermé.");
    }
}
