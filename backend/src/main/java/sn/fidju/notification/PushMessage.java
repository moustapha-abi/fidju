package sn.fidju.notification;

import java.util.Map;
import java.util.Objects;

/**
 * Message push à envoyer à une installation : jeton FCM, titre, corps et données techniques (identifiant de course et
 * statut, jamais de donnée personnelle). {@link #toString()} masque tout : le jeton est une donnée personnelle et le
 * texte ne doit pas entrer dans un journal.
 */
record PushMessage(String token, String title, String body, Map<String, String> data) {

    PushMessage {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(body, "body");
        data = Map.copyOf(data);
    }

    @Override
    public String toString() {
        return "PushMessage[masqué]";
    }
}
