package sn.fidju.dispatch;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;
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
 * {@code DECLINED}), et {@code RIDE_ASSIGNED} à chaque course attribuée à la main par l'opérateur
 * ({@link ManualAssignmentNotice}).
 *
 * <p>Le contenu est figé dans la transaction de l'appelant (celle de la proposition ou de la clôture) et n'est envoyé
 * qu'après sa validation ; rien n'est envoyé si elle est annulée. {@code data.offer} est la vue {@code DispatchOffer}
 * du contrat, celle de {@code getCurrentDispatchOffer} : ni identifiant ni numéro du passager (ADR 0069, décision 3).
 * Aucune proposition n'est jamais adressée à un autre chauffeur que le sien, ni à une session de ce chauffeur dont la
 * tablette n'est pas sur le véhicule de la proposition (règle « Tablette appelante » du contrat) : le message porte
 * le véhicule destinataire ({@code RealtimeAudience#VEHICLE_HEADER}) et le contrôle d'accès STOMP le filtre au canal
 * sortant.
 */
@Component
class DispatchRealtime {

    /** File personnelle du chauffeur (le client s'abonne à {@code /user/queue/dispatch/offers}). */
    static final String OFFERS_QUEUE = "/queue/dispatch/offers";

    static final String OFFER = "DISPATCH_OFFER";
    static final String OFFER_CLOSED = "DISPATCH_OFFER_CLOSED";
    static final String RIDE_ASSIGNED = "RIDE_ASSIGNED";

    private final RealtimePublisher publisher;

    DispatchRealtime(RealtimePublisher publisher) {
        this.publisher = publisher;
    }

    /** {@code data} de {@code DISPATCH_OFFER}. */
    record OfferData(DispatchOfferView offer) {}

    /** {@code data} de {@code DISPATCH_OFFER_CLOSED} ; {@code status} est un statut final ({@code DispatchOfferStatus}). */
    record OfferClosedData(UUID offerId, UUID rideId, OfferStatus status) {}

    /** {@code data} de {@code RIDE_ASSIGNED} ; {@code ride} est la vue du chauffeur ({@code passenger.id} absent). */
    record RideAssignedData(UUID rideId, long revision, AssignedBy assignedBy, JsonNode ride) {

        /** Opérateur qui a attribué la course ({@code role} du contrat). */
        record AssignedBy(UUID userId, String role) {}
    }

    /**
     * Une proposition vient d'être créée pour le chauffeur : elle lui est poussée après validation, aux seules sessions
     * dont la tablette est sur le véhicule de la proposition ({@code vehicleId}).
     */
    void offerMade(UUID driverId, UUID vehicleId, DispatchOfferView offer) {
        publisher.publishToUserAfterCommit(
                driverId.toString(), OFFERS_QUEUE, OFFER, new OfferData(offer), Objects.requireNonNull(vehicleId));
    }

    /**
     * La proposition n'attend plus de réponse : le chauffeur en est informé après validation, aux seules sessions dont
     * la tablette est sur le véhicule de la proposition ({@code vehicleId}).
     */
    void offerClosed(UUID driverId, UUID vehicleId, UUID offerId, UUID rideId, OfferStatus finalStatus) {
        if (finalStatus == OfferStatus.PENDING) {
            throw new IllegalArgumentException("Un statut final est attendu.");
        }
        publisher.publishToUserAfterCommit(
                driverId.toString(),
                OFFERS_QUEUE,
                OFFER_CLOSED,
                new OfferClosedData(offerId, rideId, finalStatus),
                Objects.requireNonNull(vehicleId));
    }

    /**
     * Une course vient d'être attribuée à la main au chauffeur : elle lui est poussée après validation, aux seules
     * sessions dont la tablette est sur le véhicule de la course ({@code vehicleId}). {@code ride} est la vue du
     * chauffeur ({@code getRide}), {@code revision} sa révision. Le contenu porte des positions et un numéro de client :
     * jamais dans un journal.
     */
    void rideAssigned(
            UUID driverId,
            UUID vehicleId,
            UUID rideId,
            long revision,
            UUID operatorId,
            String operatorRole,
            JsonNode ride) {
        publisher.publishToUserAfterCommit(
                driverId.toString(),
                OFFERS_QUEUE,
                RIDE_ASSIGNED,
                new RideAssignedData(
                        rideId, revision, new RideAssignedData.AssignedBy(operatorId, operatorRole), ride),
                Objects.requireNonNull(vehicleId));
    }
}
