package sn.fidju.fleet;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Événement publié quand une tablette vient d'être révoquée ({@code revokeTablet}, ADR 0040, point 9). Publié par
 * {@link FleetService} dans la transaction de la révocation ; les consommateurs l'écoutent en
 * {@code @ApplicationModuleListener} (après la validation, enregistré au registre de publications) : rien n'est livré si la révocation est refusée ou annulée. Une
 * tablette déjà révoquée n'en publie pas de nouveau.
 *
 * <p>Consommé par le module {@code account}, qui ferme les sessions STOMP ouvertes avec un jeton du client de la
 * tablette ({@code TABLET_REVOKED}). Aucune donnée personnelle : identifiant et heure seulement.
 *
 * @param tabletId identifiant de la fiche de la tablette révoquée
 * @param occurredAt heure de la révocation (UTC)
 */
public record TabletRevoked(UUID tabletId, Instant occurredAt) {

    public TabletRevoked {
        Objects.requireNonNull(tabletId, "tabletId");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
