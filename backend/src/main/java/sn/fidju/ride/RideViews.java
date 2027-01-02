package sn.fidju.ride;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import sn.fidju.fleet.Vehicle;
import sn.fidju.shared.GeoPoint;

/**
 * Corps de réponse des routes du module, à la forme des schémas du contrat. Ils portent des positions et des données
 * personnelles : aucun {@code toString()} ne montre de coordonnée, de libellé, de numéro ni de nom.
 */
final class RideViews {

    private RideViews() {}

    /** Schéma {@code Point}. */
    record PointView(double lat, double lng) {

        static PointView of(GeoPoint point) {
            return new PointView(point.lat(), point.lng());
        }

        @Override
        public String toString() {
            return "Point[coordonnées masquées]";
        }
    }

    /** Schéma {@code Place}. */
    record PlaceView(PointView point, String label, UUID landmarkId) {

        static PlaceView of(Place place) {
            return place == null ? null : new PlaceView(PointView.of(place.point()), place.label(), place.landmarkId());
        }

        @Override
        public String toString() {
            return "Place[coordonnées et libellé masqués]";
        }
    }

    /**
     * Schéma {@code DriverSummary}, sous l'une de ses deux vues ({@code id} et {@code firstName} sont requis par le
     * contrat) : {@link StaffDriver} pour le back-office, {@link PassengerDriver} pour le passager. Aucun {@code
     * toString()} ne montre le prénom ni le nom.
     */
    sealed interface DriverSummary permits StaffDriver, PassengerDriver {

        UUID id();

        String firstName();
    }

    /**
     * Vue du back-office : identifiant, prénom et nom. {@code contactPhoneNumber} et {@code averageRating} ne sont pas
     * écrits : le contrat les rend facultatifs, et la note n'est jamais servie au back-office.
     */
    record StaffDriver(UUID id, String firstName, String lastName) implements DriverSummary {

        @Override
        public String toString() {
            return "DriverSummary[id=" + id + ", nom masqué]";
        }
    }

    /**
     * Vue du passager, pendant {@code ACCEPTEE}, {@code SUR_PLACE} et {@code EN_COURSE} (ADR 0033) : identifiant, prénom
     * et note moyenne ({@code averageRating}, écrite à {@code null} sous le seuil de 5 notes). Ni nom de famille, ni
     * numéro à appeler ({@code contactPhoneNumber} : décision ouverte, #56), ni nombre de notes, ni commentaire : ces
     * clés ne sont pas écrites.
     */
    record PassengerDriver(
            UUID id, String firstName, @JsonInclude(JsonInclude.Include.ALWAYS) BigDecimal averageRating)
            implements DriverSummary {

        @Override
        public String toString() {
            return "DriverSummary[id=" + id + ", prénom et note masqués]";
        }
    }

    /** Schéma {@code VehicleSummary}. */
    record VehicleSummary(UUID id, String plateNumber, String fleetNumber) {

        static VehicleSummary of(Vehicle vehicle) {
            return new VehicleSummary(vehicle.id(), vehicle.plateNumber(), vehicle.fleetNumber());
        }
    }

    /**
     * Schéma {@code PassengerSummary}. Pour une course saisie par l'opérateur : pas de compte ({@code id} nul), nom et
     * numéro saisis par l'opérateur. Pour une course commandée depuis l'app : le compte du passager, sans nom ni numéro
     * (pas encore de profil passager).
     */
    record PassengerSummary(UUID id, String displayName, String phoneNumber) {

        /**
         * Client d'une course saisie par l'opérateur, vu par {@code reader}, ou {@code null} sans client saisi. Le
         * numéro n'est donné au chauffeur qu'en {@code ACCEPTEE} et {@code SUR_PLACE} (ADR 0019, qui prime sur le
         * schéma {@code PassengerSummary} du contrat, encore « jusqu'à {@code TERMINEE} » : voir
         * {@link RideRules#driverSeesCustomerPhone}) ; le back-office le voit toujours.
         */
        static PassengerSummary of(StoredRide ride, RideReader reader) {
            Customer customer = ride.customer();
            if (customer == null && ride.isAnonymized() && ride.origin() == RideOrigin.OPERATEUR) {
                // Client saisi par l'opérateur, effacé à l'anonymisation (V38) : l'objet reste, nom et numéro à null
                // (contrat, PassengerSummary). Aucun compte passager sur ce type de course.
                return new PassengerSummary(null, null, null);
            }
            if (customer == null) {
                // Course commandée depuis l'app : le compte du passager seulement. Nom et numéro restent nuls tant que
                // le profil du passager n'existe pas (module account) : rien n'est déduit ni inventé. Gardé tel quel
                // par l'anonymisation (contrat, schéma Ride : « passenger.id est gardé »).
                // Vue du chauffeur : identifiant du compte masqué, clé absente (ADR 0069, décision 3).
                return ride.passengerId() == null
                        ? null
                        : new PassengerSummary(reader.hidesPassengerAccount() ? null : ride.passengerId(), null, null);
            }
            // Le passager ne lit que des courses de son compte, sans client saisi : s'il en allait autrement, il ne
            // verrait jamais le numéro d'un tiers.
            boolean phoneVisible = !reader.isPassengerOnly()
                    && (reader.isBackOffice() || RideRules.driverSeesCustomerPhone(ride.status()));
            return new PassengerSummary(null, customer.name(), phoneVisible ? customer.phone().value() : null);
        }

        @Override
        public String toString() {
            return "PassengerSummary[nom et numéro masqués]";
        }
    }

    /**
     * Schéma {@code Actor} : auteur d'une action. {@code displayName} est toujours {@code null} : le cœur ne connaît
     * pas encore les noms des comptes (annuaire du module {@code account}).
     */
    record ActorView(UUID userId, String role, String displayName) {}

    /**
     * Schéma {@code RideCancellationInfo}. Servi à tout lecteur de la course (back-office, chauffeur attribué,
     * passager), sauf deux restrictions par rôle : {@code cancelledBy.userId}, que le passager ne reçoit pas, et
     * {@code reason}, que le passager ne reçoit pas non plus quand l'auteur de l'annulation est le chauffeur ou
     * l'opérateur (contrat 3.25.0). Le motif est <b>absent</b> (clé non écrite) pour une
     * course anonymisée, dont il est effacé (V38, contrat 3.12.0), pour une annulation par un passager dont le compte a
     * été supprimé (V80, contrat 3.43.0), et dans la vue du passager quand l'auteur de
     * l'annulation n'est pas le passager ({@link RideReader#hidesCancellationReasonOf}, ADR 0084, décision 3, contrat
     * 3.25.0). Le motif est un texte libre : {@link #toString()} ne le montre
     * pas.
     */
    record CancellationView(
            ActorView cancelledBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) String reason,
            RideStatus fromStatus,
            Instant cancelledAt) {

        static CancellationView of(StoredRide.Cancellation cancellation, RideReader reader) {
            if (cancellation == null) {
                return null;
            }
            // Le contrat ne dit rien du compte auteur pour le passager (il peut être celui du chauffeur ou d'un
            // opérateur) : seul le rôle lui est servi, comme dans le journal des événements.
            // Vue du chauffeur : le compte d'un passager auteur est masqué, clé absente (ADR 0069, décision 3).
            UUID byUserId = reader.isPassengerOnly() || reader.hidesAccountOf(cancellation.byRole().name())
                    ? null
                    : cancellation.byUserId();
            // Vue du passager : le motif du chauffeur ou de l'opérateur est absent, clé non écrite (ADR 0084,
            // décision 3 ; contrat 3.25.0). Le passager relit le sien.
            String reason = reader.hidesCancellationReasonOf(cancellation.byRole().name())
                    ? null
                    : cancellation.reason();
            return new CancellationView(
                    new ActorView(byUserId, cancellation.byRole().name(), null),
                    reason,
                    cancellation.fromStatus(),
                    cancellation.at());
        }

        @Override
        public String toString() {
            return "RideCancellationInfo[cancelledBy=" + cancelledBy + ", fromStatus=" + fromStatus + ", cancelledAt="
                    + cancelledAt + ", motif masqué]";
        }
    }

    /**
     * Schéma {@code Ride}. Champs encore sans source, toujours {@code null} dans cette partie :
     *
     * <ul>
     *   <li>{@code passenger} d'une course hélée : ni compte passager ni client saisi ;
     *   <li>{@code shiftId} : {@code null} pour le passager (avis de la conformité : identifiant du service du
     *       chauffeur, sans usage pour lui) ; servi aux autres lecteurs ;
     *   <li>{@code driver} ({@link RideDrivers}), lu dans l'annuaire des comptes : au back-office, {@code id},
     *       {@code firstName} et {@code lastName} ({@link StaffDriver}) ; au passager, pendant {@code ACCEPTEE},
     *       {@code SUR_PLACE} et {@code EN_COURSE} seulement, {@code id}, {@code firstName} et {@code averageRating}
     *       ({@link PassengerDriver}, ADR 0033), jamais le nom de famille. {@code null} pour une course sans chauffeur,
     *       pour un chauffeur inconnu de l'annuaire, pour le passager dans tout autre statut (limité aux trois statuts de suivi par
     *       l'issue #714 ; {@code TERMINEE} à traiter avec #56) et toujours pour le chauffeur. Une course anonymisée garde son chauffeur (pseudonymisée, ADR 0063).
     *       {@code driver.contactPhoneNumber} n'est jamais écrit (#56) ;
     *   <li>{@code promoCode} : code appliqué à la création de la course (L1-PRC-02), figé sur elle et servi à tout
     *       lecteur, comme la réduction ; {@code null} sans code ;
     * </ul>
     *
     * <p>Total remboursé ({@code refundedAmountXof}, L1-PAY-04, contrat 3.39.0, migration V78) : vue du passager
     * seulement, 0 sans remboursement réussi ou hors {@code PAYEE} ; clé non écrite pour le chauffeur et le
     * back-office (question 150 de {@code docs/api/README.md}).
     *
     * <p>Échéance du paiement mobile ({@code mobilePaymentDeadlineAt}, L1-PAY-02, partie 4) : servie telle qu'elle a été
     * posée à la fin de course ({@link RideRules#mobilePaymentDeadline}, migration V43), à tout lecteur de la course ;
     * {@code null} pour une course en espèces, à montant dû nul, non terminée, ou terminée sans délai saisi.
     *
     * <p>Autres champs sans source ou partiels :
     *
     * <ul>
     *   <li>{@code finalPriceXof}, {@code paidAt} et {@code paymentStatus}
     *       ({@code SUCCEEDED}) ne sont renseignés que sur une course payée par un encaissement en espèces (L1-PAY-01,
     *       partie 1) ; une course à montant dû nul passée à {@code PAYEE} à la fin de course a un prix final nul et
     *       {@code paidAt}, sans {@code paymentStatus} (aucun paiement) ; aucun paiement n'existe avant
     *       {@code TERMINEE} (ADR 0009) ;
     *   <li>{@code pickupEtaSeconds} et les horodatages des étapes non encore réalisées.
     * </ul>
     *
     * <p>Course anonymisée (V38, contrat 3.12.0 ; ADR 0063) : {@code anonymizedAt} renseigné (rendu à tout lecteur de la
     * course), {@code pickup} <b>absent</b> (clé non écrite), {@code dropoff} et {@code customerLanguage} à {@code null},
     * {@code cancellation.reason} absent, nom et numéro du client à {@code null}. Montants, statuts, paiement,
     * identifiants et horodatages inchangés. La lecture ne modifie rien : aucune ligne de journal, aucun message.
     *
     * <p>L'indication pour le chauffeur saisie par l'opérateur ({@code OperatorRideCreate.note}) est conservée mais
     * n'a pas de champ dans le schéma {@code Ride} : elle n'est pas servie.
     */
    record RideView(
            UUID id,
            RideOrigin origin,
            RideStatus status,
            long version,
            long revision,
            PassengerSummary passenger,
            String customerLanguage,
            DriverSummary driver,
            VehicleSummary vehicle,
            UUID shiftId,
            @JsonInclude(JsonInclude.Include.NON_NULL) PlaceView pickup,
            PlaceView dropoff,
            UUID priceEstimateId,
            long announcedPriceXof,
            String promoCode,
            long discountXof,
            long amountDueXof,
            Long finalPriceXof,
            PaymentMethod paymentMethod,
            String paymentStatus,
            Instant mobilePaymentDeadlineAt,
            Integer pickupEtaSeconds,
            CancellationView cancellation,
            Instant createdAt,
            Instant acceptedAt,
            Instant arrivedAt,
            Instant startedAt,
            Instant completedAt,
            Instant paidAt,
            Instant cancelledAt,
            Instant anonymizedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long refundedAmountXof) {

        /** Course vue par {@code reader}, sans chauffeur ({@code driver} à {@code null}). */
        static RideView of(StoredRide ride, VehicleSummary vehicle, RideReader reader) {
            return of(ride, vehicle, null, reader);
        }

        /** Course vue par {@code reader} (minimisation selon le rôle et le statut), avec son chauffeur résolu. */
        static RideView of(StoredRide ride, VehicleSummary vehicle, DriverSummary driver, RideReader reader) {
            Customer customer = ride.customer();
            StoredRide.Cancellation cancellation = ride.cancellation();
            StoredRide.Paid paid = ride.paid();
            return new RideView(
                    ride.id(),
                    ride.origin(),
                    ride.status(),
                    ride.version(),
                    ride.revision(),
                    PassengerSummary.of(ride, reader),
                    customer == null || customer.language() == null ? null : customer.language().code(),
                    driver,
                    vehicle,
                    reader.isPassengerOnly() ? null : ride.shiftId(),
                    PlaceView.of(ride.pickup()),
                    PlaceView.of(ride.dropoff()),
                    ride.priceEstimateId(),
                    ride.announcedPriceXof(),
                    ride.promoCode(),
                    ride.discountXof(),
                    ride.amountDueXof(),
                    paid == null ? null : paid.finalPriceXof(),
                    ride.paymentMethod(),
                    paid == null ? ride.attemptStatus() : RideRepository.paymentStatus(paid),
                    ride.mobilePaymentDeadlineAt(),
                    null,
                    CancellationView.of(cancellation, reader),
                    ride.createdAt(),
                    ride.acceptedAt(),
                    ride.arrivedAt(),
                    ride.startedAt(),
                    ride.completedAt(),
                    paid == null ? null : paid.at(),
                    cancellation == null ? null : cancellation.at(),
                    ride.anonymizedAt(),
                    // Vue du passager seulement, toujours présent ; absent des autres vues (contrat 3.39.0).
                    reader.isPassengerOnly() ? Long.valueOf(paid == null ? 0L : paid.refundedAmountXof()) : null);
        }

        @Override
        public String toString() {
            return "Ride[id=" + id + ", origin=" + origin + ", status=" + status + ", version=" + version
                    + ", revision=" + revision + ", positions et client masqués]";
        }
    }

    /**
     * Schéma {@code RideEvent} : une transition du journal d'une course, vue par {@code reader}.
     *
     * <ul>
     *   <li>{@code actor} : rôle toujours ; {@code userId} seulement pour les lecteurs qui voient les comptes auteurs
     *       ({@link RideReader#seesActorAccounts}), toujours {@code null} pour une action du système ;
     *       {@code displayName} toujours {@code null}, comme dans {@link ActorView} ;
     *   <li>{@code position} : toujours {@code null}, le journal n'a pas de colonne de position (V10) ;
     *   <li>{@code reason} : motif d'annulation, sur l'événement vers {@code ANNULEE} seulement, relu sur la course
     *       (V13) et servi aux mêmes lecteurs que {@code Ride.cancellation.reason} dans {@code getRide} (tout lecteur de
     *       la course) ; {@code null} sur tout autre événement, et pour le passager quand l'auteur de l'événement n'est
     *       pas le passager ({@link RideReader#hidesCancellationReasonOf}, ADR 0084, décision 3) ;
     *   <li>{@code occurredAt} : heure de l'appareil si elle a été fournie, sinon heure d'enregistrement par le serveur,
     *       comme {@link RideStatusChanged#occurredAt()}.
     * </ul>
     *
     * <p>Le motif est un texte libre : {@link #toString()} ne le montre pas.
     */
    record RideEventView(
            UUID id,
            UUID rideId,
            long sequence,
            RideStatus fromStatus,
            RideStatus toStatus,
            ActorView actor,
            PointView position,
            String reason,
            Instant occurredAt,
            Instant recordedAt) {

        static RideEventView of(RideRepository.StoredRideEvent event, StoredRide ride, RideReader reader) {
            StoredRide.Cancellation cancellation = ride.cancellation();
            // Vue du passager : null quand l'auteur n'est pas le passager (ADR 0084, décision 3).
            String reason = event.toStatus() == RideStatus.ANNULEE
                            && cancellation != null
                            && !reader.hidesCancellationReasonOf(event.actorRole())
                    ? cancellation.reason()
                    : null;
            UUID actorUserId = reader.seesActorAccounts() && !reader.hidesAccountOf(event.actorRole())
                    ? event.actorUserId()
                    : null;
            return new RideEventView(
                    event.id(),
                    event.rideId(),
                    event.sequence(),
                    event.fromStatus(),
                    event.toStatus(),
                    new ActorView(actorUserId, event.actorRole(), null),
                    null,
                    reason,
                    event.occurredAt() != null ? event.occurredAt() : event.recordedAt(),
                    event.recordedAt());
        }

        @Override
        public String toString() {
            return "RideEvent[id=" + id + ", rideId=" + rideId + ", sequence=" + sequence + ", fromStatus="
                    + fromStatus + ", toStatus=" + toStatus + ", motif masqué]";
        }
    }

    /** Schéma {@code RideEventPage} : {@code nextCursor} nul sur la dernière page. */
    record RideEventPage(List<RideEventView> items, String nextCursor) {

        RideEventPage {
            items = List.copyOf(items);
        }
    }

    /** Schéma {@code RidePage} : {@code nextCursor} nul sur la dernière page. */
    record RidePage(List<RideView> items, String nextCursor) {

        RidePage {
            items = List.copyOf(items);
        }

        static RidePage empty() {
            return new RidePage(List.of(), null);
        }
    }
}
