package sn.fidju.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.shared.CallingTablet;
import sn.fidju.tracking.PositionBatchResult.Rejection;
import sn.fidju.tracking.PositionRepository.LatestPosition;
import sn.fidju.tracking.PositionRepository.NewPosition;

/**
 * Réception des positions envoyées en service, sous l'identité du chauffeur (L1-TRK-01, partie 1 ; opération
 * {@code submitPositions}, rôle {@code DRIVER}).
 *
 * <p>Exige une transaction en cours, celle de {@link PositionIdempotency}, qui mémorise la réponse avec la clé
 * {@code Idempotency-Key}. Tous les contrôles du lot sont faits avant d'écrire, et un refus ({@link PositionException})
 * ne marque pas la transaction comme à annuler : le refus est mémorisé dans la même transaction.
 *
 * <p>Dans cet ordre :
 *
 * <ol>
 *   <li>tablette appelante associée à aucun véhicule : {@code 409 TABLET_NOT_ASSOCIATED} ;
 *   <li>taille du lot au-delà de {@code maxBatchSize} des paramètres de suivi saisis ({@link TrackingSettingsStore}, lus à
 *       chaque lot) : {@code 422 POSITION_BATCH_TOO_LARGE} (paramètres jamais saisis : erreur serveur, rien n'est écrit
 *       ni mémorisé) ;
 *   <li>service inconnu, d'un autre chauffeur ou d'un autre véhicule que celui de la tablette appelante :
 *       {@code 404 RESOURCE_NOT_FOUND} (règles « Tablette appelante » et des ressources d'autrui), lu par l'API publique
 *       du module {@code driver} ({@link ShiftQueries}) ; sauf si tous les points du lot sont antérieurs à l'association
 *       en cours de la tablette : {@code 200}, chaque point rejeté ({@code BEFORE_TABLET_ASSOCIATION}), rien n'est
 *       conservé (ADR 0040, point 11) ;
 *   <li>chaque point est contrôlé ({@link PositionRules#rejection}) : un point rejeté l'est seul, avec son rang et son
 *       motif, et n'est pas conservé ;
 *   <li>les autres sont enregistrés en service, rattachés au service et à son véhicule, avec l'heure de réception du
 *       serveur ; un point déjà reçu (même véhicule, même source, même heure de mesure) est compté comme doublon, sans
 *       erreur ;
 *   <li>si au moins un point nouveau est enregistré, l'alerte « tablette silencieuse » ouverte ou accusée du véhicule
 *       est close ({@link SilentTabletAlerts#resolveOnPositions}), dans la même transaction et sous le verrou
 *       « tablette silencieuse » du véhicule, tenu jusqu'à la validation des positions ;
 *   <li>si au moins un point nouveau est enregistré, l'alerte « sortie de zone » est créée pour chaque sortie de la zone
 *       de service parmi les points réellement insérés (jamais un doublon écarté) ({@link OutOfZoneAlerts}), dans la même transaction ;
 *   <li>si le point en service le plus récent du lot est enregistré et plus récent que la dernière position en service
 *       connue du véhicule avant le lot, le message {@code VEHICLE_POSITION} est préparé pour
 *       {@code /topic/fleet/positions} ({@link FleetPositionMessages}), puis envoyé après la validation de la
 *       transaction. Un lot de points anciens renvoyés après une coupure est stocké sans être diffusé ;
 *   <li>pour ce même point, les {@link VehiclePositionObserver} (SPI, {@code DRIVER_POSITION} du module {@code ride}) sont
 *       appelés après la validation de la transaction ({@link VehiclePositionNotifier}), avec le service du lot.
 * </ol>
 *
 * <p>Le service peut être fermé : les points mesurés pendant sa période et renvoyés après une coupure sont acceptés.
 *
 * <p>Journal : identifiants du service, du chauffeur ({@code sub}) et du véhicule, et compteurs ; jamais une coordonnée
 * ni une heure de mesure.
 */
@Service
class PositionService {

    private static final Logger log = LoggerFactory.getLogger(PositionService.class);

    private final ShiftQueries shifts;
    private final PositionRepository positions;
    private final TrackingSettingsStore settings;
    private final SilentTabletAlerts silentTablets;
    private final OutOfZoneAlerts outOfZone;
    private final FleetPositionMessages fleetPositions;
    private final VehiclePositionNotifier observers;
    private final Clock clock;

    PositionService(
            ShiftQueries shifts,
            PositionRepository positions,
            TrackingSettingsStore settings,
            SilentTabletAlerts silentTablets,
            OutOfZoneAlerts outOfZone,
            FleetPositionMessages fleetPositions,
            VehiclePositionNotifier observers,
            Clock clock) {
        this.shifts = shifts;
        this.positions = positions;
        this.settings = settings;
        this.silentTablets = silentTablets;
        this.outOfZone = outOfZone;
        this.fleetPositions = fleetPositions;
        this.observers = observers;
        this.clock = clock;
    }

    /**
     * Lot envoyé par le chauffeur {@code driverId}, depuis la tablette appelante {@code tablet}, sous son service
     * {@code batch.shiftId()}.
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = PositionException.class)
    public PositionBatchResult submitAsDriver(UUID driverId, CallingTablet tablet, PositionBatch batch) {
        if (!tablet.isAssociated()) {
            throw new PositionException(
                    PositionErrorCode.TABLET_NOT_ASSOCIATED, "Cette tablette n'est associée à aucun véhicule.");
        }
        // Paramètres de suivi saisis, lus à chaque lot : une nouvelle valeur vaut dès le lot suivant. Jamais saisis :
        // erreur serveur, rien n'est écrit ni mémorisé (contrat, getTrackingSettings) ; aucune valeur n'est inventée.
        TrackingSettings current = settings.find().orElseThrow(() -> new IllegalStateException(
                "Paramètres de suivi jamais saisis (updateTrackingSettings) : envoi de positions impossible."));
        PositionRules.requireBatchSize(batch.points().size(), current.maxBatchSize());
        // Heure de réception lue avant le service : une fermeture concurrente porte alors une fin au moins égale,
        // et aucun point postérieur à la fin réelle ne passe pour mesuré pendant un service encore ouvert.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Instant associatedAt = tablet.associatedAt();
        Optional<ShiftPeriod> found = shifts.findShift(batch.shiftId())
                .filter(period -> period.driverId().equals(driverId))
                .filter(period -> tablet.isOn(period.vehicleId()));
        if (found.isEmpty()) {
            if (PositionRules.allBeforeAssociation(batch.points(), associatedAt)) {
                // Lot gardé sur la tablette avant son association en cours (ADR 0040, point 11) : rien n'est
                // conservé, chaque point est rejeté, et la réponse ne dit rien du service désigné.
                List<Rejection> rejected = batch.points().stream()
                        .map(point -> new Rejection(point.index(), RejectionReason.BEFORE_TABLET_ASSOCIATION))
                        .toList();
                log.info("Lot de la tablette {} antérieur à son association : {} points rejetés.",
                        tablet.tabletId(), rejected.size());
                return PositionBatchResult.of(0, 0, 0, rejected, current);
            }
            throw new PositionException(PositionErrorCode.RESOURCE_NOT_FOUND, "Service inconnu.");
        }
        // Service relu sous son verrou de ligne (celui de la fermeture), avant tout verrou d'alerte : ordre du service
        // puis des alertes, comme SilentTabletAlerts#detect. Une fermeture concurrente attend la fin de ce lot, ou s'est
        // terminée avant : l'état (ouvert ou fermé) vu ici est celui sur lequel l'alerte de sortie de zone se décide.
        ShiftPeriod shift = shifts.lockShift(batch.shiftId())
                .filter(locked -> locked.shiftId().equals(found.get().shiftId()))
                .orElseThrow(() -> new PositionException(PositionErrorCode.RESOURCE_NOT_FOUND, "Service inconnu."));

        List<Rejection> rejected = new ArrayList<>();
        List<NewPosition> accepted = new ArrayList<>();
        for (SubmittedPoint point : batch.points()) {
            RejectionReason reason = PositionRules.rejection(point, associatedAt, shift, now);
            if (reason != null) {
                rejected.add(new Rejection(point.index(), reason));
            } else {
                accepted.add(new NewPosition(
                        shift.vehicleId(),
                        point.effectiveSource(),
                        point.recordedAt(),
                        now,
                        point.lat(),
                        point.lng(),
                        point.speedMetersPerSecond(),
                        point.headingDegrees(),
                        point.accuracyMeters(),
                        shift.shiftId()));
            }
        }

        UUID vehicleId = shift.vehicleId();
        Instant newestOnDuty = newestOnDuty(accepted);
        // Dernière position en service connue avant le lot : seul un point plus récent est diffusé en direct.
        LatestPosition before = newestOnDuty == null ? null : latestOnDuty(vehicleId);
        List<NewPosition> inserted = positions.insertNew(accepted);
        int stored = inserted.size();
        int duplicates = accepted.size() - stored;
        if (stored > 0) {
            // Retour des positions : l'alerte « tablette silencieuse » du véhicule se ferme (L1-TRK-02).
            silentTablets.resolveOnPositions(vehicleId, now);
            // Sortie de la zone de service pendant le service (L1-TRK-03), sur les points du lot dans l'ordre de leur
            // heure de mesure ; ALERT_RAISED envoyé après la validation de cette transaction.
            outOfZone.detectOnPositions(shift, inserted);
            LatestPosition live = FleetPositionMessages.livePosition(before, latestOnDuty(vehicleId), newestOnDuty);
            if (live != null) {
                fleetPositions.vehiclePosition(vehicleId, live);
                // Même point que VEHICLE_POSITION : les observateurs (DRIVER_POSITION du module Courses) sont appelés
                // après la validation de la transaction.
                observers.notifyAfterCommit(new VehiclePositionUpdate(
                        vehicleId, shift.shiftId(), live.recordedAt(), live.point(), live.headingDegrees()));
            }
        }
        log.info("Positions du service {} (chauffeur {}, tablette {}, véhicule {}) : {} enregistrées, {} doublons,"
                        + " {} rejetées.",
                shift.shiftId(), driverId, tablet.tabletId(), shift.vehicleId(), stored, duplicates, rejected.size());
        return PositionBatchResult.of(stored, 0, duplicates, rejected, current);
    }

    private LatestPosition latestOnDuty(UUID vehicleId) {
        return positions.findLatestOnDuty(List.of(vehicleId)).get(vehicleId);
    }

    /** Heure de mesure du point en service le plus récent, {@code null} si aucun point n'est en service. */
    static Instant newestOnDuty(List<NewPosition> accepted) {
        Instant newest = null;
        for (NewPosition position : accepted) {
            if (position.onDuty() && (newest == null || position.recordedAt().isAfter(newest))) {
                newest = position.recordedAt();
            }
        }
        return newest;
    }
}
