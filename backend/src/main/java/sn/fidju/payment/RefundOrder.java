package sn.fidju.payment;

import java.util.UUID;

/**
 * Demande de remboursement contrôlée dans sa forme. Motif et détail : jamais dans les journaux applicatifs ; le motif est
 * recopié au journal d'audit à la création.
 */
record RefundOrder(UUID paymentId, long amountXof, RefundMode mode, String reason, String manualDetails) {

    @Override
    public String toString() {
        return "RefundOrder[paymentId=" + paymentId + ", mode=" + mode + "]";
    }
}
