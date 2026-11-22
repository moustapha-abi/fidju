package sn.fidju.notification;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Paramètres de la politique d'envoi des SMS réels (préfixe {@code fidju.notification.sms}, ADR 0062, décision 4).
 *
 * @param allowedNumbers liste fermée des numéros autorisés à recevoir un SMS réel, séparés par des virgules, au format
 *     E.164 de {@code PhoneNumber} (variable {@code FIDJU_NOTIFICATION_SMS_ALLOWED_NUMBERS}). Valeurs hors du dépôt.
 *     Absente ou vide : aucun envoi réel. Une entrée mal formée empêche le démarrage (message sans la valeur).
 * @param dailyCap plafond quotidien d'envois réels, jour compté en {@code Africa/Dakar} (variable
 *     {@code FIDJU_NOTIFICATION_SMS_DAILY_CAP}). Absent : aucun envoi réel. Présent, au moins 1, sinon le cœur ne
 *     démarre pas. Valeur à fixer par le product owner (ADR 0062, « Ce que cette ADR ne décide pas »).
 */
@ConfigurationProperties("fidju.notification.sms")
record SmsProperties(String allowedNumbers, Integer dailyCap) {

    static final String ALLOWED_NUMBERS = "fidju.notification.sms.allowed-numbers";
    static final String DAILY_CAP = "fidju.notification.sms.daily-cap";

    SmsProperties {
        if (dailyCap != null && dailyCap < 1) {
            throw new IllegalArgumentException(DAILY_CAP + " doit être au moins égal à 1.");
        }
    }
}
