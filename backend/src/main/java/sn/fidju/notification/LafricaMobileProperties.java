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
 * @param readTimeout échéance de l'échange entier (valeur technique, pas une règle métier) : connexion, envoi, en-têtes
 *     et corps de la réponse, mesurés ensemble ({@link BoundedHttp}) ; 8 secondes. L'envoi a lieu dans la transaction
 *     de l'appelant (demande de code, SMS de course) et, pour l'escalade d'une alerte de sécurité, pendant que le
 *     verrou de ligne de l'alerte est tenu : la valeur par défaut reste inférieure au budget d'envoi de l'escalade
 *     ({@code fidju.safety.escalation.send-budget}, 10 secondes par défaut), dont le pire cas est le budget plus un
 *     seul appel en cours. Un SMS dont la réponse se perd est traité comme un échec. Le nom de la propriété et de la
 *     variable ({@code FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_READ_TIMEOUT}) est conservé ; seule sa portée change
 */
@ConfigurationProperties("fidju.notification.sms.lafricamobile")
record LafricaMobileProperties(
        String apiUrl,
        String accountId,
        String password,
        String sender,
        @DefaultValue("2s") Duration connectTimeout,
        @DefaultValue("8s") Duration readTimeout) {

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
