package sn.fidju.ride;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.driver.OpenShift;
import sn.fidju.pricing.CurrentFare;
import sn.fidju.shared.GeoPoint;

/**
 * Ligne de la table {@code rides} (migration V10).
 *
 * <p>Porte des positions : {@link #toString()} ne montre que l'identifiant, l'origine, le statut et les compteurs.
 *
 * @param dropoff arrivée, {@code null} tant qu'elle n'est pas saisie
 * @param fareId version du tarif dont le prix annoncé est repris (ADR 0007)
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
        GeoPoint pickup,
        Place dropoff,
        UUID fareId,
        long announcedPriceXof,
        long discountXof,
        long amountDueXof,
        PaymentMethod paymentMethod,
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
                pickup,
                dropoff,
                fare.id(),
                fare.priceXof(),
                discountXof,
                fare.priceXof() - discountXof,
                RideRules.HAILED_PAYMENT_METHOD,
                now,
                now);
    }

    @Override
    public String toString() {
        return "StoredRide[id=" + id + ", origin=" + origin + ", status=" + status + ", version=" + version
                + ", revision=" + revision + ", positions masquées]";
    }
}
