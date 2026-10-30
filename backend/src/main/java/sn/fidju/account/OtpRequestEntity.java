package sn.fidju.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Persistable;
import sn.fidju.shared.Language;

/**
 * Ligne de la table {@code otp_requests} (migration V2) : une demande de code. Le code n'y est jamais : seulement son
 * sel et son empreinte ({@link OtpCodes}). Pas de {@code toString} : ni numéro, ni sel, ni empreinte dans un journal.
 */
@Entity
@Table(name = "otp_requests")
class OtpRequestEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "phone_number", nullable = false, updatable = false, length = 13)
    private String phoneNumber;

    @Column(name = "code_salt", nullable = false, updatable = false)
    private byte[] codeSalt;

    @Column(name = "code_hash", nullable = false, updatable = false)
    private byte[] codeHash;

    @Column(name = "language", updatable = false, length = 2)
    private String language;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "superseded_at")
    private Instant supersededAt;

    @Transient
    private boolean persisted;

    protected OtpRequestEntity() {
        // Pour JPA.
    }

    static OtpRequestEntity create(
            UUID id,
            String phoneNumber,
            byte[] codeSalt,
            byte[] codeHash,
            Language language,
            Instant createdAt,
            Instant expiresAt) {
        OtpRequestEntity request = new OtpRequestEntity();
        request.id = Objects.requireNonNull(id, "id");
        request.phoneNumber = Objects.requireNonNull(phoneNumber, "phoneNumber");
        request.codeSalt = Objects.requireNonNull(codeSalt, "codeSalt").clone();
        request.codeHash = Objects.requireNonNull(codeHash, "codeHash").clone();
        request.language = language == null ? null : language.code();
        request.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        request.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        return request;
    }

    /**
     * Vrai si un code peut encore être vérifié pour cette demande : émise pour ce numéro, ni consommée, ni remplacée,
     * et pas expirée ({@code expiresAt} exclu).
     */
    boolean isVerifiableFor(String phone, Instant now) {
        return phoneNumber.equals(phone) && consumedAt == null && supersededAt == null && now.isBefore(expiresAt);
    }

    /** Vrai si {@code candidate} est le code de la demande (temps constant). */
    boolean codeMatches(String candidate) {
        return OtpCodes.matches(codeSalt, codeHash, candidate);
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return !persisted;
    }

    @PostPersist
    @PostLoad
    void markPersisted() {
        persisted = true;
    }

    Instant createdAt() {
        return createdAt;
    }

    Instant expiresAt() {
        return expiresAt;
    }
}
