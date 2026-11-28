package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.ride.RidePaymentUpdates.PayableRide;
import sn.fidju.ride.RideStatus;

/**
 * Règles de l'encaissement en espèces ({@code recordCashPayment}, L1-PAY-01, partie 1) sans base ni contexte Spring :
 * contrôle du corps, motif d'écart, statut payable, empreinte d'idempotence, paiement écrit et sa vue, masquage du motif
 * dans les {@code toString()}.
 *
 * <p><strong>Données de test fictives</strong> : motifs inventés, identifiants tirés au hasard.
 */
class PaymentRulesTests {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final UUID RIDE = UUID.randomUUID();
    private static final String REASON = "Motif fictif d'écart de test";
    private static final Instant NOW = Instant.parse("2026-11-05T09:00:00Z");

    // ---------------------------------------------------------------- corps

    @Test
    void aValidBodyIsKeptAsReceivedAndTheGestureTimeIsTruncated() {
        CashPaymentOrder order = PaymentRules.cashPayment(new CashPaymentRequest(
                RIDE, NODES.numberNode(450L), REASON, Instant.parse("2026-11-05T08:59:59.123456Z")));

        assertThat(order.rideId()).isEqualTo(RIDE);
        assertThat(order.amountXof()).isEqualTo(450L);
        assertThat(order.discrepancyReason()).isEqualTo(REASON);
        assertThat(order.occurredAt()).isEqualTo(Instant.parse("2026-11-05T08:59:59.123Z"));
    }

    @Test
    void zeroIsAnAcceptedAmountAndTheReasonAndGestureTimeAreOptional() {
        CashPaymentOrder order = PaymentRules.cashPayment(new CashPaymentRequest(RIDE, NODES.numberNode(0), null, null));

        assertThat(order.amountXof()).isZero();
        assertThat(order.discrepancyReason()).isNull();
        assertThat(order.occurredAt()).isNull();
    }

    @Test
    void aMissingBodyOrRideIsRefused() {
        assertRefusedOn(null, null);
        assertRefusedOn(new CashPaymentRequest(null, NODES.numberNode(500), null, null), "rideId");
    }

    @Test
    void theAmountMustBeAWholeNonNegativeJsonNumber() {
        List<JsonNode> refused = List.of(
                NODES.nullNode(),
                NODES.missingNode(),
                NODES.numberNode(-1L),
                NODES.numberNode(500.0d),
                NODES.numberNode(499.5d),
                NODES.textNode("500"),
                NODES.booleanNode(true),
                NODES.numberNode(BigInteger.TWO.pow(70)));
        for (JsonNode amount : refused) {
            assertRefusedOn(new CashPaymentRequest(RIDE, amount, null, null), "amountXof");
        }
        assertRefusedOn(new CashPaymentRequest(RIDE, null, null, null), "amountXof");
    }

    @Test
    void theReasonHasFromOneTo500CharactersWithoutControlCharacters() {
        assertRefusedOn(new CashPaymentRequest(RIDE, NODES.numberNode(400), "", null), "discrepancyReason");
        assertRefusedOn(new CashPaymentRequest(RIDE, NODES.numberNode(400), "m".repeat(501), null), "discrepancyReason");
        assertRefusedOn(new CashPaymentRequest(RIDE, NODES.numberNode(400), "motif\u0000", null), "discrepancyReason");

        // 500 caractères comptés en points de code : un emoji compte pour un.
        String fiveHundred = "😀" + "m".repeat(499);
        assertThat(PaymentRules.cashPayment(new CashPaymentRequest(RIDE, NODES.numberNode(400), fiveHundred, null))
                        .discrepancyReason())
                .isEqualTo(fiveHundred);
        assertThat(PaymentRules.cashPayment(
                                new CashPaymentRequest(RIDE, NODES.numberNode(400), "ligne 1\nligne 2\tfin", null))
                        .discrepancyReason())
                .isEqualTo("ligne 1\nligne 2\tfin");
    }

    // ---------------------------------------------------------------- motif d'écart et statut

    @ParameterizedTest(name = "encaissé {0}, dû {1}, motif {2} : refus {3}")
    @CsvSource({
        "500, 500, false, false",
        "500, 500, true, false",
        "400, 500, false, true",
        "400, 500, true, false",
        "600, 500, false, true",
        "600, 500, true, false",
        "0, 500, false, true",
        "0, 0, false, false"
    })
    void anAmountDifferentFromTheAmountDueRequiresAReasonBelowAsAbove(
            long amount, long due, boolean withReason, boolean refused) {
        assertThat(PaymentRules.discrepancyReasonMissing(amount, due, withReason ? REASON : null)).isEqualTo(refused);
    }

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void onlyAFinishedRideIsPayable(RideStatus status) {
        assertThat(PaymentRules.isPayable(status)).as(status.name()).isEqualTo(status == RideStatus.TERMINEE);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void theFingerprintCoversEveryFieldAndCannotBeImitated() {
        CashPaymentOrder base = new CashPaymentOrder(RIDE, 500L, null, null);
        String fingerprint = PaymentRules.fingerprint(base);

        assertThat(PaymentRules.fingerprint(new CashPaymentOrder(RIDE, 500L, null, null))).isEqualTo(fingerprint);
        assertThat(List.of(
                        new CashPaymentOrder(UUID.randomUUID(), 500L, null, null),
                        new CashPaymentOrder(RIDE, 501L, null, null),
                        new CashPaymentOrder(RIDE, 500L, REASON, null),
                        new CashPaymentOrder(RIDE, 500L, null, NOW)))
                .extracting(PaymentRules::fingerprint)
                .doesNotContain(fingerprint)
                .doesNotHaveDuplicates();
        // Un motif ne peut pas imiter le champ qui le suit.
        assertThat(PaymentRules.fingerprint(new CashPaymentOrder(RIDE, 500L, "a|occurredAt=-", null)))
                .isNotEqualTo(PaymentRules.fingerprint(new CashPaymentOrder(RIDE, 500L, "a", null)));
    }

    // ---------------------------------------------------------------- paiement écrit et vue

    @Test
    void aCashPaymentSucceedsAtOnceWithTheAmountsOfTheRideAndTheDriverAsAuthor() {
        UUID driver = UUID.randomUUID();
        UUID shift = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        PayableRide ride = new PayableRide(RIDE, RideStatus.TERMINEE, driver, UUID.randomUUID(), shift, 500L, 400L);

        StoredPayment payment = StoredPayment.cash(id, ride, driver, new CashPaymentOrder(RIDE, 350L, REASON, NOW), NOW);
        PaymentView view = PaymentView.of(payment, new PaymentReader(driver, Set.of("ROLE_DRIVER")));

        assertThat(payment.shiftId()).isEqualTo(shift);
        assertThat(payment.occurredAt()).isEqualTo(NOW);
        assertThat(view.id()).isEqualTo(id);
        assertThat(view.rideId()).isEqualTo(RIDE);
        assertThat(view.method()).isEqualTo(PaymentMethod.CASH);
        assertThat(view.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(view.revision()).isEqualTo(1L);
        assertThat(view.amountXof()).isEqualTo(350L);
        assertThat(view.announcedPriceXof()).isEqualTo(500L);
        assertThat(view.amountDueXof()).isEqualTo(400L);
        assertThat(view.refundedAmountXof()).isZero();
        assertThat(view.pendingRefundAmountXof()).isZero();
        assertThat(view.discrepancy().discrepancyReason()).isEqualTo(REASON);
        assertThat(view.providerReference()).isNull();
        assertThat(view.checkout().checkoutUrl()).isNull();
        assertThat(view.recordedBy()).isEqualTo(new PaymentView.ActorView(driver, "DRIVER", null));
        assertThat(view.createdAt()).isEqualTo(NOW);
        assertThat(view.completedAt()).isEqualTo(NOW);
    }

    @Test
    void theReasonNeverAppearsInToString() {
        UUID driver = UUID.randomUUID();
        PayableRide ride = new PayableRide(RIDE, RideStatus.TERMINEE, driver, UUID.randomUUID(), UUID.randomUUID(),
                500L, 500L);
        CashPaymentOrder order = new CashPaymentOrder(RIDE, 300L, REASON, NOW);
        StoredPayment payment = StoredPayment.cash(UUID.randomUUID(), ride, driver, order, NOW);
        for (Object value : List.of(
                new CashPaymentRequest(RIDE, NODES.numberNode(300), REASON, NOW),
                order,
                payment,
                PaymentView.of(payment, new PaymentReader(driver, Set.of("ROLE_DRIVER"))),
                PaymentView.of(payment, new PaymentReader(driver, Set.of("ROLE_DRIVER"))).discrepancy(),
                new PaymentIdempotency.Call(driver, UUID.randomUUID(), "recordCashPayment",
                        PaymentRules.fingerprint(order), 201, "/api/v1/payments/cash"))) {
            assertThat(value.toString()).as(value.getClass().getSimpleName()).doesNotContain(REASON);
        }
    }

    // ---------------------------------------------------------------- outils

    private static void assertRefusedOn(CashPaymentRequest request, String field) {
        assertThatThrownBy(() -> PaymentRules.cashPayment(request))
                .isInstanceOfSatisfying(PaymentException.class, e -> {
                    assertThat(e.code()).isEqualTo(PaymentErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                    // Le message ne recopie jamais la valeur reçue.
                    assertThat(e.getMessage()).doesNotContain("m".repeat(20)).doesNotContain("\u0000");
                });
    }
}
