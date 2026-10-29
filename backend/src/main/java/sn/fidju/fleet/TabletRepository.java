package sn.fidju.fleet;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dépôt interne des tablettes. */
interface TabletRepository extends JpaRepository<TabletEntity, UUID> {

    /** Tablette verrouillée jusqu'à la fin de la transaction ({@code SELECT ... FOR UPDATE}). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from TabletEntity t where t.id = :id")
    Optional<TabletEntity> findByIdForUpdate(@Param("id") UUID id);

    boolean existsByImei(String imei);

    /** Tablette associée au véhicule : au plus une ({@code tablets_vehicle_uk}). */
    Optional<TabletEntity> findByVehicleId(UUID vehicleId);

    List<TabletEntity> findByVehicleIdIn(Collection<UUID> vehicleIds);

    List<TabletEntity> findByVehicleIdIsNotNull(Sort sort);

    List<TabletEntity> findByVehicleIdIsNull(Sort sort);
}
