package sn.fidju.fleet;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dépôt interne des plans d'entretien. */
interface MaintenancePlanRepository extends JpaRepository<MaintenancePlanEntity, UUID> {

    /** Plan verrouillé jusqu'à la fin de la transaction ({@code SELECT ... FOR UPDATE}), pour sa modification. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from MaintenancePlanEntity p where p.id = :id")
    Optional<MaintenancePlanEntity> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Plans dont le dernier entretien est {@code recordId}, verrouillés jusqu'à la fin de la transaction, pour le
     * recalcul de leur échéance après la correction du kilométrage de cet entretien.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from MaintenancePlanEntity p where p.lastMaintenanceRecordId = :recordId order by p.id")
    List<MaintenancePlanEntity> findByLastMaintenanceRecordIdForUpdate(@Param("recordId") UUID recordId);

    List<MaintenancePlanEntity> findByVehicleId(UUID vehicleId);

    List<MaintenancePlanEntity> findByActive(boolean active);

    List<MaintenancePlanEntity> findByVehicleIdAndActive(UUID vehicleId, boolean active);

    /**
     * Plans actifs, non terminés, avec une échéance par date : candidats de la réévaluation quotidienne
     * ({@link MaintenanceDueByDateReevaluation}).
     */
    @Query("select p from MaintenancePlanEntity p where p.active = true and p.completedAt is null"
            + " and p.dueDate is not null order by p.id")
    List<MaintenancePlanEntity> findActiveNotCompletedWithDueDate();
}
