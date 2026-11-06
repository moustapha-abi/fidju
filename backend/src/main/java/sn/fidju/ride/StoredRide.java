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
 * Ligne de la table {@code rides} (migrations V10, V11, V13, V15 et V21).
 *
 * <p>Porte des positions et, pour une course saisie par l'opérateur, des données personnelles : {@link #toString()} ne
 * montre que l'identifiant, l'origine, le statut et les compteurs.
 *
 * @param pickup départ (point, libellé et repère)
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
 * @param cancellation annulation, renseignée si et seulement si la course est {@code ANNULEE}
 * @param paid paiement réussi qui a fait passer la course à {@code PAYEE} (migration V21), renseigné seulement pour une
 *     course {@code PAYEE} ; {@code null} pour toute autre course, et pour une course {@code PAYEE} écrite sans
 *     paiement par le cœur (aucune route ne le fait encore ; voir la contrainte rides_paid_ck de V21)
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
        Cancellation cancellation,
        Paid paid) {

    StoredRide {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(pickup, "pickup");
        Objects.requireNonNull(fareId, "fareId");
        Objects.requireNonNull(paymentMethod, "paymentMethod");
        Objects.requireNonNull(createdAt, "createdAt");
        if ((status == RideStatus.ANNULEE) != (cancellation != null)) {
            throw new IllegalArgumentException("Annulation renseignée si et seulement si la course est ANNULEE.");
        }
        if (paid != null && status != RideStatus.PAYEE) {
            throw new IllegalArgumentException("Paiement réussi renseigné seulement pour une course PAYEE.");
        }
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
                cancellation,
                null);
    }

    /**
     * Paiement réussi d'une course {@code PAYEE} (schéma {@code Ride} : {@code finalPriceXof}, {@code paidAt},
     * {@code paymentStatus} à {@code SUCCEEDED} ; migration V21).
     *
     * @param paymentId paiement réussi, dernier paiement de la course ; jamais {@code null} pour un paiement enregistré
     *     par {@link StoredRide#paid}
     * @param finalPriceXof prix effectivement payé : pour un encaissement en espèces, le montant encaissé
     * @param at heure de réception du paiement réussi par le serveur
     */
    record Paid(UUID paymentId, long finalPriceXof, Instant at) {

        Paid {
            Objects.requireNonNull(at, "at");
            if (finalPriceXof < 0) {
                throw new IllegalArgumentException("Prix final négatif.");
            }
        }
    }

    /**
     * Annulation d'une course ({@code RideCancellationInfo} du contrat, migration V13).
     *
     * <p>Le motif est un texte libre qui peut contenir des données personnelles : {@link #toString()} ne le montre pas.
     *
     * @param byUserId auteur ({@code sub} du jeton)
     * @param byRole rôle du contrat sous lequel l'auteur a annulé : {@code PASSENGER}, {@code DRIVER} ou
     *     {@code OPERATOR}
     * @param reason motif, tel que reçu
     * @param fromStatus statut de la course au moment de l'annulation
     * @param at heure de réception de l'annulation par le serveur, qui seule fait foi
     */
    record Cancellation(UUID byUserId, Role byRole, String reason, RideStatus fromStatus, Instant at) {

        Cancellation {
            Objects.requireNonNull(byUserId, "byUserId");
            Objects.requireNonNull(byRole, "byRole");
            Objects.requireNonNull(reason, "reason");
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
                null);
    }

    /**
     * Course saisie par l'opérateur à sa création (L1-RID-02), au statut {@code DEMANDEE}, {@code version} et
     * {@code revision} à 1 : ni chauffeur, ni véhicule, ni service. Prix annoncé, réduction et montant dû repris de
     * l'estimation contrôlée par le module Tarification, avec la version du tarif qu'elle applique.
     *
     * @param now heure de réception par le serveur
     */
    static StoredRide requestedByOperator(
            UUID id,
            OperatorRideOrder order,
            EstimateCheck.Valid estimate,
            Instant now) {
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
                null);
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
                null,
                null);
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
                null,
                new Paid(paymentId, finalPriceXof, now));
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
                cancellation,
                paid);
    }

    @Override
    public String toString() {
        return "StoredRide[id=" + id + ", origin=" + origin + ", status=" + status + ", version=" + version
                + ", revision=" + revision + ", positions et client masqués]";
    }
}
