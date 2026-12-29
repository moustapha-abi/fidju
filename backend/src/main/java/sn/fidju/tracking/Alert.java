package sn.fidju.tracking;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import sn.fidju.shared.GeoPoint;
import sn.fidju.tracking.VehicleLiveStatus.DriverView;
import sn.fidju.tracking.VehicleLiveStatus.VehicleView;

/**
 * Schéma {@code Alert} du contrat, pour {@code listAlerts}, {@code getAlert} et {@code acknowledgeAlert} (L1-TRK-02).
 * Seuls les champs
 * des alertes produites aujourd'hui sont écrits ({@code TABLET_SILENT} ; {@code MAINTENANCE_DUE} avec
 * {@code maintenancePlanId}, {@code dueOdometerKm} et {@code dueDate}, L1-FLT-02, partie 6a, et
 * {@code maintenancePlanLabel}, contrat 3.6.0 ; {@code SAFETY} avec {@code raisedBy} et {@code passenger},
 * L1-SAF-01, partie 1 ; {@code HELD_DRIVER_ACTIONS} avec {@code tabletId}, {@code heldActions}, {@code heldSince},
 * {@code heldExpiresAt} et {@code expiredActions}, L1-DRV-01 ; {@code HELD_SAFETY_ALERT} avec {@code heldActions},
 * {@code heldSince}, {@code heldExpiresAt}, {@code heldSafetyOutcome} et {@code safetyAlertId}, ADR 0093 ;
 * {@code DRIVER_LICENSE_EXPIRING} avec {@code driverDocumentId} et {@code dueDate}, L1-DRV-03).
 *
 * <p>Données personnelles et positions : {@link #toString()} ne montre ni le nom du chauffeur, ni une coordonnée, ni le
 * commentaire de l'accusé de réception, ni le nom du passager ; ni la nature de l'entretien, valeur saisie.
 *
 * @param vehicle schéma {@code VehicleSummary}, {@code null} si l'alerte ne porte pas de véhicule
 * @param driver schéma {@code DriverSummary} (vue du back-office : identifiant, prénom, nom), {@code null} si l'alerte ne
 *     porte pas de chauffeur ou s'il est inconnu de l'annuaire des comptes
 * @param position pour une tablette silencieuse, dernière position du service en cours, {@code null} s'il n'en a encore
 *     aucune (jamais celle d'un service précédent) ; {@link GeoPoint#toString()} la masque
 * @param acknowledgedBy auteur de l'accusé de réception ({@code acknowledgeAlert}) : identifiant du compte et rôle qui
 *     l'y autorise, {@code null} tant qu'il n'y en a pas
 * @param acknowledgementComment commentaire facultatif de l'accusé de réception, texte libre jamais journalisé
 * @param escalatedBySmsAt heure d'envoi du SMS d'escalade (heure du serveur, UTC), pour une alerte {@code SAFETY}
 *     non accusée à temps ; {@code null} tant qu'il n'est pas parti et pour les autres types (L1-SAF-01, partie 2b-2b)
 * @param maintenancePlanId plan d'entretien concerné, pour une alerte {@code MAINTENANCE_DUE}
 * @param maintenancePlanLabel nature de l'entretien dû (libellé actuel du plan {@code maintenancePlanId}, lu au moment
 *     de la réponse, jamais recopié dans l'alerte ; contrat 3.6.0), pour une alerte {@code MAINTENANCE_DUE} ;
 *     {@code null} pour les autres types
 * @param dueOdometerKm échéance par kilométrage du plan à l'ouverture d'une alerte {@code MAINTENANCE_DUE}
 * @param dueDate échéance par date du plan à l'ouverture d'une alerte {@code MAINTENANCE_DUE}, ou date d'expiration du
 *     permis d'une alerte {@code DRIVER_LICENSE_EXPIRING}
 * @param driverDocumentId permis concerné d'une alerte {@code DRIVER_LICENSE_EXPIRING}, {@code null} sinon
 * @param raisedBy auteur du déclenchement d'une alerte {@code SAFETY} : identifiant du compte et rôle ({@code PASSENGER}
 *     ou {@code DRIVER}), sans nom ; {@code null} pour les autres types
 * @param passenger passager de la course d'une alerte {@code SAFETY}, limité au minimum (#59, constat C25) :
 *     identifiant du compte et nom d'affichage (prénom seulement), jamais de nom de famille ni de numéro ; {@code null}
 *     pour les autres types
 * @param heldSafetyOutcome issue d'une alerte {@code HELD_SAFETY_ALERT}, {@code null} tant qu'elle est inconnue et pour
 *     les autres types
 * @param safetyAlertId alerte {@code SAFETY} réelle d'une issue {@code SAFETY_ALERT_RECEIVED}, {@code null} sinon
 */
record Alert(
        UUID id,
        AlertType type,
        AlertStatus status,
        VehicleView vehicle,
        DriverView driver,
        UUID rideId,
        UUID shiftId,
        GeoPoint position,
        Instant positionRecordedAt,
        Instant createdAt,
        Instant acknowledgedAt,
        ActorView acknowledgedBy,
        String acknowledgementComment,
        Instant resolvedAt,
        Instant escalatedBySmsAt,
        UUID maintenancePlanId,
        String maintenancePlanLabel,
        Long dueOdometerKm,
        LocalDate dueDate,
        ActorView raisedBy,
        PassengerView passenger,
        UUID tabletId,
        List<HeldDriverActionCounts.Item> heldActions,
        Instant heldSince,
        Instant heldExpiresAt,
        List<HeldDriverActionCounts.Item> expiredActions,
        HeldSafetyAlertOutcome heldSafetyOutcome,
        UUID safetyAlertId,
        UUID driverDocumentId) {

    /** Alerte sans téléphone : les champs des actions et alertes gardées valent {@code null}. */
    Alert(
            UUID id,
            AlertType type,
            AlertStatus status,
            VehicleView vehicle,
            DriverView driver,
            UUID rideId,
            UUID shiftId,
            GeoPoint position,
            Instant positionRecordedAt,
            Instant createdAt,
            Instant acknowledgedAt,
            ActorView acknowledgedBy,
            String acknowledgementComment,
            Instant resolvedAt,
            Instant escalatedBySmsAt,
            UUID maintenancePlanId,
            String maintenancePlanLabel,
            Long dueOdometerKm,
            LocalDate dueDate,
            ActorView raisedBy,
            PassengerView passenger) {
        this(id, type, status, vehicle, driver, rideId, shiftId, position, positionRecordedAt, createdAt,
                acknowledgedAt, acknowledgedBy, acknowledgementComment, resolvedAt, escalatedBySmsAt,
                maintenancePlanId, maintenancePlanLabel, dueOdometerKm, dueDate, raisedBy, passenger,
                null, null, null, null, null, null, null, null);
    }

    Alert {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    @Override
    public String toString() {
        return "Alert[id=" + id + ", type=" + type + ", status=" + status + ", vehicleId="
                + (vehicle == null ? null : vehicle.id()) + ", shiftId=" + shiftId + ", createdAt=" + createdAt
                + ", chauffeur, coordonnées et commentaire masqués]";
    }

    /**
     * Schéma {@code Actor} : auteur d'une action. {@code displayName} vaut toujours {@code null}, comme dans les autres
     * modules : le nom de l'auteur n'est pas recopié.
     */
    record ActorView(UUID userId, String role, String displayName) {}

    /**
     * Schéma {@code PassengerSummary} limité aux champs que porte une alerte : identifiant du compte (nul sans compte
     * passager) et nom d'affichage (nul sans compte, ou compte inconnu de l'annuaire). Le numéro n'est pas rendu : le
     * back-office le lit dans la course ({@code getRide}). {@link #toString()} ne montre pas le nom.
     */
    record PassengerView(UUID id, String displayName) {

        @Override
        public String toString() {
            return "PassengerView[id=" + id + ", nom masqué]";
        }
    }

    /** Schéma {@code AlertPage} du contrat. */
    record Page(List<Alert> items, String nextCursor) {

        Page {
            items = List.copyOf(items);
        }
    }
}
