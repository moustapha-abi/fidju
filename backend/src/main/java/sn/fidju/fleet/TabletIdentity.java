package sn.fidju.fleet;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Tablette résolue d'après le client émetteur d'un jeton ({@code azp}, ADR 0040, point 3), telle que
 * {@link TabletDirectory} la donne à lire : sa fiche existe dans la flotte.
 *
 * @param tabletId identifiant de la fiche {@code Tablet}
 * @param vehicleId véhicule associé au moment de la lecture, {@code null} si la tablette est libre
 * @param associatedAt heure de l'association en cours, {@code null} si la tablette est libre
 * @param revokedAt heure de la révocation, {@code null} si la tablette n'est pas révoquée
 */
public record TabletIdentity(UUID tabletId, UUID vehicleId, Instant associatedAt, Instant revokedAt) {

    public TabletIdentity {
        Objects.requireNonNull(tabletId, "tabletId");
        if ((vehicleId == null) != (associatedAt == null)) {
            throw new IllegalArgumentException("Véhicule et heure d'association vont ensemble.");
        }
    }

    /** Vrai si la tablette est révoquée : tous les jetons de son client sont refusés. */
    public boolean isRevoked() {
        return revokedAt != null;
    }
}
