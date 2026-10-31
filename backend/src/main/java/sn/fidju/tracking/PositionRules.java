package sn.fidju.tracking;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.shared.GeoPoint;

/**
 * Règles de {@code submitPositions} reprises du contrat (opération, schémas {@code PositionBatch} et
 * {@code PositionPoint}) et de l'ADR 0015. Aucune cadence, aucune heure d'ouverture, aucune tolérance ni taille de lot
 * n'est fixée ici : la taille maximale vient de la configuration ({@link TrackingProperties}).
 *
 * <p>Contrôle d'un point, dans cet ordre ; le premier motif trouvé est renvoyé :
 *
 * <ol>
 *   <li>{@code INVALID_POINT} : heure de mesure, point ou source absents ; latitude hors de -90 à 90 ou longitude hors de
 *       -180 à 180 ; vitesse ou précision négatives ; cap hors de [0, 360[ ; nombre non fini ;
 *   <li>{@code SOURCE_NOT_ALLOWED} : source autre que {@code TABLET} ;
 *   <li>{@code TIMESTAMP_IN_FUTURE} : heure de mesure postérieure à l'heure du serveur, sans tolérance (aucune n'est
 *       fixée par le contrat) ;
 *   <li>{@code OUTSIDE_SHIFT_PERIOD} : heure de mesure avant le début du service ou, pour un service fermé, après sa fin
 *       (bornes comprises dans la période).
 * </ol>
 */
final class PositionRules {

    static final double FULL_TURN_DEGREES = 360.0;

    private PositionRules() {}

    /** Instant reçu, tronqué à la milliseconde avant stockage et comparaison (ADR 0015, point 2) ; {@code null} reste. */
    static Instant truncated(Instant value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MILLIS);
    }

    /**
     * Lot au-delà de la taille maximale paramétrée : {@code 422 POSITION_BATCH_TOO_LARGE}. Un lot de exactement la taille
     * maximale est accepté.
     */
    static void requireBatchSize(int size, int maxBatchSize) {
        if (size > maxBatchSize) {
            throw new PositionException(
                    PositionErrorCode.POSITION_BATCH_TOO_LARGE,
                    "Le lot dépasse la taille maximale paramétrée : l'envoyer en plusieurs lots.");
        }
    }

    /**
     * Motif du rejet du point envoyé sous le service {@code shift}, ou {@code null} si le point est à enregistrer.
     *
     * @param now heure du serveur, tronquée à la milliseconde
     */
    static RejectionReason rejection(SubmittedPoint point, ShiftPeriod shift, Instant now) {
        if (!isWellFormed(point)) {
            return RejectionReason.INVALID_POINT;
        }
        if (point.source() != PositionSource.TABLET) {
            return RejectionReason.SOURCE_NOT_ALLOWED;
        }
        if (point.recordedAt().isAfter(now)) {
            return RejectionReason.TIMESTAMP_IN_FUTURE;
        }
        if (!shift.covers(point.recordedAt())) {
            return RejectionReason.OUTSIDE_SHIFT_PERIOD;
        }
        return null;
    }

    /** Champs obligatoires présents et valeurs dans les bornes du schéma {@code PositionPoint}. */
    static boolean isWellFormed(SubmittedPoint point) {
        if (point.recordedAt() == null || point.source() == null || point.lat() == null || point.lng() == null) {
            return false;
        }
        if (!GeoPoint.isLatitude(point.lat()) || !GeoPoint.isLongitude(point.lng())) {
            return false;
        }
        if (!isNullOrAtLeastZero(point.speedMetersPerSecond()) || !isNullOrAtLeastZero(point.accuracyMeters())) {
            return false;
        }
        Double heading = point.headingDegrees();
        return heading == null || (Double.isFinite(heading) && heading >= 0 && heading < FULL_TURN_DEGREES);
    }

    private static boolean isNullOrAtLeastZero(Double value) {
        return value == null || (Double.isFinite(value) && value >= 0);
    }
}
