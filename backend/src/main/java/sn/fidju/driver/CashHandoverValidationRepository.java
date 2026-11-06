package sn.fidju.driver;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Dépôt interne du journal des validations des remises de caisse (table {@code cash_handover_validations}, V24). */
interface CashHandoverValidationRepository extends JpaRepository<CashHandoverValidationEntity, UUID> {}
