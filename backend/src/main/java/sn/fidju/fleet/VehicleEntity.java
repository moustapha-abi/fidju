package sn.fidju.fleet;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/**
 * Ligne de la table {@code vehicles} (migration V1). {@code odometer_km} porte le dernier relevé valide du véhicule
 * (migration V25, {@link OdometerLedger}).
 */
@Entity
@Table(name = "vehicles")
class VehicleEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "plate_number", nullable = false, length = FleetRules.PLATE_NUMBER_MAX)
    private String plateNumber;

    @Column(name = "fleet_number", length = FleetRules.FLEET_NUMBER_MAX)
    private String fleetNumber;

    @Column(name = "model", nullable = false, length = FleetRules.MODEL_MAX)
    private String model;

    @Column(name = "seat_capacity", nullable = false)
    private int seatCapacity;

    @Column(name = "odometer_km", nullable = false)
    private long odometerKm;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private VehicleStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Identifiant fixé par le cœur avant l'insertion : la ligne est nouvelle tant qu'elle n'a été ni insérée ni lue. */
    @Transient
    private boolean persisted;

    protected VehicleEntity() {
        // Pour JPA.
    }

    /** Nouveau véhicule ; chaque champ suit {@link FleetRules}. Statut {@link VehicleStatus#ACTIVE} s'il est absent. */
    static VehicleEntity create(UUID id, NewVehicle request, Instant createdAt) {
        Objects.requireNonNull(request, "request");
        VehicleEntity vehicle = new VehicleEntity();
        vehicle.id = Objects.requireNonNull(id, "id");
        vehicle.plateNumber = FleetRules.plateNumber(request.plateNumber());
        vehicle.fleetNumber = FleetRules.fleetNumber(request.fleetNumber());
        vehicle.model = FleetRules.model(request.model());
        vehicle.seatCapacity = FleetRules.seatCapacity(request.seatCapacity());
        vehicle.odometerKm = FleetRules.odometerKm(request.odometerKm());
        vehicle.status = request.status() == null ? VehicleStatus.ACTIVE : request.status();
        vehicle.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        return vehicle;
    }

    /**
     * Applique les champs présents, après les avoir tous contrôlés : un champ invalide laisse le véhicule inchangé.
     * Le contrôle d'unicité de l'immatriculation et celui du service ouvert restent au service applicatif.
     *
     * @return noms des champs dont la valeur a changé (pour le journal, sans les valeurs), dans l'ordre du schéma
     */
    List<String> apply(VehicleChanges changes) {
        String newPlate = changes.plateNumber() == null ? plateNumber : FleetRules.plateNumber(changes.plateNumber());
        String newFleetNumber = changes.fleetNumber() == null
                ? fleetNumber
                : FleetRules.fleetNumber(changes.fleetNumber().orElse(null));
        String newModel = changes.model() == null ? model : FleetRules.model(changes.model());
        int newSeatCapacity =
                changes.seatCapacity() == null ? seatCapacity : FleetRules.seatCapacity(changes.seatCapacity());
        VehicleStatus newStatus = changes.status() == null ? status : changes.status();

        List<String> changed = new ArrayList<>();
        addIfChanged(changed, "plateNumber", plateNumber, newPlate);
        addIfChanged(changed, "fleetNumber", fleetNumber, newFleetNumber);
        addIfChanged(changed, "model", model, newModel);
        addIfChanged(changed, "seatCapacity", seatCapacity, newSeatCapacity);
        addIfChanged(changed, "status", status, newStatus);

        plateNumber = newPlate;
        fleetNumber = newFleetNumber;
        model = newModel;
        seatCapacity = newSeatCapacity;
        status = newStatus;
        return List.copyOf(changed);
    }

    static void addIfChanged(List<String> changed, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            changed.add(field);
        }
    }

    /** Vrai si le passage de {@code current} à {@code target} met le véhicule hors d'usage (refusé en service). */
    static boolean takesOutOfService(VehicleStatus current, VehicleStatus target) {
        return target != null && target != current && target != VehicleStatus.ACTIVE;
    }

    /** Vrai si {@code otherPlate} désigne une autre immatriculation que celle du véhicule, sans tenir compte de la casse. */
    boolean isOtherPlate(String otherPlate) {
        return !plateNumber.equalsIgnoreCase(otherPlate);
    }

    /** Date de création du véhicule, aussi celle de son relevé initial : aucun relevé ni entretien ne la précède. */
    Instant createdAt() {
        return createdAt;
    }

    Vehicle toView(UUID tabletId) {
        return new Vehicle(id, plateNumber, fleetNumber, model, seatCapacity, odometerKm, status, tabletId, createdAt);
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

    String plateNumber() {
        return plateNumber;
    }

    VehicleStatus status() {
        return status;
    }

    /** Dernier kilométrage connu ({@code Vehicle.odometerKm}). */
    long odometerKm() {
        return odometerKm;
    }

    /**
     * Nouveau dernier kilométrage connu : valeur du dernier relevé valide du véhicule, recalculée par
     * {@link OdometerLedger#refreshVehicleOdometer} après chaque écriture d'un relevé. Elle ne baisse que par une
     * correction ({@code correctOdometerReading}), seule opération qui peut abaisser le kilométrage d'un véhicule.
     */
    void odometerReadingsChanged(long lastValidKm) {
        odometerKm = FleetRules.odometerKm(lastValidKm);
    }
}
