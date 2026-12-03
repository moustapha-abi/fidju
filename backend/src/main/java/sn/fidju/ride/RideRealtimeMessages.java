package sn.fidju.ride;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.fleet.FleetService;
import sn.fidju.ride.RideViews.ActorView;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.ride.RideViews.VehicleSummary;
import sn.fidju.shared.RealtimePublisher;

/**
 * Messages temps réel du module Courses ({@code docs/conception/evenements-modules.md}, section 4 et règle 8), publiés
 * par le module lui-même à partir de son propre état, par le composant partagé {@link RealtimePublisher}.
 *
 * <p>Réalisé : {@code RIDE_STATUS_CHANGED} sur {@code /topic/fleet/rides} ({@code docs/api/websocket.md}, section
 * 3.2), à chaque transition de statut, création comprise. Le message est construit dans la transaction de la
 * transition, à partir de l'état de la course après cette transition (même {@code revision} que {@code data.ride}),
 * puis envoyé après validation de la transaction ; rien n'est envoyé si elle est annulée. Deux transitions d'une même
 * transaction (fin de course à montant dû nul, {@code TERMINEE} puis {@code PAYEE}) donnent deux messages, dans
 * l'ordre, chacun avec son propre état. Ce n'est pas un écouteur de {@link RideStatusChanged} : un écouteur
 * transactionnel entrerait au registre de publications, et un écouteur après validation relirait la course dans son
 * dernier état, pas dans celui de la transition (règle 5 du même document).
 *
 * <p>{@code data.ride} est la vue {@code Ride} servie par {@code getRide} au back-office ({@link
 * RideReader#FLEET_RIDES_AUDIENCE}, même construction {@link RideView#of}) : même minimisation ; le schéma {@code Ride}
 * n'a pas de motif d'écart ({@code discrepancyReason}, propre au paiement). {@code data.actor} est l'auteur de la
 * transition, compte compris (le back-office le reçoit aussi dans {@code listRideEvents}), {@code SYSTEM} sans compte
 * pour une action du système.
 *
 * <p>{@code RIDE_UPDATED} sur la même destination, pour le seul changement hors statut réalisé : la destination d'une
 * course hélée ({@code setRideDropoff}, {@code changes = ["dropoff"]}). Il fait avancer {@code revision}, pas
 * {@code version}.
 *
 * <p>Les deux types sont aussi publiés sur {@code /topic/rides/{rideId}/status} ({@code websocket.md}, section 3.4),
 * dans la <strong>vue du back-office seule</strong> : même message que sur {@code /topic/fleet/rides} (mêmes
 * {@code type}, {@code messageId}, {@code revision} et {@code data}), envoyé une fois sur les deux destinations. Seuls
 * {@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT} peuvent s'y abonner (contrôle d'accès STOMP) : aucun
 * message n'est donc remis à une session passager ou chauffeur. Les vues du passager et du chauffeur (minimisation de
 * la section 3.4, ADR 0069), le filtrage par catégorie de session et les messages {@code PAYMENT_*} viendront avec le
 * premier écran mobile qui les consomme.
 *
 * <p>{@code PAYMENT_TIMEOUT} (L1-PAY-02, partie 5 ; {@code websocket.md}, sections 3.2 et 3.4) : émis une seule fois, à
 * l'échéance du paiement mobile d'une course {@code TERMINEE} non payée ({@link #paymentTimeout}, appelé par {@link
 * PaymentTimeoutEmission}), sur les deux mêmes destinations et dans la même vue du back-office. Il ne modifie pas la
 * course : {@code data.revision} est sa révision courante, {@code data.ride} son état courant. Comme les deux types
 * précédents, il n'est remis qu'au back-office ; les vues passager et chauffeur de ce message viendront avec les écrans
 * mobiles qui le consomment.
 *
 * <p>{@code PAYMENT_AWAITED} (L1-PAY-02 ; {@code websocket.md}, section 3.4 ; {@code evenements-modules.md}, section 4) :
 * émis à la fin de course ({@link #paymentAwaited}, appelé par {@code RideService#complete}), après le {@code
 * RIDE_STATUS_CHANGED} vers {@code TERMINEE} dont il porte la même {@code revision}. Il part sur {@code
 * /topic/rides/{rideId}/status} <strong>seulement</strong> : les tableaux des sections 2 et 3.2 de {@code websocket.md}
 * ne le listent pas sur {@code /topic/fleet/rides}. Même vue du back-office que les autres messages ; aucun message pour
 * une course à montant dû nul, qui passe directement à {@code PAYEE}.
 *
 * <p>{@code PAYMENT_RECEIVED} (L1-PAY-02 ; {@code websocket.md}, section 3.4, contrat 3.19.2) : émis ({@link
 * #paymentReceived}, appelé par {@code RideService#applySucceededPayment}) pour le seul paiement qui fait passer la
 * course à {@code PAYEE}, avant le {@code RIDE_STATUS_CHANGED} vers {@code PAYEE} dont il porte la même {@code
 * revision} ; {@code data.ride} est la course {@code PAYEE}. {@code data.payment} est celui que le module {@code
 * payment} transmet ({@link RidePaymentUpdates.PaymentMessage}), sans motif d'écart ni lien de paiement. Sur le statut
 * de la course seulement. Une confirmation tardive sur une course déjà {@code PAYEE} n'en émet pas.
 *
 * <p>Pas encore : {@code PAYMENT_STATUS_CHANGED} (aucun paiement mobile n'existe, donc aucun changement de statut d'une
 * tentative, ni annulation d'un paiement {@code PENDING} par un encaissement) ; {@code pickupEtaSeconds} en
 * {@code RIDE_UPDATED}.
 */
@Component
class RideRealtimeMessages {

    /** Courses en direct du back-office. */
    static final String FLEET_RIDES = "/topic/fleet/rides";

    static final String RIDE_STATUS_CHANGED = "RIDE_STATUS_CHANGED";

    static final String RIDE_UPDATED = "RIDE_UPDATED";

    static final String PAYMENT_TIMEOUT = "PAYMENT_TIMEOUT";

    static final String PAYMENT_AWAITED = "PAYMENT_AWAITED";

    static final String PAYMENT_RECEIVED = "PAYMENT_RECEIVED";

    /** Statut de la course, vue du back-office seule pour l'instant ({@code websocket.md}, section 3.4). */
    private static final String RIDE_STATUS = "/topic/rides/%s/status";

    private static final String SYSTEM_ROLE = "SYSTEM";

    private final RealtimePublisher publisher;
    private final FleetService fleet;
    private final RideDrivers drivers;

    RideRealtimeMessages(RealtimePublisher publisher, FleetService fleet, RideDrivers drivers) {
        this.publisher = publisher;
        this.fleet = fleet;
        this.drivers = drivers;
    }

    /** Vue du back-office de {@code ride}, chauffeur compris (un seul message pour tous les abonnés du back-office). */
    private RideView backOfficeView(StoredRide ride, VehicleSummary vehicle) {
        RideReader audience = RideReader.FLEET_RIDES_AUDIENCE;
        return RideView.of(ride, vehicle, drivers.of(ride, audience, new HashMap<>()), audience);
    }

    /** Destination STOMP du statut de la course {@code rideId}. */
    static String statusDestination(UUID rideId) {
        return RIDE_STATUS.formatted(rideId);
    }

    /**
     * Destinations d'un message de course : les courses en direct du back-office et le statut de la course. Un seul
     * message (même {@code messageId}) est envoyé sur les deux, avec la vue du back-office.
     */
    private static List<String> destinations(UUID rideId) {
        return List.of(FLEET_RIDES, statusDestination(rideId));
    }

    /**
     * {@code RIDE_STATUS_CHANGED} de la transition {@code event}, avec la course {@code ride} dans son état après la
     * transition. À appeler dans la transaction de la transition, après l'écriture de la course.
     */
    void statusChanged(RideStatusChanged event, StoredRide ride) {
        // Le véhicule existe toujours : clé étrangère rides_vehicle_fk, et la flotte ne supprime aucun véhicule.
        VehicleSummary vehicle =
                ride.vehicleId() == null ? null : VehicleSummary.of(fleet.getVehicle(ride.vehicleId()));
        RideView view = backOfficeView(ride, vehicle);
        RideStatusChangedData data = new RideStatusChangedData(
                event.rideId(),
                event.version(),
                event.revision(),
                event.origin(),
                event.fromStatus(),
                event.toStatus(),
                event.actor() == null
                        ? new ActorView(null, SYSTEM_ROLE, null)
                        : new ActorView(event.actor().userId(), event.actor().role().name(), null),
                event.occurredAt(),
                view);
        publisher.publishAfterCommit(destinations(event.rideId()), RIDE_STATUS_CHANGED, data);
    }

    /**
     * {@code RIDE_UPDATED} d'un changement hors statut ({@code websocket.md}, section 3.2) : {@code changes} liste les
     * champs modifiés, {@code ride} est la course dans son état après le changement. {@code version} ne change pas,
     * {@code revision} avance. À appeler dans la transaction du changement, après l'écriture de la course ; envoyé
     * après validation de la transaction.
     */
    void updated(StoredRide ride, List<String> changes) {
        VehicleSummary vehicle =
                ride.vehicleId() == null ? null : VehicleSummary.of(fleet.getVehicle(ride.vehicleId()));
        RideView view = backOfficeView(ride, vehicle);
        publisher.publishAfterCommit(
                destinations(ride.id()),
                RIDE_UPDATED,
                new RideUpdatedData(ride.id(), ride.version(), ride.revision(), changes, view));
    }

    /**
     * {@code PAYMENT_TIMEOUT} de la course {@code ride} ({@code websocket.md}, section 3.4) : le délai d'attente de son
     * paiement mobile est atteint sans paiement réussi. La course n'est pas modifiée ; {@code data.revision} est sa
     * révision courante. À appeler dans la transaction qui a posé le marqueur d'émission ; envoyé après validation de
     * la transaction, une seule fois (un seul message sur les deux destinations).
     *
     * @param lastPaymentStatus statut de la dernière tentative de paiement, {@code null} si rien n'a été initié
     */
    void paymentTimeout(StoredRide ride, String lastPaymentStatus) {
        VehicleSummary vehicle =
                ride.vehicleId() == null ? null : VehicleSummary.of(fleet.getVehicle(ride.vehicleId()));
        RideView view = backOfficeView(ride, vehicle);
        publisher.publishAfterCommit(
                destinations(ride.id()),
                PAYMENT_TIMEOUT,
                new PaymentTimeoutData(
                        ride.id(),
                        ride.revision(),
                        ride.paymentMethod().name(),
                        ride.amountDueXof(),
                        ride.mobilePaymentDeadlineAt(),
                        lastPaymentStatus,
                        view));
    }

    /**
     * {@code PAYMENT_AWAITED} de la course {@code ride}, dans son état après la transition vers {@code TERMINEE}
     * ({@code websocket.md}, section 3.4) : {@code data.revision} est celle de {@code ride}, donc celle du {@code
     * RIDE_STATUS_CHANGED} qui précède. {@code deadlineAt} reprend {@code mobilePaymentDeadlineAt} ({@code null} en
     * espèces, ou sans délai saisi). À appeler dans la transaction de la fin de course, après {@link #statusChanged},
     * pour une course dont le montant dû n'est pas nul ; envoyé après validation de la transaction, sur le statut de la
     * course seulement.
     */
    void paymentAwaited(StoredRide ride) {
        VehicleSummary vehicle =
                ride.vehicleId() == null ? null : VehicleSummary.of(fleet.getVehicle(ride.vehicleId()));
        RideView view = backOfficeView(ride, vehicle);
        publisher.publishAfterCommit(
                List.of(statusDestination(ride.id())),
                PAYMENT_AWAITED,
                new PaymentAwaitedData(
                        ride.id(),
                        ride.revision(),
                        ride.paymentMethod().name(),
                        ride.announcedPriceXof(),
                        ride.discountXof(),
                        ride.amountDueXof(),
                        ride.mobilePaymentDeadlineAt(),
                        view));
    }

    /**
     * {@code PAYMENT_RECEIVED} du paiement {@code payment} qui fait passer la course à {@code PAYEE} ({@code
     * websocket.md}, section 3.4) : {@code ride} est la course {@code PAYEE} écrite par ce paiement, {@code
     * data.revision} sa révision, la même que celle du {@code RIDE_STATUS_CHANGED} vers {@code PAYEE}. À appeler dans
     * la transaction du paiement, après l'écriture de la course et avant {@link #statusChanged} ; envoyé après
     * validation de la transaction, sur le statut de la course seulement, dans la vue du back-office. {@code
     * receiptAvailable} vaut toujours vrai : la course est {@code PAYEE}.
     */
    void paymentReceived(StoredRide ride, RidePaymentUpdates.PaymentMessage payment) {
        VehicleSummary vehicle =
                ride.vehicleId() == null ? null : VehicleSummary.of(fleet.getVehicle(ride.vehicleId()));
        RideView view = backOfficeView(ride, vehicle);
        publisher.publishAfterCommit(
                List.of(statusDestination(ride.id())),
                PAYMENT_RECEIVED,
                new PaymentReceivedData(ride.id(), ride.revision(), payment, true, view));
    }

    /**
     * Contenu ({@code data}) de {@code PAYMENT_RECEIVED} ({@code websocket.md}, section 3.4) ; {@code revision} est celle
     * de {@code ride}, {@code payment.revision} celle du paiement.
     */
    record PaymentReceivedData(
            UUID rideId,
            long revision,
            RidePaymentUpdates.PaymentMessage payment,
            boolean receiptAvailable,
            RideView ride) {

        /** Ni lieux, ni client : identifiants et montant seulement. */
        @Override
        public String toString() {
            return "PaymentReceivedData[rideId=" + rideId + ", revision=" + revision + ", paymentId=" + payment.id()
                    + ", amountXof=" + payment.amountXof() + "]";
        }
    }

    /**
     * Contenu ({@code data}) de {@code PAYMENT_AWAITED} ({@code websocket.md}, section 3.4) ; {@code revision} est celle
     * de {@code ride}. Montants en francs CFA entiers, dates en UTC.
     */
    record PaymentAwaitedData(
            UUID rideId,
            long revision,
            String paymentMethod,
            long announcedPriceXof,
            long discountXof,
            long amountDueXof,
            Instant deadlineAt,
            RideView ride) {

        /** Ni lieux, ni client : identifiants et montant seulement. */
        @Override
        public String toString() {
            return "PaymentAwaitedData[rideId=" + rideId + ", revision=" + revision + ", amountDueXof=" + amountDueXof
                    + "]";
        }
    }

    /**
     * Contenu ({@code data}) de {@code PAYMENT_TIMEOUT} ({@code websocket.md}, section 3.4) ; {@code revision} est
     * celle de {@code ride}. Montant en francs CFA entiers, dates en UTC.
     */
    record PaymentTimeoutData(
            UUID rideId,
            long revision,
            String paymentMethod,
            long amountDueXof,
            Instant deadlineAt,
            String lastPaymentStatus,
            RideView ride) {

        /** Ni lieux, ni client : identifiants, montant et statut seulement. */
        @Override
        public String toString() {
            return "PaymentTimeoutData[rideId=" + rideId + ", revision=" + revision + ", amountDueXof=" + amountDueXof
                    + ", lastPaymentStatus=" + lastPaymentStatus + "]";
        }
    }

    /** Contenu ({@code data}) de {@code RIDE_UPDATED} ; {@code revision} est celle de {@code ride}. */
    record RideUpdatedData(UUID rideId, long version, long revision, List<String> changes, RideView ride) {

        /** Ni lieux, ni client : identifiants et noms de champs seulement. */
        @Override
        public String toString() {
            return "RideUpdatedData[rideId=" + rideId + ", version=" + version + ", revision=" + revision
                    + ", changes=" + changes + "]";
        }
    }

    /**
     * Contenu ({@code data}) de {@code RIDE_STATUS_CHANGED} ({@code websocket.md}, section 3.2) ; {@code revision} est
     * celle de {@code ride}.
     */
    record RideStatusChangedData(
            UUID rideId,
            long version,
            long revision,
            RideOrigin origin,
            RideStatus fromStatus,
            RideStatus toStatus,
            ActorView actor,
            Instant occurredAt,
            RideView ride) {

        /** Ni lieux, ni client : identifiants et statuts seulement. */
        @Override
        public String toString() {
            return "RideStatusChangedData[rideId=" + rideId + ", version=" + version + ", revision=" + revision
                    + ", " + fromStatus + " -> " + toStatus + "]";
        }
    }
}
