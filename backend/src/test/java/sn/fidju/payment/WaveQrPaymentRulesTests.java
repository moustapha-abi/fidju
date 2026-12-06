package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.math.BigInteger;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import sn.fidju.ride.RidePaymentUpdates.PayableRide;
import sn.fidju.ride.RidePaymentUpdates.PaymentVehicle;
import sn.fidju.ride.RideStatus;

/**
 * Règles de la déclaration « payé par Wave » par le QR fixe du marchand ({@code declareWaveQrPayment}, L1-RID-03) sans
 * base ni contexte Spring : contrôle du corps, montant, empreinte d'idempotence, paiement écrit et sa vue, annulation
 * d'un paiement en attente.
 *
 * <p><strong>Données de test fictives</strong> : identifiants tirés au hasard, immatriculation inventée.
 */
class WaveQrPaymentRulesTests {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final UUID RIDE = UUID.randomUUID();
    private static final UUID KEY = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");
    private static final Instant DECLARED = Instant.parse("2026-12-06T08:55:00.123Z");

    // ---------------------------------------------------------------- corps

    @Test
    void aValidBodyIsKeptAsReceivedAndTheDeclarationTimeIsTruncated() {
        WaveQrPaymentOrder order = PaymentRules.waveQrDeclaration(
                RIDE, KEY, new WaveQrPaymentRequest(NODES.numberNode(500L), Instant.parse("2026-12-06T08:55:00.123456Z")));

        assertThat(order.rideId()).isEqualTo(RIDE);
        assertThat(order.idempotencyKey()).isEqualTo(KEY);
        assertThat(order.amountXof()).isEqualTo(500L);
        assertThat(order.occurredAt()).isEqualTo(DECLARED);
    }

    @Test
    void zeroIsAcceptedInTheFormOfTheBody() {
        // Le refus d'un montant différent du montant dû est un contrôle du service, pas de la forme du corps.
        assertThat(PaymentRules.waveQrDeclaration(RIDE, KEY, new WaveQrPaymentRequest(NODES.numberNode(0), DECLARED))
                        .amountXof())
                .isZero();
    }

    @Test
    void aMissingBodyIsRefused() {
        assertThatThrownBy(() -> PaymentRules.waveQrDeclaration(RIDE, KEY, null))
                .isInstanceOfSatisfying(PaymentException.class, e -> {
                    assertThat(e.code()).isEqualTo(PaymentErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isNull();
                });
    }

    @Test
    void theDeclarationTimeIsRequired() {
        assertThatThrownBy(() -> PaymentRules.waveQrDeclaration(
                        RIDE, KEY, new WaveQrPaymentRequest(NODES.numberNode(500), null)))
                .isInstanceOfSatisfying(PaymentException.class, e -> {
                    assertThat(e.code()).isEqualTo(PaymentErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("occurredAt");
                });
    }

    @Test
    void theAmountIsRequiredAndMustBeAWholeNumberOfFrancsAtLeastZero() {
        for (JsonNode invalid : new JsonNode[] {
            null,
            NODES.nullNode(),
            NODES.numberNode(-1),
            NODES.numberNode(500.0),
            NODES.numberNode(new BigInteger("9223372036854775808")),
            NODES.textNode("500"),
            NODES.booleanNode(true)
        }) {
            assertThatThrownBy(() -> PaymentRules.waveQrDeclaration(
                            RIDE, KEY, new WaveQrPaymentRequest(invalid, DECLARED)))
                    .as(String.valueOf(invalid))
                    .isInstanceOfSatisfying(PaymentException.class, e -> {
                        assertThat(e.code()).isEqualTo(PaymentErrorCode.VALIDATION_ERROR);
                        assertThat(e.field()).isEqualTo("amountXof");
                    });
        }
    }

    // ---------------------------------------------------------------- montant

    @ParameterizedTest(name = "déclaré {0} pour {1} dus : écart {2}")
    @CsvSource({"500,500,false", "499,500,true", "501,500,true", "0,500,true", "400,400,false", "0,0,false", "1,0,true"})
    void onlyTheExactAmountDueIsAccepted(long declared, long due, boolean mismatch) {
        assertThat(PaymentRules.amountMismatch(declared, due)).isEqualTo(mismatch);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void theFingerprintCoversTheRideTheAmountAndTheDeclarationTimeButNotTheKey() {
        WaveQrPaymentOrder base = new WaveQrPaymentOrder(RIDE, 500L, DECLARED, KEY);

        assertThat(PaymentRules.fingerprint(new WaveQrPaymentOrder(RIDE, 500L, DECLARED, UUID.randomUUID())))
                .isEqualTo(PaymentRules.fingerprint(base));
        assertThat(PaymentRules.fingerprint(new WaveQrPaymentOrder(UUID.randomUUID(), 500L, DECLARED, KEY)))
                .isNotEqualTo(PaymentRules.fingerprint(base));
        assertThat(PaymentRules.fingerprint(new WaveQrPaymentOrder(RIDE, 400L, DECLARED, KEY)))
                .isNotEqualTo(PaymentRules.fingerprint(base));
        assertThat(PaymentRules.fingerprint(new WaveQrPaymentOrder(RIDE, 500L, DECLARED.plusMillis(1), KEY)))
                .isNotEqualTo(PaymentRules.fingerprint(base));
    }

    // ---------------------------------------------------------------- paiement écrit et vue

    @Test
    void aDeclarationSucceedsAtOnceWithTheContractFields() {
        UUID driver = UUID.randomUUID();
        UUID shift = UUID.randomUUID();
        UUID vehicle = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        PayableRide ride = new PayableRide(
                RIDE, RideStatus.TERMINEE, driver, vehicle, shift, 500L, 400L,
                new PaymentVehicle(vehicle, "ZG-0000-A", "2"));

        StoredPayment payment = StoredPayment.waveQrDeclaration(
                id, ride, driver, new WaveQrPaymentOrder(RIDE, 400L, DECLARED, KEY), NOW);
        PaymentView view = PaymentView.of(payment, new PaymentReader(driver, Set.of("ROLE_DRIVER")));

        assertThat(payment.method()).isEqualTo(PaymentMethod.WAVE);
        assertThat(payment.channel()).isEqualTo(PaymentChannel.MERCHANT_QR_DECLARATION);
        assertThat(payment.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(payment.revision()).isEqualTo(1L);
        assertThat(payment.shiftId()).isEqualTo(shift);
        assertThat(payment.idempotencyKey()).isEqualTo(KEY);
        assertThat(view.id()).isEqualTo(id);
        assertThat(view.method()).isEqualTo(PaymentMethod.WAVE);
        assertThat(view.channel()).isEqualTo(PaymentChannel.MERCHANT_QR_DECLARATION);
        assertThat(view.amountXof()).isEqualTo(400L);
        assertThat(view.announcedPriceXof()).isEqualTo(500L);
        assertThat(view.amountDueXof()).isEqualTo(400L);
        assertThat(view.providerReference()).isNull();
        assertThat(view.recordedBy()).isEqualTo(new PaymentView.ActorView(driver, "DRIVER", null));
        assertThat(view.vehicle()).isEqualTo(new PaymentView.VehicleView(vehicle, "ZG-0000-A", "2"));
        assertThat(view.declaredAt()).isEqualTo(DECLARED);
        // L'heure de réception par le serveur fait foi : elle est distincte de l'heure de la déclaration.
        assertThat(view.createdAt()).isEqualTo(NOW);
        assertThat(view.completedAt()).isEqualTo(NOW);
    }

    @Test
    void theMessageHandedToTheRideModuleCarriesTheChannelTheVehicleAndTheDeclarationTimeButNoReason() {
        UUID driver = UUID.randomUUID();
        UUID vehicle = UUID.randomUUID();
        PayableRide ride = new PayableRide(
                RIDE, RideStatus.TERMINEE, driver, vehicle, UUID.randomUUID(), 500L, 500L,
                new PaymentVehicle(vehicle, "ZG-0000-A", null));
        StoredPayment payment = StoredPayment.waveQrDeclaration(
                UUID.randomUUID(), ride, driver, new WaveQrPaymentOrder(RIDE, 500L, DECLARED, KEY), NOW);

        var message = PaymentView.forRideTopic(payment).toMessage();

        assertThat(message.method()).isEqualTo("WAVE");
        assertThat(message.channel()).isEqualTo("MERCHANT_QR_DECLARATION");
        assertThat(message.status()).isEqualTo("SUCCEEDED");
        assertThat(message.vehicle()).isEqualTo(new PaymentVehicle(vehicle, "ZG-0000-A", null));
        assertThat(message.declaredAt()).isEqualTo(DECLARED);
        assertThat(message.providerReference()).isNull();
        assertThat(message.recordedBy().role()).isEqualTo("DRIVER");
    }

    @Test
    void aCashPaymentHasNoVehicleNorDeclarationTime() {
        UUID driver = UUID.randomUUID();
        PayableRide ride = new PayableRide(RIDE, RideStatus.TERMINEE, driver, UUID.randomUUID(), UUID.randomUUID(), 500L, 500L);
        StoredPayment cash = StoredPayment.cash(
                UUID.randomUUID(), ride, driver, new CashPaymentOrder(RIDE, 500L, null, DECLARED), NOW);

        PaymentView view = PaymentView.of(cash, new PaymentReader(driver, Set.of("ROLE_DRIVER")));

        assertThat(view.channel()).isEqualTo(PaymentChannel.CASH_COLLECTION);
        assertThat(view.vehicle()).isNull();
        assertThat(view.declaredAt()).isNull();
    }

    // ---------------------------------------------------------------- annulation d'un paiement en attente

    @Test
    void aCancelledPaymentKeepsItsDataAdvancesItsRevisionAndIsCancelled() {
        StoredPayment pending = new StoredPayment(
                UUID.randomUUID(), RIDE, UUID.randomUUID(), PaymentMethod.WAVE, PaymentChannel.ONLINE_CHECKOUT,
                PaymentStatus.PENDING, 1L, 500L, 500L, 500L, null, UUID.randomUUID(), "PASSENGER", null, null, null,
                null, null, NOW, null);

        StoredPayment cancelled = pending.cancelled();

        assertThat(cancelled.status()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(cancelled.revision()).isEqualTo(2L);
        assertThat(cancelled.id()).isEqualTo(pending.id());
        assertThat(cancelled.channel()).isEqualTo(PaymentChannel.ONLINE_CHECKOUT);
        assertThat(cancelled.amountXof()).isEqualTo(500L);
        assertThat(cancelled.createdAt()).isEqualTo(NOW);
        assertThat(PaymentView.forRideTopic(cancelled).toMessage().status()).isEqualTo("CANCELLED");
    }

    @Test
    void aRowWithoutChannelIsReadWithTheContractFallback() {
        assertThat(PaymentChannel.fallbackOf(PaymentMethod.CASH)).isEqualTo(PaymentChannel.CASH_COLLECTION);
        assertThat(PaymentChannel.fallbackOf(PaymentMethod.WAVE)).isEqualTo(PaymentChannel.ONLINE_CHECKOUT);
        assertThat(PaymentChannel.fallbackOf(PaymentMethod.ORANGE_MONEY)).isEqualTo(PaymentChannel.ONLINE_CHECKOUT);
    }
}
