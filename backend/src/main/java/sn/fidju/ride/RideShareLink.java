package sn.fidju.ride;

import java.time.Instant;

/** Réponse de {@code createRideShareLink} (schéma {@code RideShareLink}). */
record RideShareLink(String token, String url, Instant expiresAt, boolean smsSent) {

    /** Le jeton et l'adresse ouvrent la vue de la course : jamais dans un journal. */
    @Override
    public String toString() {
        return "RideShareLink[expiresAt=" + expiresAt + ", smsSent=" + smsSent + "]";
    }
}
