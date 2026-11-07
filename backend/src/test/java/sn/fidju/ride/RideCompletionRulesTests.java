package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;
import sn.fidju.ride.HailedRideRequest.PlaceBody;
import sn.fidju.ride.HailedRideRequest.PointBody;
import sn.fidju.ride.RideViews.RideView;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Règles de la fin de course par le chauffeur ({@code completeRide}, L1-RID-04, partie 3b) sans base ni contexte
 * Spring : statut de départ admis, destination obligatoire d'une course hélée, contrôle du corps {@code RideCompletion},
 * empreinte d'idempotence, transitions de {@link StoredRide} (prix annoncé inchangé, destination, heure de fin), passage
 * aussitôt à {@code PAYEE} d'une course à montant dû nul, vue {@code Ride} et masquage des positions.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires, numéro de test, nom inventé, identifiants tirés
 * au hasard.
 */
class RideCompletionRulesTests {

    private static final Instant CREATED = Instant.parse("2026-11-07T08:00:00Z");
    private static final Instant STARTED = Instant.parse("2026-11-07T08:10:00Z");
    private static final Instant NOW = Instant.parse("2026-11-07T08:25:00Z");
    private static final UUID DRIVER = UUID.randomUUID();
    private static final UUID VEHICLE = UUID.randomUUID();
    private static final UUID SHIFT = UUID.randomUUID();
    private static final Place ORDERED_DROPOFF = new Place(new GeoPoint(0.3, 0.4), "Lieu commandé fictif", null);
    private static final Place DRIVER_DROPOFF = new Place(new GeoPoint(0.5, 0.6), "Lieu saisi fictif", UUID.randomUUID());

    // ---------------------------------------------------------------- statut de départ

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void theDriverCompletesTheRideOnlyFromInProgress(RideStatus status) {
        assertThat(RideRules.mayComplete(status)).as(status.name()).isEqualTo(status == RideStatus.EN_COURSE);
    }

    @ParameterizedTest
    @EnumSource(value = RideStatus.class, names = "EN_COURSE", mode = EnumSource.Mode.EXCLUDE)
    void theCompletionIsImpossibleFromAnotherStatus(RideStatus status) {
        assertThatThrownBy(() -> ride(RideOrigin.OPERATEUR, status, ORDERED_DROPOFF, 500L).completed(null, NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    // ---------------------------------------------------------------- destination d'une course hélée

    @Test
    void aHailedRideWithoutDestinationNeedsOneInTheBody() {
        StoredRide hailed = ride(RideOrigin.HELEE, RideStatus.EN_COURSE, null, 500L);

        assertThat(RideRules.completionNeedsDropoff(hailed, RideCompletionOrder.EMPTY)).isTrue();
        assertThat(RideRules.completionNeedsDropoff(hailed, new RideCompletionOrder(null, new GeoPoint(0.1, 0.2), null)))
                .isTrue();
        assertThat(RideRules.completionNeedsDropoff(hailed, new RideCompletionOrder(DRIVER_DROPOFF, null, null)))
                .isFalse();
        assertThatThrownBy(() -> hailed.completed(null, NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aHailedRideWithADestinationOrARideOfAnotherOriginNeedsNone() {
        assertThat(RideRules.completionNeedsDropoff(
                        ride(RideOrigin.HELEE, RideStatus.EN_COURSE, ORDERED_DROPOFF, 500L), RideCompletionOrder.EMPTY))
                .isFalse();
        assertThat(RideRules.completionNeedsDropoff(
                        ride(RideOrigin.OPERATEUR, RideStatus.EN_COURSE, ORDERED_DROPOFF, 500L),
                        RideCompletionOrder.EMPTY))
                .isFalse();
        // Course de l'app passager sans destination (cas impossible au contrat) : la règle ne vise que la course hélée.
        assertThat(RideRules.completionNeedsDropoff(
                        ride(RideOrigin.APP, RideStatus.EN_COURSE, null, 500L), RideCompletionOrder.EMPTY))
                .isFalse();
    }

    // ---------------------------------------------------------------- transition de StoredRide

    @Test
    void theCompletionRecordsTheDestinationOfAHailedRideWithoutChangingItsPrice() {
        StoredRide hailed = ride(RideOrigin.HELEE, RideStatus.EN_COURSE, null, 500L);

        StoredRide completed = hailed.completed(DRIVER_DROPOFF, NOW);

        assertThat(completed.status()).isEqualTo(RideStatus.TERMINEE);
        assertThat(completed.version()).isEqualTo(hailed.version() + 1);
        assertThat(completed.revision()).isEqualTo(hailed.revision() + 1);
        assertThat(completed.dropoff()).isEqualTo(DRIVER_DROPOFF);
        assertThat(completed.completedAt()).isEqualTo(NOW);
        assertThat(completed.startedAt()).isEqualTo(STARTED);
        // ADR 0007 et 0009, L1-RID-03 : la destination n'a aucun effet sur le prix.
        assertThat(completed.announcedPriceXof()).isEqualTo(500L);
        assertThat(completed.discountXof()).isZero();
        assertThat(completed.amountDueXof()).isEqualTo(500L);
        assertThat(completed.fareId()).isEqualTo(hailed.fareId());
        assertThat(completed.driverId()).isEqualTo(DRIVER);
        assertThat(completed.vehicleId()).isEqualTo(VEHICLE);
        assertThat(completed.shiftId()).isEqualTo(SHIFT);
        assertThat(completed.paid()).isNull();
        assertThat(completed.cancellation()).isNull();
    }

    @Test
    void theDestinationGivenAtTheEndReplacesTheOneOfAHailedRide() {
        StoredRide hailed = ride(RideOrigin.HELEE, RideStatus.EN_COURSE, ORDERED_DROPOFF, 500L);

        assertThat(hailed.completed(DRIVER_DROPOFF, NOW).dropoff()).isEqualTo(DRIVER_DROPOFF);
        assertThat(hailed.completed(null, NOW).dropoff()).isEqualTo(ORDERED_DROPOFF);
    }

    @Test
    void theDestinationOfAnOrderedRideIsKept() {
        StoredRide ordered = ride(RideOrigin.OPERATEUR, RideStatus.EN_COURSE, ORDERED_DROPOFF, 500L);

        StoredRide completed = ordered.completed(DRIVER_DROPOFF, NOW);

        assertThat(completed.dropoff()).isEqualTo(ORDERED_DROPOFF);
        assertThat(completed.customer()).isEqualTo(ordered.customer());
        assertThat(completed.amountDueXof()).isEqualTo(500L);
    }

    // ---------------------------------------------------------------- montant dû nul

    @Test
    void onlyARideWithNothingDueIsSettledAtCompletion() {
        assertThat(RideRules.isSettledAtCompletion(ride(RideOrigin.OPERATEUR, RideStatus.TERMINEE, ORDERED_DROPOFF, 0L)))
                .isTrue();
        assertThat(RideRules.isSettledAtCompletion(ride(RideOrigin.OPERATEUR, RideStatus.TERMINEE, ORDERED_DROPOFF, 1L)))
                .isFalse();
    }

    @Test
    void aRideWithNothingDueIsPaidWithoutPayment() {
        StoredRide completed = ride(RideOrigin.OPERATEUR, RideStatus.EN_COURSE, ORDERED_DROPOFF, 0L)
                .completed(null, NOW);

        StoredRide settled = completed.settledWithoutPayment(NOW);

        assertThat(settled.status()).isEqualTo(RideStatus.PAYEE);
        assertThat(settled.version()).isEqualTo(completed.version() + 1);
        assertThat(settled.revision()).isEqualTo(completed.revision() + 1);
        assertThat(settled.completedAt()).isEqualTo(NOW);
        assertThat(settled.paid()).isEqualTo(new StoredRide.Paid(null, 0L, NOW));
        assertThat(settled.announcedPriceXof()).isEqualTo(500L);
        assertThat(settled.discountXof()).isEqualTo(500L);

        RideView view = RideView.of(settled, null, new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE));
        assertThat(view.status()).isEqualTo(RideStatus.PAYEE);
        assertThat(view.amountDueXof()).isZero();
        assertThat(view.finalPriceXof()).isZero();
        assertThat(view.paidAt()).isEqualTo(NOW);
        assertThat(view.completedAt()).isEqualTo(NOW);
        // Aucun paiement : ni statut de paiement.
        assertThat(view.paymentStatus()).isNull();
        assertThat(view.mobilePaymentDeadlineAt()).isNull();
    }

    @Test
    void aRideWithSomethingDueOrNotCompletedIsNeverPaidWithoutPayment() {
        StoredRide due = ride(RideOrigin.OPERATEUR, RideStatus.EN_COURSE, ORDERED_DROPOFF, 500L).completed(null, NOW);
        assertThatThrownBy(() -> due.settledWithoutPayment(NOW)).isInstanceOf(IllegalStateException.class);
        StoredRide inProgress = ride(RideOrigin.OPERATEUR, RideStatus.EN_COURSE, ORDERED_DROPOFF, 0L);
        assertThatThrownBy(() -> inProgress.settledWithoutPayment(NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aRidePaidByAPaymentKeepsItsSucceededStatus() {
        StoredRide paid = ride(RideOrigin.OPERATEUR, RideStatus.EN_COURSE, ORDERED_DROPOFF, 500L)
                .completed(null, NOW)
                .paid(UUID.randomUUID(), 500L, NOW.plusSeconds(60));

        RideView view = RideView.of(paid, null, new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE));

        assertThat(view.paymentStatus()).isEqualTo("SUCCEEDED");
        assertThat(view.completedAt()).isEqualTo(NOW);
        assertThat(RideRepository.paymentStatus(null)).isNull();
        assertThat(RideRepository.paymentStatus(new StoredRide.Paid(null, 0L, NOW))).isNull();
    }

    // ---------------------------------------------------------------- vue Ride à la fin de course

    @Test
    void theCompletedRideShowsTheAmountDueAndNoMobilePaymentDeadline() {
        StoredRide completed = ride(RideOrigin.OPERATEUR, RideStatus.EN_COURSE, ORDERED_DROPOFF, 500L)
                .completed(null, NOW);

        RideView view = RideView.of(completed, null, new RideReader(DRIVER, Set.of(Role.DRIVER), VEHICLE));

        assertThat(view.status()).isEqualTo(RideStatus.TERMINEE);
        assertThat(view.amountDueXof()).isEqualTo(500L);
        assertThat(view.completedAt()).isEqualTo(NOW);
        assertThat(view.paidAt()).isNull();
        assertThat(view.finalPriceXof()).isNull();
        assertThat(view.paymentStatus()).isNull();
        // L1-PAY-02 : délai d'attente non fixé, aucune échéance n'est calculée.
        assertThat(view.mobilePaymentDeadlineAt()).isNull();
        // ADR 0019 : plus de numéro du client sur la tablette après la prise en charge.
        assertThat(view.passenger().phoneNumber()).isNull();
    }

    // ---------------------------------------------------------------- corps RideCompletion

    @Test
    void theBodyIsOptional() {
        assertThat(RideRules.completion(null)).isEqualTo(RideCompletionOrder.EMPTY);
        RideCompletionOrder empty = RideRules.completion(new RideCompletionRequest(null, null, null));
        assertThat(empty.dropoff()).isNull();
        assertThat(empty.position()).isNull();
        assertThat(empty.occurredAt()).isNull();
    }

    @Test
    void aValidBodyIsKeptAndTheGestureTimeTruncated() {
        UUID landmark = UUID.randomUUID();
        RideCompletionOrder order = RideRules.completion(new RideCompletionRequest(
                new PlaceBody(new PointBody(0.5, 0.6), "Lieu fictif", landmark),
                new PointBody(0.1, 0.2),
                Instant.parse("2026-11-07T08:24:59.123456Z")));

        assertThat(order.dropoff()).isEqualTo(new Place(new GeoPoint(0.5, 0.6), "Lieu fictif", landmark));
        assertThat(order.position()).isEqualTo(new GeoPoint(0.1, 0.2));
        assertThat(order.occurredAt()).isEqualTo(Instant.parse("2026-11-07T08:24:59.123Z"));
    }

    @Test
    void anInvalidBodyIsRefusedOnItsField() {
        assertRefusedOn(new RideCompletionRequest(new PlaceBody(null, null, null), null, null), "dropoff.point");
        assertRefusedOn(
                new RideCompletionRequest(new PlaceBody(new PointBody(91.0, 0.2), null, null), null, null),
                "dropoff.point.lat");
        assertRefusedOn(
                new RideCompletionRequest(new PlaceBody(new PointBody(0.1, 180.5), null, null), null, null),
                "dropoff.point.lng");
        assertRefusedOn(
                new RideCompletionRequest(new PlaceBody(new PointBody(0.1, 0.2), "x".repeat(201), null), null, null),
                "dropoff.label");
        assertRefusedOn(new RideCompletionRequest(null, new PointBody(91.0, 0.2), null), "position.lat");
        assertRefusedOn(new RideCompletionRequest(null, new PointBody(0.1, null), null), "position.lng");
    }

    // ---------------------------------------------------------------- empreinte d'idempotence

    @Test
    void theFingerprintCoversTheRideTheTabletTheDestinationThePositionAndTheGestureTime() {
        UUID rideId = UUID.randomUUID();
        UUID tablet = UUID.randomUUID();
        Instant gesture = Instant.parse("2026-11-07T08:24:59.123Z");
        GeoPoint position = new GeoPoint(0.1, 0.2);
        RideCompletionOrder order = new RideCompletionOrder(DRIVER_DROPOFF, position, gesture);
        String base = RideRules.fingerprint(rideId, tablet, order);

        // Corps absent et corps vide : la même requête.
        assertThat(RideRules.fingerprint(rideId, tablet, RideRules.completion(null)))
                .isEqualTo(RideRules.fingerprint(
                        rideId, tablet, RideRules.completion(new RideCompletionRequest(null, null, null))));
        assertThat(RideRules.fingerprint(rideId, tablet, new RideCompletionOrder(
                        new Place(DRIVER_DROPOFF.point(), DRIVER_DROPOFF.label(), DRIVER_DROPOFF.landmarkId()),
                        new GeoPoint(0.1, 0.2),
                        gesture)))
                .isEqualTo(base);
        Place otherLabel = new Place(DRIVER_DROPOFF.point(), "Autre lieu fictif", DRIVER_DROPOFF.landmarkId());
        Place otherLandmark = new Place(DRIVER_DROPOFF.point(), DRIVER_DROPOFF.label(), UUID.randomUUID());
        Place otherPoint = new Place(new GeoPoint(0.5, 0.7), DRIVER_DROPOFF.label(), DRIVER_DROPOFF.landmarkId());
        assertThat(List.of(
                        RideRules.fingerprint(UUID.randomUUID(), tablet, order),
                        // Autre tablette (ADR 0040, point 5), ou aucune.
                        RideRules.fingerprint(rideId, UUID.randomUUID(), order),
                        RideRules.fingerprint(rideId, null, order),
                        RideRules.fingerprint(rideId, tablet, new RideCompletionOrder(null, position, gesture)),
                        RideRules.fingerprint(rideId, tablet, new RideCompletionOrder(otherLabel, position, gesture)),
                        RideRules.fingerprint(rideId, tablet, new RideCompletionOrder(otherLandmark, position, gesture)),
                        RideRules.fingerprint(rideId, tablet, new RideCompletionOrder(otherPoint, position, gesture)),
                        RideRules.fingerprint(rideId, tablet, new RideCompletionOrder(DRIVER_DROPOFF, null, gesture)),
                        RideRules.fingerprint(
                                rideId, tablet, new RideCompletionOrder(DRIVER_DROPOFF, new GeoPoint(0.1, 0.3), gesture)),
                        RideRules.fingerprint(rideId, tablet, new RideCompletionOrder(DRIVER_DROPOFF, position, null))))
                .doesNotContain(base)
                .doesNotHaveDuplicates();
        // Même corps qu'une transition sans destination : jamais la même forme qu'une arrivée ou un démarrage.
        assertThat(RideRules.fingerprint(rideId, tablet, new RideCompletionOrder(null, position, gesture)))
                .isNotEqualTo(RideRules.fingerprint(rideId, tablet, new RideTransitionOrder(position, gesture)));
    }

    // ---------------------------------------------------------------- masquage

    @Test
    void noToStringShowsThePositionsOrTheLabel() {
        PointBody point = new PointBody(0.4242, 0.7373);
        PlaceBody place = new PlaceBody(new PointBody(0.6161, 0.8282), "Libellé secret fictif", null);
        for (Object value : List.of(
                new RideCompletionRequest(place, point, NOW),
                new RideCompletionOrder(
                        new Place(new GeoPoint(0.6161, 0.8282), "Libellé secret fictif", null),
                        new GeoPoint(0.4242, 0.7373),
                        NOW),
                RideRules.completion(new RideCompletionRequest(place, point, null)))) {
            assertThat(value.toString())
                    .as(value.getClass().getSimpleName())
                    .doesNotContain("0.4242")
                    .doesNotContain("0.7373")
                    .doesNotContain("0.6161")
                    .doesNotContain("0.8282")
                    .doesNotContain("secret");
        }
    }

    // ---------------------------------------------------------------- outils

    /**
     * Course attribuée au chauffeur {@link #DRIVER} sur {@link #VEHICLE}, au statut voulu, prix annoncé 500 et montant
     * dû donné (réduction = 500 - montant dû, comme le ferait un code promotionnel). Course saisie par l'opérateur :
     * client fictif.
     */
    private static StoredRide ride(RideOrigin origin, RideStatus status, Place dropoff, long amountDueXof) {
        StoredRide.Cancellation cancellation = status == RideStatus.ANNULEE
                ? new StoredRide.Cancellation(DRIVER, Role.DRIVER, "Motif fictif", RideStatus.ACCEPTEE, NOW)
                : null;
        boolean ordered = origin == RideOrigin.OPERATEUR;
        return new StoredRide(
                UUID.randomUUID(), origin, status, 4L, 5L, DRIVER, VEHICLE, SHIFT,
                new Place(new GeoPoint(0.1, 0.2), null, null), dropoff, UUID.randomUUID(), 500L, 500L - amountDueXof,
                amountDueXof, PaymentMethod.CASH,
                ordered ? new Customer(PhoneNumber.of("+221700000007"), "Client Fictif Fin", null) : null,
                ordered ? UUID.randomUUID() : null, null, CREATED, null, null, STARTED, null, cancellation);
    }

    private static void assertRefusedOn(RideCompletionRequest request, String field) {
        assertThatThrownBy(() -> RideRules.completion(request))
                .isInstanceOfSatisfying(RideException.class, e -> {
                    assertThat(e.code()).isEqualTo(RideErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                    assertThat(e.getMessage()).doesNotContain("91").doesNotContain("180.5");
                });
    }
}
