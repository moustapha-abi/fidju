package sn.fidju.notification;

/**
 * Port d'envoi d'un message push (FCM). Trois implémentations : {@link FakePushSender} (profil {@code dev} et tests),
 * {@link FcmPushSender} (FCM HTTP v1, par configuration explicite) et {@link DisabledPushSender} (aucun envoi).
 */
interface PushSender {

    /**
     * Envoie le message. Ne lève jamais d'exception : tout échec est rendu par {@link PushOutcome#FAILED}. Ne journalise
     * ni le jeton, ni le texte, ni les données du message.
     */
    PushOutcome send(PushMessage message);
}
