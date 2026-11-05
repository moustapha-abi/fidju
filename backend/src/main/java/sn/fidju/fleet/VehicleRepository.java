package sn.fidju.fleet;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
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

    /**
     * Véhicules situés après la clé ({@code plate}, {@code id}) dans l'ordre (immatriculation, identifiant) : pagination
     * par clé, sans décalage. Première page : {@link FleetCursor#FIRST_PLATE} et {@link FleetCursor#MIN_ID}.
     */
    @Query("select v from VehicleEntity v"
            + " where v.plateNumber > :plate or (v.plateNumber = :plate and v.id > :id)"
            + " order by v.plateNumber, v.id")
    List<VehicleEntity> findPageAfter(@Param("plate") String plate, @Param("id") UUID id, Pageable page);

    /** Comme {@link #findPageAfter}, pour un seul statut. */
    @Query("select v from VehicleEntity v"
            + " where v.status = :status"
            + " and (v.plateNumber > :plate or (v.plateNumber = :plate and v.id > :id))"
            + " order by v.plateNumber, v.id")
    List<VehicleEntity> findPageByStatusAfter(
            @Param("status") VehicleStatus status, @Param("plate") String plate, @Param("id") UUID id, Pageable page);

    /** Comme {@link #findPageAfter}, pour les seuls véhicules dont le statut est dans {@code statuses}. */
    @Query("select v from VehicleEntity v"
            + " where v.status in :statuses"
            + " and (v.plateNumber > :plate or (v.plateNumber = :plate and v.id > :id))"
            + " order by v.plateNumber, v.id")
    List<VehicleEntity> findPageByStatusInAfter(
            @Param("statuses") Collection<VehicleStatus> statuses,
            @Param("plate") String plate,
            @Param("id") UUID id,
            Pageable page);
}
