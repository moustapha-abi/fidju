package sn.fidju.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.driver.ShiftQueries;
import sn.fidju.tracking.PositionBatchResult.Rejection;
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
 *   <li>taille du lot au-delà de {@code fidju.tracking.max-batch-size} : {@code 422 POSITION_BATCH_TOO_LARGE} (taille non
 *       configurée : erreur serveur, rien n'est écrit ni mémorisé) ;
 *   <li>service inconnu ou d'un autre chauffeur : {@code 404 RESOURCE_NOT_FOUND} (règle du contrat sur les ressources
 *       d'autrui), lu par l'API publique du module {@code driver} ({@link ShiftQueries}) ;
 *   <li>chaque point est contrôlé ({@link PositionRules#rejection}) : un point rejeté l'est seul, avec son rang et son
 *       motif, et n'est pas conservé ;
 *   <li>les autres sont enregistrés en service, rattachés au service et à son véhicule, avec l'heure de réception du
 *       serveur ; un point déjà reçu (même véhicule, même source, même heure de mesure) est compté comme doublon, sans
 *       erreur.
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
    private final TrackingProperties properties;
    private final Clock clock;

    PositionService(ShiftQueries shifts, PositionRepository positions, TrackingProperties properties, Clock clock) {
        this.shifts = shifts;
        this.positions = positions;
        this.properties = properties;
        this.clock = clock;
    }

    /** Lot envoyé par le chauffeur {@code driverId} sous son service {@code batch.shiftId()}. */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = PositionException.class)
    public PositionBatchResult submitAsDriver(UUID driverId, PositionBatch batch) {
        PositionRules.requireBatchSize(batch.points().size(), properties.requiredMaxBatchSize());
        // Heure de réception lue avant le service : une fermeture concurrente porte alors une fin au moins égale,
        // et aucun point postérieur à la fin réelle ne passe pour mesuré pendant un service encore ouvert.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        ShiftPeriod shift = shifts.findShift(batch.shiftId())
                .filter(found -> found.driverId().equals(driverId))
                .orElseThrow(() -> new PositionException(PositionErrorCode.RESOURCE_NOT_FOUND, "Service inconnu."));

        List<Rejection> rejected = new ArrayList<>();
        List<NewPosition> accepted = new ArrayList<>();
        for (SubmittedPoint point : batch.points()) {
            RejectionReason reason = PositionRules.rejection(point, shift, now);
            if (reason != null) {
                rejected.add(new Rejection(point.index(), reason));
            } else {
                accepted.add(new NewPosition(
                        shift.vehicleId(),
                        point.source(),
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

        int stored = positions.insertIgnoringDuplicates(accepted);
        int duplicates = accepted.size() - stored;
        log.info("Positions du service {} (chauffeur {}, véhicule {}) : {} enregistrées, {} doublons, {} rejetées.",
                shift.shiftId(), driverId, shift.vehicleId(), stored, duplicates, rejected.size());
        return new PositionBatchResult(stored, 0, duplicates, rejected);
    }
}
