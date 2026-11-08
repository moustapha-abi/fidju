package sn.fidju.shared;

import java.time.Clock;
import org.springframework.messaging.simp.SimpMessagingTemplate;

/**
 * Vrai {@link RealtimePublisher} pour les tests sans serveur des autres paquets (son constructeur reste en visibilité
 * package) : envoi au courtier simulé {@code messaging} après validation de la transaction, comme en production.
 */
public final class TestRealtimePublishers {

    private TestRealtimePublishers() {}

    public static RealtimePublisher of(SimpMessagingTemplate messaging, Clock clock) {
        return new RealtimePublisher(messaging, new IdGenerator(), clock);
    }
}
