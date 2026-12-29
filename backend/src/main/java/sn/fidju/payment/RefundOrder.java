package sn.fidju.payment;

import java.util.UUID;

/** Demande de remboursement contrôlée dans sa forme. Motif et détail ne sont jamais journalisés. */
record RefundOrder(UUID paymentId, long amountXof, RefundMode mode, String reason, String manualDetails) {

    @Override
    public String toString() {
        return "RefundOrder[paymentId=" + paymentId + ", mode=" + mode + "]";
    }
}
