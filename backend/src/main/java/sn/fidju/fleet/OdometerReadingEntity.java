package sn.fidju.fleet;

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
 * Ligne de la table {@code odometer_readings} (migration V25). Un relevé ne se modifie que par son invalidation
 * ({@link #invalidate}) : les autres colonnes sont {@code updatable = false}, et le déclencheur
 * {@code odometer_readings_guard} refuse en base toute autre réécriture.
 *
 * <p>{@link #toString()} n'est pas redéfini par Hibernate : celui d'{@link Object}, sans la note ni le motif.
 */
@Entity
@Table(name = "odometer_readings")
class OdometerReadingEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "vehicle_id", nullable = false, updatable = false)
    private UUID vehicleId;

    @Column(name = "odometer_km", nullable = false, updatable = false)
    private long odometerKm;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, updatable = false, length = 20)
    private OdometerReadingSource source;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OdometerReadingStatus status;

    @Column(name = "shift_id", updatable = false)
    private UUID shiftId;

    @Column(name = "maintenance_record_id", updatable = false)
    private UUID maintenanceRecordId;

    @Column(name = "corrects_reading_id", updatable = false)
    private UUID correctsReadingId;

    @Column(name = "note", updatable = false, length = FleetRules.ODOMETER_TEXT_MAX)
    private String note;

    @Column(name = "recorded_by_user_id", updatable = false)
    private UUID recordedByUserId;

    @Column(name = "recorded_by_role", updatable = false, length = 20)
    private String recordedByRole;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    /**
     * Clé d'ordre après l'heure du relevé : l'identifiant du relevé, ou la clé du relevé corrigé pour un remplacement,
     * qui prend ainsi sa place dans l'historique (V25).
     */
    @Column(name = "order_key", nullable = false, updatable = false)
    private UUID orderKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "invalidation_reason", length = FleetRules.ODOMETER_TEXT_MAX)
    private String invalidationReason;

    @Column(name = "invalidated_by_user_id")
    private UUID invalidatedByUserId;

    @Column(name = "invalidated_by_role", length = 20)
    private String invalidatedByRole;

    @Column(name = "invalidated_at")
    private Instant invalidatedAt;

    @Column(name = "replacement_reading_id")
    private UUID replacementReadingId;

    /** Identifiant fixé par le cœur avant l'insertion : la ligne est nouvelle tant qu'elle n'a été ni insérée ni lue. */
    @Transient
    private boolean persisted;

    protected OdometerReadingEntity() {
        // Pour JPA.
    }

    private static OdometerReadingEntity valid(
            UUID id,
            UUID vehicleId,
            long odometerKm,
            OdometerReadingSource source,
            FleetActor.Author author,
            Instant recordedAt,
            Instant createdAt) {
        OdometerReadingEntity reading = new OdometerReadingEntity();
        reading.id = Objects.requireNonNull(id, "id");
        reading.vehicleId = Objects.requireNonNull(vehicleId, "vehicleId");
        reading.odometerKm = FleetRules.odometerKm(odometerKm);
        reading.source = Objects.requireNonNull(source, "source");
        reading.status = OdometerReadingStatus.VALID;
        Objects.requireNonNull(author, "author");
        reading.recordedByUserId = Objects.requireNonNull(author.userId(), "author.userId");
        reading.recordedByRole = Objects.requireNonNull(author.role(), "author.role");
        reading.recordedAt = Objects.requireNonNull(recordedAt, "recordedAt");
        reading.orderKey = reading.id;
        reading.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        return reading;
    }

    /** Saisie du gestionnaire ({@code MANUAL}). Note et heure déjà contrôlées par {@link FleetRules}. */
    static OdometerReadingEntity manual(
            UUID id,
            UUID vehicleId,
            long odometerKm,
            String note,
            FleetActor.Author author,
            Instant recordedAt,
            Instant createdAt) {
        OdometerReadingEntity reading =
                valid(id, vehicleId, odometerKm, OdometerReadingSource.MANUAL, author, recordedAt, createdAt);
        reading.note = note;
        return reading;
    }

    /** Relevé de prise ({@code SHIFT_START}) ou de fin ({@code SHIFT_END}) d'un service, auteur le chauffeur. */
    static OdometerReadingEntity shift(
            UUID id,
            UUID vehicleId,
            UUID shiftId,
            OdometerReadingSource kind,
            long odometerKm,
            FleetActor.Author driver,
            Instant recordedAt,
            Instant createdAt) {
        if (kind != OdometerReadingSource.SHIFT_START && kind != OdometerReadingSource.SHIFT_END) {
            throw new IllegalArgumentException("Origine d'un relevé de service : SHIFT_START ou SHIFT_END.");
        }
        OdometerReadingEntity reading = valid(id, vehicleId, odometerKm, kind, driver, recordedAt, createdAt);
        reading.shiftId = Objects.requireNonNull(shiftId, "shiftId");
        return reading;
    }

    /** Relevé d'un entretien réalisé ({@code MAINTENANCE}), à sa date de réalisation. */
    static OdometerReadingEntity maintenance(UUID id, MaintenanceRecordEntity record, FleetActor.Author author) {
        OdometerReadingEntity reading = valid(id, record.vehicleId(), record.odometerKm(),
                OdometerReadingSource.MAINTENANCE, author, record.performedAt(), record.createdAt());
        reading.maintenanceRecordId = record.getId();
        return reading;
    }

    /**
     * Relevé de remplacement ({@code CORRECTION}) du relevé {@code target} : même véhicule, même heure de relevé et même
     * clé d'ordre (même place dans l'historique), même service ou entretien ({@code correctOdometerReading}).
     */
    static OdometerReadingEntity replacement(
            UUID id, OdometerReadingEntity target, long odometerKm, FleetActor.Author author, Instant createdAt) {
        OdometerReadingEntity reading = valid(id, target.vehicleId, odometerKm, OdometerReadingSource.CORRECTION,
                author, target.recordedAt, createdAt);
        reading.shiftId = target.shiftId;
        reading.maintenanceRecordId = target.maintenanceRecordId;
        reading.correctsReadingId = target.id;
        reading.orderKey = target.orderKey;
        return reading;
    }

    /**
     * Invalide le relevé par une correction. Le service a vérifié avant que le relevé est {@code VALID}.
     *
     * @param reason motif, déjà contrôlé par {@link FleetRules#correctionReason}
     */
    void invalidate(String reason, FleetActor.Author author, Instant at, UUID replacementId) {
        if (status != OdometerReadingStatus.VALID) {
            throw new IllegalStateException("Relevé déjà invalidé.");
        }
        status = OdometerReadingStatus.INVALIDATED;
        invalidationReason = Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(author, "author");
        invalidatedByUserId = Objects.requireNonNull(author.userId(), "author.userId");
        invalidatedByRole = Objects.requireNonNull(author.role(), "author.role");
        invalidatedAt = Objects.requireNonNull(at, "at");
        replacementReadingId = Objects.requireNonNull(replacementId, "replacementId");
    }

    OdometerReading toView() {
        OdometerReading.Invalidation invalidation = status == OdometerReadingStatus.INVALIDATED
                ? new OdometerReading.Invalidation(
                        invalidationReason,
                        new MaintenanceRecord.Actor(invalidatedByUserId, invalidatedByRole, null),
                        invalidatedAt,
                        replacementReadingId)
                : null;
        MaintenanceRecord.Actor recordedBy =
                recordedByRole == null ? null : new MaintenanceRecord.Actor(recordedByUserId, recordedByRole, null);
        return new OdometerReading(
                id,
                vehicleId,
                odometerKm,
                source,
                status,
                shiftId,
                maintenanceRecordId,
                correctsReadingId,
                invalidation,
                note,
                recordedBy,
                recordedAt);
    }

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

    UUID vehicleId() {
        return vehicleId;
    }

    long odometerKm() {
        return odometerKm;
    }

    OdometerReadingSource source() {
        return source;
    }

    boolean isValid() {
        return status == OdometerReadingStatus.VALID;
    }

    UUID shiftId() {
        return shiftId;
    }

    UUID maintenanceRecordId() {
        return maintenanceRecordId;
    }

    UUID correctsReadingId() {
        return correctsReadingId;
    }

    Instant recordedAt() {
        return recordedAt;
    }

    UUID orderKey() {
        return orderKey;
    }
}
