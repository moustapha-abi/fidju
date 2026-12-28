package sn.fidju.safety;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.Role;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.shared.PassengerAccountMask;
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
 * <p>Une alerte du chauffeur, créée ou rejouée, ferme aussi l'alerte de sécurité gardée en cours de son téléphone
 * ({@link AlertRegistry#closeHeldSafetyAlert}, ADR 0093).
 *
 * <p>Aucune position, aucun nom, aucun numéro dans les journaux : la course, l'alerte, le compte de l'auteur et son rôle
 * seulement. L'escalade par SMS se prépare ici (partie 2b-2a) : si les
 * paramètres d'escalade ({@link SafetySettingsStore}) ont déjà été saisis, l'échéance du SMS est enregistrée avec
 * l'alerte, dans la même transaction ({@link SafetyEscalationDeadlines}, table propre au module, migration V47) :
 * heure de création de l'alerte (heure du serveur) + délai d'accusé de réception en vigueur à cet instant. Elle n'est
 * jamais déplacée par une modification ultérieure du délai ; si les paramètres n'ont jamais été saisis, l'alerte n'a
 * pas d'échéance et la première saisie ne lui en donne pas. Les destinataires ne sont pas figés : aucun numéro n'est
 * stocké avec l'alerte, ils sont lus au moment de l'envoi. La création, la diffusion ({@code ALERT_RAISED}) et la
 * réponse ne dépendent pas des paramètres. L'envoi du SMS à l'échéance des alertes non accusées est fait par
 * {@link SafetyEscalationRunner} (partie 2b-2b).
 */
@Service
class SafetyAlertService {

    private static final Logger log = LoggerFactory.getLogger(SafetyAlertService.class);

    private final RideQueries rides;
    private final AlertRegistry alerts;
    private final SafetySettingsStore settings;
    private final SafetyEscalationDeadlines deadlines;

    SafetyAlertService(
            RideQueries rides,
            AlertRegistry alerts,
            SafetySettingsStore settings,
            SafetyEscalationDeadlines deadlines) {
        this.rides = rides;
        this.alerts = alerts;
        this.settings = settings;
        this.deadlines = deadlines;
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
        // Délai lu AVANT la création de l'alerte, sous le verrou partagé des paramètres : une saisie concurrente
        // (updateSafetySettings, verrou exclusif) ne peut pas s'intercaler entre cette lecture et l'heure de création.
        // L'alerte reçoit donc le délai en vigueur à sa création, et aucune échéance si les paramètres n'existaient pas
        // encore (y compris pendant une première saisie concurrente).
        settings.lockShared();
        Optional<Integer> timeout = settings.findAcknowledgementTimeout();
        OpenedSafetyAlert opened = alerts.openSafetyAlert(new SafetyAlertOpening(
                ride.rideId(),
                ride.vehicleId(),
                ride.driverId(),
                ride.shiftId(),
                ride.passengerId(),
                caller.userId(),
                role,
                order.position()));
        recordEscalationDeadline(opened, timeout);
        // Alerte réelle arrivée (ADR 0093) : après l'ouverture, pour que son ALERT_RAISED parte avant la fermeture.
        if (role == Role.DRIVER) {
            closeHeldSafetyAlert(caller, opened.id());
        }
        log.info(
                "Alerte de sécurité {} ouverte pour la course {} par le compte {} ({}).",
                opened.id(),
                ride.rideId(),
                caller.userId(),
                role.name());
        // Alerte déclenchée par le chauffeur : sans passenger.id (ADR 0069, décision 3). La route est réservée à
        // PASSENGER et DRIVER (aucun accès au titre du back-office) : le rôle effectif de l'auteur décide, même si son
        // jeton porte aussi un rôle du back-office.
        return role == Role.DRIVER ? PassengerAccountMask.applyTo(opened.alert()) : opened.alert();
    }

    /**
     * Rejeu d'un succès mémorisé de {@code triggerSafetyAlert} (réponse perdue) : l'alerte {@code SAFETY} existe déjà,
     * mais le téléphone la compte encore comme gardée. Si elle a été déclenchée par le chauffeur, ferme l'alerte gardée
     * en cours de ce téléphone et de ce chauffeur, sans créer d'alerte, dans la transaction du rejeu, donc avant la
     * réponse (ADR 0093, point 6).
     *
     * @param stored réponse mémorisée de succès
     * @return la réponse à rejouer à cet appelant ({@link SafetyRules#replayedFor})
     */
    @Transactional
    JsonNode replayed(SafetyCaller caller, JsonNode stored) {
        if (Role.DRIVER.name().equals(stored.path("raisedBy").path("role").asText())) {
            closeHeldSafetyAlert(caller, UUID.fromString(stored.path("id").asText()));
        }
        return SafetyRules.replayedFor(caller, stored);
    }

    private void closeHeldSafetyAlert(SafetyCaller caller, UUID safetyAlertId) {
        if (caller.callingTabletId() != null) {
            alerts.closeHeldSafetyAlert(caller.callingTabletId(), caller.userId(), safetyAlertId);
        }
    }

    /**
     * Pose l'échéance d'escalade : heure de création de l'alerte + délai d'accusé de réception lu juste avant la
     * création, sous le verrou partagé des paramètres. Sans paramètres saisis, aucune échéance n'est écrite. Seul le
     * délai est lu : les numéros ne sont ni chargés ni validés. Écrite dans la transaction de la création : jamais sans
     * l'alerte, et annulée avec elle.
     */
    private void recordEscalationDeadline(OpenedSafetyAlert opened, Optional<Integer> timeout) {
        timeout.ifPresent(seconds -> deadlines.record(opened.id(), opened.createdAt().plusSeconds(seconds)));
    }
}
