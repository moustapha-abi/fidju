package sn.fidju.driver;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.driver.ShiftCollections.CashCollection;

/**
 * Ligne de la table {@code cash_handovers} (migration V23) : remise de caisse d'un service, créée par le système à la
 * fermeture du service (ADR 0012), une par service ({@code cash_handovers_shift_uk}).
 *
 * <p>Identifiant, service, chauffeur et heure de création ne se modifient jamais ({@code updatable = false}, et
 * {@code afterMigrate.sql} ne donne à {@code fidju_app} le droit {@code UPDATE} que sur les autres colonnes). Le
 * commentaire du gestionnaire est un texte libre qui peut contenir des données personnelles : {@link #toString()} ne le
 * montre pas.
 */
@Entity
@Table(name = "cash_handovers")
class CashHandoverEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "shift_id", nullable = false, updatable = false)
    private UUID shiftId;

    @Column(name = "driver_id", nullable = false, updatable = false)
    private UUID driverId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private CashHandoverStatus status;

    @Column(name = "cash_ride_count", nullable = false)
    private int cashRideCount;

    @Column(name = "expected_amount_xof", nullable = false)
    private long expectedAmountXof;

    @Column(name = "declared_amount_xof", nullable = false)
    private long declaredAmountXof;

    @Column(name = "received_amount_xof")
    private Long receivedAmountXof;

    @Column(name = "discrepancy_xof")
    private Long discrepancyXof;

    @Column(name = "comment", length = 1000)
    private String comment;

    @Column(name = "validated_by_user_id")
    private UUID validatedByUserId;

    @Column(name = "validated_by_role", length = 20)
    private String validatedByRole;

    @Column(name = "validated_at")
    private Instant validatedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CashHandoverEntity() {
        // Pour JPA.
    }

    /**
     * Remise créée à la fermeture du service, à valider : montant attendu, nombre de courses et montant déclaré repris
     * des encaissements en espèces du service ; ni montant remis, ni écart, ni valideur.
     *
     * @param createdAt heure de réception de la fermeture par le serveur
     */
    static CashHandoverEntity pending(UUID id, UUID shiftId, UUID driverId, CashCollection cash, Instant createdAt) {
        Objects.requireNonNull(cash, "cash");
        CashHandoverEntity handover = new CashHandoverEntity();
        handover.id = Objects.requireNonNull(id, "id");
        handover.shiftId = Objects.requireNonNull(shiftId, "shiftId");
        handover.driverId = Objects.requireNonNull(driverId, "driverId");
        handover.status = CashHandoverStatus.PENDING_VALIDATION;
        handover.cashRideCount = cash.cashRideCount();
        handover.expectedAmountXof = cash.expectedAmountXof();
        handover.declaredAmountXof = cash.declaredAmountXof();
        handover.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        return handover;
    }

    /**
     * Recalcul d'une remise à valider après un encaissement en espèces arrivé après la fermeture du service (ADR 0012) :
     * nombre de courses, montant attendu et montant déclaré repris des encaissements en espèces du service.
     *
     * @throws IllegalStateException si la remise est validée
     */
    void recalculate(CashCollection cash) {
        Objects.requireNonNull(cash, "cash");
        requirePending();
        cashRideCount = cash.cashRideCount();
        expectedAmountXof = cash.expectedAmountXof();
        declaredAmountXof = cash.declaredAmountXof();
    }

    /**
     * Validation par le gestionnaire : montant remis, écart calculé (remis moins attendu), commentaire, valideur et heure
     * de validation. Les règles du contrat (écart non nul avec commentaire) sont contrôlées par l'appelant avant ; la base
     * les tient aussi ({@code cash_handovers_comment_required_ck}).
     *
     * @throws IllegalStateException si la remise est déjà validée
     */
    void validate(long receivedAmountXof, String comment, UUID validatorId, String validatorRole, Instant validatedAt) {
        requirePending();
        this.receivedAmountXof = receivedAmountXof;
        this.discrepancyXof = CashHandoverRules.discrepancy(receivedAmountXof, expectedAmountXof);
        this.comment = comment;
        this.validatedByUserId = Objects.requireNonNull(validatorId, "validatorId");
        this.validatedByRole = Objects.requireNonNull(validatorRole, "validatorRole");
        this.validatedAt = Objects.requireNonNull(validatedAt, "validatedAt");
        this.status = CashHandoverStatus.VALIDATED;
    }

    boolean isPending() {
        return status == CashHandoverStatus.PENDING_VALIDATION;
    }

    private void requirePending() {
        if (!isPending()) {
            throw new IllegalStateException("Remise de caisse " + id + " déjà validée.");
        }
    }

    UUID getId() {
        return id;
    }

    UUID shiftId() {
        return shiftId;
    }

    UUID driverId() {
        return driverId;
    }

    CashHandoverStatus status() {
        return status;
    }

    int cashRideCount() {
        return cashRideCount;
    }

    long expectedAmountXof() {
        return expectedAmountXof;
    }

    long declaredAmountXof() {
        return declaredAmountXof;
    }

    Long receivedAmountXof() {
        return receivedAmountXof;
    }

    Long discrepancyXof() {
        return discrepancyXof;
    }

    String comment() {
        return comment;
    }

    UUID validatedByUserId() {
        return validatedByUserId;
    }

    String validatedByRole() {
        return validatedByRole;
    }

    Instant validatedAt() {
        return validatedAt;
    }

    Instant createdAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "CashHandoverEntity[id=" + id + ", shiftId=" + shiftId + ", status=" + status + ", commentaire masqué]";
    }
}
