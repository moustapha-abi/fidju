package sn.fidju.fleet;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
 * Ligne de la table {@code maintenance_records} (migration V14). Un entretien réalisé n'est pas modifié par le cœur,
 * sauf son kilométrage, quand son relevé de kilométrage est corrigé ({@code correctOdometerReading},
 * {@link #odometerCorrected}) : toutes les autres colonnes sont {@code updatable = false}.
 *
 * <p>{@link #toString()} n'est pas redéfini par Hibernate : celui d'{@link Object}, sans la description.
 */
@Entity
@Table(name = "maintenance_records")
class MaintenanceRecordEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "vehicle_id", nullable = false, updatable = false)
    private UUID vehicleId;

    @Column(name = "maintenance_plan_id", updatable = false)
    private UUID maintenancePlanId;

    @Column(name = "performed_at", nullable = false, updatable = false)
    private Instant performedAt;

    @Column(name = "odometer_km", nullable = false)
    private long odometerKm;

    @Column(name = "description", nullable = false, updatable = false, length = FleetRules.MAINTENANCE_DESCRIPTION_MAX)
    private String description;

    @Column(name = "recorded_by_user_id", nullable = false, updatable = false)
    private UUID recordedByUserId;

    @Column(name = "recorded_by_role", nullable = false, updatable = false, length = 20)
    private String recordedByRole;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Identifiant fixé par le cœur avant l'insertion : la ligne est nouvelle tant qu'elle n'a été ni insérée ni lue. */
    @Transient
    private boolean persisted;

    protected MaintenanceRecordEntity() {
        // Pour JPA.
    }

    /**
     * Nouvel entretien réalisé ; chaque champ suit {@link FleetRules}, dans l'ordre du schéma
     * {@code MaintenanceRecordCreate} (le premier champ invalide est celui rendu dans {@code errors[0].field}).
     */
    static MaintenanceRecordEntity create(
            UUID id, NewMaintenanceRecord request, FleetActor.Author author, Instant createdAt) {
        Objects.requireNonNull(request, "request");
        if (request.vehicleId() == null) {
            throw FleetException.invalid("vehicleId", "Le champ vehicleId est obligatoire.");
        }
        MaintenanceRecordEntity record = new MaintenanceRecordEntity();
        record.id = Objects.requireNonNull(id, "id");
        record.vehicleId = request.vehicleId();
        record.maintenancePlanId = request.maintenancePlanId();
        record.performedAt = FleetRules.performedAt(request.performedAt());
        record.odometerKm = FleetRules.requiredOdometerKm(request.odometerKm());
        record.description = FleetRules.maintenanceDescription(request.description());
        Objects.requireNonNull(author, "author");
        record.recordedByUserId = Objects.requireNonNull(author.userId(), "author.userId");
        record.recordedByRole = Objects.requireNonNull(author.role(), "author.role");
        record.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        return record;
    }

    MaintenanceRecord toView() {
        return new MaintenanceRecord(
                id,
                vehicleId,
                maintenancePlanId,
                performedAt,
                odometerKm,
                description,
                new MaintenanceRecord.Actor(recordedByUserId, recordedByRole, null),
                createdAt);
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

    UUID maintenancePlanId() {
        return maintenancePlanId;
    }

    Instant performedAt() {
        return performedAt;
    }

    long odometerKm() {
        return odometerKm;
    }

    Instant createdAt() {
        return createdAt;
    }

    /**
     * Kilométrage corrigé ({@code correctOdometerReading} : « un relevé d'entretien corrigé met à jour
     * {@code MaintenanceRecord.odometerKm} »). Le service a vérifié avant les bornes de la nouvelle valeur.
     */
    void odometerCorrected(long km) {
        odometerKm = FleetRules.odometerKm(km);
    }
}
