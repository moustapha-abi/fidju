package sn.fidju.pricing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
 * Ligne de la table {@code fares} (migration V3) : une version du tarif. La version en vigueur n'a pas de fin de
 * validité ; la base n'en admet qu'une ({@code fares_current_uk}).
 *
 * <p>Seule la fin de validité est modifiable ({@code updatable = false} partout ailleurs) : le rôle d'exécution n'a le
 * droit {@code UPDATE} que sur la colonne {@code effective_until}, et le déclencheur {@code fares_history_guard} refuse
 * toute autre écriture après l'insertion (constat C78). Une mise à jour d'Hibernate n'écrit donc que cette colonne.
 */
@Entity
@Table(name = "fares")
class FareEntity implements Persistable<UUID> {

    /** Devise de tous les montants ({@code Fare.currency} du contrat). */
    static final String CURRENCY = "XOF";

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "price_xof", nullable = false, updatable = false)
    private long priceXof;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currency;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private Instant effectiveFrom;

    @Column(name = "effective_until")
    private Instant effectiveUntil;

    @Column(name = "created_by_user_id", updatable = false)
    private UUID createdByUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "created_by_role", nullable = false, updatable = false, length = 20)
    private FareAuthorRole createdByRole;

    @Transient
    private boolean persisted;

    protected FareEntity() {
        // Pour JPA.
    }

    /**
     * Nouvelle version en vigueur, fixée par l'administrateur {@code userId}, obligatoire (constat C79, contrainte
     * {@code fares_admin_author_ck}).
     */
    static FareEntity create(UUID id, long priceXof, Instant effectiveFrom, UUID userId) {
        FareEntity fare = new FareEntity();
        fare.id = Objects.requireNonNull(id, "id");
        fare.priceXof = FareRules.priceXof(priceXof);
        fare.currency = CURRENCY;
        fare.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        fare.createdByUserId = Objects.requireNonNull(userId, "userId");
        fare.createdByRole = FareAuthorRole.ADMIN;
        return fare;
    }

    /**
     * Date d'effet de la version qui suivra celle-ci : l'heure courante, ou une milliseconde après la date d'effet de
     * celle-ci si l'horloge ne l'a pas encore dépassée (deux modifications dans la même milliseconde, horloge
     * recalée). Les dates d'effet restent strictement croissantes ({@code fares_validity_ck}).
     */
    Instant nextEffectiveFrom(Instant now) {
        Instant earliest = effectiveFrom.plusMillis(1);
        return now.isBefore(earliest) ? earliest : now;
    }

    /** Clôt la version en vigueur à la date d'effet de la suivante, strictement après sa propre date d'effet. */
    void closeAt(Instant until) {
        if (effectiveUntil != null) {
            throw new IllegalStateException("Version du tarif déjà close.");
        }
        if (!until.isAfter(effectiveFrom)) {
            throw new IllegalArgumentException("Fin de validité qui ne suit pas la date d'effet.");
        }
        effectiveUntil = until;
    }

    CurrentFare toCurrentFare() {
        return new CurrentFare(id, priceXof);
    }

    FareRecord toRecord() {
        return new FareRecord(
                id,
                priceXof,
                currency,
                effectiveFrom,
                effectiveUntil,
                new FareRecord.Author(createdByUserId, createdByRole.name(), null));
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

    long priceXof() {
        return priceXof;
    }

    Instant effectiveFrom() {
        return effectiveFrom;
    }

    Instant effectiveUntil() {
        return effectiveUntil;
    }
}
