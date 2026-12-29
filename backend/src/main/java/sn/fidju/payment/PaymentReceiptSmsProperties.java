package sn.fidju.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Limite des envois du reçu par SMS (L1-PAY-04). <strong>Aucune valeur par défaut</strong> : la limite n'est fixée par
 * aucune décision (question ouverte de la story) ; tant qu'elle n'est pas saisie, {@code sendRideReceiptSms} répond
 * {@code 429 RATE_LIMITED}.
 *
 * @param maxRequestsPerRide nombre de demandes acceptées par course sur {@code sendRideReceiptSms}, tous appelants
 *     confondus, sans fenêtre de temps (variable {@code FIDJU_PAYMENT_RECEIPT_SMS_MAX_REQUESTS_PER_RIDE}). L'envoi
 *     automatique n'est pas compté. Présent, au moins 1, sinon le cœur ne démarre pas.
 */
@ConfigurationProperties("fidju.payment.receipt-sms")
record PaymentReceiptSmsProperties(Integer maxRequestsPerRide) {

    PaymentReceiptSmsProperties {
        if (maxRequestsPerRide != null && maxRequestsPerRide < 1) {
            throw new IllegalArgumentException(
                    "fidju.payment.receipt-sms.max-requests-per-ride doit être au moins égal à 1.");
        }
    }
}
