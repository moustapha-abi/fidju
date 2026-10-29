package sn.fidju.fleet;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dépôt interne des véhicules. */
interface VehicleRepository extends JpaRepository<VehicleEntity, UUID> {

    /**
     * Véhicule verrouillé jusqu'à la fin de la transaction ({@code SELECT ... FOR UPDATE}) : toute modification d'un
     * véhicule, et plus tard l'ouverture d'un service, passent par ce verrou ({@code evenements-modules.md}, 3.2).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from VehicleEntity v where v.id = :id")
    Optional<VehicleEntity> findByIdForUpdate(@Param("id") UUID id);

    boolean existsByPlateNumberIgnoreCase(String plateNumber);

    boolean existsByPlateNumberIgnoreCaseAndIdNot(String plateNumber, UUID id);

    List<VehicleEntity> findByStatus(VehicleStatus status, Sort sort);
}
