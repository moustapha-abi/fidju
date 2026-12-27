package sn.fidju.tracking;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.HeldSafetyAlertRepository.NewAlert;
import sn.fidju.tracking.HeldSafetyAlertRules.Current;
import sn.fidju.tracking.HeldSafetyAlertRules.Held;

/**
 * Alertes {@code HELD_SAFETY_ALERT} (ADR 0093 ; contrat 3.29.0) : applique à l'alerte en cours d'un téléphone et d'un
 * chauffeur ce que dit un signalement ({@link HeldSafetyAlertRules}). Appelé par {@link HeldDriverActionsService}, dans
 * sa transaction et sous le verrou du téléphone ({@link AlertRepository#lockHeldDriverActions}).
 *
 * <p>Journal : identifiants techniques et issue seulement.
 */
@Component
class HeldSafetyAlerts {

    private static final Logger LOG = LoggerFactory.getLogger(HeldSafetyAlerts.class);

    private final HeldSafetyAlertRepository heldAlerts;
    private final AlertRepository alerts;
    private final AlertMessages messages;
    private final IdGenerator ids;

    HeldSafetyAlerts(
            HeldSafetyAlertRepository heldAlerts, AlertRepository alerts, AlertMessages messages, IdGenerator ids) {
        this.heldAlerts = heldAlerts;
        this.alerts = alerts;
        this.messages = messages;
        this.ids = ids;
    }

    /** Chauffeurs qui ont une alerte en cours sur ce téléphone, avec son identifiant. */
    Map<UUID, UUID> currentByDriver(UUID tabletId) {
        return heldAlerts.currentAlertsByDriver(tabletId);
    }

    /**
     * @param alertId alerte en cours du couple, {@code null} s'il n'y en a pas
     * @param reported alertes de sécurité gardées d'après un signalement appliqué
     * @param newlyExpired suppressions de {@code SAFETY_ALERT} nouvelles de ce signalement
     */
    void apply(CallingTablet tablet, UUID driverId, UUID alertId, Held reported, int newlyExpired, Instant now) {
        AlertRepository.StoredAlert stored = alertId == null
                ? null
                : alerts.find(alertId).orElseThrow(() -> new IllegalStateException("Alerte disparue."));
        Current current = stored == null
                ? null
                : new Current(
                        stored.status(),
                        new Held(
                                stored.heldDetail().held().count(HeldDriverActionType.SAFETY_ALERT),
                                stored.heldDetail().heldSince()));
        switch (HeldSafetyAlertRules.apply(current, reported, newlyExpired)) {
            case HeldSafetyAlertRules.Unchanged unchanged -> {
                // Rien à écrire, aucun message.
            }
            case HeldSafetyAlertRules.Open open -> {
                UUID id = insert(new NewAlert(
                        ids.newId(), tablet.tabletId(), driverId, tablet.vehicleId(), open.held(), null, now));
                LOG.info("Alerte {} (alerte de sécurité gardée) ouverte, téléphone {}.", id, tablet.tabletId());
                messages.raised(id);
            }
            case HeldSafetyAlertRules.Update update -> {
                heldAlerts.updateHeld(alertId, update.held());
                messages.updated(alertId);
            }
            case HeldSafetyAlertRules.Lose lose -> {
                recordOutcome(alertId, lose.outcome(), tablet.tabletId());
                messages.updated(alertId);
            }
            case HeldSafetyAlertRules.Replace replace -> {
                recordOutcome(alertId, replace.outcome(), tablet.tabletId());
                if (alerts.resolve(alertId, now)) {
                    LOG.info("Alerte {} (alerte de sécurité gardée) fermée par signalement, auteur : téléphone {}.",
                            alertId, tablet.tabletId());
                }
                // Même chauffeur, même véhicule, mêmes valeurs ; la nouvelle est publiée avant la fermeture de
                // l'ancienne, pour que le bandeau ne se vide pas.
                UUID id = insert(new NewAlert(
                        ids.newId(), tablet.tabletId(), driverId, stored.vehicleId(), current.held(),
                        replace.outcome(), now));
                LOG.info("Alerte {} (alerte de sécurité gardée) ouverte en attente d'accusé, en remplacement de {}.",
                        id, alertId);
                messages.raised(id);
                messages.updated(alertId);
            }
        }
    }

    private UUID insert(NewAlert alert) {
        heldAlerts.insert(alert);
        return alert.id();
    }

    private void recordOutcome(UUID alertId, HeldSafetyAlertOutcome outcome, UUID tabletId) {
        heldAlerts.recordOutcome(alertId, outcome);
        LOG.info("Alerte {} (alerte de sécurité gardée) : issue {}, auteur : téléphone {}.", alertId, outcome, tabletId);
    }
}
