package sn.fidju.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.fleet.FleetErrorCode;
import sn.fidju.fleet.FleetException;
import sn.fidju.fleet.FleetService;
import sn.fidju.tracking.AlertRepository.EscalationState;

/**
 * Implémentation de {@link AlertEscalations} (L1-SAF-01, partie 2b-2b).
 *
 * <p>{@link #claim} verrouille la ligne de l'alerte ({@code FOR UPDATE SKIP LOCKED}) : un accusé de réception
 * ({@code acknowledgeAlert}, mise à jour conditionnelle au statut {@code OPEN}) qui arrive pendant l'envoi attend la fin
 * de la transaction, puis passe ; celui qui a été validé avant le verrou est vu ({@code CLOSED}). L'heure d'envoi est
 * celle du serveur, tronquée à la milliseconde ({@code clock}). {@link #markEscalatedBySms} pose seulement l'heure : il ne
 * publie rien, pour que les lectures d'enrichissement de la vue (véhicule, chauffeur) ne puissent pas condamner la
 * transaction de l'envoi. {@link #publishEscalated} publie {@code ALERT_UPDATED} ({@link AlertMessages#updated(UUID)},
 * même vue que {@code getAlert}), hors de cette transaction, dans la sienne en lecture.
 *
 * <p>{@link #fleetNumber} lit le numéro de flotte du véhicule de l'alerte par l'API publique du module Flotte.
 *
 * <p>Rien n'est journalisé ici : ni position, ni nom, ni numéro. L'appelant ({@code safety}) journalise les identifiants.
 */
@Component
class SafetyAlertEscalations implements AlertEscalations {

    private final AlertRepository alerts;
    private final AlertMessages messages;
    private final FleetService fleet;
    private final Clock clock;

    SafetyAlertEscalations(AlertRepository alerts, AlertMessages messages, FleetService fleet, Clock clock) {
        this.alerts = alerts;
        this.messages = messages;
        this.fleet = fleet;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Claim claim(UUID alertId) {
        Objects.requireNonNull(alertId, "alertId");
        return alerts.lockSafetyForEscalation(alertId).map(SafetyAlertEscalations::claimOf).orElse(Claim.UNAVAILABLE);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> fleetNumber(UUID alertId) {
        Objects.requireNonNull(alertId, "alertId");
        Optional<UUID> vehicleId = alerts.findSafetyVehicleId(alertId);
        if (vehicleId.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(fleet.getVehicle(vehicleId.get()).fleetNumber())
                    .map(String::strip)
                    .filter(number -> !number.isEmpty());
        } catch (FleetException e) {
            if (e.code() == FleetErrorCode.RESOURCE_NOT_FOUND) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void markEscalatedBySms(UUID alertId) {
        Objects.requireNonNull(alertId, "alertId");
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (!alerts.markEscalatedBySms(alertId, now)) {
            throw new IllegalStateException("Alerte de sécurité " + alertId + " : heure d'envoi du SMS non posée.");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public void publishEscalated(UUID alertId) {
        Objects.requireNonNull(alertId, "alertId");
        messages.updated(alertId);
    }

    private static Claim claimOf(EscalationState state) {
        return state.status() == AlertStatus.OPEN && state.escalatedBySmsAt() == null ? Claim.AWAITING : Claim.CLOSED;
    }
}
