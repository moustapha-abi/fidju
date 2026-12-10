package sn.fidju.dispatch;

import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.shared.RealtimePublisher;

/**
 * Messages temps réel du module Attribution ({@code docs/api/websocket.md}, section 3.6), publiés par le module lui-même
 * sur la destination personnelle du chauffeur destinataire, {@code /user/queue/dispatch/offers} (file
 * {@code /queue/dispatch/offers} résolue par le nom du principal de sa session, l'identifiant de son compte), par le
 * composant partagé {@link RealtimePublisher} (enveloppe {@code type}, {@code messageId}, {@code sentAt}).
 *
 * <p>Réalisé : {@code DISPATCH_OFFER} à chaque proposition créée par l'attribution automatique, et
 * {@code DISPATCH_OFFER_CLOSED} à chaque fermeture ({@code EXPIRED}, {@code WITHDRAWN}, {@code ACCEPTED},
 * {@code DECLINED}). Pas encore : {@code RIDE_ASSIGNED}.
 *
 * <p>Le contenu est figé dans la transaction de l'appelant (celle de la proposition ou de la clôture) et n'est envoyé
 * qu'après sa validation ; rien n'est envoyé si elle est annulée. {@code data.offer} est la vue {@code DispatchOffer}
 * du contrat, celle de {@code getCurrentDispatchOffer} : ni identifiant ni numéro du passager (ADR 0069, décision 3).
 * Aucune proposition n'est jamais adressée à un autre chauffeur que le sien.
 */
@Component
class DispatchRealtime {

    /** File personnelle du chauffeur (le client s'abonne à {@code /user/queue/dispatch/offers}). */
    static final String OFFERS_QUEUE = "/queue/dispatch/offers";

    static final String OFFER = "DISPATCH_OFFER";
    static final String OFFER_CLOSED = "DISPATCH_OFFER_CLOSED";

    private final RealtimePublisher publisher;

    DispatchRealtime(RealtimePublisher publisher) {
        this.publisher = publisher;
    }

    /** {@code data} de {@code DISPATCH_OFFER}. */
    record OfferData(DispatchOfferView offer) {}

    /** {@code data} de {@code DISPATCH_OFFER_CLOSED} ; {@code status} est un statut final ({@code DispatchOfferStatus}). */
    record OfferClosedData(UUID offerId, UUID rideId, OfferStatus status) {}

    /** Une proposition vient d'être créée pour le chauffeur : elle lui est poussée après validation. */
    void offerMade(UUID driverId, DispatchOfferView offer) {
        publisher.publishToUserAfterCommit(driverId.toString(), OFFERS_QUEUE, OFFER, new OfferData(offer));
    }

    /** La proposition n'attend plus de réponse : le chauffeur en est informé après validation. */
    void offerClosed(UUID driverId, UUID offerId, UUID rideId, OfferStatus finalStatus) {
        if (finalStatus == OfferStatus.PENDING) {
            throw new IllegalArgumentException("Un statut final est attendu.");
        }
        publisher.publishToUserAfterCommit(
                driverId.toString(), OFFERS_QUEUE, OFFER_CLOSED, new OfferClosedData(offerId, rideId, finalStatus));
    }
}
