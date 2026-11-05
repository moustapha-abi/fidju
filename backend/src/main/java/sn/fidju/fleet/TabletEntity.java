package sn.fidju.fleet;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/**
 * Ligne de la table {@code tablets} (migration V1). Une tablette n'a qu'une colonne de véhicule : elle n'est associée
 * qu'à un véhicule à la fois. L'unicité du véhicule (une tablette par véhicule) est tenue par la base
 * ({@code tablets_vehicle_uk}) et vérifiée d'abord par le service applicatif.
 */
@Entity
@Table(name = "tablets")
class TabletEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "imei", nullable = false, updatable = false, length = 15)
    private String imei;

    @Column(name = "model", nullable = false, length = FleetRules.MODEL_MAX)
    private String model;

    @Column(name = "sim_number", nullable = false, length = FleetRules.SIM_NUMBER_MAX)
    private String simNumber;

    @Column(name = "app_version", length = FleetRules.APP_VERSION_MAX)
    private String appVersion;

    @Column(name = "vehicle_id")
    private UUID vehicleId;

    @Column(name = "associated_at")
    private Instant associatedAt;

    /**
     * Heure de la révocation (V19), posée une seule fois par {@link #revoke} ({@code revokeTablet}), jamais par
     * {@code TabletUpdate}. Toute écriture de la fiche passe par une ligne verrouillée ({@code SELECT ... FOR UPDATE}),
     * donc relue à jour ; la base refuse en plus de l'effacer ou de la réécrire une fois renseignée
     * ({@code tablets_revocation_guard}).
     */
    @Column(name = "revoked_at", insertable = false)
    private Instant revokedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Transient
    private boolean persisted;

    protected TabletEntity() {
        // Pour JPA.
    }

    /** Nouvelle tablette, non associée ; chaque champ suit {@link FleetRules}. */
    static TabletEntity create(UUID id, NewTablet request, Instant createdAt) {
        Objects.requireNonNull(request, "request");
        TabletEntity tablet = new TabletEntity();
        tablet.id = Objects.requireNonNull(id, "id");
        tablet.imei = FleetRules.imei(request.imei());
        tablet.model = FleetRules.model(request.model());
        tablet.simNumber = FleetRules.simNumber(request.simNumber());
        tablet.appVersion = FleetRules.appVersion(request.appVersion());
        tablet.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        return tablet;
    }

    /**
     * Applique les champs présents, après les avoir tous contrôlés.
     *
     * @return noms des champs dont la valeur a changé (pour le journal, jamais les valeurs), dans l'ordre du schéma
     */
    List<String> apply(TabletChanges changes) {
        String newModel = changes.model() == null ? model : FleetRules.model(changes.model());
        String newSim = changes.simNumber() == null ? simNumber : FleetRules.simNumber(changes.simNumber());
        String newAppVersion = changes.appVersion() == null ? appVersion : FleetRules.appVersion(changes.appVersion());
        List<String> changed = new ArrayList<>();
        VehicleEntity.addIfChanged(changed, "model", model, newModel);
        VehicleEntity.addIfChanged(changed, "simNumber", simNumber, newSim);
        VehicleEntity.addIfChanged(changed, "appVersion", appVersion, newAppVersion);
        model = newModel;
        simNumber = newSim;
        appVersion = newAppVersion;
        return List.copyOf(changed);
    }

    /**
     * Associe la tablette au véhicule.
     *
     * @return {@code false} si elle lui était déjà associée (sans effet), {@code true} sinon
     * @throws FleetException {@code TABLET_REVOKED_NOT_ASSIGNABLE} si elle est révoquée, quel que soit le véhicule
     *     (ADR 0041, point 4) ; {@code TABLET_ALREADY_ASSOCIATED} si elle est associée à un autre véhicule
     */
    boolean assignTo(UUID targetVehicleId, Instant at) {
        Objects.requireNonNull(targetVehicleId, "targetVehicleId");
        if (isRevoked()) {
            throw revokedNotAssignable();
        }
        if (targetVehicleId.equals(vehicleId)) {
            return false;
        }
        if (vehicleId != null) {
            throw new FleetException(
                    FleetErrorCode.TABLET_ALREADY_ASSOCIATED,
                    "La tablette est déjà associée à un autre véhicule : la dissocier d'abord.");
        }
        vehicleId = targetVehicleId;
        associatedAt = Objects.requireNonNull(at, "at");
        return true;
    }

    /**
     * Dissocie la tablette de son véhicule.
     *
     * @return {@code false} si elle n'était associée à aucun véhicule (sans effet)
     */
    boolean unassign() {
        if (vehicleId == null) {
            return false;
        }
        vehicleId = null;
        associatedAt = null;
        return true;
    }

    /**
     * Révoque la tablette (ADR 0040, point 9 ; ADR 0041, points 3 et 4) : seule l'heure de révocation change ;
     * l'association au véhicule et les autres champs restent tels quels.
     *
     * @return {@code false} si elle était déjà révoquée (sans effet : la date de la première révocation est gardée)
     */
    boolean revoke(Instant at) {
        Objects.requireNonNull(at, "at");
        if (isRevoked()) {
            return false;
        }
        revokedAt = at;
        return true;
    }

    /** Vrai si la tablette est révoquée. */
    boolean isRevoked() {
        return revokedAt != null;
    }

    /** Refus d'associer une tablette révoquée (ADR 0041, point 4). */
    static FleetException revokedNotAssignable() {
        return new FleetException(
                FleetErrorCode.TABLET_REVOKED_NOT_ASSIGNABLE,
                "La tablette est révoquée : elle ne peut plus être associée à un véhicule.");
    }

    Tablet toView() {
        return new Tablet(id, imei, model, simNumber, appVersion, vehicleId, associatedAt, revokedAt, createdAt);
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

    String imei() {
        return imei;
    }

    UUID vehicleId() {
        return vehicleId;
    }

    Instant associatedAt() {
        return associatedAt;
    }

    Instant revokedAt() {
        return revokedAt;
    }

    Instant createdAt() {
        return createdAt;
    }
}
