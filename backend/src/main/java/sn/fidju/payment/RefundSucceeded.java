package sn.fidju.payment;

import java.time.Instant;
import java.util.UUID;

/**
 * Un remboursement est passé à {@code SUCCEEDED} ({@code evenements-modules.md}, section 3.8) : publié une seule fois
 * par remboursement, dans la transaction qui écrit ce statut. Écouté plus tard par {@code notification} (SMS au
 * passager, choix R3 B). Identifiants, montant et heures seulement.
 *
 * @param refundedAt date du remboursement ({@code Refund.completedAt})
 */
public record RefundSucceeded(
        UUID refundId, UUID paymentId, UUID rideId, long amountXof, Instant refundedAt, Instant occurredAt) {}
