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

    List<MaintenancePlanEntity> findByVehicleId(UUID vehicleId);

    List<MaintenancePlanEntity> findByActive(boolean active);

    List<MaintenancePlanEntity> findByVehicleIdAndActive(UUID vehicleId, boolean active);
}
