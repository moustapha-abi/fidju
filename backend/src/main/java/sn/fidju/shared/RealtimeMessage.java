package sn.fidju.shared;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Enveloppe commune des messages temps réel ({@code docs/api/websocket.md}, section 2), posée par
 * {@link RealtimePublisher}.
 *
 * @param type type de message, liste fermée par destination
 * @param messageId identifiant unique du message, pour écarter un doublon
 * @param sentAt heure d'émission par le serveur (UTC)
 * @param data contenu propre au type
 */
public record RealtimeMessage(String type, UUID messageId, Instant sentAt, Object data) {

    public RealtimeMessage {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(messageId, "messageId");
        Objects.requireNonNull(sentAt, "sentAt");
        Objects.requireNonNull(data, "data");
    }

    /** Ni le contenu ni ses données personnelles : type et identifiant seulement. */
    @Override
    public String toString() {
        return "RealtimeMessage[type=" + type + ", messageId=" + messageId + ", sentAt=" + sentAt + "]";
    }
}
