package sn.fidju.driver;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Dépôt interne des remises de caisse. La création passe par {@link CashHandoverService#createAtClose} ; la liste, par
 * une requête JPQL construite selon les filtres ({@link CashHandoverService#list}).
 */
interface CashHandoverRepository extends JpaRepository<CashHandoverEntity, UUID> {

    /** Remise du service (au plus une, {@code cash_handovers_shift_uk}). */
    Optional<CashHandoverEntity> findByShiftId(UUID shiftId);
}
