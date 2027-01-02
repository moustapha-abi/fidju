package sn.fidju.ride;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.account.Role;
import sn.fidju.driver.AvailableDriver;
import sn.fidju.driver.OpenShift;
import sn.fidju.pricing.CurrentFare;
import sn.fidju.pricing.EstimateCheck;
import sn.fidju.shared.GeoPoint;

/**
 * Ligne de la table {@code rides} (migrations V10, V11, V13, V15, V21 et V39).
 *
 * <p>Porte des positions, le compte du passager et, pour une course saisie par l'opérateur, des données personnelles :
 * {@link #toString()} ne montre que l'identifiant, l'origine, le statut et les compteurs.
 *
 * @param pickup départ (point, libellé et repère) ; {@code null} seulement pour une course anonymisée (V38)
 * @param dropoff arrivée, {@code null} tant qu'elle n'est pas saisie
 * @param fareId version du tarif dont le prix annoncé est repris (ADR 0007)
 * @param customer client qui appelle, saisi par l'opérateur ; {@code null} pour les autres origines
 * @param priceEstimateId estimation reprise à la création ; {@code null} pour une course hélée
 * @param driverNote indication pour le chauffeur saisie par l'opérateur ({@code OperatorRideCreate.note}), ou
 *     {@code null}
 * @param acceptedAt heure de réception de l'attribution ({@code ACCEPTEE}), {@code null} avant ; toujours {@code null}
 *     pour une course hélée, qui n'est jamais attribuée
 * @param arrivedAt heure de réception du passage à {@code SUR_PLACE} ({@code markRideArrived}), {@code null} avant ;
 *     sans colonne propre, elle est relue dans le journal des événements de course ({@link RideRepository})
 * @param startedAt heure de réception du passage à {@code EN_COURSE}, {@code null} avant
 * @param completedAt heure de réception du passage à {@code TERMINEE} ({@code completeRide}), {@code null} avant ; sans
 *     colonne propre, elle est relue dans le journal des événements de course ({@link RideRepository}), comme
 *     {@code arrivedAt}
 * @param cancellation annulation, renseignée si et seulement si la course est {@code ANNULEE}
 * @param paid passage à {@code PAYEE} (migration V21), renseigné seulement pour une course {@code PAYEE} : paiement
 *     réussi, ou, pour une course à montant dû nul, passage sans paiement à la fin de course
 *     ({@link #settledWithoutPayment}, sans identifiant de paiement) ; {@code null} pour toute autre course
 * @param mobilePaymentDeadlineAt échéance du paiement mobile (migration V43, {@code Ride.mobilePaymentDeadlineAt}) :
 *     heure de fin de course + délai d'attente en vigueur à cet instant, posée une fois par {@link #completed} ; {@code null}
 *     pour une course en espèces, à montant dû nul, non terminée, ou terminée sans délai saisi
 * @param passengerId compte du passager qui a commandé la course (migration V39) ; {@code null} pour une course hélée
 *     ou saisie par l'opérateur. Une course d'origine {@code APP} en a un à la création
 *     ({@link #requestedByPassenger}) ; il n'est retiré qu'à l'effacement du compte ({@link RidePassengerDataEraser},
 *     V80, contrainte {@code rides_passenger_app_ck}), jamais par l'anonymisation
 * @param anonymizedAt heure de l'anonymisation de la course (migration V37), {@code null} tant qu'elle n'est pas
 *     anonymisée ; une fois renseignée, elle ne change plus. Une course anonymisée n'a plus de départ, d'arrivée, de
 *     client ni de motif d'annulation (V38) ; elle garde ses montants, ses statuts et ses identifiants
 */
record StoredRide(
        UUID id,
        RideOrigin origin,
        RideStatus status,
        long version,
        long revision,
        UUID driverId,
        UUID vehicleId,
        UUID shiftId,
        Place pickup,
        Place dropoff,
        UUID fareId,
        long announcedPriceXof,
        long discountXof,
        long amountDueXof,
        PaymentMethod paymentMethod,
        Customer customer,
        UUID priceEstimateId,
        String driverNote,
        Instant createdAt,
        Instant acceptedAt,
        Instant arrivedAt,
        Instant startedAt,
        Instant completedAt,
        Cancellation cancellation,
        Paid paid,
        UUID passengerId,
        Instant mobilePaymentDeadlineAt,
        Instant anonymizedAt,
        String attemptStatus,
        String promoCode) {

    StoredRide {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(fareId, "fareId");
        Objects.requireNonNull(paymentMethod, "paymentMethod");
        Objects.requireNonNull(createdAt, "createdAt");
        if ((status == RideStatus.ANNULEE) != (cancellation != null)) {
            throw new IllegalArgumentException("Annulation renseignée si et seulement si la course est ANNULEE.");
        }
        if (paid != null && status != RideStatus.PAYEE) {
            throw new IllegalArgumentException("Paiement réussi renseigné seulement pour une course PAYEE.");
        }
        if (attemptStatus != null && paid != null) {
            throw new IllegalArgumentException("Statut d'une tentative réservé à une course sans paiement réussi.");
        }
        if (mobilePaymentDeadlineAt != null
                && (paymentMethod == PaymentMethod.CASH
                        || amountDueXof <= 0L
                        || (status != RideStatus.TERMINEE && status != RideStatus.PAYEE))) {
            throw new IllegalArgumentException(
                    "Échéance du paiement mobile réservée à une course terminée, prévue en paiement mobile, à montant dû non nul.");
        }
    }

    /** Course sans code promotionnel ({@code promoCode} à {@code null}). */
    StoredRide(
            UUID id,
            RideOrigin origin,
            RideStatus status,
            long version,
            long revision,
            UUID driverId,
            UUID vehicleId,
            UUID shiftId,
            Place pickup,
            Place dropoff,
            UUID fareId,
            long announcedPriceXof,
            long discountXof,
            long amountDueXof,
            PaymentMethod paymentMethod,
            Customer customer,
            UUID priceEstimateId,
            String driverNote,
            Instant createdAt,
            Instant acceptedAt,
            Instant arrivedAt,
            Instant startedAt,
            Instant completedAt,
            Cancellation cancellation,
            Paid paid,
            UUID passengerId,
            Instant mobilePaymentDeadlineAt,
            Instant anonymizedAt,
            String attemptStatus) {
        this(id, origin, status, version, revision, driverId, vehicleId, shiftId, pickup, dropoff, fareId,
                announcedPriceXof, discountXof, amountDueXof, paymentMethod, customer, priceEstimateId, driverNote,
                createdAt, acceptedAt, arrivedAt, startedAt, completedAt, cancellation, paid, passengerId,
                mobilePaymentDeadlineAt, anonymizedAt, attemptStatus, null);
    }

    /** Course sans tentative de paiement mobile en cours ({@code attemptStatus} à {@code null}). */
    StoredRide(
            UUID id,
            RideOrigin origin,
            RideStatus status,
            long version,
            long revision,
            UUID driverId,
            UUID vehicleId,
            UUID shiftId,
            Place pickup,
            Place dropoff,
            UUID fareId,
            long announcedPriceXof,
            long discountXof,
            long amountDueXof,
            PaymentMethod paymentMethod,
            Customer customer,
            UUID priceEstimateId,
            String driverNote,
            Instant createdAt,
            Instant acceptedAt,
            Instant arrivedAt,
            Instant startedAt,
            Instant completedAt,
            Cancellation cancellation,
            Paid paid,
            UUID passengerId,
            Instant mobilePaymentDeadlineAt,
            Instant anonymizedAt) {
        this(id, origin, status, version, revision, driverId, vehicleId, shiftId, pickup, dropoff, fareId,
                announcedPriceXof, discountXof, amountDueXof, paymentMethod, customer, priceEstimateId, driverNote,
                createdAt, acceptedAt, arrivedAt, startedAt, completedAt, cancellation, paid, passengerId,
                mobilePaymentDeadlineAt, anonymizedAt, null);
    }

    /**
     * Course {@code PAYEE} dont le total des remboursements réussis du paiement qui l'a payée change : {@code revision}
     * avance de 1, {@code version} et le statut ne changent pas (contrat 3.39.0).
     */
    StoredRide refunded(long refundedAmountXof) {
        if (paid == null || paid.paymentId() == null) {
            throw new IllegalStateException("Course " + id + " sans paiement à rembourser.");
        }
        return new StoredRide(id, origin, status, version, revision + 1, driverId, vehicleId, shiftId, pickup, dropoff,
                fareId, announcedPriceXof, discountXof, amountDueXof, paymentMethod, customer, priceEstimateId,
                driverNote, createdAt, acceptedAt, arrivedAt, startedAt, completedAt, cancellation,
                new Paid(paid.paymentId(), paid.finalPriceXof(), paid.at(), refundedAmountXof), passengerId,
                mobilePaymentDeadlineAt, anonymizedAt, attemptStatus, promoCode);
    }

    /**
     * La même course avec une nouvelle tentative de paiement mobile au statut donné : seule {@code revision} avance.
     */
    StoredRide withPaymentAttempt(String paymentStatus) {
        return new StoredRide(id, origin, status, version, revision + 1, driverId, vehicleId, shiftId, pickup, dropoff,
                fareId, announcedPriceXof, discountXof, amountDueXof, paymentMethod, customer, priceEstimateId,
                driverNote, createdAt, acceptedAt, arrivedAt, startedAt, completedAt, cancellation, paid, passengerId,
                mobilePaymentDeadlineAt, anonymizedAt, paymentStatus,
                promoCode);
    }

    /** Course non anonymisée ({@code anonymizedAt} à {@code null}). */
    StoredRide(
            UUID id,
            RideOrigin origin,
            RideStatus status,
            long version,
            long revision,
            UUID driverId,
            UUID vehicleId,
            UUID shiftId,
            Place pickup,
            Place dropoff,
            UUID fareId,
            long announcedPriceXof,
            long discountXof,
            long amountDueXof,
            PaymentMethod paymentMethod,
            Customer customer,
            UUID priceEstimateId,
            String driverNote,
            Instant createdAt,
            Instant acceptedAt,
            Instant arrivedAt,
            Instant startedAt,
            Instant completedAt,
            Cancellation cancellation,
            Paid paid,
            UUID passengerId,
            Instant mobilePaymentDeadlineAt) {
        this(
                id,
                origin,
                status,
                version,
                revision,
                driverId,
                vehicleId,
                shiftId,
                pickup,
                dropoff,
                fareId,
                announcedPriceXof,
                discountXof,
                amountDueXof,
                paymentMethod,
                customer,
                priceEstimateId,
                driverNote,
                createdAt,
                acceptedAt,
                arrivedAt,
                startedAt,
                completedAt,
                cancellation,
                paid,
                passengerId,
                mobilePaymentDeadlineAt,
                null);
    }

    /** Course anonymisée (V37) : sans départ, arrivée, client ni motif d'annulation. */
    boolean isAnonymized() {
        return anonymizedAt != null;
    }

    /** Course sans échéance du paiement mobile ({@code mobilePaymentDeadlineAt} à {@code null}). */
    StoredRide(
            UUID id,
            RideOrigin origin,
            RideStatus status,
            long version,
            long revision,
            UUID driverId,
            UUID vehicleId,
            UUID shiftId,
            Place pickup,
            Place dropoff,
            UUID fareId,
            long announcedPriceXof,
            long discountXof,
            long amountDueXof,
            PaymentMethod paymentMethod,
            Customer customer,
            UUID priceEstimateId,
            String driverNote,
            Instant createdAt,
            Instant acceptedAt,
            Instant arrivedAt,
            Instant startedAt,
            Instant completedAt,
            Cancellation cancellation,
            Paid paid,
            UUID passengerId) {
        this(
                id,
                origin,
                status,
                version,
                revision,
                driverId,
                vehicleId,
                shiftId,
                pickup,
                dropoff,
                fareId,
                announcedPriceXof,
                discountXof,
                amountDueXof,
                paymentMethod,
                customer,
                priceEstimateId,
                driverNote,
                createdAt,
                acceptedAt,
                arrivedAt,
                startedAt,
                completedAt,
                cancellation,
                paid,
                passengerId,
                null,
                null);
    }

    /** Course sans compte passager ({@code passengerId} à {@code null}) : course hélée ou saisie par l'opérateur. */
    StoredRide(
            UUID id,
            RideOrigin origin,
            RideStatus status,
            long version,
            long revision,
            UUID driverId,
            UUID vehicleId,
            UUID shiftId,
            Place pickup,
            Place dropoff,
            UUID fareId,
            long announcedPriceXof,
            long discountXof,
            long amountDueXof,
            PaymentMethod paymentMethod,
            Customer customer,
            UUID priceEstimateId,
            String driverNote,
            Instant createdAt,
            Instant acceptedAt,
            Instant arrivedAt,
            Instant startedAt,
            Instant completedAt,
            Cancellation cancellation,
            Paid paid) {
        this(
                id,
                origin,
                status,
                version,
                revision,
                driverId,
                vehicleId,
                shiftId,
                pickup,
                dropoff,
                fareId,
                announcedPriceXof,
                discountXof,
                amountDueXof,
                paymentMethod,
                customer,
                priceEstimateId,
                driverNote,
                createdAt,
                acceptedAt,
                arrivedAt,
                startedAt,
                completedAt,
                cancellation,
                paid,
                null);
    }

    /** Course sans paiement réussi enregistré ({@code paid} à {@code null}). */
    StoredRide(
            UUID id,
            RideOrigin origin,
            RideStatus status,
            long version,
            long revision,
            UUID driverId,
            UUID vehicleId,
            UUID shiftId,
            Place pickup,
            Place dropoff,
            UUID fareId,
            long announcedPriceXof,
            long discountXof,
            long amountDueXof,
            PaymentMethod paymentMethod,
            Customer customer,
            UUID priceEstimateId,
            String driverNote,
            Instant createdAt,
            Instant acceptedAt,
            Instant arrivedAt,
            Instant startedAt,
            Instant completedAt,
            Cancellation cancellation) {
        this(
                id,
                origin,
                status,
                version,
                revision,
                driverId,
                vehicleId,
                shiftId,
                pickup,
                dropoff,
                fareId,
                announcedPriceXof,
                discountXof,
                amountDueXof,
                paymentMethod,
                customer,
                priceEstimateId,
                driverNote,
                createdAt,
                acceptedAt,
                arrivedAt,
                startedAt,
                completedAt,
                cancellation,
                null);
    }

    /**
     * Paiement réussi d'une course {@code PAYEE} (schéma {@code Ride} : {@code finalPriceXof}, {@code paidAt},
     * {@code paymentStatus} à {@code SUCCEEDED} ; migration V21).
     *
     * @param paymentId paiement réussi, dernier paiement de la course ; jamais {@code null} pour un paiement enregistré
     *     par {@link StoredRide#paid} ; {@code null} pour une course à montant dû nul passée à {@code PAYEE} sans
     *     paiement ({@link StoredRide#settledWithoutPayment})
     * @param finalPriceXof prix effectivement payé : pour un encaissement en espèces, le montant encaissé
     * @param at heure de réception du paiement réussi par le serveur
     * @param refundedAmountXof total des remboursements réussis de ce paiement (V78), 0 sans remboursement
     */
    record Paid(UUID paymentId, long finalPriceXof, Instant at, long refundedAmountXof) {

        Paid {
            Objects.requireNonNull(at, "at");
            if (finalPriceXof < 0) {
                throw new IllegalArgumentException("Prix final négatif.");
            }
            if (refundedAmountXof < 0 || refundedAmountXof > finalPriceXof) {
                throw new IllegalArgumentException("Total remboursé négatif ou supérieur au prix payé.");
            }
        }

        /** Paiement sans remboursement réussi, cas de tout passage à {@code PAYEE}. */
        Paid(UUID paymentId, long finalPriceXof, Instant at) {
            this(paymentId, finalPriceXof, at, 0L);
        }
    }

    /**
     * Annulation d'une course ({@code RideCancellationInfo} du contrat, migration V13).
     *
     * <p>Le motif est un texte libre qui peut contenir des données personnelles : {@link #toString()} ne le montre pas.
     *
     * @param byUserId auteur ({@code sub} du jeton) ; {@code null} seulement pour un passager dont le compte a été
     *     supprimé (V80, {@link RidePassengerDataEraser})
     * @param byRole rôle du contrat sous lequel l'auteur a annulé : {@code PASSENGER}, {@code DRIVER} ou
     *     {@code OPERATOR}
     * @param reason motif, tel que reçu ; {@code null} seulement pour une course anonymisée (V38) ou annulée par un
     *     passager dont le compte a été supprimé (V80)
     * @param fromStatus statut de la course au moment de l'annulation
     * @param at heure de réception de l'annulation par le serveur, qui seule fait foi
     */
    record Cancellation(UUID byUserId, Role byRole, String reason, RideStatus fromStatus, Instant at) {

        Cancellation {
            Objects.requireNonNull(byRole, "byRole");
            if (byRole != Role.PASSENGER) {
                Objects.requireNonNull(byUserId, "byUserId");
            }
            Objects.requireNonNull(fromStatus, "fromStatus");
            Objects.requireNonNull(at, "at");
        }

        @Override
        public String toString() {
            return "Cancellation[byUserId=" + byUserId + ", byRole=" + byRole + ", fromStatus=" + fromStatus
                    + ", at=" + at + ", motif masqué]";
        }
    }

    /**
     * Course hélée à sa création (L1-RID-03) : statut {@code EN_COURSE}, chauffeur et véhicule du service ouvert, prix
     * annoncé égal au tarif en vigueur, sans réduction (pas de code promotionnel sur une course hélée), montant dû égal
     * au prix annoncé, {@code version} et {@code revision} à 1. Le mode de paiement est {@code CASH} : voir
     * {@link RideRules#HAILED_PAYMENT_METHOD}.
     *
     * @param now heure de réception par le serveur, qui fixe la création et la prise en charge (ADR 0015, point 6)
     */
    static StoredRide hailed(UUID id, OpenShift shift, GeoPoint pickup, Place dropoff, CurrentFare fare, Instant now) {
        long discountXof = 0L;
        return new StoredRide(
                id,
                RideOrigin.HELEE,
                RideStatus.EN_COURSE,
                1L,
                1L,
                shift.driverId(),
                shift.vehicleId(),
                shift.shiftId(),
                new Place(pickup, null, null),
                dropoff,
                fare.id(),
                fare.priceXof(),
                discountXof,
                fare.priceXof() - discountXof,
                RideRules.HAILED_PAYMENT_METHOD,
                null,
                null,
                null,
                now,
                null,
                null,
                now,
                null,
                null);
    }

    /**
     * Course saisie par l'opérateur à sa création (L1-RID-02), au statut {@code DEMANDEE}, {@code version} et
     * {@code revision} à 1 : ni chauffeur, ni véhicule, ni service. Prix annoncé, réduction et montant dû repris de
     * l'estimation contrôlée par le module Tarification, avec la version du tarif qu'elle applique.
     *
     * @param now heure de réception par le serveur
     * @param promoCode code promotionnel enregistré pour cette course, ou {@code null}
     */
    static StoredRide requestedByOperator(
            UUID id,
            OperatorRideOrder order,
            EstimateCheck.Valid estimate,
            Instant now,
            String promoCode) {
        return new StoredRide(
                id,
                RideOrigin.OPERATEUR,
                RideStatus.DEMANDEE,
                1L,
                1L,
                null,
                null,
                null,
                order.pickup(),
                order.dropoff(),
                estimate.fareId(),
                estimate.priceXof(),
                estimate.discountXof(),
                estimate.amountDueXof(),
                order.paymentMethod(),
                order.customer(),
                estimate.estimateId(),
                order.note(),
                now,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                promoCode);
    }

    /**
     * Course commandée depuis l'app passager à sa création (L1-RID-01), au statut {@code DEMANDEE}, {@code version} et
     * {@code revision} à 1 : ni chauffeur, ni véhicule, ni service, ni client saisi. Prix annoncé, réduction et montant
     * dû repris de l'estimation contrôlée par le module Tarification, avec la version du tarif qu'elle applique ; mode
     * de paiement : l'intention du passager, rien n'est débité (ADR 0009).
     *
     * @param passengerId compte du passager appelant ({@code sub} du jeton)
     * @param now heure de réception par le serveur
     * @param promoCode code promotionnel enregistré pour cette course, ou {@code null}
     */
    static StoredRide requestedByPassenger(
            UUID id,
            UUID passengerId,
            PassengerRideOrder order,
            EstimateCheck.Valid estimate,
            Instant now,
            String promoCode) {
        return new StoredRide(
                id,
                RideOrigin.APP,
                RideStatus.DEMANDEE,
                1L,
                1L,
                null,
                null,
                null,
                order.pickup(),
                order.dropoff(),
                estimate.fareId(),
                estimate.priceXof(),
                estimate.discountXof(),
                estimate.amountDueXof(),
                order.paymentMethod(),
                null,
                estimate.estimateId(),
                null,
                now,
                null,
                null,
                null,
                null,
                null,
                null,
                Objects.requireNonNull(passengerId, "passengerId"),
                null,
                null,
                null,
                promoCode);
    }

    /**
     * La même course après une transition vers {@code status} : {@code version} (rang du dernier événement de course)
     * et {@code revision} avancent de 1.
     */
    StoredRide movedTo(RideStatus status) {
        if (status == RideStatus.ANNULEE) {
            throw new IllegalArgumentException("Une annulation passe par cancelled(), avec son motif.");
        }
        if (status == RideStatus.PAYEE) {
            throw new IllegalArgumentException("Un paiement passe par paid(), avec le paiement réussi.");
        }
        return moved(status, null);
    }

    /**
     * La même course annulée : statut {@code ANNULEE}, {@code version} et {@code revision} avancent de 1, annulation
     * renseignée avec le statut courant comme statut de départ.
     *
     * @param byUserId auteur
     * @param byRole rôle sous lequel l'auteur annule
     * @param reason motif déjà contrôlé
     * @param now heure de réception par le serveur
     * @throws IllegalStateException si la course n'est pas annulable ({@link RideRules#isCancellable})
     */
    StoredRide cancelled(UUID byUserId, Role byRole, String reason, Instant now) {
        if (!RideRules.isCancellable(this.status)) {
            throw new IllegalStateException("Course " + id + " non annulable au statut " + this.status + ".");
        }
        return moved(RideStatus.ANNULEE, new Cancellation(byUserId, byRole, reason, this.status, now));
    }

    /**
     * La même course attribuée à la main par l'opérateur ({@code assignRideManually}, L1-DSP-02) : statut
     * {@code ACCEPTEE}, chauffeur, véhicule et service du chauffeur disponible, heure d'attribution ; {@code version} et
     * {@code revision} avancent de 1.
     *
     * @param driver chauffeur disponible, avec le véhicule et le service de son service ouvert
     * @param now heure de réception par le serveur
     * @throws IllegalStateException si la course n'attend pas l'opérateur ({@link RideRules#isAwaitingOperator})
     */
    StoredRide assigned(AvailableDriver driver, Instant now) {
        if (!RideRules.isAwaitingOperator(this.status)) {
            throw new IllegalStateException("Course " + id + " non attribuable au statut " + this.status + ".");
        }
        return assignedTo(driver, now);
    }

    /**
     * La même course acceptée par le chauffeur à qui elle était proposée (attribution automatique, L1-DSP-01, partie
     * 4b) : statut {@code ACCEPTEE}, chauffeur, véhicule et service de son service ouvert, heure d'attribution ;
     * {@code version} et {@code revision} avancent de 1.
     *
     * @param driver chauffeur disponible, avec le véhicule et le service de son service ouvert
     * @param now heure de réception par le serveur
     * @throws IllegalStateException si la course n'est pas en {@code RECHERCHE} ({@link RideRules#mayBeAcceptedByDriver})
     */
    StoredRide acceptedBy(AvailableDriver driver, Instant now) {
        if (!RideRules.mayBeAcceptedByDriver(this.status)) {
            throw new IllegalStateException("Course " + id + " non acceptable au statut " + this.status + ".");
        }
        return assignedTo(driver, now);
    }

    private StoredRide assignedTo(AvailableDriver driver, Instant now) {
        return new StoredRide(
                id,
                origin,
                RideStatus.ACCEPTEE,
                version + 1,
                revision + 1,
                driver.driverId(),
                driver.vehicleId(),
                driver.shiftId(),
                pickup,
                dropoff,
                fareId,
                announcedPriceXof,
                discountXof,
                amountDueXof,
                paymentMethod,
                customer,
                priceEstimateId,
                driverNote,
                createdAt,
                now,
                arrivedAt,
                startedAt,
                completedAt,
                null,
                null,
                passengerId,
                mobilePaymentDeadlineAt,
                anonymizedAt,
                null,
                promoCode);
    }

    /**
     * La même course après l'arrivée du chauffeur au point de prise en charge ({@code markRideArrived}, L1-RID-04) :
     * statut {@code SUR_PLACE}, heure d'arrivée ; {@code version} et {@code revision} avancent de 1.
     *
     * @param now heure de réception par le serveur
     * @throws IllegalStateException si la course n'est pas {@code ACCEPTEE} ({@link RideRules#mayMarkArrived})
     */
    StoredRide arrived(Instant now) {
        if (!RideRules.mayMarkArrived(this.status)) {
            throw new IllegalStateException("Course " + id + " : arrivée impossible au statut " + this.status + ".");
        }
        return moved(RideStatus.SUR_PLACE, null, now, startedAt);
    }

    /**
     * La même course après la prise en charge du passager ({@code startRide}, L1-RID-04) : statut {@code EN_COURSE},
     * heure de prise en charge ; {@code version} et {@code revision} avancent de 1.
     *
     * @param now heure de réception par le serveur
     * @throws IllegalStateException si la course n'est pas {@code SUR_PLACE} ({@link RideRules#mayStart})
     */
    StoredRide started(Instant now) {
        if (!RideRules.mayStart(this.status)) {
            throw new IllegalStateException("Course " + id + " : démarrage impossible au statut " + this.status + ".");
        }
        return moved(RideStatus.EN_COURSE, null, arrivedAt, now);
    }

    /**
     * La même course terminée par son chauffeur ({@code completeRide}, L1-RID-04) : statut {@code TERMINEE}, heure de
     * fin de course ; {@code version} et {@code revision} avancent de 1. Prix annoncé, réduction et montant dû ne
     * changent pas (ADR 0007 et 0009, L1-RID-03).
     *
     * <p>Destination : pour une course hélée ({@code HELEE}), celle du corps est enregistrée si elle est donnée (elle
     * remplace une destination déjà saisie, comme le ferait {@code setRideDropoff}) ; pour une autre origine, la
     * destination reste celle de la commande et {@code dropoff} est ignoré.
     *
     * @param dropoff destination du corps, déjà contrôlée, ou {@code null}
     * @param now heure de réception par le serveur
     * @throws IllegalStateException si la course n'est pas {@code EN_COURSE} ({@link RideRules#mayComplete}), ou si une
     *     course hélée resterait sans destination ({@link RideRules#completionNeedsDropoff})
     */
    StoredRide completed(Place dropoff, Instant now) {
        return completed(dropoff, now, null);
    }

    /**
     * Comme {@link #completed(Place, Instant)}, avec l'échéance du paiement mobile posée à la fin de course
     * ({@link RideRules#mobilePaymentDeadline}), ou {@code null} si la course n'en a pas.
     *
     * @param mobilePaymentDeadlineAt échéance du paiement mobile, ou {@code null}
     */
    StoredRide completed(Place dropoff, Instant now, Instant mobilePaymentDeadlineAt) {
        if (!RideRules.mayComplete(this.status)) {
            throw new IllegalStateException(
                    "Course " + id + " : fin de course impossible au statut " + this.status + ".");
        }
        Place finalDropoff = origin == RideOrigin.HELEE && dropoff != null ? dropoff : this.dropoff;
        if (origin == RideOrigin.HELEE && finalDropoff == null) {
            throw new IllegalStateException("Course hélée " + id + " : fin de course sans destination.");
        }
        return new StoredRide(
                id,
                origin,
                RideStatus.TERMINEE,
                version + 1,
                revision + 1,
                driverId,
                vehicleId,
                shiftId,
                pickup,
                finalDropoff,
                fareId,
                announcedPriceXof,
                discountXof,
                amountDueXof,
                paymentMethod,
                customer,
                priceEstimateId,
                driverNote,
                createdAt,
                acceptedAt,
                arrivedAt,
                startedAt,
                now,
                null,
                null,
                passengerId,
                mobilePaymentDeadlineAt,
                anonymizedAt,
                null,
                promoCode);
    }

    /**
     * La même course avec une autre destination ({@code setRideDropoff}, L1-RID-03) : seule {@code revision} avance de
     * 1 ; {@code version} ne change pas (aucune transition de statut). Prix annoncé, réduction et montant dû ne
     * changent pas (ADR 0007 et 0013).
     *
     * @param newDropoff destination déjà contrôlée
     * @throws IllegalStateException si la destination n'est pas modifiable ({@link RideRules#mayEditDropoff})
     */
    StoredRide withDropoff(Place newDropoff) {
        if (!RideRules.mayEditDropoff(this)) {
            throw new IllegalStateException(
                    "Course " + id + " : destination non modifiable (" + origin + ", " + status + ").");
        }
        return new StoredRide(
                id,
                origin,
                status,
                version,
                revision + 1,
                driverId,
                vehicleId,
                shiftId,
                pickup,
                newDropoff,
                fareId,
                announcedPriceXof,
                discountXof,
                amountDueXof,
                paymentMethod,
                customer,
                priceEstimateId,
                driverNote,
                createdAt,
                acceptedAt,
                arrivedAt,
                startedAt,
                completedAt,
                cancellation,
                paid,
                passengerId,
                mobilePaymentDeadlineAt,
                anonymizedAt,
                attemptStatus,
                promoCode);
    }

    /**
     * La même course sans la destination ni le motif d'annulation : l'état d'une course anonymisée (V38), dont ces
     * champs sont effacés et jamais réécrits. Sert à ne renvoyer, ne mémoriser et ne publier que ce qui est enregistré.
     * Révision, version et statut ne changent pas.
     */
    StoredRide withoutErasedPlaces() {
        Cancellation kept = cancellation == null
                ? null
                : new Cancellation(
                        cancellation.byUserId(),
                        cancellation.byRole(),
                        null,
                        cancellation.fromStatus(),
                        cancellation.at());
        return new StoredRide(
                id,
                origin,
                status,
                version,
                revision,
                driverId,
                vehicleId,
                shiftId,
                pickup,
                null,
                fareId,
                announcedPriceXof,
                discountXof,
                amountDueXof,
                paymentMethod,
                customer,
                priceEstimateId,
                driverNote,
                createdAt,
                acceptedAt,
                arrivedAt,
                startedAt,
                completedAt,
                kept,
                paid,
                passengerId,
                mobilePaymentDeadlineAt,
                anonymizedAt,
                attemptStatus,
                promoCode);
    }

    /**
     * La même course terminée à montant dû nul, passée aussitôt à {@code PAYEE} sans paiement (contrat, opération
     * {@code completeRide} et tag {@code payment}) : prix final nul, heure de passage à {@code PAYEE}, aucun dernier
     * paiement ni statut de paiement ; {@code version} et {@code revision} avancent de 1.
     *
     * @param now heure de réception par le serveur
     * @throws IllegalStateException si la course n'est pas {@code TERMINEE} ou si son montant dû n'est pas nul
     *     ({@link RideRules#isSettledAtCompletion})
     */
    StoredRide settledWithoutPayment(Instant now) {
        if (this.status != RideStatus.TERMINEE || !RideRules.isSettledAtCompletion(this)) {
            throw new IllegalStateException(
                    "Course " + id + " : passage à PAYEE sans paiement impossible (statut " + this.status + ").");
        }
        return new StoredRide(
                id,
                origin,
                RideStatus.PAYEE,
                version + 1,
                revision + 1,
                driverId,
                vehicleId,
                shiftId,
                pickup,
                dropoff,
                fareId,
                announcedPriceXof,
                discountXof,
                amountDueXof,
                paymentMethod,
                customer,
                priceEstimateId,
                driverNote,
                createdAt,
                acceptedAt,
                arrivedAt,
                startedAt,
                completedAt,
                null,
                new Paid(null, 0L, now),
                passengerId,
                mobilePaymentDeadlineAt,
                anonymizedAt,
                null,
                promoCode);
    }

    /**
     * La même course payée ({@code TERMINEE} → {@code PAYEE}) : prix final, heure du paiement et dernier paiement
     * renseignés ; {@code version} et {@code revision} avancent de 1.
     *
     * @param paymentId paiement réussi
     * @param finalPriceXof prix effectivement payé
     * @param now heure de réception par le serveur
     * @throws IllegalStateException si la course n'est pas {@code TERMINEE}
     */
    StoredRide paid(UUID paymentId, long finalPriceXof, Instant now) {
        if (this.status != RideStatus.TERMINEE) {
            throw new IllegalStateException("Course " + id + " non payable au statut " + this.status + ".");
        }
        return new StoredRide(
                id,
                origin,
                RideStatus.PAYEE,
                version + 1,
                revision + 1,
                driverId,
                vehicleId,
                shiftId,
                pickup,
                dropoff,
                fareId,
                announcedPriceXof,
                discountXof,
                amountDueXof,
                paymentMethod,
                customer,
                priceEstimateId,
                driverNote,
                createdAt,
                acceptedAt,
                arrivedAt,
                startedAt,
                completedAt,
                null,
                new Paid(paymentId, finalPriceXof, now),
                passengerId,
                mobilePaymentDeadlineAt,
                anonymizedAt,
                null,
                promoCode);
    }

    private StoredRide moved(RideStatus status, Cancellation cancellation) {
        return moved(status, cancellation, arrivedAt, startedAt);
    }

    private StoredRide moved(RideStatus status, Cancellation cancellation, Instant arrivedAt, Instant startedAt) {
        return new StoredRide(
                id,
                origin,
                status,
                version + 1,
                revision + 1,
                driverId,
                vehicleId,
                shiftId,
                pickup,
                dropoff,
                fareId,
                announcedPriceXof,
                discountXof,
                amountDueXof,
                paymentMethod,
                customer,
                priceEstimateId,
                driverNote,
                createdAt,
                acceptedAt,
                arrivedAt,
                startedAt,
                completedAt,
                cancellation,
                paid,
                passengerId,
                mobilePaymentDeadlineAt,
                anonymizedAt,
                null,
                promoCode);
    }

    @Override
    public String toString() {
        return "StoredRide[id=" + id + ", origin=" + origin + ", status=" + status + ", version=" + version
                + ", revision=" + revision + ", positions et client masqués]";
    }
}
