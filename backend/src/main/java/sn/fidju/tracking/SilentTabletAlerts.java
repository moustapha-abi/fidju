package sn.fidju.tracking;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.driver.OpenShift;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.PositionRepository.LatestPosition;

/**
 * Alerte « tablette silencieuse » (L1-TRK-02, partie 1) : détection pendant un service et fermeture automatique au
 * retour des positions.
 *
 * <p><strong>Détection</strong> ({@link #detect()}, tâche planifiée) : pour chaque service ouvert, lu par l'API publique
 * du module Chauffeurs ({@link ShiftQueries#openShifts()}), l'instant de référence est la <strong>dernière réception par
 * le serveur</strong> d'une position de ce service ({@code received_at}, ADR 0015, point 6 : l'heure de réception fait
 * foi pour ce délai, pas l'heure de mesure de l'appareil) ; s'il n'y a encore aucune position de ce service, c'est
 * l'<strong>ouverture du service</strong> ({@code startedAt}, heure de réception du serveur). Quand l'heure du cœur
 * ({@link Clock}) dépasse strictement cette référence de plus de {@code silentTabletThresholdSeconds} des paramètres de suivi saisis,
 * une alerte {@link AlertType#TABLET_SILENT} {@link AlertStatus#OPEN} est créée, avec le véhicule, le chauffeur et le
 * service, et la dernière position <strong>du service en cours</strong> ({@link PositionRepository#findLatestOfShift} :
 * position en service rattachée à ce service ; ADR 0011 : jamais une position hors service). Décision du product owner
 * titulaire du 6 novembre 2026 (option B de l'avis de conformité de la PR #203) : l'alerte ne reprend jamais la position
 * d'un service précédent, qui peut être celle d'un autre chauffeur ; si le service en cours n'a encore reçu aucune
 * position, l'alerte est créée sans position ni heure de mesure. La vue « Flotte en direct » garde sa propre règle
 * (ADR 0044 : sa dernière position en service peut dater du service précédent) ; l'alerte et la carte peuvent donc
 * différer pendant un service encore sans position.
 *
 * <p>Une seule alerte non résolue (ouverte ou accusée) par véhicule : la création est sans effet si elle existe déjà
 * (index unique partiel, insertion {@code ON CONFLICT DO NOTHING}), y compris quand deux détections se croisent. Le
 * délai absent de la configuration, aucune alerte n'est créée (le cœur l'a signalé au démarrage).
 *
 * <p><strong>Fermeture</strong> ({@link #resolveOnPositions}) : dans la transaction qui enregistre un lot de positions en
 * service, si au moins une position nouvelle du véhicule est enregistrée (un doublon ne compte pas, il ne change pas la
 * dernière réception), l'alerte ouverte ou accusée du véhicule passe {@link AlertStatus#RESOLVED}, horodatée par le
 * serveur. La fermeture du service ne ferme pas l'alerte (question ouverte 2 de l'issue #202) : une alerte restée
 * ouverte d'un service fermé bloque la création d'une nouvelle alerte sur ce véhicule jusqu'à l'arrivée de ses positions.
 *
 * <p><strong>Temps réel</strong> ({@link AlertMessages}, {@code websocket.md}, section 3.3) : {@code ALERT_RAISED} à la
 * création, {@code ALERT_UPDATED} à la fermeture, sur {@code /topic/alerts}, avec la vue de {@code getAlert} ; envoyés
 * après la validation de la transaction qui crée ou ferme l'alerte (celle de la détection, ou celle qui enregistre les
 * positions), rien si elle est annulée. Une création sans effet (alerte déjà ouverte) ne publie rien.
 *
 * <p><strong>Concurrence entre détection et fermeture</strong> : sans précaution, une détection et un envoi de positions
 * du même véhicule qui se croisent pourraient laisser une alerte ouverte malgré le retour des positions (la détection ne
 * voit pas les positions non encore validées, la fermeture ne voit pas l'alerte non encore validée). Les deux chemins
 * prennent donc, dans leur transaction, le même verrou consultatif par véhicule
 * ({@link AlertRepository#lockTabletSilent}, {@code pg_advisory_xact_lock}), tenu jusqu'à la validation :
 *
 * <ul>
 *   <li>la détection le prend <strong>avant</strong> de lire la dernière réception du service, puis lit, décide et
 *       insère sous ce verrou ;
 *   <li>la réception le prend <strong>après</strong> l'insertion des positions et <strong>avant</strong> de chercher
 *       l'alerte à fermer, dans la transaction qui enregistre les positions.
 * </ul>
 *
 * <p>Les transactions sont en lecture validée ({@code READ COMMITTED}, niveau par défaut de PostgreSQL, que le cœur ne
 * change pas) : chaque requête voit tout ce qui a été validé avant son début, donc tout ce qu'a écrit la transaction qui
 * tenait le verrou. Les deux ordres possibles sont sûrs :
 *
 * <ul>
 *   <li><strong>la réception tient le verrou d'abord</strong> : la détection attend ; quand elle l'obtient, les
 *       positions sont validées, sa lecture de la dernière réception les voit et le véhicule n'est plus silencieux ;
 *       aucune alerte n'est créée. Si la réception est annulée, ses positions n'existent pas et l'alerte créée est
 *       juste ;
 *   <li><strong>la détection tient le verrou d'abord</strong> : elle ne voit pas les positions en cours d'envoi et crée
 *       l'alerte ; la réception attend ; quand elle obtient le verrou, l'alerte est validée, sa mise à jour la voit et
 *       la ferme.
 * </ul>
 *
 * <p>Chaque service ouvert est examiné dans sa propre transaction courte : la passe ne garde pas le verrou d'un véhicule
 * pendant qu'elle examine les autres, et ne retarde que les envois de positions du véhicule en cours d'examen. Le
 * verrou consultatif ne touche aucune ligne : ni la table {@code vehicles} du module Flotte, ni les alertes.
 *
 * <p><strong>Concurrence entre détection et fermeture du service</strong> : la liste des services ouverts
 * ({@link ShiftQueries#openShifts()}) est lue une fois, avant les transactions par service ; un service peut donc être
 * fermé entre cette lecture et son examen. Sans précaution, la détection prendrait cet instantané périmé pour un service
 * encore ouvert et créerait, après la fermeture, une alerte qui resterait ouverte, marquerait le véhicule
 * {@code silent} et bloquerait toute nouvelle alerte jusqu'au retour de ses positions (revue de la PR #203). Chaque
 * transaction d'examen commence donc, <strong>avant</strong> le verrou consultatif et avant toute lecture, par
 * revalider le service sous son verrou de ligne, par l'API publique du module Chauffeurs
 * ({@link ShiftQueries#lockOpenShiftOfDriver}, {@code SELECT ... FOR UPDATE}, le verrou que prend la fermeture du
 * service) ; le service est ignoré si son chauffeur n'a plus de service ouvert ou si son service ouvert est un autre
 * (identifiant différent). Le verrou est tenu jusqu'à la fin de la transaction d'examen :
 *
 * <ul>
 *   <li><strong>la fermeture tient le verrou d'abord</strong> : la détection attend ; quand elle l'obtient, PostgreSQL
 *       réévalue la condition {@code status = 'OPEN'} sur la ligne validée, le service n'est plus trouvé et aucune
 *       alerte n'est créée ;
 *   <li><strong>la détection tient le verrou d'abord</strong> : la fermeture attend la fin de l'examen ; une alerte
 *       éventuellement créée l'a été pendant que le service était ouvert, et elle est juste.
 * </ul>
 *
 * <p><strong>Ordre des verrous</strong> (pas d'interblocage) : la détection prend le verrou de ligne du service, puis le
 * verrou consultatif du véhicule. La fermeture du service ne prend que le verrou de ligne du service, jamais le verrou
 * consultatif. La réception des positions ne verrouille pas le service explicitement (lecture simple par
 * {@link ShiftQueries#findShift}) ; l'insertion des positions, par la clé étrangère {@code vehicle_positions.shift_id},
 * prend au plus un verrou partagé ({@code FOR KEY SHARE}) sur la ligne du service, puis la réception prend le verrou
 * consultatif. Tous les chemins vont donc de la ligne du service vers le verrou consultatif, jamais l'inverse ; aucun ne
 * demande la ligne d'un service en tenant déjà le verrou consultatif (la fermeture de l'alerte ne change pas sa clé
 * étrangère vers le service, et l'insertion de l'alerte vise le service dont la détection tient déjà la ligne). Une
 * réception de positions du service examiné attend donc, au plus, la fin de la transaction d'examen, sur la ligne du
 * service ou sur le verrou consultatif.
 *
 * <p><strong>Cadence</strong> : la tâche passe toutes les {@code fidju.tracking.silent-tablet-check-interval} (durée ISO
 * 8601, {@code PT30S} par défaut : réglage technique, pas une valeur métier), la première fois après le même délai.
 * L'alerte apparaît donc au plus une cadence après l'expiration du délai.
 *
 * <p>Journal : identifiants de l'alerte, du véhicule, du service et du chauffeur ({@code sub}) ; jamais une coordonnée,
 * un nom ni une heure de mesure.
 */
@Component
@EnableScheduling
class SilentTabletAlerts {

    static final String CHECK_INTERVAL = "${fidju.tracking.silent-tablet-check-interval:PT30S}";

    private static final Logger log = LoggerFactory.getLogger(SilentTabletAlerts.class);

    private final ShiftQueries shifts;
    private final PositionRepository positions;
    private final AlertRepository alerts;
    private final TrackingSettingsStore settings;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final AlertMessages messages;

    SilentTabletAlerts(
            ShiftQueries shifts,
            PositionRepository positions,
            AlertRepository alerts,
            TrackingSettingsStore settings,
            IdGenerator ids,
            Clock clock,
            PlatformTransactionManager transactionManager,
            AlertMessages messages) {
        this.shifts = shifts;
        this.positions = positions;
        this.alerts = alerts;
        this.settings = settings;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
        this.messages = messages;
    }

    @Scheduled(fixedDelayString = CHECK_INTERVAL, initialDelayString = CHECK_INTERVAL)
    public void detectOnSchedule() {
        detect();
    }

    /**
     * Une passe de détection : une transaction courte par service ouvert, sous le verrou de ligne du service revalidé
     * puis sous le verrou de son véhicule.
     *
     * @return nombre d'alertes créées
     */
    int detect() {
        Optional<Duration> threshold = settings.silentTabletThreshold();
        if (threshold.isEmpty()) {
            return 0;
        }
        int created = 0;
        for (ShiftPeriod shift : shifts.openShifts()) {
            if (Boolean.TRUE.equals(transaction.execute(status -> detect(shift, threshold.get())))) {
                created++;
            }
        }
        return created;
    }

    /**
     * Examine un service lu ouvert, dans la transaction en cours : revalidé sous son verrou de ligne, ignoré s'il n'est
     * plus le service ouvert de son chauffeur.
     *
     * @return vrai si une alerte a été créée
     */
    private boolean detect(ShiftPeriod shift, Duration threshold) {
        // Service revalidé d'abord, sous le verrou de ligne de sa fermeture : l'instantané de openShifts() peut être
        // périmé. Une fermeture en cours se termine d'abord et le service n'est plus trouvé ; une fermeture lancée
        // ensuite attend la fin de cette transaction. Verrou de ligne avant verrou consultatif (voir la classe).
        Optional<OpenShift> stillOpen = shifts.lockOpenShiftOfDriver(shift.driverId());
        if (stillOpen.isEmpty() || !stillOpen.get().shiftId().equals(shift.shiftId())) {
            log.debug("Service {} (véhicule {}, chauffeur {}) fermé depuis la lecture des services ouverts : non"
                            + " examiné.",
                    shift.shiftId(), shift.vehicleId(), shift.driverId());
            return false;
        }
        // Verrou avant toute lecture : un envoi de positions du véhicule en cours se termine d'abord, et les lectures
        // suivantes (lecture validée) voient ses positions.
        alerts.lockTabletSilent(shift.vehicleId());
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Instant reference = reference(
                shift.startedAt(),
                positions.lastReceivedOfShift(shift.vehicleId(), shift.shiftId(), shift.startedAt()).orElse(null));
        if (!isSilent(now, threshold, reference)) {
            return false;
        }
        // Position du service en cours seulement (option B, 6 novembre 2026) : jamais celle d'un service précédent.
        LatestPosition position = positions.findLatestOfShift(shift.vehicleId(), shift.shiftId(), shift.startedAt())
                .orElse(null);
        UUID alertId = ids.newId();
        boolean inserted = alerts.insertTabletSilent(new AlertRepository.NewTabletSilentAlert(
                alertId,
                shift.vehicleId(),
                shift.driverId(),
                shift.shiftId(),
                shift.startedAt(),
                reference,
                position == null ? null : position.point(),
                position == null ? null : position.recordedAt(),
                now));
        if (inserted) {
            log.info("Alerte {} « tablette silencieuse » ouverte : véhicule {}, service {}, chauffeur {}, aucune"
                            + " position reçue depuis {}.",
                    alertId, shift.vehicleId(), shift.shiftId(), shift.driverId(), reference);
            // ALERT_RAISED sur /topic/alerts, envoyé après la validation de cette transaction.
            messages.raised(alertId);
        }
        return inserted;
    }

    /**
     * Ferme l'alerte « tablette silencieuse » ouverte ou accusée du véhicule, après l'enregistrement de positions
     * nouvelles. Exige la transaction de cet enregistrement et doit être appelée après l'insertion des positions : le
     * verrou du véhicule, pris ici avant de chercher l'alerte, est alors tenu jusqu'à leur validation.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void resolveOnPositions(UUID vehicleId, Instant receivedAt) {
        // Verrou avant la recherche : une détection en cours sur ce véhicule se termine d'abord, et la mise à jour
        // suivante (lecture validée) voit l'alerte qu'elle a pu créer.
        alerts.lockTabletSilent(vehicleId);
        for (UUID alertId : alerts.resolveTabletSilent(vehicleId, receivedAt)) {
            log.info("Alerte {} « tablette silencieuse » close : positions reçues du véhicule {}.", alertId, vehicleId);
            // ALERT_UPDATED sur /topic/alerts, envoyé après la validation des positions ; rien si elles sont annulées.
            messages.updated(alertId);
        }
    }

    /**
     * Instant de référence du délai : dernière réception d'une position du service, ou ouverture du service s'il n'en a
     * encore aucune.
     */
    static Instant reference(Instant shiftStartedAt, Instant lastReceivedAt) {
        Objects.requireNonNull(shiftStartedAt, "shiftStartedAt");
        return lastReceivedAt == null ? shiftStartedAt : lastReceivedAt;
    }

    /** Vrai si plus du délai s'est écoulé depuis la référence ; exactement le délai ne suffit pas. */
    static boolean isSilent(Instant now, Duration threshold, Instant reference) {
        return Duration.between(reference, now).compareTo(threshold) > 0;
    }
}
