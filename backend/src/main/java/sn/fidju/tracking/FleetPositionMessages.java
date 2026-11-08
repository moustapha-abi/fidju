package sn.fidju.tracking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.driver.DriverAvailability;
import sn.fidju.driver.VehicleDuty;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.Vehicle;
import sn.fidju.shared.RealtimePublisher;
import sn.fidju.tracking.PositionRepository.LatestPosition;
import sn.fidju.tracking.VehicleLiveStatus.LiveAvailability;
import sn.fidju.tracking.VehicleLiveStatus.PositionView;

/**
 * Messages temps réel du module Suivi ({@code docs/conception/evenements-modules.md}, section 4 et règle 8), publiés par
 * le module lui-même à partir de son propre état, par le composant partagé {@link RealtimePublisher}.
 *
 * <p>Réalisé : {@code VEHICLE_POSITION} sur {@code /topic/fleet/positions} ({@code docs/api/websocket.md}, section
 * 3.1 ; L1-TRK-01), pour la carte « Flotte en direct » du back-office. À chaque lot de positions reçu d'une tablette, un
 * message pour le véhicule du lot, avec son point <strong>en service</strong> le plus récent, seulement s'il est plus
 * récent que la dernière position en service connue avant le lot ({@link #livePosition}). Un point ancien renvoyé après
 * une coupure est stocké mais pas diffusé ; une position hors service n'est jamais diffusée (ADR 0011).
 *
 * <p>Le contenu est figé dans la transaction qui enregistre le lot, puis envoyé après sa validation ; rien n'est envoyé
 * si elle est annulée. Ce n'est pas un événement entre modules : aucune position n'entre au registre de publications
 * (règle 5 du même document).
 *
 * <p><strong>Même vue que {@code listLatestVehiclePositions}</strong> : disponibilité, service ouvert et course en cours
 * suivent la règle de {@link LiveStatusService#status} (service ouvert du véhicule lu par {@link DriverAvailability},
 * jamais le service du lot : après une coupure, un point du service fermé reste en service mais le véhicule est
 * {@code OFF_DUTY}) ; la position est celle que la route renverrait en {@code lastPosition} à cet instant, avec la même
 * heure de réception. Seuls les véhicules de la liste ({@link LiveStatusService#LISTED_STATUSES}) sont diffusés : un
 * véhicule {@code RETIRED} n'est pas sur la carte. Minimisation : identifiants seulement, ni nom du chauffeur ni
 * immatriculation, conformément au message du contrat.
 *
 * <p>Rien n'est journalisé ici : ni coordonnée, ni heure de mesure.
 */
@Component
class FleetPositionMessages {

    /** Positions de la flotte pour le back-office. */
    static final String FLEET_POSITIONS = "/topic/fleet/positions";

    static final String VEHICLE_POSITION = "VEHICLE_POSITION";

    private final RealtimePublisher publisher;
    private final FleetService fleet;
    private final DriverAvailability duties;

    FleetPositionMessages(RealtimePublisher publisher, FleetService fleet, DriverAvailability duties) {
        this.publisher = publisher;
        this.fleet = fleet;
        this.duties = duties;
    }

    /**
     * Point à diffuser après l'enregistrement d'un lot : la dernière position en service du véhicule lue après
     * l'enregistrement ({@code after}), si elle vient de ce lot (même heure de mesure que son point en service le plus
     * récent, {@code newestOfBatch}) et si elle est strictement plus récente que la dernière position en service lue
     * avant l'enregistrement ({@code before}). Sinon {@code null} : lot sans point en service, lot plus ancien que la
     * position connue (renvoi après coupure), point le plus récent déjà reçu (doublon), ou position plus récente
     * apportée entre-temps par un autre lot.
     *
     * @param before dernière position en service avant l'enregistrement, {@code null} si le véhicule n'en avait pas
     * @param after dernière position en service après l'enregistrement, {@code null} si le véhicule n'en a pas
     * @param newestOfBatch heure de mesure du point en service le plus récent du lot, {@code null} s'il n'en a pas
     */
    static LatestPosition livePosition(LatestPosition before, LatestPosition after, Instant newestOfBatch) {
        if (after == null || newestOfBatch == null || !after.recordedAt().equals(newestOfBatch)) {
            return null;
        }
        if (before != null && !after.recordedAt().isAfter(before.recordedAt())) {
            return null;
        }
        return after;
    }

    /**
     * {@code VEHICLE_POSITION} du véhicule {@code vehicleId} à la position {@code position}, dernière position en
     * service du véhicule. À appeler dans la transaction qui enregistre le lot, après l'écriture des positions.
     */
    void vehiclePosition(UUID vehicleId, LatestPosition position) {
        // Le véhicule existe toujours : clé étrangère des positions, et la flotte ne supprime aucun véhicule.
        Vehicle vehicle = fleet.getVehicle(vehicleId);
        if (!LiveStatusService.LISTED_STATUSES.contains(vehicle.status())) {
            return;
        }
        VehicleDuty duty = duties.dutyOfVehicles(List.of(vehicleId)).get(vehicleId);
        publisher.publishAfterCommit(FLEET_POSITIONS, VEHICLE_POSITION, VehiclePositionData.of(vehicle, duty, position));
    }

    /**
     * Contenu ({@code data}) de {@code VEHICLE_POSITION} ({@code websocket.md}, section 3.1). {@code driverId},
     * {@code shiftId} et {@code currentRideId} sont {@code null} sans service ouvert sur le véhicule
     * ({@code availability} {@code OFF_DUTY}), comme dans {@code VehicleLiveStatus} ; {@code fleetNumber} est
     * {@code null} s'il n'est pas fixé.
     *
     * <p>Position d'un tricycle conduit par un salarié : {@link #toString()} ne montre ni les coordonnées, ni la vitesse,
     * ni le cap.
     */
    record VehiclePositionData(
            UUID vehicleId,
            String fleetNumber,
            UUID driverId,
            UUID shiftId,
            LiveAvailability availability,
            UUID currentRideId,
            PositionView position,
            Instant receivedAt) {

        /** Même règle que la vue « Flotte en direct » ({@link LiveStatusService#status}). */
        static VehiclePositionData of(Vehicle vehicle, VehicleDuty duty, LatestPosition position) {
            VehicleLiveStatus status = LiveStatusService.status(vehicle, duty, null, position, false);
            return new VehiclePositionData(
                    status.vehicle().id(),
                    status.vehicle().fleetNumber(),
                    duty == null ? null : duty.driverId(),
                    status.shiftId(),
                    status.availability(),
                    status.currentRideId(),
                    status.lastPosition(),
                    status.receivedAt());
        }

        /** Ni coordonnée, ni vitesse, ni cap dans un journal. */
        @Override
        public String toString() {
            return "VehiclePositionData[vehicleId=" + vehicleId + ", shiftId=" + shiftId + ", availability="
                    + availability + ", currentRideId=" + currentRideId + ", receivedAt=" + receivedAt
                    + ", coordonnées masquées]";
        }
    }
}
