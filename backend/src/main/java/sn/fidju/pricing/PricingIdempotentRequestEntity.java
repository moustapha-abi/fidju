package sn.fidju.pricing;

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

/**
 * Ligne de la table {@code pricing_idempotent_requests} (migration V8) : réponse mémorisée d'une requête du module
 * portant un en-tête {@code Idempotency-Key}. Écrite une fois, jamais modifiée.
 */
@Entity
@Table(name = "pricing_idempotent_requests")
class PricingIdempotentRequestEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "caller_id", nullable = false, updatable = false)
    private UUID callerId;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "operation", nullable = false, updatable = false, length = 40)
    private String operation;

    @Column(name = "request_hash", nullable = false, updatable = false)
    private byte[] requestHash;

    @Column(name = "response_status", nullable = false, updatable = false)
    private int responseStatus;

    @Column(name = "response_body", nullable = false, updatable = false)
    private String responseBody;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Transient
    private boolean persisted;

    protected PricingIdempotentRequestEntity() {
        // Pour JPA.
    }

    static PricingIdempotentRequestEntity create(
            UUID id,
            UUID callerId,
            UUID idempotencyKey,
            String operation,
            byte[] requestHash,
            int responseStatus,
            String responseBody,
            Instant createdAt) {
        PricingIdempotentRequestEntity request = new PricingIdempotentRequestEntity();
        request.id = Objects.requireNonNull(id, "id");
        request.callerId = Objects.requireNonNull(callerId, "callerId");
        request.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        request.operation = Objects.requireNonNull(operation, "operation");
        request.requestHash = requestHash.clone();
        request.responseStatus = responseStatus;
        request.responseBody = Objects.requireNonNull(responseBody, "responseBody");
        request.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        return request;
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

    byte[] requestHash() {
        return requestHash.clone();
    }

    int responseStatus() {
        return responseStatus;
    }

    String responseBody() {
        return responseBody;
    }
}
