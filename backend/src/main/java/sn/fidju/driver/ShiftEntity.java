package sn.fidju.driver;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Ligne de la table {@code shifts} (migration V5). La ligne est insérée par {@link ShiftInsertion}
 * (contraintes d'un seul service ouvert par chauffeur et par véhicule tenues sans erreur SQL), puis seulement lue et
 * fermée par JPA : chauffeur, véhicule, début et kilométrage de début ne se modifient pas.
 */
@Entity
@Table(name = "shifts")
class ShiftEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "driver_id", nullable = false, updatable = false)
    private UUID driverId;

    @Column(name = "vehicle_id", nullable = false, updatable = false)
    private UUID vehicleId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private ShiftStatus status;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "start_odometer_km", nullable = false, updatable = false)
    private long startOdometerKm;

    @Column(name = "start_occurred_at", updatable = false)
    private Instant startOccurredAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "end_odometer_km")
    private Long endOdometerKm;

    @Column(name = "end_occurred_at")
    private Instant endOccurredAt;

    protected ShiftEntity() {
        // Pour JPA.
    }

    /** Service tel que lu en base ; pour les tests sans base. */
    static ShiftEntity of(
            UUID id, UUID driverId, UUID vehicleId, Instant startedAt, long startOdometerKm, Instant startOccurredAt) {
        ShiftEntity shift = new ShiftEntity();
        shift.id = Objects.requireNonNull(id, "id");
        shift.driverId = Objects.requireNonNull(driverId, "driverId");
        shift.vehicleId = Objects.requireNonNull(vehicleId, "vehicleId");
        shift.status = ShiftStatus.OPEN;
        shift.startedAt = Objects.requireNonNull(startedAt, "startedAt");
        shift.startOdometerKm = startOdometerKm;
        shift.startOccurredAt = startOccurredAt;
        return shift;
    }

    /**
     * Ferme le service ouvert. Les contrôles (service ouvert, chauffeur, kilométrage) sont faits par {@link ShiftRules}
     * et {@link ShiftService} avant l'appel ; l'heure de fin n'est jamais antérieure au début, même si l'horloge du
     * serveur a reculé.
     */
    void close(Instant receivedAt, long endKm, Instant occurredAt) {
        if (status != ShiftStatus.OPEN) {
            throw new IllegalStateException("Service déjà fermé.");
        }
        if (endKm < startOdometerKm) {
            throw new IllegalArgumentException("Kilométrage de fin inférieur au début.");
        }
        status = ShiftStatus.CLOSED;
        endedAt = receivedAt.isBefore(startedAt) ? startedAt : receivedAt;
        endOdometerKm = endKm;
        endOccurredAt = occurredAt;
    }

    boolean isOpen() {
        return status == ShiftStatus.OPEN;
    }

    boolean belongsTo(UUID driver) {
        return driverId.equals(driver);
    }

    UUID getId() {
        return id;
    }

    UUID driverId() {
        return driverId;
    }

    UUID vehicleId() {
        return vehicleId;
    }

    ShiftStatus status() {
        return status;
    }

    Instant startedAt() {
        return startedAt;
    }

    long startOdometerKm() {
        return startOdometerKm;
    }

    Instant startOccurredAt() {
        return startOccurredAt;
    }

    Instant endedAt() {
        return endedAt;
    }

    Long endOdometerKm() {
        return endOdometerKm;
    }

    Instant endOccurredAt() {
        return endOccurredAt;
    }
}
