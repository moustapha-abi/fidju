package sn.fidju.ride;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.driver.OpenShift;
import sn.fidju.pricing.CurrentFare;
import sn.fidju.pricing.EstimateCheck;
import sn.fidju.shared.GeoPoint;

/**
 * Ligne de la table {@code rides} (migrations V10 et V11).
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
 * @param startedAt heure de réception du passage à {@code EN_COURSE}, {@code null} avant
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
        Instant startedAt) {

    StoredRide {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(pickup, "pickup");
        Objects.requireNonNull(fareId, "fareId");
        Objects.requireNonNull(paymentMethod, "paymentMethod");
        Objects.requireNonNull(createdAt, "createdAt");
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
                now);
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
                null);
    }

    /**
     * La même course après une transition vers {@code status} : {@code version} (rang du dernier événement de course)
     * et {@code revision} avancent de 1.
     */
    StoredRide movedTo(RideStatus status) {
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
                startedAt);
    }

    @Override
    public String toString() {
        return "StoredRide[id=" + id + ", origin=" + origin + ", status=" + status + ", version=" + version
                + ", revision=" + revision + ", positions et client masqués]";
    }
}
