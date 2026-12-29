package sn.fidju.notification;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Texte du SMS de reçu (L1-PAY-04), un par mode de paiement. <strong>Aucune valeur par défaut</strong> : le texte n'est
 * fixé par aucune décision (arbitrage de l'issue #31) ; un texte absent ferme l'envoi pour ce mode. Orange Money
 * (lot 2) n'a pas de texte.
 *
 * <p>Emplacements : {@code {receiptNumber}}, {@code {date}} (jj/mm/aaaa) et {@code {time}} (HH:mm) du paiement en
 * {@code Africa/Dakar}, {@code {amountXof}} (montant payé, chiffres seuls). Variables
 * {@code FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_CASH} et {@code FIDJU_NOTIFICATION_SMS_RECEIPT_TEXT_WAVE}.
 */
@ConfigurationProperties("fidju.notification.sms.receipt")
record ReceiptSmsProperties(String textCash, String textWave) {}
