package sn.fidju.driver;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Dépôt interne des remises de caisse. La création passe par {@link CashHandoverService#createAtClose} ; la liste, par
 * une requête JPQL construite selon les filtres ({@link CashHandoverService#list}).
 */
interface CashHandoverRepository extends JpaRepository<CashHandoverEntity, UUID> {

    /** Remise du service (au plus une, {@code cash_handovers_shift_uk}). */
    Optional<CashHandoverEntity> findByShiftId(UUID shiftId);

    /**
     * Remise verrouillée jusqu'à la fin de la transaction ({@code SELECT ... FOR UPDATE}) : validation et recalcul à
     * l'encaissement en série. Relue après l'attente du verrou : une validation concurrente est vue.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from CashHandoverEntity h where h.id = :id")
    Optional<CashHandoverEntity> findByIdForUpdate(@Param("id") UUID id);

    /** Remise du service, verrouillée comme {@link #findByIdForUpdate}. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from CashHandoverEntity h where h.shiftId = :shiftId")
    Optional<CashHandoverEntity> findByShiftIdForUpdate(@Param("shiftId") UUID shiftId);
}
