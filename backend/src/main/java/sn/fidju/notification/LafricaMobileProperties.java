package sn.fidju.notification;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Paramètres de l'adaptateur LAfricaMobile (préfixe {@code fidju.notification.sms.lafricamobile}, ADR 0062). Lus
 * seulement quand {@code fidju.notification.sms.provider=lafricamobile} ; avec le faux fournisseur, aucun n'est requis.
 *
 * <p>Aucune valeur par défaut pour l'adresse, le compte, le mot de passe et l'expéditeur : l'adresse n'est pas
 * confirmée par LAfricaMobile (ADR 0062, décision 5), l'expéditeur « Fidju » est une valeur déclarée chez le
 * fournisseur (décision 1), le compte et le mot de passe sont des secrets qui ne viennent que de l'environnement.
 * {@link #toString()} ne montre ni le compte ni le mot de passe.
 *
 * @param apiUrl adresse de l'API d'envoi (variable {@code FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_API_URL}) ; {@code
 *     https} obligatoire hors du profil {@code dev}
 * @param accountId identifiant du compte, champ {@code accountid} de l'API (variable
 *     {@code FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_ACCOUNT_ID})
 * @param password mot de passe du compte (variable {@code FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_PASSWORD}), hors du
 *     dépôt
 * @param sender expéditeur déclaré chez LAfricaMobile, de 1 à 11 caractères, sans chiffre en première position
 *     (variable {@code FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_SENDER}, valeur attendue « Fidju » : ADR 0062, décision 1)
 * @param connectTimeout délai de connexion (valeur technique, pas une règle métier) ; 2 secondes : un serveur qui ne
 *     répond pas à l'ouverture de la connexion ne se rétablit pas pendant l'attente de l'utilisateur
 * @param readTimeout délai de réponse (valeur technique) ; 10 secondes. L'envoi a lieu pendant la demande de code, dans
 *     sa transaction (une panne l'annule) : l'attente reste courte, et un SMS dont la réponse se perd est traité comme
 *     un échec
 */
@ConfigurationProperties("fidju.notification.sms.lafricamobile")
record LafricaMobileProperties(
        String apiUrl,
        String accountId,
        String password,
        String sender,
        @DefaultValue("2s") Duration connectTimeout,
        @DefaultValue("10s") Duration readTimeout) {

    /** Sans le compte ni le mot de passe, dont seule la présence est indiquée. */
    @Override
    public String toString() {
        return "LafricaMobileProperties[apiUrl=" + apiUrl + ", accountId=" + presence(accountId) + ", password="
                + presence(password) + ", sender=" + sender + ", connectTimeout=" + connectTimeout + ", readTimeout="
                + readTimeout + "]";
    }

    private static String presence(String secret) {
        return secret == null || secret.isBlank() ? "absent" : "***";
    }
}
