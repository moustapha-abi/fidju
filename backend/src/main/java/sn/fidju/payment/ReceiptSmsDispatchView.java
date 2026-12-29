package sn.fidju.payment;

import sn.fidju.shared.PhoneNumber;

/** Schéma {@code ReceiptSmsDispatch} du contrat. */
record ReceiptSmsDispatchView(boolean smsRequested, String recipientPhoneMasked) {

    static ReceiptSmsDispatchView to(PhoneNumber recipient) {
        return new ReceiptSmsDispatchView(true, masked(recipient));
    }

    /** Forme de l'exemple du contrat : « +221 77 *** ** 67 ». Réservée à cette réponse, jamais à un journal. */
    static String masked(PhoneNumber recipient) {
        String value = recipient.value();
        return value.substring(0, 4) + " " + value.substring(4, 6) + " *** ** " + value.substring(value.length() - 2);
    }
}
