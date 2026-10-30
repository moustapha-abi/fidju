package sn.fidju.account;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dépôt interne des demandes de code. */
interface OtpRequestRepository extends JpaRepository<OtpRequestEntity, UUID> {

    /** Demandes du numéro créées strictement après {@code after}, de la plus ancienne à la plus récente. */
    List<OtpRequestEntity> findByPhoneNumberAndCreatedAtAfterOrderByCreatedAtAsc(String phoneNumber, Instant after);

    /** Dernière demande du numéro. */
    Optional<OtpRequestEntity> findFirstByPhoneNumberOrderByCreatedAtDescIdDesc(String phoneNumber);

    /**
     * Remplace la demande active du numéro (au plus une, {@code otp_requests_active_phone_number_uk}).
     *
     * @return nombre de demandes remplacées (0 ou 1)
     */
    @Modifying(flushAutomatically = true)
    @Query("update OtpRequestEntity r set r.supersededAt = :now"
            + " where r.phoneNumber = :phoneNumber and r.consumedAt is null and r.supersededAt is null")
    int supersedeActive(@Param("phoneNumber") String phoneNumber, @Param("now") Instant now);

    /**
     * Consomme la demande si elle est encore active et non expirée, en une seule mise à jour conditionnelle : de deux
     * consommations concurrentes, une seule modifie la ligne.
     *
     * @return 1 si la demande vient d'être consommée, 0 sinon
     */
    @Modifying(flushAutomatically = true)
    @Query("update OtpRequestEntity r set r.consumedAt = :now"
            + " where r.id = :id and r.consumedAt is null and r.supersededAt is null and r.expiresAt > :now")
    int consume(@Param("id") UUID id, @Param("now") Instant now);
}
