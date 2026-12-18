package sn.fidju.ride;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.stereotype.Component;
import sn.fidju.fleet.FleetService;
import sn.fidju.ride.RideViews.ActorView;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.ride.RideViews.VehicleSummary;
import sn.fidju.shared.PassengerAccountMask;
import sn.fidju.shared.RealtimeAudience;
import sn.fidju.shared.RealtimePublisher;
import sn.fidju.shared.RealtimePublisher.Delivery;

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
 * <p><strong>Vues par catégorie</strong> ({@code websocket.md}, section 3.4, « Filtrage de la destination partagée »).
 * Chaque message publié sur {@code /topic/rides/{rideId}/status} existe sous deux vues, construites ici et remises
 * chacune aux seules sessions de sa catégorie (en-tête interne {@link RealtimeAudience#HEADER}, lu par le contrôle
 * d'accès STOMP au canal sortant) : la <strong>vue du back-office</strong>, la même que sur {@code /topic/fleet/rides}
 * (même construction {@link RideView#of} avec {@link RideReader#FLEET_RIDES_AUDIENCE}), et la <strong>vue du
 * passager</strong>, la vue {@code Ride} que {@code getRide} sert au passager ({@link RideReader#passengerOf}, même
 * minimisation : pas de numéro de client, pas d'identifiant de service, {@code driver} et {@code
 * driver.averageRating} comme {@code getRide}). Les deux vues portent les mêmes {@code type}, {@code messageId},
 * {@code sentAt} et {@code revision}. Dans la vue du passager, {@code data.actor.userId} et {@code
 * data.payment.recordedBy.userId} sont absents (rôle seulement), comme l'auteur d'un événement du journal ; aucune
 * vue du passager n'est construite pour une course sans compte passager.
 *
 * <p>La <strong>vue du chauffeur</strong> (ADR 0069, décision 3 ; contrat 3.15.0) est la troisième : {@code data.ride} est
 * celle que {@code getRide} sert au chauffeur ({@link RideReader#driverOf}, même construction), puis le contenu est
 * passé par {@link PassengerAccountMask}, comme les réponses REST du chauffeur : {@code data.ride.passenger.id} est
 * absent, ainsi que {@code data.actor.userId}, {@code data.ride.cancellation.cancelledBy.userId} et {@code
 * data.payment.recordedBy.userId} quand l'auteur est le passager (le rôle reste). Elle n'est construite que pour une
 * course attribuée (chauffeur et véhicule connus) et remise sur le statut de la course seulement : jamais sur {@code
 * /topic/fleet/rides}.
 *
 * <p>{@code PAYMENT_TIMEOUT} (L1-PAY-02, partie 5 ; {@code websocket.md}, sections 3.2 et 3.4) : émis une seule fois, à
 * l'échéance du paiement mobile d'une course {@code TERMINEE} non payée ({@link #paymentTimeout}, appelé par {@link
 * PaymentTimeoutEmission}), sur les deux mêmes destinations pour le back-office, et sur le statut de la course pour le
 * passager. Il ne modifie pas la course : {@code data.revision} est sa révision courante, {@code data.ride} son état
 * courant.
 *
 * <p>{@code PAYMENT_AWAITED} (L1-PAY-02 ; {@code websocket.md}, section 3.4 ; {@code evenements-modules.md}, section 4) :
 * émis à la fin de course ({@link #paymentAwaited}, appelé par {@code RideService#complete}), après le {@code
 * RIDE_STATUS_CHANGED} vers {@code TERMINEE} dont il porte la même {@code revision}. Il part sur {@code
 * /topic/rides/{rideId}/status} <strong>seulement</strong> : les tableaux des sections 2 et 3.2 de {@code websocket.md}
 * ne le listent pas sur {@code /topic/fleet/rides}. Mêmes deux vues que les autres messages ; aucun message pour
 * une course à montant dû nul, qui passe directement à {@code PAYEE}.
 *
 * <p>{@code PAYMENT_RECEIVED} (L1-PAY-02 ; {@code websocket.md}, section 3.4, contrat 3.19.2) : émis ({@link
 * #paymentReceived}, appelé par {@code RideService#applySucceededPayment}) pour le seul paiement qui fait passer la
 * course à {@code PAYEE}, avant le {@code RIDE_STATUS_CHANGED} vers {@code PAYEE} dont il porte la même {@code
 * revision} ; {@code data.ride} est la course {@code PAYEE}. {@code data.payment} est celui que le module {@code
 * payment} transmet ({@link RidePaymentUpdates.PaymentMessage}), sans motif d'écart ni lien de paiement. Sur le statut
 * de la course seulement. Une confirmation tardive sur une course déjà {@code PAYEE} n'en émet pas.
 *
 * <p>{@code PAYMENT_STATUS_CHANGED} ({@link #paymentStatusChanged}) : émis, pour l'instant, pour le seul paiement Wave en
 * ligne {@code PENDING} annulé par l'encaissement en espèces ou la déclaration par le QR fixe du marchand qui fait passer
 * la course à {@code PAYEE}, avant {@code PAYMENT_RECEIVED}, à la même révision de course. Les autres changements de
 * statut d'une tentative viendront avec le paiement mobile (L1-PAY-02) ; {@code pickupEtaSeconds} en {@code RIDE_UPDATED}
 * n'est pas encore publié.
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

    static final String PAYMENT_STATUS_CHANGED = "PAYMENT_STATUS_CHANGED";

    /** Statut de la course, vues du back-office et du passager ({@code websocket.md}, section 3.4). */
    private static final String RIDE_STATUS = "/topic/rides/%s/status";

    private static final String SYSTEM_ROLE = "SYSTEM";

    private final RealtimePublisher publisher;
    private final FleetService fleet;
    private final RideDrivers drivers;
    private final ObjectMapper mapper;

    RideRealtimeMessages(RealtimePublisher publisher, FleetService fleet, RideDrivers drivers, ObjectMapper mapper) {
        this.publisher = publisher;
        this.fleet = fleet;
        this.drivers = drivers;
        this.mapper = mapper;
    }

    /** Vue du back-office de {@code ride}, chauffeur compris (un seul message pour tous les abonnés du back-office). */
    private RideView backOfficeView(StoredRide ride, VehicleSummary vehicle, RideDrivers.Lookups lookups) {
        RideReader audience = RideReader.FLEET_RIDES_AUDIENCE;
        return RideView.of(ride, vehicle, drivers.of(ride, audience, lookups), audience);
    }

    /** Destination STOMP du statut de la course {@code rideId}. */
    static String statusDestination(UUID rideId) {
        return RIDE_STATUS.formatted(rideId);
    }

    /**
     * Destinations de la vue du back-office d'un message de course : les courses en direct du back-office et le statut
     * de la course. Un seul message (même {@code messageId}) est envoyé sur les deux.
     */
    private static List<String> backOfficeDestinations(UUID rideId) {
        return List.of(FLEET_RIDES, statusDestination(rideId));
    }

    /**
     * Publie un message de course sous ses trois vues ({@code websocket.md}, section 3.4, « Filtrage de la destination
     * partagée ») : la vue du back-office sur {@code staffDestinations}, les vues du passager et du chauffeur sur le
     * statut de la course seulement. {@code data} construit le contenu de chaque catégorie à partir de la vue {@code Ride} de cette
     * catégorie ; les deux vues portent le même {@code type}, le même {@code messageId} et la même {@code revision}.
     * La vue du passager n'est construite que si la course a un compte passager (une course hélée ou saisie par
     * l'opérateur n'a personne à qui la remettre), celle du chauffeur que si la course est attribuée à un chauffeur sur
     * un véhicule.
     */
    private void publish(
            String type,
            List<String> staffDestinations,
            StoredRide ride,
            BiFunction<RideView, RealtimeAudience, Object> data) {
        // Le véhicule existe toujours : clé étrangère rides_vehicle_fk, et la flotte ne supprime aucun véhicule.
        VehicleSummary vehicle =
                ride.vehicleId() == null ? null : VehicleSummary.of(fleet.getVehicle(ride.vehicleId()));
        // Un seul jeu de lectures pour les vues du message : le chauffeur et sa note ne sont lus qu'une fois.
        RideDrivers.Lookups lookups = drivers.lookups();
        List<Delivery> deliveries = new ArrayList<>(3);
        deliveries.add(new Delivery(
                RealtimeAudience.BACK_OFFICE,
                staffDestinations,
                data.apply(backOfficeView(ride, vehicle, lookups), RealtimeAudience.BACK_OFFICE)));
        if (ride.passengerId() != null) {
            // Prénom et note du chauffeur pendant ACCEPTEE, SUR_PLACE et EN_COURSE (ADR 0033) : dans cette vue seulement,
            // jamais dans celle du back-office ni du chauffeur (construite plus bas sans chauffeur).
            RideReader passenger = RideReader.passengerOf(ride.passengerId());
            RideView passengerView = RideView.of(ride, vehicle, drivers.of(ride, passenger, lookups), passenger);
            deliveries.add(new Delivery(
                    RealtimeAudience.PASSENGER,
                    List.of(statusDestination(ride.id())),
                    data.apply(passengerView, RealtimeAudience.PASSENGER)));
        }
        if (ride.driverId() != null && ride.vehicleId() != null) {
            RideView driverView = RideView.of(ride, vehicle, RideReader.driverOf(ride.driverId(), ride.vehicleId()));
            deliveries.add(new Delivery(
                    RealtimeAudience.DRIVER,
                    List.of(statusDestination(ride.id())),
                    // Clés absentes, non écrites à null : la même règle que les réponses REST du chauffeur.
                    PassengerAccountMask.applyTo(mapper.valueToTree(data.apply(driverView, RealtimeAudience.DRIVER)))));
        }
        publisher.publishAfterCommit(type, deliveries);
    }

    /**
     * {@code RIDE_STATUS_CHANGED} de la transition {@code event}, avec la course {@code ride} dans son état après la
     * transition. À appeler dans la transaction de la transition, après l'écriture de la course. Pour le passager,
     * {@code data.actor} ne porte pas l'identifiant du compte de l'auteur (rôle seulement), comme le journal des
     * événements de la course qu'il lit.
     */
    void statusChanged(RideStatusChanged event, StoredRide ride) {
        publish(RIDE_STATUS_CHANGED, backOfficeDestinations(event.rideId()), ride, (view, audience) -> {
            ActorView actor = event.actor() == null
                    ? new ActorView(null, SYSTEM_ROLE, null)
                    : new ActorView(
                            audience == RealtimeAudience.PASSENGER ? null : event.actor().userId(),
                            event.actor().role().name(),
                            null);
            return new RideStatusChangedData(
                    event.rideId(),
                    event.version(),
                    event.revision(),
                    event.origin(),
                    event.fromStatus(),
                    event.toStatus(),
                    actor,
                    event.occurredAt(),
                    view);
        });
    }

    /**
     * {@code RIDE_UPDATED} d'un changement hors statut ({@code websocket.md}, section 3.2) : {@code changes} liste les
     * champs modifiés, {@code ride} est la course dans son état après le changement. {@code version} ne change pas,
     * {@code revision} avance. À appeler dans la transaction du changement, après l'écriture de la course ; envoyé
     * après validation de la transaction.
     */
    void updated(StoredRide ride, List<String> changes) {
        publish(
                RIDE_UPDATED,
                backOfficeDestinations(ride.id()),
                ride,
                (view, audience) -> new RideUpdatedData(ride.id(), ride.version(), ride.revision(), changes, view));
    }

    /**
     * {@code PAYMENT_TIMEOUT} de la course {@code ride} ({@code websocket.md}, section 3.4) : le délai d'attente de son
     * paiement mobile est atteint sans paiement réussi. La course n'est pas modifiée ; {@code data.revision} est sa
     * révision courante. À appeler dans la transaction qui a posé le marqueur d'émission ; envoyé après validation de
     * la transaction, une seule fois (un seul message, sous la vue de chaque catégorie).
     *
     * @param lastPaymentStatus statut de la dernière tentative de paiement, {@code null} si rien n'a été initié
     */
    void paymentTimeout(StoredRide ride, String lastPaymentStatus) {
        publish(
                PAYMENT_TIMEOUT,
                backOfficeDestinations(ride.id()),
                ride,
                (view, audience) -> new PaymentTimeoutData(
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
        publish(
                PAYMENT_AWAITED,
                List.of(statusDestination(ride.id())),
                ride,
                (view, audience) -> new PaymentAwaitedData(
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
     * validation de la transaction, sur le statut de la course seulement. Pour le passager, {@code
     * data.payment.recordedBy} ne porte pas l'identifiant du compte de l'auteur ({@link
     * RidePaymentUpdates.PaymentMessage#forPassenger}). {@code receiptAvailable} vaut toujours vrai : la course est
     * {@code PAYEE}.
     */
    void paymentReceived(StoredRide ride, RidePaymentUpdates.PaymentMessage payment) {
        publish(
                PAYMENT_RECEIVED,
                List.of(statusDestination(ride.id())),
                ride,
                (view, audience) -> new PaymentReceivedData(
                        ride.id(),
                        ride.revision(),
                        audience == RealtimeAudience.PASSENGER ? payment.forPassenger() : payment,
                        true,
                        view));
    }

    /**
     * {@code PAYMENT_STATUS_CHANGED} du paiement {@code payment} qui vient de changer de statut ({@code websocket.md},
     * section 3.4) : ici, le paiement Wave en ligne {@code PENDING} annulé (statut {@code CANCELLED}) par l'encaissement
     * en espèces ou la déclaration par le QR fixe qui fait passer la course à {@code PAYEE}. {@code ride} est la course
     * {@code PAYEE} écrite par ce paiement, {@code data.revision} sa révision, la même que celle de {@code
     * PAYMENT_RECEIVED} et du {@code RIDE_STATUS_CHANGED} vers {@code PAYEE}. À appeler dans la transaction du paiement,
     * après l'écriture de la course et avant {@link #paymentReceived} ; envoyé après validation de la transaction, sur le
     * statut de la course seulement. Pour le passager, l'identifiant du compte de l'auteur est retiré, comme pour {@code
     * PAYMENT_RECEIVED}.
     */
    void paymentStatusChanged(StoredRide ride, RidePaymentUpdates.PaymentMessage payment) {
        publish(
                PAYMENT_STATUS_CHANGED,
                List.of(statusDestination(ride.id())),
                ride,
                (view, audience) -> new PaymentStatusChangedData(
                        ride.id(),
                        ride.revision(),
                        audience == RealtimeAudience.PASSENGER ? payment.forPassenger() : payment,
                        view));
    }

    /** Contenu ({@code data}) de {@code PAYMENT_STATUS_CHANGED} ; {@code revision} est celle de {@code ride}. */
    record PaymentStatusChangedData(
            UUID rideId, long revision, RidePaymentUpdates.PaymentMessage payment, RideView ride) {

        /** Ni lieux, ni client : identifiants, statut et révisions seulement. */
        @Override
        public String toString() {
            return "PaymentStatusChangedData[rideId=" + rideId + ", revision=" + revision + ", paymentId="
                    + payment.id() + ", status=" + payment.status() + "]";
        }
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
