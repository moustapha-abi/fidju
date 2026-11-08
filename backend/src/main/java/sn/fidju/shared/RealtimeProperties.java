package sn.fidju.shared;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Réglages techniques du temps réel (préfixe {@code fidju.realtime}, {@code docs/api/websocket.md}, section 1).
 *
 * <p>Les battements de cœur STOMP sont activés dans les deux sens ; leurs valeurs sont des paramètres de configuration
 * (question ouverte de {@code docs/api/README.md}). Les valeurs par défaut, 10 secondes dans chaque sens, sont des
 * valeurs techniques, pas des valeurs décidées : à confirmer par l'architecte. Une valeur absente, nulle ou négative
 * empêche le cœur de démarrer, avec un message qui nomme la propriété.
 *
 * @param heartbeat battements de cœur STOMP proposés par le serveur
 */
@ConfigurationProperties("fidju.realtime")
record RealtimeProperties(@DefaultValue Heartbeat heartbeat) {

    static final String PREFIX = "fidju.realtime.heartbeat.";

    /**
     * Battements de cœur du serveur, annoncés dans la trame {@code CONNECTED} et négociés avec ceux du client (STOMP
     * 1.2, section « Heart-beating »).
     *
     * @param outgoing intervalle minimal entre deux battements envoyés par le serveur ; 10 secondes
     * @param incoming intervalle attendu entre deux battements reçus du client ; 10 secondes
     */
    record Heartbeat(@DefaultValue("10s") Duration outgoing, @DefaultValue("10s") Duration incoming) {

        Heartbeat {
            requirePositive(outgoing, "outgoing");
            requirePositive(incoming, "incoming");
        }

        /** Valeurs au format attendu par le courtier : {@code [envoi, réception]} en millisecondes. */
        long[] toMillis() {
            return new long[] {outgoing.toMillis(), incoming.toMillis()};
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(
                    PREFIX + name + " doit être une durée strictement positive, reçu : " + value);
        }
    }
}
