package sn.fidju.fleet;

import com.fasterxml.jackson.annotation.JsonSetter;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes des plans d'entretien (tag {@code fleet} du contrat, L1-FLT-02) : {@code listMaintenancePlans},
 * {@code createMaintenancePlan}, {@code getMaintenancePlan} et {@code updateMaintenancePlan}. Les quatre opérations ont
 * les mêmes {@code x-roles} : {@code FLEET_MANAGER} et {@code ADMIN}. Les erreurs sont rendues par
 * {@link FleetProblemHandler}.
 *
 * <p>L'en-tête {@code Idempotency-Key}, facultatif, est lu et contrôlé (UUID) mais pas encore mémorisé, comme sur les
 * routes des véhicules : voir {@code backend/README.md}, « Module Flotte ».
 */
@RestController
@RequestMapping("/api/v1/maintenance-plans")
class MaintenancePlanController {

    /** {@code x-roles} des quatre opérations. */
    static final String ROLES = "hasAnyRole('FLEET_MANAGER', 'ADMIN')";

    private final MaintenancePlanService maintenance;

    MaintenancePlanController(MaintenancePlanService maintenance) {
        this.maintenance = maintenance;
    }

    /** {@code listMaintenancePlans} : échéance la plus proche d'abord (voir {@link MaintenancePlanService#ORDER}). */
    @GetMapping
    @PreAuthorize(ROLES)
    public FleetPage<MaintenancePlan> listMaintenancePlans(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "vehicleId", required = false) UUID vehicleId,
            @RequestParam(name = "dueStatus", required = false) List<MaintenanceDueStatus> dueStatus,
            @RequestParam(name = "active", required = false) Boolean active) {
        // Une valeur vide (« dueStatus= ») n'est aucun état : ignorée.
        Set<MaintenanceDueStatus> statuses = dueStatus == null
                ? null
                : dueStatus.stream().filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
        return maintenance.listPlans(vehicleId, statuses, active, cursor, limit);
    }

    /** {@code createMaintenancePlan} : 201 et le plan créé, actif. */
    @PostMapping
    @PreAuthorize(ROLES)
    public ResponseEntity<MaintenancePlan> createMaintenancePlan(
            @RequestHeader(name = VehicleController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody CreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(maintenance.createPlan(request.toNewPlan()));
    }

    /** {@code getMaintenancePlan}. */
    @GetMapping("/{maintenancePlanId}")
    @PreAuthorize(ROLES)
    public MaintenancePlan getMaintenancePlan(@PathVariable("maintenancePlanId") UUID maintenancePlanId) {
        return maintenance.getPlan(maintenancePlanId);
    }

    /** {@code updateMaintenancePlan} : seuls les champs présents sont modifiés ; {@code active: false} désactive. */
    @PatchMapping("/{maintenancePlanId}")
    @PreAuthorize(ROLES)
    public MaintenancePlan updateMaintenancePlan(
            @PathVariable("maintenancePlanId") UUID maintenancePlanId,
            @RequestHeader(name = VehicleController.IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody UpdateRequest request) {
        return maintenance.updatePlan(maintenancePlanId, request.toChanges());
    }

    /**
     * Corps {@code MaintenancePlanCreate}. Un champ facultatif absent reste absent : aucune valeur par défaut de seuil,
     * de périodicité ni de préavis. Un identifiant de plan imposé dans le corps est ignoré.
     */
    record CreateRequest(
            UUID vehicleId,
            String label,
            Long dueOdometerKm,
            LocalDate dueDate,
            Long intervalKm,
            Integer intervalDays,
            Long noticeKm,
            Integer noticeDays) {

        NewMaintenancePlan toNewPlan() {
            return new NewMaintenancePlan(
                    vehicleId, label, dueOdometerKm, dueDate, intervalKm, intervalDays, noticeKm, noticeDays);
        }
    }

    /**
     * Corps {@code MaintenancePlanUpdate} ({@code minProperties: 1}). Chaque champ retient s'il était présent, pour
     * distinguer un champ absent (inchangé) d'un champ à {@code null} (effacé) ; {@code label} et {@code active}
     * n'admettent pas {@code null}. {@code vehicleId} n'est pas un champ du schéma : il est ignoré.
     */
    static final class UpdateRequest {

        private boolean hasLabel;
        private boolean hasDueOdometerKm;
        private boolean hasDueDate;
        private boolean hasIntervalKm;
        private boolean hasIntervalDays;
        private boolean hasNoticeKm;
        private boolean hasNoticeDays;
        private boolean hasActive;
        private String label;
        private Long dueOdometerKm;
        private LocalDate dueDate;
        private Long intervalKm;
        private Integer intervalDays;
        private Long noticeKm;
        private Integer noticeDays;
        private Boolean active;

        @JsonSetter("label")
        void label(String value) {
            hasLabel = true;
            label = value;
        }

        @JsonSetter("dueOdometerKm")
        void dueOdometerKm(Long value) {
            hasDueOdometerKm = true;
            dueOdometerKm = value;
        }

        @JsonSetter("dueDate")
        void dueDate(LocalDate value) {
            hasDueDate = true;
            dueDate = value;
        }

        @JsonSetter("intervalKm")
        void intervalKm(Long value) {
            hasIntervalKm = true;
            intervalKm = value;
        }

        @JsonSetter("intervalDays")
        void intervalDays(Integer value) {
            hasIntervalDays = true;
            intervalDays = value;
        }

        @JsonSetter("noticeKm")
        void noticeKm(Long value) {
            hasNoticeKm = true;
            noticeKm = value;
        }

        @JsonSetter("noticeDays")
        void noticeDays(Integer value) {
            hasNoticeDays = true;
            noticeDays = value;
        }

        @JsonSetter("active")
        void active(Boolean value) {
            hasActive = true;
            active = value;
        }

        MaintenancePlanChanges toChanges() {
            if (!(hasLabel || hasDueOdometerKm || hasDueDate || hasIntervalKm || hasIntervalDays || hasNoticeKm
                    || hasNoticeDays || hasActive)) {
                throw new FleetException(FleetErrorCode.VALIDATION_ERROR, "Aucun champ à modifier.");
            }
            MaintenancePlanChanges changes = MaintenancePlanChanges.none();
            if (hasLabel) {
                changes = changes.withLabel(VehicleController.notNull("label", label));
            }
            if (hasDueOdometerKm) {
                changes = changes.withDueOdometerKm(dueOdometerKm);
            }
            if (hasDueDate) {
                changes = changes.withDueDate(dueDate);
            }
            if (hasIntervalKm) {
                changes = changes.withIntervalKm(intervalKm);
            }
            if (hasIntervalDays) {
                changes = changes.withIntervalDays(intervalDays);
            }
            if (hasNoticeKm) {
                changes = changes.withNoticeKm(noticeKm);
            }
            if (hasNoticeDays) {
                changes = changes.withNoticeDays(noticeDays);
            }
            if (hasActive) {
                changes = changes.withActive(VehicleController.notNull("active", active));
            }
            return changes;
        }
    }
}
