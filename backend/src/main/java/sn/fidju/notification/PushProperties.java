package sn.fidju.notification;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Paramètres des notifications push (préfixe {@code fidju.notification.push}, L1-NOT-01, partie 2).
 *
 * @param provider {@code fake} (faux fournisseur : profil {@code dev} et tests), {@code fcm} (FCM HTTP v1) ; vide ou
 *     toute autre valeur : aucun envoi (valeur par défaut). Variable {@code FIDJU_NOTIFICATION_PUSH_PROVIDER}
 * @param fcm paramètres de l'adaptateur FCM, lus seulement avec {@code provider=fcm}
 */
@ConfigurationProperties("fidju.notification.push")
record PushProperties(String provider, @DefaultValue Fcm fcm) {

    /**
     * Adaptateur FCM HTTP v1. Aucun secret ici : le fichier du compte de service reste hors du dépôt, seul son chemin
     * est un paramètre.
     *
     * @param projectId identifiant du projet Firebase ({@code FIDJU_NOTIFICATION_PUSH_FCM_PROJECT_ID})
     * @param credentialsFile chemin du fichier JSON du compte de service ({@code
     *     FIDJU_NOTIFICATION_PUSH_FCM_CREDENTIALS_FILE})
     * @param apiBaseUrl adresse de base de l'API FCM ; {@code https} obligatoire hors du profil {@code dev}
     * @param connectTimeout délai de connexion (valeur technique)
     * @param readTimeout délai de réponse (valeur technique)
     */
    record Fcm(
            String projectId,
            String credentialsFile,
            @DefaultValue("https://fcm.googleapis.com") String apiBaseUrl,
            @DefaultValue("2s") Duration connectTimeout,
            @DefaultValue("5s") Duration readTimeout) {

        @Override
        public String toString() {
            return "Fcm[projectId=" + projectId + ", credentialsFile=" + (credentialsFile == null ? "absent" : "***")
                    + ", apiBaseUrl=" + apiBaseUrl + "]";
        }
    }
}
