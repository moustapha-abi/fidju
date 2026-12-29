package sn.fidju.payment;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Contenu d'un reçu à envoyer par SMS, pour le module {@code notification} ({@code evenements-modules.md},
 * section 3.8). Seuls les champs retenus par la recommandation de l'issue #31 et déjà portés par le reçu : numéro, date
 * de paiement, montant payé et mode. Ni lieu, ni nom, ni numéro de téléphone, ni donnée de compte Wave.
 */
public interface ReceiptQueries {

    /** Reçu enregistré de la course, vide s'il n'existe pas. */
    Optional<SmsReceipt> findForSms(UUID rideId);

    /**
     * @param paymentMethod {@code CASH}, {@code WAVE} ou {@code ORANGE_MONEY}
     * @param paidAt passage de la course à {@code PAYEE} (UTC)
     */
    record SmsReceipt(String receiptNumber, Instant paidAt, long amountPaidXof, String paymentMethod) {

        public SmsReceipt {
            Objects.requireNonNull(receiptNumber, "receiptNumber");
            Objects.requireNonNull(paidAt, "paidAt");
            Objects.requireNonNull(paymentMethod, "paymentMethod");
        }
    }
}
