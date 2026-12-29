package sn.fidju.payment;

/**
 * Canal d'envoi du reçu par SMS, implémenté par le module {@code notification} : le module Paiement ne dépend pas de
 * lui ({@code evenements-modules.md}, section 2).
 */
public interface ReceiptSmsChannel {

    /**
     * Vrai si le texte du SMS de reçu est saisi pour ce mode de paiement ({@code CASH}, {@code WAVE} ou
     * {@code ORANGE_MONEY}). Faux : aucun envoi n'est demandé.
     */
    boolean isOpen(String paymentMethod);
}
