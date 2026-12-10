package sn.fidju.dispatch;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * {@link DispatchOffers} en mémoire pour les tests sans base : mêmes règles que la table {@code dispatch_offers}
 * (une proposition en attente par course et par chauffeur, un rang par course), sans verrou (un seul fil).
 */
final class InMemoryDispatchOffers implements DispatchOffers {

    /** Proposition mémorisée ; le statut et l'heure de clôture changent à la clôture. */
    static final class Stored {
        final NewOffer offer;
        OfferStatus status = OfferStatus.PENDING;
        Instant closedAt;

        Stored(NewOffer offer) {
            this.offer = offer;
        }
    }

    private final List<Stored> rows = new ArrayList<>();
    int lockCalls;

    List<Stored> rows() {
        return List.copyOf(rows);
    }

    List<Stored> forRide(UUID rideId) {
        return rows.stream().filter(row -> row.offer.rideId().equals(rideId)).toList();
    }

    List<Stored> pending() {
        return rows.stream().filter(row -> row.status == OfferStatus.PENDING).toList();
    }

    @Override
    public void lockProposals() {
        lockCalls++;
    }

    @Override
    public int countForRide(UUID rideId) {
        return forRide(rideId).size();
    }

    @Override
    public boolean hasPending(UUID rideId) {
        return forRide(rideId).stream().anyMatch(row -> row.status == OfferStatus.PENDING);
    }

    @Override
    public Set<UUID> driversOfferedForRide(UUID rideId) {
        Set<UUID> drivers = new HashSet<>();
        forRide(rideId).forEach(row -> drivers.add(row.offer.driverId()));
        return drivers;
    }

    @Override
    public Set<UUID> driversWithPendingOffer() {
        Set<UUID> drivers = new HashSet<>();
        pending().forEach(row -> drivers.add(row.offer.driverId()));
        return drivers;
    }

    @Override
    public Optional<StoredOffer> findById(UUID offerId) {
        return rows.stream().filter(row -> row.offer.id().equals(offerId)).findFirst().map(InMemoryDispatchOffers::stored);
    }

    @Override
    public Optional<StoredOffer> findPendingOfDriver(UUID driverId) {
        return pending().stream()
                .filter(row -> row.offer.driverId().equals(driverId))
                .findFirst()
                .map(InMemoryDispatchOffers::stored);
    }

    private static StoredOffer stored(Stored row) {
        NewOffer offer = row.offer;
        return new StoredOffer(
                offer.id(),
                offer.rideId(),
                offer.driverId(),
                offer.vehicleId(),
                offer.shiftId(),
                offer.attempt(),
                row.status,
                offer.pickupEtaSeconds(),
                offer.pickupDistanceMeters(),
                offer.offeredAt(),
                offer.expiresAt());
    }

    @Override
    public void insert(NewOffer offer) {
        boolean rideBusy = hasPending(offer.rideId());
        boolean driverBusy = driversWithPendingOffer().contains(offer.driverId());
        boolean rankTaken = forRide(offer.rideId()).stream().anyMatch(row -> row.offer.attempt() == offer.attempt());
        if (rideBusy || driverBusy || rankTaken) {
            throw new IllegalStateException("Violation d'un index unique de dispatch_offers.");
        }
        rows.add(new Stored(offer));
    }

    @Override
    public Optional<DueOffer> lockNextDue(Instant now) {
        return pending().stream()
                .filter(row -> !row.offer.expiresAt().isAfter(now))
                .min(Comparator.comparing((Stored row) -> row.offer.expiresAt()).thenComparing(row -> row.offer.id()))
                .map(row -> new DueOffer(row.offer.id(), row.offer.rideId(), row.offer.driverId(), row.offer.vehicleId(),
                        row.offer.attempt()));
    }

    @Override
    public boolean close(UUID offerId, OfferStatus finalStatus, Instant closedAt) {
        for (Stored row : rows) {
            if (row.offer.id().equals(offerId) && row.status == OfferStatus.PENDING) {
                row.status = finalStatus;
                row.closedAt = closedAt;
                return true;
            }
        }
        return false;
    }

    @Override
    public List<WithdrawnOffer> withdrawPendingOfRide(UUID rideId, Instant closedAt) {
        List<WithdrawnOffer> withdrawn = new ArrayList<>();
        for (Stored row : forRide(rideId)) {
            if (row.status == OfferStatus.PENDING) {
                row.status = OfferStatus.WITHDRAWN;
                row.closedAt = closedAt;
                withdrawn.add(new WithdrawnOffer(row.offer.id(), row.offer.driverId(), row.offer.vehicleId()));
            }
        }
        return withdrawn;
    }
}
