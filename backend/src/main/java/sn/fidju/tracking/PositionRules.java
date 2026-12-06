package sn.fidju.tracking;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.shared.GeoPoint;

/**
 * Règles de {@code submitPositions} reprises du contrat (opération, schémas {@code PositionBatch} et
 * {@code PositionPoint}) et de l'ADR 0015. Aucune cadence, aucune heure d'ouverture, aucune tolérance ni taille de lot
 * n'est fixée ici : la taille maximale vient des paramètres de suivi saisis ({@link TrackingSettings}).
 *
 * <p>Contrôle d'un point, dans cet ordre ; le premier motif trouvé est renvoyé :
 *
 * <ol>
 *   <li>{@code INVALID_POINT} : heure de mesure ou point absents ; latitude hors de -90 à 90 ou longitude hors de
 *       -180 à 180 ; vitesse ou précision négatives ; cap hors de [0, 360[ ; nombre non fini ;
 *   <li>{@code SOURCE_NOT_ALLOWED} : source présente et autre que {@code TABLET}. Une source absente n'est pas un motif
 *       de rejet : le contrat la rend facultative et la déduit de l'appelant, toujours {@code TABLET} sur
 *       {@code submitPositions} (voir {@link SubmittedPoint#effectiveSource()}) ;
 *   <li>{@code TIMESTAMP_IN_FUTURE} : heure de mesure postérieure à l'heure du serveur, sans tolérance (aucune n'est
 *       fixée par le contrat) ;
 *   <li>{@code BEFORE_TABLET_ASSOCIATION} : heure de mesure antérieure à l'association en cours de la tablette appelante
 *       ({@code Tablet.associatedAt}, ADR 0040, point 11) ;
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
     * @param associatedAt heure de l'association en cours de la tablette appelante à son véhicule
     * @param now heure du serveur, tronquée à la milliseconde
     */
    static RejectionReason rejection(SubmittedPoint point, Instant associatedAt, ShiftPeriod shift, Instant now) {
        Objects.requireNonNull(associatedAt, "associatedAt");
        if (!isWellFormed(point)) {
            return RejectionReason.INVALID_POINT;
        }
        if (point.effectiveSource() != PositionSource.TABLET) {
            return RejectionReason.SOURCE_NOT_ALLOWED;
        }
        if (point.recordedAt().isAfter(now)) {
            return RejectionReason.TIMESTAMP_IN_FUTURE;
        }
        if (point.recordedAt().isBefore(associatedAt)) {
            return RejectionReason.BEFORE_TABLET_ASSOCIATION;
        }
        if (!shift.covers(point.recordedAt())) {
            return RejectionReason.OUTSIDE_SHIFT_PERIOD;
        }
        return null;
    }

    /** Champs obligatoires présents et valeurs dans les bornes du schéma {@code PositionPoint}. */
    static boolean isWellFormed(SubmittedPoint point) {
        if (point.recordedAt() == null || point.lat() == null || point.lng() == null) {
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

    /**
     * Vrai si tous les points du lot ont une heure de mesure antérieure à l'association en cours de la tablette (ADR
     * 0040, point 11 ; contrat 3.2.0, « Lot envoyé après un changement de véhicule ») : ne dépend que de l'heure des
     * points et de {@code associatedAt}, jamais du service désigné. Un point sans heure de mesure ne l'est pas.
     */
    static boolean allBeforeAssociation(List<SubmittedPoint> points, Instant associatedAt) {
        Objects.requireNonNull(associatedAt, "associatedAt");
        return !points.isEmpty()
                && points.stream().allMatch(point -> point.recordedAt() != null
                        && point.recordedAt().isBefore(associatedAt));
    }

    private static boolean isNullOrAtLeastZero(Double value) {
        return value == null || (Double.isFinite(value) && value >= 0);
    }
}
