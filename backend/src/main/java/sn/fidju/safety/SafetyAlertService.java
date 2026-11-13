package sn.fidju.safety;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.Role;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.tracking.AlertRegistry;
import sn.fidju.tracking.AlertRegistry.OpenedSafetyAlert;
import sn.fidju.tracking.AlertRegistry.SafetyAlertOpening;

/**
 * Déclenchement d'une alerte de sécurité, {@code triggerSafetyAlert} (L1-SAF-01, partie 1, issue #291).
 *
 * <p>Le module lit la course par l'API publique du module Courses ({@link RideQueries#findParties}) et crée l'alerte
 * par celle du module Suivi ({@link AlertRegistry#openSafetyAlert}), qui tient le registre de toutes les alertes, la
 * publie sur {@code /topic/alerts} ({@code ALERT_RAISED}) et la sert à {@code listAlerts} et {@code getAlert} selon les
 * rôles. Contrôles, dans cet ordre :
 *
 * <ol>
 *   <li>course inconnue, ou dont l'appelant n'est ni le chauffeur attribué (depuis la tablette du véhicule de la
 *       course) ni le passager ({@link SafetyRules#raisingRole}) : {@code 404 RESOURCE_NOT_FOUND}, la même réponse dans
 *       les deux cas, pour ne pas révéler l'existence d'une course ;
 *   <li>course hors {@code ACCEPTEE}, {@code SUR_PLACE} et {@code EN_COURSE} (ADR 0024 ; {@code RideStatus#isActive}) :
 *       {@code 409 RIDE_NOT_ACTIVE}.
 * </ol>
 *
 * <p>Ne fait rien en cas de refus : aucune écriture n'a lieu avant le dernier contrôle, d'où {@code noRollbackFor},
 * pour que le refus, mémorisé avec la clé d'idempotence dans la même transaction, ne l'annule pas. La course est lue
 * sans verrou : une transition de la course concurrente (fin de course, annulation) peut passer entre la lecture et
 * l'écriture ; l'alerte est alors créée sur une course que le serveur vient de clore, ce qui est sans danger pour la
 * personne et laisse à l'opérateur le soin de la constater.
 *
 * <p>Aucune position, aucun nom, aucun numéro dans les journaux : la course, l'alerte, le compte de l'auteur et son rôle
 * seulement. L'escalade par SMS (délai d'accusé de réception, destinataires, compte rendu) n'existe pas encore : elle
 * viendra avec la partie 2 de la story.
 */
@Service
class SafetyAlertService {

    private static final Logger log = LoggerFactory.getLogger(SafetyAlertService.class);

    private final RideQueries rides;
    private final AlertRegistry alerts;

    SafetyAlertService(RideQueries rides, AlertRegistry alerts) {
        this.rides = rides;
        this.alerts = alerts;
    }

    /**
     * Déclenche l'alerte.
     *
     * @return l'alerte créée, schéma {@code Alert} du contrat tel que la personne qui l'a déclenchée le reçoit
     * @throws SafetyException {@code 404 RESOURCE_NOT_FOUND} ou {@code 409 RIDE_NOT_ACTIVE}
     */
    @Transactional(noRollbackFor = SafetyException.class)
    JsonNode trigger(SafetyCaller caller, SafetyAlertOrder order) {
        RideParties ride = rides.findParties(order.rideId()).orElseThrow(SafetyException::rideNotFound);
        Role role = SafetyRules.raisingRole(caller, ride).orElseThrow(SafetyException::rideNotFound);
        if (!ride.status().isActive()) {
            throw SafetyException.rideNotActive();
        }
        OpenedSafetyAlert opened = alerts.openSafetyAlert(new SafetyAlertOpening(
                ride.rideId(),
                ride.vehicleId(),
                ride.driverId(),
                ride.shiftId(),
                ride.passengerId(),
                caller.userId(),
                role,
                order.position()));
        log.info(
                "Alerte de sécurité {} ouverte pour la course {} par le compte {} ({}).",
                opened.id(),
                ride.rideId(),
                caller.userId(),
                role.name());
        return opened.alert();
    }
}
