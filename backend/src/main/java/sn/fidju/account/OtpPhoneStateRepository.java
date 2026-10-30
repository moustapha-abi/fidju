package sn.fidju.account;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dépôt interne de l'état du code SMS par numéro. */
interface OtpPhoneStateRepository extends JpaRepository<OtpPhoneStateEntity, UUID> {

    /**
     * Crée l'état du numéro (aucun essai, pas de blocage) s'il n'existe pas ; sans effet sinon, même en cas de
     * créations concurrentes ({@code otp_phone_states_phone_number_uk}).
     */
    @Modifying
    @Query(
            value = "INSERT INTO fidju.otp_phone_states (id, phone_number, failed_attempts, locked_until, updated_at)"
                    + " VALUES (:id, :phoneNumber, 0, NULL, :now)"
                    + " ON CONFLICT ON CONSTRAINT otp_phone_states_phone_number_uk DO NOTHING",
            nativeQuery = true)
    int insertIfAbsent(@Param("id") UUID id, @Param("phoneNumber") String phoneNumber, @Param("now") Instant now);

    /**
     * État du numéro, verrouillé jusqu'à la fin de la transaction ({@code SELECT ... FOR UPDATE}) : demandes et
     * vérifications d'un même numéro passent l'une après l'autre.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from OtpPhoneStateEntity s where s.phoneNumber = :phoneNumber")
    Optional<OtpPhoneStateEntity> findByPhoneNumberForUpdate(@Param("phoneNumber") String phoneNumber);

    Optional<OtpPhoneStateEntity> findByPhoneNumber(String phoneNumber);
}
