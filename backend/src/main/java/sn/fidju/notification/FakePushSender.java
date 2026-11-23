package sn.fidju.notification;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Faux fournisseur push : n'envoie rien, garde en mémoire ce qui aurait été envoyé (dernières {@link #CAPACITY}
 * entrées, pour que les tests et le développeur le consultent) et ne journalise ni jeton ni contenu. Actif avec {@code
 * fidju.notification.push.provider=fake}, que seuls le profil {@code dev} et la configuration des tests fixent.
 */
final class FakePushSender implements PushSender {

    static final int CAPACITY = 1000;

    private final List<PushMessage> sent = new ArrayList<>();
    private final Set<String> invalidTokens = ConcurrentHashMap.newKeySet();

    @Override
    public synchronized PushOutcome send(PushMessage message) {
        if (invalidTokens.contains(message.token())) {
            return PushOutcome.INVALID_TOKEN;
        }
        if (sent.size() == CAPACITY) {
            sent.remove(0);
        }
        sent.add(message);
        return PushOutcome.SENT;
    }

    /** Messages « envoyés », du plus ancien au plus récent. */
    synchronized List<PushMessage> sent() {
        return List.copyOf(sent);
    }

    synchronized void clear() {
        sent.clear();
        invalidTokens.clear();
    }

    /** Simule un jeton refusé par le fournisseur comme invalide (pour les tests). */
    void rejectAsInvalid(String token) {
        invalidTokens.add(token);
    }
}
