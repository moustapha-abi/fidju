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
 * Dépôt interne des relevés de kilométrage. Ordre des relevés d'un véhicule : heure de relevé, puis clé d'ordre (UUID v7
 * du relevé, croissant avec l'heure d'enregistrement ; celle du relevé corrigé pour un remplacement), puis identifiant,
 * l'ordre de {@code listOdometerReadings} lu à l'envers. Un remplacement prend ainsi la place du relevé qu'il corrige,
 * même parmi des relevés de la même heure ; au plus un relevé valide par place.
 */
interface OdometerReadingRepository extends JpaRepository<OdometerReadingEntity, UUID> {

    /** Relevé du véhicule, quel que soit son statut ; vide s'il est inconnu ou d'un autre véhicule. */
    Optional<OdometerReadingEntity> findByIdAndVehicleId(UUID id, UUID vehicleId);

    /** Relevés valides du véhicule, du plus récent au plus ancien : le premier est le dernier relevé valide. */
    @Query("select r from OdometerReadingEntity r"
            + " where r.vehicleId = :vehicleId and r.status = sn.fidju.fleet.OdometerReadingStatus.VALID"
            + " order by r.recordedAt desc, r.orderKey desc, r.id desc")
    List<OdometerReadingEntity> findLatestValid(@Param("vehicleId") UUID vehicleId, Pageable page);

    /**
     * Relevés valides du véhicule placés avant la place (heure, clé d'ordre), du plus proche au plus lointain. Les
     * relevés de la même place (le relevé visé et ses remplacements) sont exclus.
     */
    @Query("select r from OdometerReadingEntity r"
            + " where r.vehicleId = :vehicleId and r.status = sn.fidju.fleet.OdometerReadingStatus.VALID"
            + " and (r.recordedAt < :at or (r.recordedAt = :at and r.orderKey < :orderKey))"
            + " order by r.recordedAt desc, r.orderKey desc, r.id desc")
    List<OdometerReadingEntity> findValidBefore(
            @Param("vehicleId") UUID vehicleId,
            @Param("at") Instant at,
            @Param("orderKey") UUID orderKey,
            Pageable page);

    /**
     * Relevés valides du véhicule placés après la place (heure, clé d'ordre), du plus proche au plus lointain. Les
     * relevés de la même place (le relevé visé et ses remplacements) sont exclus.
     */
    @Query("select r from OdometerReadingEntity r"
            + " where r.vehicleId = :vehicleId and r.status = sn.fidju.fleet.OdometerReadingStatus.VALID"
            + " and (r.recordedAt > :at or (r.recordedAt = :at and r.orderKey > :orderKey))"
            + " order by r.recordedAt asc, r.orderKey asc, r.id asc")
    List<OdometerReadingEntity> findValidAfter(
            @Param("vehicleId") UUID vehicleId,
            @Param("at") Instant at,
            @Param("orderKey") UUID orderKey,
            Pageable page);
}
