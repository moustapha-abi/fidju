package sn.fidju.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Ligne de la table {@code otp_phone_states} (migration V4) : essais erronés et blocage d'un numéro. Créée par
 * {@link OtpPhoneStateRepository#insertIfAbsent} à la première demande de code du numéro, puis lue verrouillée.
 * Pas de {@code toString} : pas de numéro dans un journal.
 */
@Entity
@Table(name = "otp_phone_states")
class OtpPhoneStateEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "phone_number", nullable = false, updatable = false, length = 13)
    private String phoneNumber;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OtpPhoneStateEntity() {
        // Pour JPA.
    }

    /** Fin de blocage atteinte : blocage levé et compteur remis à zéro (ADR 0031). */
    void releaseExpiredLock(Instant now) {
        if (lockedUntil != null && !now.isBefore(lockedUntil)) {
            lockedUntil = null;
            failedAttempts = 0;
            updatedAt = now;
        }
    }

    /** Temps restant du blocage en cours, vide si le numéro n'est pas bloqué. */
    Optional<Duration> remainingLock(Instant now) {
        if (lockedUntil != null && now.isBefore(lockedUntil)) {
            return Optional.of(Duration.between(now, lockedUntil));
        }
        return Optional.empty();
    }

    /**
     * Compte un essai erroné ; au {@code maxFailedAttempts}-ième, bloque le numéro pour {@code lockDuration} (durée
     * fixe, jamais progressive).
     *
     * @return vrai si cet essai bloque le numéro
     */
    boolean recordFailure(Instant now, int maxFailedAttempts, Duration lockDuration) {
        failedAttempts++;
        updatedAt = now;
        if (failedAttempts >= maxFailedAttempts) {
            lockedUntil = now.plus(lockDuration);
            return true;
        }
        return false;
    }

    /** Vérification réussie : compteur remis à zéro. */
    void recordSuccess(Instant now) {
        failedAttempts = 0;
        lockedUntil = null;
        updatedAt = now;
    }

    int failedAttempts() {
        return failedAttempts;
    }

    Instant lockedUntil() {
        return lockedUntil;
    }
}
