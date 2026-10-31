package sn.fidju.pricing;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dépôt interne des versions du tarif. */
interface FareRepository extends JpaRepository<FareEntity, UUID> {

    /** Version en vigueur : au plus une ({@code fares_current_uk}). */
    @Query("select f from FareEntity f where f.effectiveUntil is null")
    Optional<FareEntity> findCurrent();

    /**
     * Version en vigueur, verrouillée jusqu'à la fin de la transaction (verrou de ligne
     * {@code SELECT ... FOR ... UPDATE}). Vide si une modification concurrente l'a close pendant l'attente du verrou :
     * PostgreSQL réévalue alors la condition sur la ligne modifiée et l'écarte, sans voir la nouvelle version, créée
     * après le début de la requête.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from FareEntity f where f.effectiveUntil is null")
    Optional<FareEntity> findCurrentForUpdate();

    /**
     * Version en vigueur, verrouillée en partage jusqu'à la fin de la transaction ({@code SELECT ... FOR SHARE}) : une
     * modification du tarif ({@link #findCurrentForUpdate()}) attend la fin de la transaction qui contrôle une
     * estimation. Vide si une modification concurrente l'a close pendant l'attente du verrou.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select f from FareEntity f where f.effectiveUntil is null")
    Optional<FareEntity> findCurrentForShare();

    /**
     * Versions situées après la clé ({@code effectiveFrom}, {@code id}) dans l'ordre (date d'effet décroissante,
     * identifiant décroissant) : pagination par clé, sans décalage. Première page : {@link FareCursor#LAST_INSTANT} et
     * {@link FareCursor#MAX_ID}.
     */
    @Query("select f from FareEntity f"
            + " where f.effectiveFrom < :effectiveFrom or (f.effectiveFrom = :effectiveFrom and f.id < :id)"
            + " order by f.effectiveFrom desc, f.id desc")
    List<FareEntity> findPageBefore(
            @Param("effectiveFrom") Instant effectiveFrom, @Param("id") UUID id, Pageable page);
}
