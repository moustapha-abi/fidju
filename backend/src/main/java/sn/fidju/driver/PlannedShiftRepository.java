package sn.fidju.driver;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dépôt interne des créneaux planifiés. Les listes sont composées par {@link PlannedShiftService}. */
interface PlannedShiftRepository extends JpaRepository<PlannedShiftEntity, UUID> {

    /** Créneau verrouillé jusqu'à la fin de la transaction ({@code SELECT ... FOR UPDATE}) : écritures en série. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PlannedShiftEntity p where p.id = :id")
    Optional<PlannedShiftEntity> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Nombre de créneaux du chauffeur, aux statuts donnés, autres que {@code excludedId}, qui chevauchent la période
     * {@code [startsAt, endsAt[} (bornes de fin exclues : deux créneaux qui se suivent ne se chevauchent pas).
     */
    @Query("select count(p) from PlannedShiftEntity p where p.driverId = :driverId and p.id <> :excludedId"
            + " and p.status in :statuses and p.startsAt < :endsAt and p.endsAt > :startsAt")
    long countDriverOverlaps(
            @Param("driverId") UUID driverId,
            @Param("excludedId") UUID excludedId,
            @Param("statuses") Collection<PlannedShiftStatus> statuses,
            @Param("startsAt") Instant startsAt,
            @Param("endsAt") Instant endsAt);

    /** Même recherche pour le véhicule. */
    @Query("select count(p) from PlannedShiftEntity p where p.vehicleId = :vehicleId and p.id <> :excludedId"
            + " and p.status in :statuses and p.startsAt < :endsAt and p.endsAt > :startsAt")
    long countVehicleOverlaps(
            @Param("vehicleId") UUID vehicleId,
            @Param("excludedId") UUID excludedId,
            @Param("statuses") Collection<PlannedShiftStatus> statuses,
            @Param("startsAt") Instant startsAt,
            @Param("endsAt") Instant endsAt);
}
