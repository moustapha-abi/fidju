package sn.fidju.driver;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/**
 * Ligne de la table {@code planned_shifts} (migration V12) : un créneau du planning des services. Les contrôles
 * (période, chevauchement, statut modifiable) sont faits par {@link PlannedShiftService} et {@link PlannedShiftRules}
 * avant l'appel des méthodes de modification ; celles-ci ne gardent que les invariants de la table.
 */
@Entity
@Table(name = "planned_shifts")
class PlannedShiftEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "driver_id", nullable = false)
    private UUID driverId;

    @Column(name = "vehicle_id", nullable = false)
    private UUID vehicleId;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private PlannedShiftStatus status;

    @Column(name = "shift_id")
    private UUID shiftId;

    @Column(name = "note", length = 500)
    private String note;

    @Column(name = "created_by_id", nullable = false, updatable = false)
    private UUID createdById;

    @Enumerated(EnumType.STRING)
    @Column(name = "created_by_role", nullable = false, updatable = false, length = 20)
    private PlannedShiftAuthorRole createdByRole;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Transient
    private boolean persisted;

    protected PlannedShiftEntity() {
        // Pour JPA.
    }

    /** Créneau à venir ({@code PLANNED}), sans service rattaché. */
    static PlannedShiftEntity create(
            UUID id,
            UUID driverId,
            UUID vehicleId,
            Instant startsAt,
            Instant endsAt,
            String note,
            UUID createdById,
            PlannedShiftAuthorRole createdByRole,
            Instant createdAt) {
        PlannedShiftEntity plannedShift = new PlannedShiftEntity();
        plannedShift.id = Objects.requireNonNull(id, "id");
        plannedShift.status = PlannedShiftStatus.PLANNED;
        plannedShift.schedule(driverId, vehicleId, startsAt, endsAt, note);
        plannedShift.createdById = Objects.requireNonNull(createdById, "createdById");
        plannedShift.createdByRole = Objects.requireNonNull(createdByRole, "createdByRole");
        plannedShift.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        return plannedShift;
    }

    /** Remplace chauffeur, véhicule, période et note d'un créneau {@code PLANNED}. */
    void reschedule(UUID newDriverId, UUID newVehicleId, Instant newStartsAt, Instant newEndsAt, String newNote) {
        requirePlanned();
        schedule(newDriverId, newVehicleId, newStartsAt, newEndsAt, newNote);
    }

    /** Annule un créneau {@code PLANNED}. */
    void cancel() {
        requirePlanned();
        status = PlannedShiftStatus.CANCELLED;
    }

    private void schedule(UUID newDriverId, UUID newVehicleId, Instant newStartsAt, Instant newEndsAt, String newNote) {
        Objects.requireNonNull(newStartsAt, "startsAt");
        Objects.requireNonNull(newEndsAt, "endsAt");
        if (!newEndsAt.isAfter(newStartsAt)) {
            throw new IllegalArgumentException("Fin du créneau au plus tard à son début.");
        }
        driverId = Objects.requireNonNull(newDriverId, "driverId");
        vehicleId = Objects.requireNonNull(newVehicleId, "vehicleId");
        startsAt = newStartsAt;
        endsAt = newEndsAt;
        note = newNote;
    }

    private void requirePlanned() {
        if (status != PlannedShiftStatus.PLANNED) {
            throw new IllegalStateException("Créneau annulé ou rattaché à un service.");
        }
    }

    /** État du créneau pour le journal : les champs du créneau, sans l'auteur ni l'heure de création. */
    Snapshot snapshot() {
        return new Snapshot(driverId, vehicleId, startsAt, endsAt, status, shiftId, note);
    }

    /**
     * Champs d'un créneau avant et après une action. Le journal en écrit tout sauf la note
     * ({@link PlannedShiftJournal.JournalState}).
     */
    record Snapshot(
            UUID driverId,
            UUID vehicleId,
            Instant startsAt,
            Instant endsAt,
            PlannedShiftStatus status,
            UUID shiftId,
            String note) {}

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return !persisted;
    }

    @PostPersist
    @PostLoad
    void markPersisted() {
        persisted = true;
    }

    UUID driverId() {
        return driverId;
    }

    UUID vehicleId() {
        return vehicleId;
    }

    Instant startsAt() {
        return startsAt;
    }

    Instant endsAt() {
        return endsAt;
    }

    /** Statut enregistré : {@code PLANNED}, {@code STARTED} ou {@code CANCELLED}, jamais {@code MISSED}. */
    PlannedShiftStatus storedStatus() {
        return status;
    }

    UUID shiftId() {
        return shiftId;
    }

    String note() {
        return note;
    }

    UUID createdById() {
        return createdById;
    }

    PlannedShiftAuthorRole createdByRole() {
        return createdByRole;
    }

    Instant createdAt() {
        return createdAt;
    }
}
