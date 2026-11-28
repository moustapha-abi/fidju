package sn.fidju.driver;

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
 * Ligne de la table {@code cash_handover_validations} (migration V24) : journal de la validation d'une remise de caisse
 * (L1-DRV-02 : qui, quand, montant attendu, montant remis, écart, commentaire). Écrite une fois, dans la transaction de
 * la validation, jamais modifiée ({@code updatable = false} ; {@code afterMigrate.sql} retire {@code UPDATE} à
 * {@code fidju_app}). Le commentaire peut contenir des données personnelles : {@link #toString()} ne le montre pas.
 */
@Entity
@Table(name = "cash_handover_validations")
class CashHandoverValidationEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "cash_handover_id", nullable = false, updatable = false)
    private UUID cashHandoverId;

    @Column(name = "shift_id", nullable = false, updatable = false)
    private UUID shiftId;

    @Column(name = "driver_id", nullable = false, updatable = false)
    private UUID driverId;

    @Column(name = "validated_by_user_id", nullable = false, updatable = false)
    private UUID validatedByUserId;

    @Column(name = "validated_by_role", nullable = false, updatable = false, length = 20)
    private String validatedByRole;

    @Column(name = "validated_at", nullable = false, updatable = false)
    private Instant validatedAt;

    @Column(name = "cash_ride_count", nullable = false, updatable = false)
    private int cashRideCount;

    @Column(name = "expected_amount_xof", nullable = false, updatable = false)
    private long expectedAmountXof;

    @Column(name = "declared_amount_xof", nullable = false, updatable = false)
    private long declaredAmountXof;

    @Column(name = "received_amount_xof", nullable = false, updatable = false)
    private long receivedAmountXof;

    @Column(name = "discrepancy_xof", nullable = false, updatable = false)
    private long discrepancyXof;

    @Column(name = "comment", updatable = false, length = 1000)
    private String comment;

    @Transient
    private boolean persisted;

    protected CashHandoverValidationEntity() {
        // Pour JPA.
    }

    /** Ligne du journal recopiée de la remise qui vient d'être validée. */
    static CashHandoverValidationEntity of(UUID id, CashHandoverEntity handover) {
        if (handover.isPending()) {
            throw new IllegalStateException("Remise de caisse " + handover.getId() + " pas encore validée.");
        }
        CashHandoverValidationEntity entry = new CashHandoverValidationEntity();
        entry.id = Objects.requireNonNull(id, "id");
        entry.cashHandoverId = handover.getId();
        entry.shiftId = handover.shiftId();
        entry.driverId = handover.driverId();
        entry.validatedByUserId = handover.validatedByUserId();
        entry.validatedByRole = handover.validatedByRole();
        entry.validatedAt = handover.validatedAt();
        entry.cashRideCount = handover.cashRideCount();
        entry.expectedAmountXof = handover.expectedAmountXof();
        entry.declaredAmountXof = handover.declaredAmountXof();
        entry.receivedAmountXof = handover.receivedAmountXof();
        entry.discrepancyXof = handover.discrepancyXof();
        entry.comment = handover.comment();
        return entry;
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

    @Override
    public String toString() {
        return "CashHandoverValidationEntity[id=" + id + ", cashHandoverId=" + cashHandoverId
                + ", commentaire masqué]";
    }
}
