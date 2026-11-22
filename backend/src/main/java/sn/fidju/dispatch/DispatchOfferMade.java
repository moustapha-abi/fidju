package sn.fidju.dispatch;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Événement publié à chaque nouvelle proposition de course à un chauffeur ({@code docs/conception/evenements-modules.md},
 * section 3.7). Consommateur prévu : le module {@code notification} (push à la tablette), qui n'écoute pas encore cet
 * événement.
 *
 * <p>Identifiants et heures seulement : ni position, ni nom, ni numéro (règles 5 et 6 du document). Un consommateur
 * relit ce qu'il lui faut par l'API publique du module concerné.
 *
 * @param offerId proposition ({@code DispatchOffer.id})
 * @param attempt rang de la proposition pour la course, à partir de 1
 * @param expiresAt fin du délai de réponse (UTC)
 * @param occurredAt heure de la proposition (UTC)
 */
public record DispatchOfferMade(
        UUID offerId, UUID rideId, UUID driverId, int attempt, Instant expiresAt, Instant occurredAt) {

    public DispatchOfferMade {
        Objects.requireNonNull(offerId, "offerId");
        Objects.requireNonNull(rideId, "rideId");
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
