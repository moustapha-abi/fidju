package sn.fidju.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.AlertRepository.NewOutOfZoneAlert;
import sn.fidju.tracking.PositionRepository.NewPosition;

/**
 * Alerte « sortie de la zone de service pendant un service » ({@link AlertType#OUT_OF_ZONE}, L1-TRK-03, partie 3a).
 * La circulation hors service ({@code OFF_DUTY_MOVEMENT}) n'est pas traitée ici.
 *
 * <p><strong>Règle</strong> : un point en service, mesuré pendant un service, est une <em>sortie</em> quand il est hors
 * de la zone de service et que le point précédent du <strong>même service</strong> (par heure de mesure) était dans la
 * zone. Le contrat ne dit rien du premier point d'un service : sans point précédent dans ce service, un premier point
 * hors zone vaut sortie (question ouverte de l'issue #111). Tant que le véhicule reste hors zone, les points suivants
 * ne sont pas des sorties : pas de doublon par position. Un retour dans la zone puis une nouvelle sortie crée une
 * nouvelle alerte. Les points hors service n'entrent jamais ici (c'est l'autre alerte).
 *
 * <p><strong>Sans zone de service tracée</strong> : aucune alerte, on ne sort pas d'une zone qui n'existe pas. C'est
 * pourquoi la zone est lue par le dépôt interne ({@link ZoneRepository#checkServiceArea}), qui distingue « aucune zone »
 * de « point hors zone », là où {@link ServiceZones#isInServiceArea} répond {@code false} dans les deux cas.
 *
 * <p><strong>Lots renvoyés après une coupure</strong> : les points du lot sont traités dans l'ordre de leur heure de
 * mesure, après leur enregistrement, et le point précédent est lu dans les positions enregistrées du service, pas dans
 * l'ordre d'arrivée. L'alerte porte la position et l'heure de mesure ({@code positionRecordedAt}) du premier point hors
 * zone ; {@code createdAt} reste l'heure du serveur (ADR 0015, point 6). Rejouer un lot ne crée rien de plus : une
 * alerte existe déjà pour (service, heure de sortie), ce que le dépôt vérifie sous le verrou du véhicule. L'état se
 * déduit des positions déjà stockées : aucune colonne ni migration.
 *
 * <p>Aucune fermeture automatique : le contrat ne prévoit pas de {@code RESOLVED} pour ce type
 * ({@code acknowledgeAlert}). L'alerte se traite par l'accusé de réception. Limite connue : un point plus ancien arrivé
 * dans un lot ultérieur, hors zone, devant un point hors zone déjà alerté, crée sa propre alerte ; l'alerte déjà créée
 * n'est pas retirée.
 *
 * <p><strong>Temps réel</strong> : {@code ALERT_RAISED} sur {@code /topic/alerts} ({@link AlertMessages}), envoyé après
 * la validation de la transaction qui enregistre le lot.
 *
 * <p>Journal : identifiants de l'alerte, du véhicule, du service et du chauffeur ; jamais une coordonnée.
 */
@Component
class OutOfZoneAlerts {

    private static final Logger log = LoggerFactory.getLogger(OutOfZoneAlerts.class);

    private final ZoneRepository zones;
    private final PositionRepository positions;
    private final AlertRepository alerts;
    private final AlertMessages messages;
    private final IdGenerator ids;
    private final Clock clock;

    OutOfZoneAlerts(
            ZoneRepository zones,
            PositionRepository positions,
            AlertRepository alerts,
            AlertMessages messages,
            IdGenerator ids,
            Clock clock) {
        this.zones = zones;
        this.positions = positions;
        this.alerts = alerts;
        this.messages = messages;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Examine les points en service d'un lot tout juste enregistré pour le service {@code shift}. Exige la transaction
     * qui enregistre le lot et doit être appelée après l'insertion des positions : le point précédent d'un point du lot
     * est alors lu dans la base, lot compris.
     *
     * @return nombre d'alertes créées
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int detectOnPositions(ShiftPeriod shift, List<NewPosition> accepted) {
        List<NewPosition> ordered = accepted.stream()
                .filter(NewPosition::onDuty)
                .sorted(Comparator.comparing(NewPosition::recordedAt))
                .toList();
        if (ordered.isEmpty()) {
            return 0;
        }
        UUID vehicleId = shift.vehicleId();
        // Verrou avant toute lecture des alertes : deux lots du véhicule qui se croisent passent l'un après l'autre.
        alerts.lockOutOfZone(vehicleId);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        int created = 0;
        for (NewPosition position : ordered) {
            GeoPoint point = new GeoPoint(position.lat(), position.lng());
            ZoneRepository.ServiceAreaCheck check = zones.checkServiceArea(point);
            if (check.serviceZones() == 0) {
                log.debug("Aucune zone de service enregistrée : pas d'alerte de sortie de zone (véhicule {}).",
                        vehicleId);
                return created;
            }
            if (check.covered()) {
                continue;
            }
            Optional<GeoPoint> previous = positions.findPointBefore(
                    vehicleId, shift.shiftId(), shift.startedAt(), position.recordedAt());
            if (!isExit(false, previous.map(before -> zones.checkServiceArea(before).covered()))) {
                continue;
            }
            UUID alertId = ids.newId();
            boolean inserted = alerts.insertOutOfZone(new NewOutOfZoneAlert(
                    alertId, vehicleId, shift.driverId(), shift.shiftId(), point, position.recordedAt(), now));
            if (inserted) {
                created++;
                log.info("Alerte {} « sortie de zone » ouverte : véhicule {}, service {}, chauffeur {}.",
                        alertId, vehicleId, shift.shiftId(), shift.driverId());
                // ALERT_RAISED sur /topic/alerts, envoyé après la validation de la transaction qui enregistre le lot.
                messages.raised(alertId);
            }
        }
        return created;
    }

    /**
     * Vrai si le point est une sortie : hors de la zone alors que le point précédent du service était dans la zone, ou
     * qu'il n'y a pas de point précédent dans ce service.
     *
     * @param inside le point est dans la zone
     * @param previousInside le point précédent du service est dans la zone ; vide s'il n'y en a pas
     */
    static boolean isExit(boolean inside, Optional<Boolean> previousInside) {
        return !inside && previousInside.orElse(true);
    }
}
