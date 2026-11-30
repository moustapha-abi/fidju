package sn.fidju.notification;

/** Envoi push désactivé (aucun fournisseur configuré) : n'envoie rien et ne journalise rien à chaque appel. */
final class DisabledPushSender implements PushSender {

    @Override
    public PushOutcome send(PushMessage message) {
        return PushOutcome.DISABLED;
    }
}
