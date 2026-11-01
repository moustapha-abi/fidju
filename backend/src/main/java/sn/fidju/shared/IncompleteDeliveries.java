package sn.fidju.shared;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Lecture et suppression des livraisons incomplètes du registre de publications ({@code fidju.event_publication},
 * migration V16), sans jamais lire l'événement sérialisé. Implémentation : {@link JdbcIncompleteDeliveries}.
 *
 * <p>Spring Modulith 1.4 ne donne, dans son API publique, aucun moyen de lister les livraisons incomplètes sans
 * désérialiser leur événement, ni de les supprimer ({@code CompletedEventPublications} ne supprime que les livraisons
 * terminées ; {@code IncompleteEventPublications} ne fait que les soumettre de nouveau).
 */
interface IncompleteDeliveries {

    /** Livraisons incomplètes publiées strictement avant {@code instant}, des plus anciennes aux plus récentes. */
    List<IncompleteDelivery> publishedBefore(Instant instant);

    /**
     * Supprime les livraisons incomplètes publiées strictement avant {@code instant} ; les livraisons terminées ne sont
     * pas touchées.
     *
     * @return nombre de livraisons supprimées
     */
    int deletePublishedBefore(Instant instant);

    /**
     * Livraison incomplète, sans son contenu.
     *
     * @param id identifiant de la livraison au registre
     * @param eventType nom qualifié du type de l'événement
     * @param listenerId identifiant de l'écouteur (nom qualifié de sa méthode)
     * @param publishedAt heure de publication
     */
    record IncompleteDelivery(UUID id, String eventType, String listenerId, Instant publishedAt) {}
}
