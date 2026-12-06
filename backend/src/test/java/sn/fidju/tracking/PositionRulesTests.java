package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.tracking.PositionController.BatchRequest;
import sn.fidju.tracking.PositionController.LatLng;
import sn.fidju.tracking.PositionController.PointRequest;
import sn.fidju.tracking.PositionRepository.NewPosition;

/**
 * Règles de {@code submitPositions} sans base : taille du lot, contrôle d'un point et ordre des motifs, période du
 * service, troncature, forme du lot, empreinte, masquage des coordonnées. Coordonnées de test fictives.
 */
class PositionRulesTests {

    private static final Instant START = Instant.parse("2026-10-30T08:00:00Z");
    private static final Instant END = Instant.parse("2026-10-30T12:00:00Z");
    private static final Instant NOW = Instant.parse("2026-10-30T13:00:00Z");
    /** Association en cours de la tablette appelante, bien avant le service. */
    private static final Instant ASSOCIATED = Instant.parse("2026-10-01T00:00:00Z");

    /** Coordonnées fictives aux décimales reconnaissables, pour vérifier qu'elles ne sortent jamais. */
    private static final double LAT = 1.2345678;
    private static final double LNG = 2.3456789;

    private static final ShiftPeriod CLOSED = new ShiftPeriod(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), START, END);
    private static final ShiftPeriod OPEN = new ShiftPeriod(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), START, null);

    // ---------------------------------------------------------------- taille du lot

    @Test
    void aBatchUpToTheConfiguredSizeIsAccepted() {
        assertThatCode(() -> PositionRules.requireBatchSize(1, 3)).doesNotThrowAnyException();
        assertThatCode(() -> PositionRules.requireBatchSize(3, 3)).doesNotThrowAnyException();
    }

    @Test
    void aBatchBeyondTheConfiguredSizeIsRefused() {
        assertThatThrownBy(() -> PositionRules.requireBatchSize(4, 3))
                .isInstanceOfSatisfying(PositionException.class, e ->
                        assertThat(e.code()).isEqualTo(PositionErrorCode.POSITION_BATCH_TOO_LARGE));
        assertThat(PositionErrorCode.POSITION_BATCH_TOO_LARGE.httpStatus()).isEqualTo(422);
    }

    // ---------------------------------------------------------------- point accepté

    @Test
    void aWellFormedPointInsideTheShiftIsAccepted() {
        assertThat(PositionRules.rejection(point(START.plusSeconds(60)), ASSOCIATED, CLOSED, NOW)).isNull();
        assertThat(PositionRules.rejection(point(NOW), ASSOCIATED, OPEN, NOW)).isNull();
    }

    @Test
    void theShiftBoundsBelongToThePeriod() {
        assertThat(PositionRules.rejection(point(START), ASSOCIATED, CLOSED, NOW)).isNull();
        assertThat(PositionRules.rejection(point(END), ASSOCIATED, CLOSED, NOW)).isNull();
    }

    @Test
    void optionalFieldsMayBeAbsentOrAtTheirBounds() {
        Instant at = START.plusSeconds(1);
        assertThat(PositionRules.rejection(full(at, 0.0, 0.0, 0.0), ASSOCIATED, CLOSED, NOW)).isNull();
        assertThat(PositionRules.rejection(full(at, 12.5, 359.999, 4.0), ASSOCIATED, CLOSED, NOW)).isNull();
        assertThat(PositionRules.rejection(full(at, null, null, null), ASSOCIATED, CLOSED, NOW)).isNull();
    }

    @Test
    void extremeCoordinatesAreValid() {
        Instant at = START.plusSeconds(1);
        assertThat(PositionRules.rejection(at(at, 90.0, 180.0), ASSOCIATED, CLOSED, NOW)).isNull();
        assertThat(PositionRules.rejection(at(at, -90.0, -180.0), ASSOCIATED, CLOSED, NOW)).isNull();
    }

    // ---------------------------------------------------------------- motifs de rejet

    @Test
    void aPointBeforeTheShiftOrAfterItsEndIsOutsideTheShiftPeriod() {
        assertThat(PositionRules.rejection(point(START.minusMillis(1)), ASSOCIATED, CLOSED, NOW))
                .isEqualTo(RejectionReason.OUTSIDE_SHIFT_PERIOD);
        assertThat(PositionRules.rejection(point(END.plusMillis(1)), ASSOCIATED, CLOSED, NOW))
                .isEqualTo(RejectionReason.OUTSIDE_SHIFT_PERIOD);
        assertThat(PositionRules.rejection(point(START.minusSeconds(1)), ASSOCIATED, OPEN, NOW))
                .isEqualTo(RejectionReason.OUTSIDE_SHIFT_PERIOD);
    }

    @Test
    void aPointDatedAfterTheServerClockIsInTheFuture() {
        assertThat(PositionRules.rejection(point(NOW.plusMillis(1)), ASSOCIATED, OPEN, NOW))
                .isEqualTo(RejectionReason.TIMESTAMP_IN_FUTURE);
    }

    @Test
    void aPointMeasuredBeforeTheCurrentAssociationIsRejected() {
        // Association en cours après le début du service : le point mesuré avant elle est rejeté pour ce motif, qui
        // passe avant la période du service (ADR 0040, point 11).
        Instant associated = START.plusSeconds(600);
        assertThat(PositionRules.rejection(point(associated.minusMillis(1)), associated, CLOSED, NOW))
                .isEqualTo(RejectionReason.BEFORE_TABLET_ASSOCIATION);
        assertThat(PositionRules.rejection(point(START.minusSeconds(1)), associated, CLOSED, NOW))
                .isEqualTo(RejectionReason.BEFORE_TABLET_ASSOCIATION);
        assertThat(PositionRules.rejection(point(associated), associated, CLOSED, NOW)).isNull();
        // Les motifs précédents l'emportent.
        assertThat(PositionRules.rejection(point(NOW.plusMillis(1)), NOW.plusSeconds(60), OPEN, NOW))
                .isEqualTo(RejectionReason.TIMESTAMP_IN_FUTURE);
    }

    @Test
    void aBatchIsEntirelyBeforeTheAssociationOnlyIfEveryPointIs() {
        Instant associated = START;
        assertThat(PositionRules.allBeforeAssociation(
                        List.of(point(START.minusSeconds(2)), point(START.minusMillis(1))), associated))
                .isTrue();
        assertThat(PositionRules.allBeforeAssociation(
                        List.of(point(START.minusSeconds(2)), point(START)), associated))
                .isFalse();
        assertThat(PositionRules.allBeforeAssociation(
                        List.of(new SubmittedPoint(0, null, LAT, LNG, PositionSource.TABLET, null, null, null)),
                        associated))
                .isFalse();
        assertThat(PositionRules.allBeforeAssociation(List.of(), associated)).isFalse();
    }

    @Test
    void onlyTheTabletSourceIsAllowed() {
        SubmittedPoint device = new SubmittedPoint(
                0, START.plusSeconds(1), LAT, LNG, PositionSource.GPS_DEVICE, null, null, null);
        assertThat(PositionRules.rejection(device, ASSOCIATED, CLOSED, NOW))
                .isEqualTo(RejectionReason.SOURCE_NOT_ALLOWED);
    }

    @Test
    void missingRequiredFieldsMakeAnInvalidPoint() {
        Instant at = START.plusSeconds(1);
        assertThat(reason(new SubmittedPoint(0, null, LAT, LNG, PositionSource.TABLET, null, null, null)))
                .isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(reason(new SubmittedPoint(0, at, null, LNG, PositionSource.TABLET, null, null, null)))
                .isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(reason(new SubmittedPoint(0, at, LAT, null, PositionSource.TABLET, null, null, null)))
                .isEqualTo(RejectionReason.INVALID_POINT);
    }

    @Test
    void aPointWithoutSourceIsATabletPoint() {
        SubmittedPoint withoutSource = new SubmittedPoint(0, START.plusSeconds(1), LAT, LNG, null, null, null, null);
        assertThat(PositionRules.isWellFormed(withoutSource)).isTrue();
        assertThat(PositionRules.rejection(withoutSource, ASSOCIATED, CLOSED, NOW)).isNull();
        assertThat(withoutSource.effectiveSource()).isEqualTo(PositionSource.TABLET);
        // Les autres contrôles s'appliquent comme pour un point TABLET.
        assertThat(PositionRules.rejection(
                        new SubmittedPoint(0, START.plusSeconds(1), 91.0, LNG, null, null, null, null),
                        ASSOCIATED, CLOSED, NOW))
                .isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(PositionRules.rejection(
                        new SubmittedPoint(0, NOW.plusSeconds(1), LAT, LNG, null, null, null, null),
                        ASSOCIATED, CLOSED, NOW))
                .isEqualTo(RejectionReason.TIMESTAMP_IN_FUTURE);
    }

    @Test
    void outOfBoundsValuesMakeAnInvalidPoint() {
        Instant at = START.plusSeconds(1);
        assertThat(reason(at(at, 90.0001, LNG))).isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(reason(at(at, -90.0001, LNG))).isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(reason(at(at, LAT, 180.0001))).isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(reason(at(at, LAT, -180.0001))).isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(reason(at(at, Double.NaN, LNG))).isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(reason(full(at, -0.1, null, null))).isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(reason(full(at, Double.POSITIVE_INFINITY, null, null))).isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(reason(full(at, null, -0.1, null))).isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(reason(full(at, null, 360.0, null))).isEqualTo(RejectionReason.INVALID_POINT);
        assertThat(reason(full(at, null, null, -1.0))).isEqualTo(RejectionReason.INVALID_POINT);
    }

    @Test
    void theFirstReasonFoundWins() {
        // Mal formé et d'une autre source : INVALID_POINT d'abord.
        assertThat(reason(new SubmittedPoint(
                        0, END.plusSeconds(1), 91.0, LNG, PositionSource.GPS_DEVICE, null, null, null)))
                .isEqualTo(RejectionReason.INVALID_POINT);
        // D'une autre source et dans le futur : SOURCE_NOT_ALLOWED d'abord.
        assertThat(reason(new SubmittedPoint(
                        0, NOW.plusSeconds(1), LAT, LNG, PositionSource.GPS_DEVICE, null, null, null)))
                .isEqualTo(RejectionReason.SOURCE_NOT_ALLOWED);
        // Dans le futur et hors de la période d'un service fermé : TIMESTAMP_IN_FUTURE d'abord.
        assertThat(reason(point(NOW.plusSeconds(1)))).isEqualTo(RejectionReason.TIMESTAMP_IN_FUTURE);
    }

    // ---------------------------------------------------------------- période d'un service

    @Test
    void anOpenShiftCoversEverythingFromItsStart() {
        assertThat(OPEN.isOpen()).isTrue();
        assertThat(OPEN.covers(START)).isTrue();
        assertThat(OPEN.covers(NOW.plusSeconds(3600))).isTrue();
        assertThat(OPEN.covers(START.minusMillis(1))).isFalse();
        assertThat(CLOSED.isOpen()).isFalse();
    }

    // ---------------------------------------------------------------- forme du lot

    @Test
    void theDriverBatchRequiresAShiftAndAtLeastOnePoint() {
        PointRequest one = new PointRequest(START, new LatLng(LAT, LNG), PositionSource.TABLET, null, null, null);

        assertThatThrownBy(() -> new BatchRequest(null, List.of(one)).toDriverBatch())
                .isInstanceOfSatisfying(PositionException.class, e -> {
                    assertThat(e.code()).isEqualTo(PositionErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("shiftId");
                });
        assertThatThrownBy(() -> new BatchRequest(UUID.randomUUID(), null).toDriverBatch())
                .isInstanceOfSatisfying(PositionException.class, e -> assertThat(e.field()).isEqualTo("points"));
        assertThatThrownBy(() -> new BatchRequest(UUID.randomUUID(), List.of()).toDriverBatch())
                .isInstanceOfSatisfying(PositionException.class, e -> assertThat(e.field()).isEqualTo("points"));
    }

    @Test
    void pointsKeepTheirRankAndTheirMeasureTimeIsTruncatedToTheMillisecond() {
        UUID shift = UUID.randomUUID();
        PointRequest precise = new PointRequest(
                Instant.parse("2026-10-30T09:14:03.120987Z"), new LatLng(LAT, LNG), PositionSource.TABLET,
                null, null, null);
        List<PointRequest> points = new ArrayList<>();
        points.add(precise);
        points.add(null);
        points.add(new PointRequest(START, null, PositionSource.TABLET, null, null, null));

        PositionBatch batch = new BatchRequest(shift, points).toDriverBatch();

        assertThat(batch.shiftId()).isEqualTo(shift);
        assertThat(batch.points()).extracting(SubmittedPoint::index).containsExactly(0, 1, 2);
        assertThat(batch.points().get(0).recordedAt()).isEqualTo(Instant.parse("2026-10-30T09:14:03.120Z"));
        // Un point null ou sans coordonnées reste dans le lot, rejeté plus loin en INVALID_POINT.
        assertThat(PositionRules.isWellFormed(batch.points().get(1))).isFalse();
        assertThat(PositionRules.isWellFormed(batch.points().get(2))).isFalse();
    }

    @Test
    void theFingerprintCoversTheShiftAndEveryFieldOfEveryPoint() {
        UUID shift = UUID.randomUUID();
        SubmittedPoint base = new SubmittedPoint(0, START, 12.0, 3.0, PositionSource.TABLET, 1.0, null, null);
        PositionBatch reference = batch(shift, base);

        assertThat(batch(shift, new SubmittedPoint(0, START, 12.0, 3.0, PositionSource.TABLET, 1.0, null, null))
                        .fingerprint())
                .isEqualTo(reference.fingerprint());
        // Source absente = TABLET (contrat) : même empreinte, donc même lot pour l'idempotence.
        assertThat(batch(shift, new SubmittedPoint(0, START, 12.0, 3.0, null, 1.0, null, null)).fingerprint())
                .isEqualTo(reference.fingerprint());
        assertThat(List.of(
                        batch(UUID.randomUUID(), base),
                        batch(shift, new SubmittedPoint(0, START.plusMillis(1), 12.0, 3.0, PositionSource.TABLET, 1.0,
                                null, null)),
                        batch(shift, new SubmittedPoint(0, START, 12.5, 3.0, PositionSource.TABLET, 1.0, null, null)),
                        batch(shift, new SubmittedPoint(0, START, 12.0, 3.5, PositionSource.TABLET, 1.0, null, null)),
                        batch(shift, new SubmittedPoint(0, START, 12.0, 3.0, PositionSource.GPS_DEVICE, 1.0, null,
                                null)),
                        batch(shift, new SubmittedPoint(0, START, 12.0, 3.0, PositionSource.TABLET, 2.0, null, null)),
                        batch(shift, new SubmittedPoint(0, START, 12.0, 3.0, PositionSource.TABLET, 1.0, 5.0, null)),
                        batch(shift, new SubmittedPoint(0, START, 12.0, 3.0, PositionSource.TABLET, 1.0, null, 5.0)),
                        new PositionBatch(shift, List.of(base, base))))
                .extracting(PositionBatch::fingerprint)
                .doesNotContain(reference.fingerprint());
    }

    @Test
    void theIdempotencyLockKeyDependsOnCallerAndKey() {
        UUID caller = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        assertThat(PositionIdempotency.lockKey(caller, key)).isEqualTo(PositionIdempotency.lockKey(caller, key));
        assertThat(PositionIdempotency.lockKey(caller, key)).isNotEqualTo(PositionIdempotency.lockKey(key, caller));
        assertThat(PositionIdempotency.sha256("x")).hasSize(32);
    }

    // ---------------------------------------------------------------- masquage

    @Test
    void noRecordShowsCoordinatesInItsTextForm() {
        SubmittedPoint submitted = full(START, 7.6543219, 123.456789, 9.8765432);
        PointRequest request = new PointRequest(START, new LatLng(LAT, LNG), PositionSource.TABLET, 7.6543219,
                123.456789, 9.8765432);
        NewPosition position = new NewPosition(UUID.randomUUID(), PositionSource.TABLET, START, NOW, LAT, LNG,
                7.6543219, 123.456789, 9.8765432, UUID.randomUUID());
        BatchRequest body = new BatchRequest(UUID.randomUUID(), List.of(request));

        for (Object value : List.of(submitted, request, request.point(), position, body, batch(UUID.randomUUID(),
                submitted))) {
            assertThat(value.toString())
                    .doesNotContain("1.2345678")
                    .doesNotContain("2.3456789")
                    .doesNotContain("7.6543219")
                    .doesNotContain("123.456789")
                    .doesNotContain("9.8765432");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-10-30T09:14:03.120Z", "2026-10-30T09:14:03Z"})
    void truncationKeepsMillisecondInstantsUnchanged(String text) {
        Instant instant = Instant.parse(text);
        assertThat(PositionRules.truncated(instant)).isEqualTo(instant);
        assertThat(PositionRules.truncated(null)).isNull();
    }

    // ---------------------------------------------------------------- outils

    private static RejectionReason reason(SubmittedPoint point) {
        return PositionRules.rejection(point, ASSOCIATED, CLOSED, NOW);
    }

    private static SubmittedPoint point(Instant recordedAt) {
        return at(recordedAt, LAT, LNG);
    }

    private static SubmittedPoint at(Instant recordedAt, Double lat, Double lng) {
        return new SubmittedPoint(0, recordedAt, lat, lng, PositionSource.TABLET, null, null, null);
    }

    private static SubmittedPoint full(Instant recordedAt, Double speed, Double heading, Double accuracy) {
        return new SubmittedPoint(0, recordedAt, LAT, LNG, PositionSource.TABLET, speed, heading, accuracy);
    }

    private static PositionBatch batch(UUID shift, SubmittedPoint point) {
        return new PositionBatch(shift, List.of(point));
    }
}
