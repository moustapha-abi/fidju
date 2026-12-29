package sn.fidju.tracking;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import sn.fidju.shared.RealtimePublisher;
import sn.fidju.tracking.AlertRepository.StoredAlert;

/**
 * Messages temps réel des alertes du back-office ({@code docs/api/websocket.md}, sections 3.3 et 3.8 ; L1-TRK-02, issue #202),
 * publiés par le module Suivi lui-même, à partir de son propre état, par le composant partagé
 * {@link RealtimePublisher} ({@code docs/conception/evenements-modules.md}, règle 8).
 *
 * <ul>
 *   <li>{@code ALERT_RAISED} à la création d'une alerte ;
 *   <li>{@code ALERT_UPDATED} à tout changement de statut : accusé de réception ({@code acknowledgeAlert}) et fermeture
 *       automatique par le serveur (retour des positions d'une tablette silencieuse, {@link SilentTabletAlerts} ;
 *       alerte d'entretien close ou remplacée par une nouvelle échéance, {@link MaintenanceDueAlerts}, qui publie alors
 *       {@code ALERT_UPDATED} pour l'ancienne puis {@code ALERT_RAISED} pour la nouvelle ; alerte de permis close ou
 *       remplacée, {@link DriverLicenseAlerts}).
 * </ul>
 *
 * <p><strong>Destination selon le type</strong> ({@link #destination}) : {@code TABLET_SILENT}, {@code OUT_OF_ZONE},
 * {@code SAFETY}, {@code MAINTENANCE_DUE} et {@code HELD_SAFETY_ALERT} sur {@code /topic/alerts}, visibles des quatre rôles du back-office par
 * {@code listAlerts} et {@code getAlert} ({@link AlertVisibility}). Les types réservés à certains rôles ne passent
 * jamais par {@code /topic/alerts}. {@code HELD_DRIVER_ACTIONS} passe par
 * {@code /topic/alerts/driver-activity} (section 3.8, {@code FLEET_MANAGER} seul ; L1-DRV-01, issue #779). La section
 * 3.8 y place aussi {@code OFF_DUTY_MOVEMENT} et {@code OFF_SCHEDULE_SHIFT}, que rien ne produit encore : leurs stories
 * les y publieront. {@code DRIVER_LICENSE_EXPIRING} (dossier chauffeur) passe par
 * {@code /topic/alerts/driver-records} (section 3.7, {@code FLEET_MANAGER} et {@code ADMIN} ; L1-DRV-03). Le courtier en mémoire ne filtre pas un sujet selon le rôle de l'abonné : sur chaque destination ne passe que
 * ce qui est servi par REST à <em>tous</em> ses abonnés admis.
 *
 * <p><strong>Même vue que {@code getAlert}</strong> : {@code data.alert} est construit par {@link AlertViews}, la
 * projection unique des routes des alertes, à partir de l'alerte relue dans la transaction qui l'écrit (état après le
 * changement), sans champ supplémentaire.
 *
 * <p>Le contenu est figé dans cette transaction, puis envoyé après sa validation ; rien n'est envoyé si elle est
 * annulée. Ce n'est pas un événement entre modules : rien n'entre au registre de publications (règle 5 du même
 * document).
 *
 * <p>Rien n'est journalisé ici : ni coordonnée, ni nom, ni commentaire.
 */
@Component
class AlertMessages {

    /** Alertes du back-office ({@code websocket.md}, section 3.3). */
    static final String ALERTS = "/topic/alerts";

    /** Alertes sur l'activité des chauffeurs ({@code websocket.md}, section 3.8). */
    static final String DRIVER_ACTIVITY = "/topic/alerts/driver-activity";

    /** Alertes du dossier chauffeur ({@code websocket.md}, section 3.7). */
    static final String DRIVER_RECORDS = "/topic/alerts/driver-records";

    static final String ALERT_RAISED = "ALERT_RAISED";

    static final String ALERT_UPDATED = "ALERT_UPDATED";

    private final RealtimePublisher publisher;
    private final AlertRepository alerts;
    private final AlertViews views;

    AlertMessages(RealtimePublisher publisher, AlertRepository alerts, AlertViews views) {
        this.publisher = publisher;
        this.alerts = alerts;
        this.views = views;
    }

    /**
     * Destination temps réel servie pour les alertes de ce type ; vide si aucune ne l'est aujourd'hui. Le {@code switch}
     * est exhaustif : un nouveau type d'alerte oblige à choisir sa destination.
     */
    static Optional<String> destination(AlertType type) {
        return switch (type) {
            case TABLET_SILENT, OUT_OF_ZONE, SAFETY, MAINTENANCE_DUE -> Optional.of(ALERTS);
            case HELD_DRIVER_ACTIONS -> Optional.of(DRIVER_ACTIVITY);
            // Mêmes lecteurs que SAFETY, donc même destination (ADR 0093).
            case HELD_SAFETY_ALERT -> destination(AlertType.SAFETY);
            case DRIVER_LICENSE_EXPIRING -> Optional.of(DRIVER_RECORDS);
            // Les deux autres types de la section 3.8 ne sont pas encore produits. Jamais /topic/alerts.
            case OFF_DUTY_MOVEMENT, OFF_SCHEDULE_SHIFT -> Optional.empty();
        };
    }

    /**
     * {@code ALERT_RAISED} de l'alerte {@code alertId}, tout juste créée. À appeler dans la transaction qui la crée,
     * après l'écriture.
     */
    void raised(UUID alertId) {
        alerts.find(alertId).ifPresent(stored -> publish(ALERT_RAISED, stored));
    }

    /**
     * {@code ALERT_UPDATED} de l'alerte {@code alertId}, dont le statut vient de changer. À appeler dans la transaction
     * qui la modifie, après l'écriture.
     */
    void updated(UUID alertId) {
        alerts.find(alertId).ifPresent(stored -> publish(ALERT_UPDATED, stored));
    }

    /**
     * {@code ALERT_UPDATED} de l'alerte, d'après la vue {@code Alert} déjà construite par {@link AlertViews} dans la
     * transaction qui vient de la modifier (réponse de {@code acknowledgeAlert}).
     */
    void updated(Alert alert) {
        Objects.requireNonNull(alert, "alert");
        destination(alert.type())
                .ifPresent(destination -> publisher.publishAfterCommit(destination, ALERT_UPDATED, new AlertData(alert)));
    }

    private void publish(String type, StoredAlert stored) {
        // Type contrôlé avant la projection : rien n'est lu (véhicule, chauffeur) pour un type non publié.
        destination(stored.type())
                .ifPresent(destination ->
                        publisher.publishAfterCommit(destination, type, new AlertData(views.view(stored))));
    }

    /**
     * Contenu ({@code data}) de {@code ALERT_RAISED} et {@code ALERT_UPDATED} : l'objet {@code Alert} du contrat.
     * {@link #toString()} reprend celui de {@link Alert}, qui masque le chauffeur, les coordonnées et le commentaire.
     */
    record AlertData(Alert alert) {

        AlertData {
            Objects.requireNonNull(alert, "alert");
        }

        @Override
        public String toString() {
            return "AlertData[alert=" + alert + "]";
        }
    }
}
