package sn.fidju.tracking;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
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
 * sa transaction et sous le verrou du téléphone ({@link AlertRepository#lockHeldDriverActions}) ; et, à l'arrivée de
 * l'alerte {@code SAFETY} réelle, par {@link SafetyAlerts} ({@link #received}).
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
     * Alerte réelle arrivée (ADR 0093, point 6) : ferme l'alerte en cours du couple, s'il y en a une. Prend le verrou
     * du téléphone, pour passer après un signalement en cours de traitement et voir l'alerte qu'il ouvre.
     * Ne publie rien ({@link #publishClosed}).
     *
     * <p>À appeler dans une transaction : la fermeture est isolée par un point de sauvegarde, auquel la transaction
     * revient sur un échec, avant de le remonter ; les écritures de l'appelant restent validables.
     *
     * @return l'alerte fermée, vide si aucune ne l'a été
     */
    Optional<UUID> received(UUID tabletId, UUID driverId, UUID safetyAlertId, Instant now) {
        heldAlerts.savepoint();
        try {
            Optional<UUID> closed = close(tabletId, driverId, safetyAlertId, now);
            heldAlerts.releaseSavepoint();
            return closed;
        } catch (RuntimeException e) {
            heldAlerts.rollbackToSavepoint();
            throw e;
        }
    }

    private Optional<UUID> close(UUID tabletId, UUID driverId, UUID safetyAlertId, Instant now) {
        alerts.lockHeldDriverActions(tabletId);
        UUID alertId = heldAlerts.currentAlertsByDriver(tabletId).get(driverId);
        if (alertId == null || !heldAlerts.closeReceived(alertId, safetyAlertId, now)) {
            return Optional.empty();
        }
        LOG.info("Alerte {} (alerte de sécurité gardée) fermée par l'alerte {}, auteur : cœur.",
                alertId, safetyAlertId);
        return Optional.of(alertId);
    }

    /** {@code ALERT_UPDATED} d'une alerte fermée par {@link #received}, après validation de la fermeture. */
    void publishClosed(UUID alertId) {
        messages.updated(alertId);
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
                if (recordOutcome(alertId, lose.outcome(), tablet.tabletId())) {
                    messages.updated(alertId);
                }
            }
            case HeldSafetyAlertRules.Replace replace -> {
                if (!recordOutcome(alertId, replace.outcome(), tablet.tabletId())) {
                    return;
                }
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

    private boolean recordOutcome(UUID alertId, HeldSafetyAlertOutcome outcome, UUID tabletId) {
        boolean recorded = heldAlerts.recordOutcome(alertId, outcome);
        if (recorded) {
            LOG.info("Alerte {} (alerte de sécurité gardée) : issue {}, auteur : téléphone {}.",
                    alertId, outcome, tabletId);
        }
        return recorded;
    }
}
