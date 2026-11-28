package sn.fidju.fleet;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/** Ligne de la table {@code maintenance_plans} (migrations V7 et V14). */
@Entity
@Table(name = "maintenance_plans")
class MaintenancePlanEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** Le véhicule d'un plan ne change pas (contrat, {@code updateMaintenancePlan}). */
    @Column(name = "vehicle_id", nullable = false, updatable = false)
    private UUID vehicleId;

    @Column(name = "label", nullable = false, length = FleetRules.MAINTENANCE_LABEL_MAX)
    private String label;

    @Column(name = "due_odometer_km")
    private Long dueOdometerKm;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "interval_km")
    private Long intervalKm;

    @Column(name = "interval_days")
    private Integer intervalDays;

    @Column(name = "notice_km")
    private Long noticeKm;

    @Column(name = "notice_days")
    private Integer noticeDays;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Dernier entretien réalisé rattaché au plan ({@code lastMaintenanceRecordId}). */
    @Column(name = "last_maintenance_record_id")
    private UUID lastMaintenanceRecordId;

    /** Fin d'un plan non périodique, à l'enregistrement de son entretien ({@code dueStatus} {@code COMPLETED}). */
    @Column(name = "completed_at")
    private Instant completedAt;

    /** Identifiant fixé par le cœur avant l'insertion : la ligne est nouvelle tant qu'elle n'a été ni insérée ni lue. */
    @Transient
    private boolean persisted;

    protected MaintenancePlanEntity() {
        // Pour JPA.
    }

    /** Nouveau plan, actif ; chaque champ suit {@link FleetRules}. Aucune valeur par défaut pour un champ absent. */
    static MaintenancePlanEntity create(UUID id, NewMaintenancePlan request, Instant createdAt) {
        Objects.requireNonNull(request, "request");
        if (request.vehicleId() == null) {
            throw FleetException.invalid("vehicleId", "Le champ vehicleId est obligatoire.");
        }
        MaintenancePlanEntity plan = new MaintenancePlanEntity();
        plan.id = Objects.requireNonNull(id, "id");
        plan.vehicleId = request.vehicleId();
        plan.label = FleetRules.maintenanceLabel(request.label());
        plan.dueOdometerKm = FleetRules.zeroOrMoreKm("dueOdometerKm", request.dueOdometerKm());
        plan.dueDate = FleetRules.dueDate(request.dueDate());
        plan.intervalKm = FleetRules.intervalKm(request.intervalKm());
        plan.intervalDays = FleetRules.intervalDays(request.intervalDays());
        plan.noticeKm = FleetRules.zeroOrMoreKm("noticeKm", request.noticeKm());
        plan.noticeDays = FleetRules.zeroOrMoreDays("noticeDays", request.noticeDays());
        FleetRules.atLeastOneDue(plan.dueOdometerKm, plan.dueDate);
        plan.active = true;
        plan.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        return plan;
    }

    /**
     * Applique les champs présents, après les avoir tous contrôlés : un champ invalide, ou un plan qui resterait sans
     * aucune échéance, laisse le plan inchangé.
     *
     * @return noms des champs dont la valeur a changé (pour le journal, sans les valeurs), dans l'ordre du schéma
     */
    List<String> apply(MaintenancePlanChanges changes) {
        String newLabel = changes.label() == null ? label : FleetRules.maintenanceLabel(changes.label());
        Long newDueOdometerKm =
                FleetRules.zeroOrMoreKm("dueOdometerKm", valueOrCurrent(changes.dueOdometerKm(), dueOdometerKm));
        LocalDate newDueDate = FleetRules.dueDate(valueOrCurrent(changes.dueDate(), dueDate));
        Long newIntervalKm = FleetRules.intervalKm(valueOrCurrent(changes.intervalKm(), intervalKm));
        Integer newIntervalDays = FleetRules.intervalDays(valueOrCurrent(changes.intervalDays(), intervalDays));
        Long newNoticeKm = FleetRules.zeroOrMoreKm("noticeKm", valueOrCurrent(changes.noticeKm(), noticeKm));
        Integer newNoticeDays =
                FleetRules.zeroOrMoreDays("noticeDays", valueOrCurrent(changes.noticeDays(), noticeDays));
        boolean newActive = changes.active() == null ? active : changes.active();
        FleetRules.atLeastOneDue(newDueOdometerKm, newDueDate);

        List<String> changed = new ArrayList<>();
        VehicleEntity.addIfChanged(changed, "label", label, newLabel);
        VehicleEntity.addIfChanged(changed, "dueOdometerKm", dueOdometerKm, newDueOdometerKm);
        VehicleEntity.addIfChanged(changed, "dueDate", dueDate, newDueDate);
        VehicleEntity.addIfChanged(changed, "intervalKm", intervalKm, newIntervalKm);
        VehicleEntity.addIfChanged(changed, "intervalDays", intervalDays, newIntervalDays);
        VehicleEntity.addIfChanged(changed, "noticeKm", noticeKm, newNoticeKm);
        VehicleEntity.addIfChanged(changed, "noticeDays", noticeDays, newNoticeDays);
        VehicleEntity.addIfChanged(changed, "active", active, newActive);

        label = newLabel;
        dueOdometerKm = newDueOdometerKm;
        dueDate = newDueDate;
        intervalKm = newIntervalKm;
        intervalDays = newIntervalDays;
        noticeKm = newNoticeKm;
        noticeDays = newNoticeDays;
        active = newActive;
        return List.copyOf(changed);
    }

    /**
     * Effet d'un entretien réalisé rattaché au plan ({@code recordMaintenance}) : le plan retient l'entretien
     * ({@code lastMaintenanceRecordId}) ; un plan périodique reçoit son échéance suivante
     * ({@link MaintenanceDueRules#nextDue}), un plan non périodique est terminé ({@code COMPLETED}). Le service a
     * vérifié avant que le plan est actif, non terminé et du véhicule de l'entretien.
     *
     * @return vrai si le plan est terminé par cet entretien
     */
    boolean recordMaintenance(UUID recordId, long odometerKm, LocalDate performedOn, Instant now) {
        MaintenanceDueRules.NextDue next =
                MaintenanceDueRules.nextDue(intervalKm, intervalDays, odometerKm, performedOn);
        lastMaintenanceRecordId = Objects.requireNonNull(recordId, "recordId");
        if (next == null) {
            completedAt = Objects.requireNonNull(now, "now");
            return true;
        }
        dueOdometerKm = next.dueOdometerKm();
        dueDate = next.dueDate();
        return false;
    }

    /**
     * Effet de la correction du kilométrage d'un entretien ({@code correctOdometerReading} : « échéance suivante des
     * plans périodiques recalculée »). Seul un plan non terminé dont {@code recordId} est le dernier entretien, et qui a
     * une périodicité en kilomètres, change : son échéance par kilométrage est recalculée par la même règle qu'à
     * l'enregistrement de l'entretien ({@link MaintenanceDueRules#nextDue}), à partir du kilométrage corrigé. L'échéance
     * par date ne dépend pas du kilométrage : elle ne change pas.
     *
     * @return vrai si l'échéance du plan a été recalculée
     */
    boolean maintenanceOdometerCorrected(UUID recordId, long odometerKm, LocalDate performedOn) {
        if (!Objects.equals(recordId, lastMaintenanceRecordId) || completed() || intervalKm == null) {
            return false;
        }
        dueOdometerKm = MaintenanceDueRules.nextDue(intervalKm, null, odometerKm, performedOn).dueOdometerKm();
        return true;
    }

    /** Champ absent ({@code null}) : valeur actuelle ; présent : sa valeur, ou {@code null} s'il est effacé. */
    private static <T> T valueOrCurrent(Optional<T> change, T current) {
        return change == null ? current : change.orElse(null);
    }

    /**
     * Vue du contrat, avec l'échéance calculée d'après le dernier kilométrage connu du véhicule et la date du jour dans
     * le fuseau métier.
     */
    MaintenancePlan toView(long vehicleOdometerKm, LocalDate today) {
        // Plan terminé : plus d'échéance à venir, donc pas de kilomètres restants.
        Long remainingKm = completed() ? null : MaintenanceDueRules.remainingKm(dueOdometerKm, vehicleOdometerKm);
        MaintenanceDueStatus status = MaintenanceDueRules.status(
                active, completed(), remainingKm, noticeKm, dueDate, noticeDays, today);
        return new MaintenancePlan(
                id,
                vehicleId,
                label,
                dueOdometerKm,
                dueDate,
                intervalKm,
                intervalDays,
                noticeKm,
                noticeDays,
                remainingKm,
                status,
                active,
                lastMaintenanceRecordId,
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

    boolean active() {
        return active;
    }

    /** Nature de l'entretien. */
    String label() {
        return label;
    }

    /**
     * Vrai si le plan est actif, non terminé, et si son échéance par date est dans son préavis ou atteinte à
     * {@code today} ({@link MaintenanceDueRules}, sans tenir compte du kilométrage). Faux sans échéance par date.
     *
     * @param today date du jour dans le fuseau métier
     */
    boolean dueByDate(LocalDate today) {
        return dueDate != null
                && MaintenanceDueRules.status(active, completed(), null, null, dueDate, noticeDays, today).isDue();
    }

    /** Vrai si le plan, non périodique, est terminé par un entretien réalisé. */
    boolean completed() {
        return completedAt != null;
    }
}
