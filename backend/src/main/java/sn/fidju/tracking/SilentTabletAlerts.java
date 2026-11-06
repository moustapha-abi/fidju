package sn.fidju.tracking;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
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
 * ({@link Clock}) dépasse strictement cette référence de plus de {@code fidju.tracking.silent-tablet-threshold-seconds},
 * une alerte {@link AlertType#TABLET_SILENT} {@link AlertStatus#OPEN} est créée, avec le véhicule, le chauffeur et le
 * service, et la dernière position connue du véhicule : sa dernière position <strong>en service</strong>, la même que
 * la vue « Flotte en direct » (ADR 0011 : jamais une position hors service ; ADR 0044 : elle peut dater du service
 * précédent tant que le service en cours n'en a aucune). Un véhicule sans position en service a une alerte sans
 * position.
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
    private final TrackingProperties properties;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;

    SilentTabletAlerts(
            ShiftQueries shifts,
            PositionRepository positions,
            AlertRepository alerts,
            TrackingProperties properties,
            IdGenerator ids,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.shifts = shifts;
        this.positions = positions;
        this.alerts = alerts;
        this.properties = properties;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = CHECK_INTERVAL, initialDelayString = CHECK_INTERVAL)
    public void detectOnSchedule() {
        detect();
    }

    /**
     * Une passe de détection, dans une transaction.
     *
     * @return nombre d'alertes créées
     */
    int detect() {
        Optional<Duration> threshold = properties.silentTabletThreshold();
        if (threshold.isEmpty()) {
            return 0;
        }
        Integer created = transaction.execute(status -> detect(threshold.get()));
        return created == null ? 0 : created;
    }

    private int detect(Duration threshold) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        int created = 0;
        for (ShiftPeriod shift : shifts.openShifts()) {
            Instant reference = reference(
                    shift.startedAt(),
                    positions.lastReceivedOfShift(shift.vehicleId(), shift.shiftId(), shift.startedAt()).orElse(null));
            if (!isSilent(now, threshold, reference)) {
                continue;
            }
            Map<UUID, LatestPosition> latest = positions.findLatestOnDuty(List.of(shift.vehicleId()));
            LatestPosition position = latest.get(shift.vehicleId());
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
                created++;
                log.info("Alerte {} « tablette silencieuse » ouverte : véhicule {}, service {}, chauffeur {}, aucune"
                                + " position reçue depuis {}.",
                        alertId, shift.vehicleId(), shift.shiftId(), shift.driverId(), reference);
            }
        }
        return created;
    }

    /**
     * Ferme l'alerte « tablette silencieuse » ouverte ou accusée du véhicule, après l'enregistrement de positions
     * nouvelles. Exige la transaction de cet enregistrement.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void resolveOnPositions(UUID vehicleId, Instant receivedAt) {
        for (UUID alertId : alerts.resolveTabletSilent(vehicleId, receivedAt)) {
            log.info("Alerte {} « tablette silencieuse » close : positions reçues du véhicule {}.", alertId, vehicleId);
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
