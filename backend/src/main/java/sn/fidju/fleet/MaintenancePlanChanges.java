package sn.fidju.fleet;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Modification partielle d'un plan d'entretien (schéma {@code MaintenancePlanUpdate} du contrat) : seuls les champs
 * présents sont modifiés. Le véhicule d'un plan ne change pas.
 *
 * <p>Un champ {@code null} est absent, donc inchangé. Les champs que le contrat admet à {@code null} sont des
 * {@link Optional} : {@code Optional.empty()} les efface, {@code Optional.of(v)} les remplace.
 */
public record MaintenancePlanChanges(
        String label,
        Optional<Long> dueOdometerKm,
        Optional<LocalDate> dueDate,
        Optional<Long> intervalKm,
        Optional<Integer> intervalDays,
        Optional<Long> noticeKm,
        Optional<Integer> noticeDays,
        Boolean active) {

    /** Aucune modification. */
    public static MaintenancePlanChanges none() {
        return new MaintenancePlanChanges(null, null, null, null, null, null, null, null);
    }

    public MaintenancePlanChanges withLabel(String value) {
        return new MaintenancePlanChanges(
                value, dueOdometerKm, dueDate, intervalKm, intervalDays, noticeKm, noticeDays, active);
    }

    public MaintenancePlanChanges withDueOdometerKm(Long valueOrNull) {
        return new MaintenancePlanChanges(
                label, Optional.ofNullable(valueOrNull), dueDate, intervalKm, intervalDays, noticeKm, noticeDays,
                active);
    }

    public MaintenancePlanChanges withDueDate(LocalDate valueOrNull) {
        return new MaintenancePlanChanges(
                label, dueOdometerKm, Optional.ofNullable(valueOrNull), intervalKm, intervalDays, noticeKm,
                noticeDays, active);
    }

    public MaintenancePlanChanges withIntervalKm(Long valueOrNull) {
        return new MaintenancePlanChanges(
                label, dueOdometerKm, dueDate, Optional.ofNullable(valueOrNull), intervalDays, noticeKm, noticeDays,
                active);
    }

    public MaintenancePlanChanges withIntervalDays(Integer valueOrNull) {
        return new MaintenancePlanChanges(
                label, dueOdometerKm, dueDate, intervalKm, Optional.ofNullable(valueOrNull), noticeKm, noticeDays,
                active);
    }

    public MaintenancePlanChanges withNoticeKm(Long valueOrNull) {
        return new MaintenancePlanChanges(
                label, dueOdometerKm, dueDate, intervalKm, intervalDays, Optional.ofNullable(valueOrNull),
                noticeDays, active);
    }

    public MaintenancePlanChanges withNoticeDays(Integer valueOrNull) {
        return new MaintenancePlanChanges(
                label, dueOdometerKm, dueDate, intervalKm, intervalDays, noticeKm, Optional.ofNullable(valueOrNull),
                active);
    }

    public MaintenancePlanChanges withActive(boolean value) {
        return new MaintenancePlanChanges(
                label, dueOdometerKm, dueDate, intervalKm, intervalDays, noticeKm, noticeDays, value);
    }
}
