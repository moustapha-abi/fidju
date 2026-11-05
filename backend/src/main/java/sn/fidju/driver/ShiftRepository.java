package sn.fidju.driver;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Dépôt interne des services. L'insertion d'un service ouvert passe par {@link ShiftInsertion}, qui tient les index
 * uniques partiels sans erreur SQL ; le reste passe par JPA.
 */
interface ShiftRepository extends JpaRepository<ShiftEntity, UUID> {

    /** Service verrouillé jusqu'à la fin de la transaction ({@code SELECT ... FOR UPDATE}) : fermetures en série. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ShiftEntity s where s.id = :id")
    Optional<ShiftEntity> findByIdForUpdate(@Param("id") UUID id);

    Optional<ShiftEntity> findByDriverIdAndStatus(UUID driverId, ShiftStatus status);

    /** Services au statut donné (les services ouverts : au plus un par chauffeur et un par véhicule). */
    List<ShiftEntity> findByStatus(ShiftStatus status);

    /** Services des véhicules donnés au statut donné (index unique partiel {@code shifts_open_vehicle_uk} pour OPEN). */
    List<ShiftEntity> findByVehicleIdInAndStatus(Collection<UUID> vehicleIds, ShiftStatus status);

    /** Service du chauffeur au statut donné, verrouillé jusqu'à la fin de la transaction (même verrou que la fermeture). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ShiftEntity s where s.driverId = :driverId and s.status = :status")
    Optional<ShiftEntity> findByDriverIdAndStatusForUpdate(
            @Param("driverId") UUID driverId, @Param("status") ShiftStatus status);

    boolean existsByDriverIdAndStatus(UUID driverId, ShiftStatus status);

    boolean existsByVehicleIdAndStatus(UUID vehicleId, ShiftStatus status);

    /** Services du véhicule, du plus récemment ouvert au plus ancien ; une page d'un élément donne le dernier. */
    @Query("select s from ShiftEntity s where s.vehicleId = :vehicleId order by s.startedAt desc, s.id desc")
    List<ShiftEntity> findLatestOfVehicle(@Param("vehicleId") UUID vehicleId, Pageable page);

    /**
     * Dernier service du véhicule, comme {@link #findLatestOfVehicle}, verrouillé jusqu'à la fin de la transaction
     * ({@code SELECT ... FOR UPDATE}, même verrou que la fermeture, {@link #findByIdForUpdate}) : une fermeture en cours
     * est attendue, et son kilométrage de fin relu une fois validé.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ShiftEntity s where s.vehicleId = :vehicleId order by s.startedAt desc, s.id desc")
    List<ShiftEntity> findLatestOfVehicleForUpdate(@Param("vehicleId") UUID vehicleId, Pageable page);
}
