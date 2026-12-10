package sn.fidju.fleet;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Événement publié quand l'association d'une tablette à un véhicule vient de changer ({@code assignTablet} et
 * {@code unassignTablet}). Publié par {@link FleetService} dans la transaction de l'opération ; les consommateurs
 * l'écoutent en {@code @ApplicationModuleListener} (après la validation, enregistré au registre de publications) : rien
 * n'est livré si l'opération est refusée ou annulée, ni pour une opération sans effet (tablette déjà associée au même
 * véhicule, tablette déjà libre).
 *
 * <p>Consommé par le module {@code account}, qui ferme les sessions STOMP de la tablette : le véhicule d'une session
 * est fixé au {@code CONNECT}, et le client se reconnecte avec le véhicule courant (règle « Tablette appelante »).
 * Aucune donnée personnelle : identifiant et heure seulement.
 *
 * @param tabletId identifiant de la fiche de la tablette
 * @param occurredAt heure du changement (UTC)
 */
public record TabletAssociationChanged(UUID tabletId, Instant occurredAt) {

    public TabletAssociationChanged {
        Objects.requireNonNull(tabletId, "tabletId");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
