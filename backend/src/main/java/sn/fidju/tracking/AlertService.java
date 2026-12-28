package sn.fidju.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.Role;
import sn.fidju.tracking.AlertRepository.StoredAlert;

/**
 * Lecture des alertes, {@code listAlerts} et {@code getAlert} (L1-TRK-02, partie 1), et accusé de réception,
 * {@code acknowledgeAlert} ({@link #acknowledge}). Les types d'alerte qu'un appelant voit ou accuse dépendent de ses
 * rôles ({@link AlertVisibility}).
 *
 * <p>La vue {@code Alert} (véhicule, chauffeur, nature de l'entretien) est construite par {@link AlertViews}, la même
 * projection que les messages de {@code /topic/alerts} ({@link AlertMessages}). Un accusé de réception publie
 * {@code ALERT_UPDATED} après la validation de la transaction, pour les types publiés sur cette destination.
 *
 * <p>Les lectures ne journalisent rien. L'accusé de réception journalise l'alerte, son type, l'auteur (identifiant du
 * compte) et son rôle ; jamais le commentaire, ni un nom, ni une coordonnée.
 */
@Service
@Transactional(readOnly = true)
class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    /** Taille de page par défaut et maximale ({@code Limit} du contrat). */
    static final int DEFAULT_LIMIT = 20;

    static final int MAX_LIMIT = 100;

    private final AlertRepository alerts;
    private final AlertViews views;
    private final AlertMessages messages;
    private final Clock clock;

    AlertService(AlertRepository alerts, AlertViews views, AlertMessages messages, Clock clock) {
        this.alerts = alerts;
        this.views = views;
        this.messages = messages;
        this.clock = clock;
    }

    /**
     * {@code acknowledgeAlert} : passe l'alerte {@code OPEN} à {@code ACKNOWLEDGED}, avec l'auteur (le {@code sub} de
     * l'appelant et le rôle qui l'y autorise, {@link AlertVisibility#acknowledgerRole}), l'heure du serveur en UTC
     * (tronquée à la milliseconde) et le commentaire facultatif.
     *
     * <ul>
     *   <li>Alerte inconnue, ou que l'appelant ne peut pas accuser selon son type : {@code 404 RESOURCE_NOT_FOUND}, comme
     *       {@code getAlert}.
     *   <li>Alerte déjà {@code ACKNOWLEDGED} : {@code 409 ALERT_ALREADY_ACKNOWLEDGED}.
     *   <li>{@code HELD_DRIVER_ACTIONS} avec une action supprimée et plus rien de gardé : accusée et close
     *       ({@code RESOLVED}) dans le même geste.
     *   <li>{@code HELD_SAFETY_ALERT} en attente d'accusé (issue connue) : accusée et close dans le même geste.
     *   <li>Alerte {@code RESOLVED} : le contrat ne dit rien ; elle ne peut plus être accusée (le cycle de vie de V22 ne
     *       permet pas de revenir de {@code RESOLVED}), et le seul code du contrat pour ce refus est
     *       {@code 409 ALERT_ALREADY_ACKNOWLEDGED}, avec un {@code detail} propre. Question ouverte de la pull request.
     *   <li>Deux accusés simultanés : la mise à jour est conditionnelle au statut {@code OPEN}
     *       ({@link AlertRepository#acknowledge}) ; un seul réussit, l'autre reçoit {@code 409}.
     * </ul>
     *
     * <p>Alertes de sécurité ({@code SAFETY}) : elles sont produites par {@code triggerSafetyAlert} (module {@code safety},
     * L1-SAF-01, partie 1) et s'accusent comme les autres alertes visibles du back-office. L'escalade par SMS, que
     * l'accusé de réception arrête selon le contrat, est faite par le module {@code safety} (L1-SAF-01, partie 2b-2b) :
     * elle verrouille la ligne de l'alerte et lit son statut ({@link AlertEscalations#claim}) ; un accusé validé avant
     * ce verrou supprime le SMS, un accusé concurrent attend la fin de l'envoi.
     *
     * <p>Ne fait rien en cas de refus : aucune écriture n'a lieu avant le dernier contrôle, d'où {@code noRollbackFor},
     * pour que le refus, mémorisé avec une clé d'idempotence dans la même transaction, ne l'annule pas.
     *
     * @throws AlertException {@code 404 RESOURCE_NOT_FOUND} ou {@code 409 ALERT_ALREADY_ACKNOWLEDGED}
     */
    @Transactional(noRollbackFor = AlertException.class)
    Alert acknowledge(AlertReader reader, UUID alertId, AlertAcknowledgement acknowledgement) {
        StoredAlert alert = alerts.find(alertId).orElseThrow(AlertException::notFound);
        Role role = AlertVisibility.acknowledgerRole(alert.type(), reader.roles())
                .orElseThrow(AlertException::notFound);
        if (alert.type() == AlertType.OUT_OF_ZONE && alert.vehicleId() != null) {
            // Même sérialisation que la création des alertes de sortie de zone (OutOfZoneAlerts) : verrou consultatif
            // du véhicule avant la mise à jour, tenu jusqu'à la validation. Une création en cours se termine d'abord ;
            // une création qui suit attend la validation de l'accusé et réévalue alors ses conditions sur l'alerte
            // accusée. Ordre global des verrous : service, verrous consultatifs du véhicule, lignes d'alertes ; l'accusé
            // ne prend que les deux derniers niveaux, dans cet ordre, donc aucun cycle avec l'envoi de positions
            // (service, tablette silencieuse, sortie de zone, alerte), la fermeture du service ou la détection.
            alerts.lockOutOfZone(alert.vehicleId());
            // Statut relu sous le verrou (lecture validée) : un accusé concurrent a pu se terminer entre-temps.
            alert = alerts.find(alertId).orElseThrow(AlertException::notFound);
        }
        if (alert.type() == AlertType.HELD_DRIVER_ACTIONS || alert.type() == AlertType.HELD_SAFETY_ALERT) {
            // Même verrou que les signalements du téléphone : ses comptes et son issue ne changent pas pendant l'accusé.
            alerts.lockHeldDriverActions(alert.heldDetail().tabletId());
            alert = alerts.find(alertId).orElseThrow(AlertException::notFound);
        }
        if (alert.status() != AlertStatus.OPEN) {
            throw AlertException.alreadyAcknowledged(alert.status());
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (!alerts.acknowledge(alertId, now, reader.userId(), role.name(), acknowledgement.comment())) {
            // Accusée ou close entre la lecture et la mise à jour : statut relu pour le détail du refus.
            throw AlertException.alreadyAcknowledged(
                    alerts.find(alertId).map(StoredAlert::status).orElse(AlertStatus.ACKNOWLEDGED));
        }
        log.info("Alerte {} ({}) accusée par le compte {} ({}).", alertId, alert.type(), reader.userId(), role.name());
        if (closedByAcknowledgement(alert)) {
            alerts.resolve(alertId, now);
            log.info("Alerte {} ({}) fermée par l'accusé de réception, auteur : compte {} ({}).",
                    alertId, alert.type(), reader.userId(), role.name());
        }
        StoredAlert acknowledged = alerts.find(alertId).orElseThrow(AlertException::notFound);
        Alert view = views.view(acknowledged);
        // Même vue que la réponse, envoyée après la validation ; rien pour un type réservé (AlertMessages).
        messages.updated(view);
        return view;
    }

    /**
     * Perte à accuser : alerte de sécurité gardée dont l'issue est connue (question 104, option B), ou actions gardées
     * avec une suppression et plus rien de gardé (question 101, option B).
     */
    private static boolean closedByAcknowledgement(StoredAlert alert) {
        AlertRepository.HeldDetail held = alert.heldDetail();
        if (held == null) {
            return false;
        }
        if (alert.type() == AlertType.HELD_SAFETY_ALERT) {
            return held.safetyOutcome() != null;
        }
        return held.held().isEmpty() && !held.expired().isEmpty();
    }

    /**
     * {@code listAlerts} : tri par création décroissante, puis par identifiant. Les types que l'appelant ne voit pas sont
     * retirés du filtre, même demandés explicitement : la page ne les contient pas, sans erreur.
     */
    Alert.Page list(
            AlertReader reader,
            Set<AlertStatus> statuses,
            Set<AlertType> types,
            UUID vehicleId,
            String cursor,
            Integer limit) {
        int size = pageSize(limit);
        AlertCursor.Key after = AlertCursor.read(cursor);
        Set<AlertType> retained = EnumSet.noneOf(AlertType.class);
        retained.addAll(AlertVisibility.visibleTypes(reader.roles()));
        if (types != null && !types.isEmpty()) {
            retained.retainAll(types);
        }
        if (retained.isEmpty()) {
            return new Alert.Page(List.of(), null);
        }
        List<StoredAlert> found = alerts.page(
                new AlertRepository.Filter(retained, statuses == null ? Set.of() : statuses, vehicleId, after),
                size + 1);
        boolean more = found.size() > size;
        List<StoredAlert> items = more ? found.subList(0, size) : found;
        String next = null;
        if (more) {
            StoredAlert last = items.get(items.size() - 1);
            next = AlertCursor.of(last.createdAt(), last.id());
        }
        return new Alert.Page(views.views(items), next);
    }

    /** {@code getAlert} : alerte inconnue ou d'un type que l'appelant ne voit pas, {@code 404 RESOURCE_NOT_FOUND}. */
    Alert get(AlertReader reader, UUID alertId) {
        StoredAlert alert = alerts.find(alertId)
                .filter(found -> AlertVisibility.isVisible(found.type(), reader.roles()))
                .orElseThrow(AlertException::notFound);
        return views.view(alert);
    }

    /** Taille de page : {@value #DEFAULT_LIMIT} par défaut, de 1 à {@value #MAX_LIMIT}. */
    static int pageSize(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw AlertException.invalid("limit", "Le paramètre limit doit être compris entre 1 et " + MAX_LIMIT + ".");
        }
        return limit;
    }
}
