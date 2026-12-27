package sn.fidju.tracking;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.AlertRepository.NewSafetyAlert;
import sn.fidju.tracking.AlertRepository.Safety;
import sn.fidju.tracking.AlertRepository.StoredAlert;

/**
 * Implémentation de {@link AlertRegistry} : création de l'alerte {@code SAFETY} (L1-SAF-01, partie 1).
 *
 * <p>Dans la transaction de l'appelant : identifiant UUID v7 du cœur, heure de création du serveur (tronquée à la
 * milliseconde, UTC ; l'heure de l'appareil n'entre pas ici, ADR 0015), écriture au registre, puis {@code ALERT_RAISED}
 * sur {@code /topic/alerts} après la validation ({@link AlertMessages#raised}), avec la vue du back-office, la même que
 * {@code getAlert}. L'alerte naît {@code OPEN} : l'accusé de réception ({@code acknowledgeAlert}) et la lecture par
 * rôle ({@link AlertVisibility}) sont ceux de tous les types.
 *
 * <p>Rien n'est journalisé ici : ni position, ni nom, ni numéro. L'appelant ({@code safety}) journalise les
 * identifiants.
 */
@Component
class SafetyAlerts implements AlertRegistry {

    private final AlertRepository alerts;
    private final AlertMessages messages;
    private final AlertViews views;
    private final HeldSafetyAlerts heldSafetyAlerts;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    SafetyAlerts(
            AlertRepository alerts,
            AlertMessages messages,
            AlertViews views,
            HeldSafetyAlerts heldSafetyAlerts,
            ObjectMapper mapper,
            IdGenerator ids,
            Clock clock) {
        this.alerts = alerts;
        this.messages = messages;
        this.views = views;
        this.heldSafetyAlerts = heldSafetyAlerts;
        this.mapper = mapper;
        this.ids = ids;
        this.clock = clock;
    }

    @Override
    @Transactional
    public OpenedSafetyAlert openSafetyAlert(SafetyAlertOpening opening) {
        Objects.requireNonNull(opening, "opening");
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        UUID id = ids.newId();
        alerts.insertSafety(new NewSafetyAlert(
                id,
                opening.rideId(),
                opening.vehicleId(),
                opening.driverId(),
                opening.shiftId(),
                new Safety(opening.raisedById(), opening.raisedByRole().name(), opening.passengerId()),
                opening.position(),
                // Heure de réception de la position par le serveur : l'heure de l'appareil n'est qu'une information.
                opening.position() == null ? null : now,
                now));
        messages.raised(id);
        StoredAlert stored = alerts.find(id)
                .orElseThrow(() -> new IllegalStateException("Alerte de sécurité introuvable après son écriture."));
        return new OpenedSafetyAlert(id, now, mapper.valueToTree(views.raiserView(stored)));
    }

    @Override
    @Transactional
    public void closeHeldSafetyAlert(UUID tabletId, UUID driverId, UUID safetyAlertId) {
        Objects.requireNonNull(tabletId, "tabletId");
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(safetyAlertId, "safetyAlertId");
        heldSafetyAlerts.received(tabletId, driverId, safetyAlertId, clock.instant().truncatedTo(ChronoUnit.MILLIS));
    }
}
