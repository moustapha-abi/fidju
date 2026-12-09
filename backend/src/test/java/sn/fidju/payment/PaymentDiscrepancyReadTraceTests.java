package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import sn.fidju.payment.PaymentDiscrepancyReadTrace.Operation;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.ride.RideStatus;
import sn.fidju.shared.IdGenerator;

/**
 * Trace des lectures du motif d'écart hors de la vue de caisse (L1-PAY-01 ; ADR 0063, décision 18), sans base : qui est
 * tracé, quand une ligne est écrite, ce qu'elle reçoit (jamais le motif), échec d'écriture qui remonte aux services, et
 * durée de conservation. Le comportement en base et par HTTP est couvert par
 * {@link PaymentDiscrepancyReadTraceIntegrationTests}.
 */
class PaymentDiscrepancyReadTraceTests {

    private static final Instant NOW = Instant.parse("2026-11-07T10:15:30.123456Z");
    private static final String REASON = "Motif fictif d'ecart U9";
    private static final UUID AUTHOR = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000b901");
    private static final UUID READER = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000b902");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final PaymentDiscrepancyReadTrace trace =
            new PaymentDiscrepancyReadTrace(jdbc, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC));

    // ---------------------------------------------------------------- qui est tracé

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_FLEET_MANAGER", "ROLE_ADMIN"})
    void theFleetManagerAndTheAdministratorAreTraced(String authority) {
        assertThat(reader(authority).discrepancyReasonIsTraced(cash(REASON, AUTHOR))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_OPERATOR", "ROLE_SUPPORT", "ROLE_PASSENGER", "ROLE_TABLET"})
    void otherRolesAreNotTracedBecauseTheyDoNotReceiveTheReason(String authority) {
        PaymentReader other = reader(authority);

        assertThat(other.seesDiscrepancyReason(cash(REASON, AUTHOR))).isFalse();
        assertThat(other.discrepancyReasonIsTraced(cash(REASON, AUTHOR))).isFalse();
    }

    @Test
    void theAuthorDriverIsNotTraced() {
        PaymentReader author = new PaymentReader(AUTHOR, Set.of("ROLE_DRIVER"));

        assertThat(author.seesDiscrepancyReason(cash(REASON, AUTHOR))).isTrue();
        assertThat(author.discrepancyReasonIsTraced(cash(REASON, AUTHOR))).isFalse();
    }

    @Test
    void anotherDriverReceivesNeitherTheReasonNorATrace() {
        PaymentReader other = new PaymentReader(READER, Set.of("ROLE_DRIVER"));

        assertThat(other.seesDiscrepancyReason(cash(REASON, AUTHOR))).isFalse();
        assertThat(other.discrepancyReasonIsTraced(cash(REASON, AUTHOR))).isFalse();
    }

    /** Porteur de plusieurs rôles : tracé dès qu'il est gestionnaire de flotte ou administrateur. */
    @Test
    void aMultiRoleReaderWhoIsFleetManagerOrAdministratorIsTraced() {
        PaymentReader driverAuthorAndManager = new PaymentReader(AUTHOR, Set.of("ROLE_DRIVER", "ROLE_FLEET_MANAGER"));
        PaymentReader supportAndManager = new PaymentReader(READER, Set.of("ROLE_SUPPORT", "ROLE_FLEET_MANAGER"));
        PaymentReader supportAndAdmin = new PaymentReader(READER, Set.of("ROLE_SUPPORT", "ROLE_ADMIN"));

        assertThat(driverAuthorAndManager.discrepancyReasonIsTraced(cash(REASON, AUTHOR))).isTrue();
        assertThat(supportAndManager.discrepancyReasonIsTraced(cash(REASON, AUTHOR))).isTrue();
        assertThat(supportAndAdmin.discrepancyReasonIsTraced(cash(REASON, AUTHOR))).isTrue();

        trace.recordIfRendered(driverAuthorAndManager, Operation.GET_PAYMENT, List.of(cash(REASON, AUTHOR)));
        verify(jdbc).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    void aNullReasonIsNeverTraced() {
        assertThat(reader("ROLE_FLEET_MANAGER").discrepancyReasonIsTraced(cash(null, AUTHOR))).isFalse();
    }

    // ---------------------------------------------------------------- quand une ligne est écrite

    @Test
    void oneLineIsWrittenForAResponseThatRendersANonNullReason() {
        StoredPayment withReason = cash(REASON, AUTHOR);
        StoredPayment other = cash("Autre motif fictif", AUTHOR);
        StoredPayment without = cash(null, AUTHOR);

        trace.recordIfRendered(
                reader("ROLE_FLEET_MANAGER"), Operation.LIST_RIDE_PAYMENTS, List.of(withReason, without, other));

        ArgumentCaptor<SqlParameterSource> parameters = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).update(anyString(), parameters.capture());
        SqlParameterSource written = parameters.getValue();
        assertThat(written.getValue("readerId")).isEqualTo(READER);
        assertThat(written.getValue("operation")).isEqualTo("listRidePayments");
        assertThat(written.getValue("paymentIds")).isEqualTo(withReason.id() + "," + other.id());
        // Heure du cœur, tronquée à la milliseconde.
        assertThat(written.getValue("accessedAt").toString()).startsWith("2026-11-07T10:15:30.123Z");
        // Aucun paramètre ne porte le motif.
        for (String name : written.getParameterNames()) {
            assertThat(String.valueOf(written.getValue(name))).doesNotContain(REASON).doesNotContain("Autre motif");
        }
    }

    @Test
    void noLineIsWrittenWithoutANonNullReason() {
        trace.recordIfRendered(reader("ROLE_ADMIN"), Operation.GET_PAYMENT, List.of(cash(null, AUTHOR)));
        trace.recordIfRendered(reader("ROLE_ADMIN"), Operation.LIST_UNPAID_RIDES, List.of());

        verify(jdbc, never()).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    void noLineIsWrittenForARoleThatIsNotTraced() {
        trace.recordIfRendered(reader("ROLE_OPERATOR"), Operation.GET_PAYMENT, List.of(cash(REASON, AUTHOR)));
        trace.recordIfRendered(reader("ROLE_SUPPORT"), Operation.LIST_RIDE_PAYMENTS, List.of(cash(REASON, AUTHOR)));
        trace.recordIfRendered(
                new PaymentReader(AUTHOR, Set.of("ROLE_DRIVER")), Operation.GET_PAYMENT, List.of(cash(REASON, AUTHOR)));

        verify(jdbc, never()).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    void theOperationsCarryTheContractOperationIds() {
        assertThat(Operation.values())
                .extracting(Operation::operationId)
                .containsExactly("getPayment", "listRidePayments", "listUnpaidRides");
    }

    // ---------------------------------------------------------------- échec d'écriture

    /** L'échec de la trace remonte : le service ne rend rien (le contrôleur répond alors par une erreur serveur). */
    @Test
    void aTraceWriteFailureMakesGetPaymentFailWithoutReturningThePayment() {
        StoredPayment payment = cash(REASON, AUTHOR);
        PaymentRepository payments = mock(PaymentRepository.class);
        when(payments.findById(payment.id())).thenReturn(Optional.of(payment));
        RideQueries rides = mock(RideQueries.class);
        when(rides.findParties(payment.rideId())).thenReturn(Optional.of(parties(payment.rideId())));
        PaymentDiscrepancyReadTrace failing = mock(PaymentDiscrepancyReadTrace.class);
        doThrow(new DataAccessResourceFailureException("écriture refusée"))
                .when(failing)
                .recordIfRendered(any(), eq(Operation.GET_PAYMENT), any());
        PaymentConsultationService service = new PaymentConsultationService(rides, payments, failing);

        assertThatThrownBy(() -> service.get(reader("ROLE_FLEET_MANAGER"), payment.id(), null))
                .isInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    void aTraceWriteFailureMakesListRidePaymentsFailWithoutReturningAPage() {
        StoredPayment payment = cash(REASON, AUTHOR);
        PaymentRepository payments = mock(PaymentRepository.class);
        when(payments.findOfRide(eq(payment.rideId()), any(), anyInt()))
                .thenReturn(List.of(payment));
        RideQueries rides = mock(RideQueries.class);
        when(rides.findParties(payment.rideId())).thenReturn(Optional.of(parties(payment.rideId())));
        PaymentDiscrepancyReadTrace failing = mock(PaymentDiscrepancyReadTrace.class);
        doThrow(new DataAccessResourceFailureException("écriture refusée"))
                .when(failing)
                .recordIfRendered(any(), eq(Operation.LIST_RIDE_PAYMENTS), any());
        PaymentConsultationService service = new PaymentConsultationService(rides, payments, failing);

        assertThatThrownBy(() -> service.listOfRide(reader("ROLE_ADMIN"), payment.rideId(), null, null, null))
                .isInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    void aRefusedRequestWritesNoLine() {
        PaymentRepository payments = mock(PaymentRepository.class);
        when(payments.findById(any())).thenReturn(Optional.empty());
        PaymentDiscrepancyReadTrace spy = mock(PaymentDiscrepancyReadTrace.class);
        PaymentConsultationService service = new PaymentConsultationService(mock(RideQueries.class), payments, spy);

        assertThatThrownBy(() -> service.get(reader("ROLE_ADMIN"), UUID.randomUUID(), null))
                .isInstanceOf(PaymentException.class);
        assertThatThrownBy(() -> service.listOfRide(reader("ROLE_ADMIN"), UUID.randomUUID(), null, 0, null))
                .isInstanceOf(PaymentException.class);

        verify(spy, never()).recordIfRendered(any(), any(), any());
    }

    // ---------------------------------------------------------------- conservation

    @Test
    void theRetentionDefaultsToThreeMonths() {
        PaymentDiscrepancyReadTraceProperties properties = new PaymentDiscrepancyReadTraceProperties(Period.parse("P3M"));
        PaymentDiscrepancyReadTracePurge purge = new PaymentDiscrepancyReadTracePurge(jdbc, properties, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(purge.cutoff(Instant.parse("2026-11-07T10:00:00Z"))).isEqualTo(Instant.parse("2026-08-07T10:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"P0D", "P-1M"})
    void aNullOrNegativeRetentionIsRefusedWithThePropertyName(String period) {
        assertThatThrownBy(() -> new PaymentDiscrepancyReadTraceProperties(Period.parse(period)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fidju.payment.discrepancy-read-trace.retention");
        assertThatThrownBy(() -> new PaymentDiscrepancyReadTraceProperties(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------------------------------------------------------------- outils

    private static PaymentReader reader(String authority) {
        return new PaymentReader(READER, Set.of(authority));
    }

    private static RideParties parties(UUID rideId) {
        return new RideParties(rideId, RideStatus.TERMINEE, null, AUTHOR, UUID.randomUUID(), UUID.randomUUID());
    }

    /** Encaissement en espèces réussi, de 350 XOF pour 500 dus, écrit par le chauffeur donné. */
    private static StoredPayment cash(String reason, UUID author) {
        return new StoredPayment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                PaymentMethod.CASH,
                PaymentChannel.CASH_COLLECTION,
                PaymentStatus.SUCCEEDED,
                1,
                350,
                500,
                500,
                reason,
                author,
                "DRIVER",
                null,
                null,
                null,
                null,
                null,
                NOW,
                NOW);
    }
}
