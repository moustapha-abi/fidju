package sn.fidju.tracking;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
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
 * <p>Ni position, ni nom, ni numéro dans les journaux. L'appelant ({@code safety}) journalise les identifiants de
 * l'alerte ; ne sont journalisés ici que les échecs de la fermeture d'une alerte gardée, par leurs identifiants.
 */
@Component
class SafetyAlerts implements AlertRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(SafetyAlerts.class);

    private final AlertRepository alerts;
    private final AlertMessages messages;
    private final AlertViews views;
    private final HeldSafetyAlerts heldSafetyAlerts;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate savepoint;

    SafetyAlerts(
            AlertRepository alerts,
            AlertMessages messages,
            AlertViews views,
            HeldSafetyAlerts heldSafetyAlerts,
            ObjectMapper mapper,
            IdGenerator ids,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.alerts = alerts;
        this.messages = messages;
        this.views = views;
        this.heldSafetyAlerts = heldSafetyAlerts;
        this.mapper = mapper;
        this.ids = ids;
        this.clock = clock;
        this.savepoint = new TransactionTemplate(transactionManager);
        this.savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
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

    /**
     * Deux points de sauvegarde successifs, pour qu'un échec ne touche jamais la transaction de l'alerte réelle : le
     * premier ferme l'alerte gardée, le second publie. Le message n'est donc enregistré qu'une fois la fermeture
     * acquise : une fermeture annulée n'en laisse aucun.
     */
    @Override
    public void closeHeldSafetyAlert(UUID tabletId, UUID driverId, UUID safetyAlertId) {
        Objects.requireNonNull(tabletId, "tabletId");
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(safetyAlertId, "safetyAlertId");
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Optional<UUID> closed;
        try {
            closed = savepoint.execute(status -> heldSafetyAlerts.received(tabletId, driverId, safetyAlertId, now));
        } catch (RuntimeException e) {
            // Identifiants et classe de l'erreur seulement : son message peut reprendre des données.
            LOG.error("Alerte gardée non fermée après l'alerte {} : téléphone {}, chauffeur {}, {}.",
                    safetyAlertId, tabletId, driverId, e.getClass().getSimpleName());
            return;
        }
        closed.ifPresent(alertId -> publishClosed(alertId));
    }

    private void publishClosed(UUID alertId) {
        try {
            savepoint.executeWithoutResult(status -> heldSafetyAlerts.publishClosed(alertId));
        } catch (RuntimeException e) {
            LOG.error("Alerte {} (alerte de sécurité gardée) fermée mais non publiée : {}.",
                    alertId, e.getClass().getSimpleName());
        }
    }
}
