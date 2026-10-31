package sn.fidju.pricing;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dépôt interne des réponses mémorisées par clé d'idempotence. */
interface PricingIdempotentRequestRepository extends JpaRepository<PricingIdempotentRequestEntity, UUID> {

    @Query("select r from PricingIdempotentRequestEntity r where r.callerId = :callerId and r.idempotencyKey = :key")
    Optional<PricingIdempotentRequestEntity> findByCallerAndKey(
            @Param("callerId") UUID callerId, @Param("key") UUID key);

    /**
     * Verrou consultatif de transaction de PostgreSQL ({@code pg_try_advisory_xact_lock}), libéré à la fin de la
     * transaction ; ne bloque jamais.
     *
     * @return vrai si le verrou est pris, faux s'il est tenu par une autre transaction
     */
    @Query(value = "SELECT pg_try_advisory_xact_lock(:lockKey)", nativeQuery = true)
    boolean tryTransactionLock(@Param("lockKey") long lockKey);
}
