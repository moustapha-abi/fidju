package sn.fidju.fleet;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Dépôt interne des relevés de kilométrage. Ordre des relevés d'un véhicule : heure de relevé, puis identifiant (UUID v7,
 * croissant avec l'heure d'enregistrement), l'ordre de {@code listOdometerReadings} lu à l'envers.
 */
interface OdometerReadingRepository extends JpaRepository<OdometerReadingEntity, UUID> {

    /** Relevé du véhicule, quel que soit son statut ; vide s'il est inconnu ou d'un autre véhicule. */
    Optional<OdometerReadingEntity> findByIdAndVehicleId(UUID id, UUID vehicleId);

    /** Relevés valides du véhicule, du plus récent au plus ancien : le premier est le dernier relevé valide. */
    @Query("select r from OdometerReadingEntity r"
            + " where r.vehicleId = :vehicleId and r.status = sn.fidju.fleet.OdometerReadingStatus.VALID"
            + " order by r.recordedAt desc, r.id desc")
    List<OdometerReadingEntity> findLatestValid(@Param("vehicleId") UUID vehicleId, Pageable page);

    /** Relevés valides du véhicule qui précèdent la clé (heure, identifiant), du plus proche au plus lointain. */
    @Query("select r from OdometerReadingEntity r"
            + " where r.vehicleId = :vehicleId and r.status = sn.fidju.fleet.OdometerReadingStatus.VALID"
            + " and (r.recordedAt < :at or (r.recordedAt = :at and r.id < :id))"
            + " order by r.recordedAt desc, r.id desc")
    List<OdometerReadingEntity> findValidBefore(
            @Param("vehicleId") UUID vehicleId, @Param("at") Instant at, @Param("id") UUID id, Pageable page);

    /** Relevés valides du véhicule qui suivent la clé (heure, identifiant), du plus proche au plus lointain. */
    @Query("select r from OdometerReadingEntity r"
            + " where r.vehicleId = :vehicleId and r.status = sn.fidju.fleet.OdometerReadingStatus.VALID"
            + " and (r.recordedAt > :at or (r.recordedAt = :at and r.id > :id))"
            + " order by r.recordedAt asc, r.id asc")
    List<OdometerReadingEntity> findValidAfter(
            @Param("vehicleId") UUID vehicleId, @Param("at") Instant at, @Param("id") UUID id, Pageable page);
}
