package sn.fidju.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.tracking.AlertRepository.EscalationState;

/**
 * Implémentation de {@link AlertEscalations} (L1-SAF-01, partie 2b-2b).
 *
 * <p>{@link #claim} verrouille la ligne de l'alerte ({@code FOR UPDATE SKIP LOCKED}) : un accusé de réception
 * ({@code acknowledgeAlert}, mise à jour conditionnelle au statut {@code OPEN}) qui arrive pendant l'envoi attend la fin
 * de la transaction, puis passe ; celui qui a été validé avant le verrou est vu ({@code CLOSED}). L'heure d'envoi est
 * celle du serveur, tronquée à la milliseconde ({@code clock}). {@link #markEscalatedBySms} publie {@code ALERT_UPDATED}
 * ({@link AlertMessages#updated(UUID)}) après la validation, avec la même vue que {@code getAlert}.
 *
 * <p>Rien n'est journalisé ici : ni position, ni nom, ni numéro. L'appelant ({@code safety}) journalise les identifiants.
 */
@Component
class SafetyAlertEscalations implements AlertEscalations {

    private final AlertRepository alerts;
    private final AlertMessages messages;
    private final Clock clock;

    SafetyAlertEscalations(AlertRepository alerts, AlertMessages messages, Clock clock) {
        this.alerts = alerts;
        this.messages = messages;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Claim claim(UUID alertId) {
        Objects.requireNonNull(alertId, "alertId");
        return alerts.lockSafetyForEscalation(alertId).map(SafetyAlertEscalations::claimOf).orElse(Claim.UNAVAILABLE);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void markEscalatedBySms(UUID alertId) {
        Objects.requireNonNull(alertId, "alertId");
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (!alerts.markEscalatedBySms(alertId, now)) {
            throw new IllegalStateException("Alerte de sécurité " + alertId + " : heure d'envoi du SMS non posée.");
        }
        messages.updated(alertId);
    }

    private static Claim claimOf(EscalationState state) {
        return state.status() == AlertStatus.OPEN && state.escalatedBySmsAt() == null ? Claim.AWAITING : Claim.CLOSED;
    }
}
