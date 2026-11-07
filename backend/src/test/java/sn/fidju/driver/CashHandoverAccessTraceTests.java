package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import sn.fidju.driver.CashHandoverViews.CashHandoverPaymentPage;
import sn.fidju.driver.ShiftCollections.CashCollection;
import sn.fidju.driver.ShiftCollections.CashPaymentLine;
import sn.fidju.fleet.FleetService;
import sn.fidju.shared.IdGenerator;

/**
 * Trace d'accès de {@code listCashHandoverPayments} (L1-DRV-02, partie 6 ; contrat 3.5.1), sans base : quand la ligne est
 * écrite par {@link CashHandoverService#listPayments}, ce qu'elle reçoit, l'échec d'écriture, et la durée de conservation
 * ({@link CashHandoverAccessTraceProperties}, {@link CashHandoverAccessTracePurge#cutoff}). Le comportement en base et
 * par HTTP est couvert par {@link CashHandoverAccessTraceIntegrationTests}.
 */
class CashHandoverAccessTraceTests {

    private static final Instant NOW = Instant.parse("2026-11-07T10:15:30.123456Z");
    private static final UUID HANDOVER = UUID.fromString("0190d0a0-0000-7000-8000-00000000a601");
    private static final UUID SHIFT = UUID.fromString("0190d0a0-0000-7000-8000-00000000a602");
    private static final UUID DRIVER = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000a603");
    private static final UUID READER = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000a604");
    private static final String REASON = "Motif fictif d'ecart A6";

    private CashHandoverRepository handovers;
    private ShiftCollections collections;
    private CashHandoverAccessTrace trace;
    private CashHandoverService service;

    @BeforeEach
    void service() {
        handovers = mock(CashHandoverRepository.class);
        collections = mock(ShiftCollections.class);
        trace = mock(CashHandoverAccessTrace.class);
        service = new CashHandoverService(
                handovers,
                mock(CashHandoverValidationRepository.class),
                mock(ShiftRepository.class),
                collections,
                mock(FleetService.class),
                new IdGenerator(),
                mock(EntityManager.class),
                trace,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    // ---------------------------------------------------------------- écriture de la ligne

    /** Une page rendue : une ligne, avec la remise, l'appelant et l'heure du cœur (à la milliseconde), rien d'autre. */
    @Test
    void aServedPageWritesOneLineWithTheIdentifiersOnly() {
        knownHandover();
        when(collections.cashPaymentsOf(eq(SHIFT), any(), anyInt())).thenReturn(List.of(line()));

        CashHandoverPaymentPage page = service.listPayments(HANDOVER, READER, null, null);

        assertThat(page.items()).hasSize(1);
        verify(trace).record(HANDOVER, READER, Instant.parse("2026-11-07T10:15:30.123Z"));
    }

    /** Une page vide (remise sans espèces) est aussi une réponse 200 : sa ligne est écrite. */
    @Test
    void anEmptyPageIsTracedToo() {
        knownHandover();
        when(collections.cashPaymentsOf(eq(SHIFT), any(), anyInt())).thenReturn(List.of());

        assertThat(service.listPayments(HANDOVER, READER, null, 20).items()).isEmpty();
        verify(trace).record(eq(HANDOVER), eq(READER), any());
    }

    /** Remise inconnue ({@code 404}) : aucune ligne. */
    @Test
    void anUnknownHandoverIsNotTraced() {
        when(handovers.findById(HANDOVER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listPayments(HANDOVER, READER, null, null))
                .isInstanceOfSatisfying(
                        DriverException.class, e -> assertThat(e.code()).isEqualTo(DriverErrorCode.RESOURCE_NOT_FOUND));
        verifyNoInteractions(trace);
    }

    /** Paramètre invalide ({@code 400}) : refusé avant toute lecture, aucune ligne. */
    @Test
    void anInvalidParameterIsNotTraced() {
        knownHandover();

        assertThatThrownBy(() -> service.listPayments(HANDOVER, READER, null, 0))
                .isInstanceOfSatisfying(
                        DriverException.class, e -> assertThat(e.code()).isEqualTo(DriverErrorCode.VALIDATION_ERROR));
        assertThatThrownBy(() -> service.listPayments(HANDOVER, READER, "pas un curseur !", null))
                .isInstanceOf(DriverException.class);
        verify(trace, never()).record(any(), any(), any());
    }

    /** Échec d'écriture de la trace : l'exception remonte, aucune page n'est rendue (question 42). */
    @Test
    void aTraceWriteFailureFailsTheRead() {
        knownHandover();
        when(collections.cashPaymentsOf(eq(SHIFT), any(), anyInt())).thenReturn(List.of(line()));
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("base indisponible");
        doThrow(failure).when(trace).record(any(), any(), any());

        assertThatThrownBy(() -> service.listPayments(HANDOVER, READER, null, null)).isSameAs(failure);
    }

    // ---------------------------------------------------------------- conservation

    @Test
    void retentionDefaultsToThreeMonthsAndMustBePositive() {
        assertThat(new CashHandoverAccessTraceProperties(Period.ofMonths(3)).retention()).isEqualTo(Period.parse("P3M"));
        for (Period invalid : new Period[] {null, Period.ZERO, Period.ofMonths(-3)}) {
            assertThatThrownBy(() -> new CashHandoverAccessTraceProperties(invalid))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("fidju.driver.cash-handover-access-trace.retention");
        }
    }

    /** Limite de conservation : l'heure du cœur moins 3 mois calendaires, en UTC. */
    @Test
    void theCutoffIsThreeCalendarMonthsBeforeNow() {
        CashHandoverAccessTracePurge purge = new CashHandoverAccessTracePurge(
                null, new CashHandoverAccessTraceProperties(Period.ofMonths(3)), Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(purge.cutoff(NOW)).isEqualTo(Instant.parse("2026-08-07T10:15:30.123456Z"));
        assertThat(purge.cutoff(Instant.parse("2026-05-31T23:30:00Z"))).isEqualTo(Instant.parse("2026-02-28T23:30:00Z"));
    }

    // ---------------------------------------------------------------- outils

    private void knownHandover() {
        CashHandoverEntity handover =
                CashHandoverEntity.pending(HANDOVER, SHIFT, DRIVER, new CashCollection(1, 500, 450), NOW);
        when(handovers.findById(HANDOVER)).thenReturn(Optional.of(handover));
    }

    private static CashPaymentLine line() {
        return new CashPaymentLine(UUID.randomUUID(), UUID.randomUUID(), NOW.minusSeconds(3600), 500, 450, REASON);
    }
}
