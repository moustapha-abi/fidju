package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import sn.fidju.tracking.HeldDriverActionCounts.Item;
import sn.fidju.tracking.HeldDriverActionsReport.DriverRequest;
import sn.fidju.tracking.HeldDriverActionsReport.Request;

/** Forme du corps de {@code reportHeldDriverActions}. */
class HeldDriverActionsReportTests {

    private static final Instant AT = Instant.parse("2026-12-27T10:00:00Z");
    private static final Item CASH = new Item(HeldDriverActionType.CASH_PAYMENT, 2);

    @Test
    void anEmptyListMeansNothingIsHeld() {
        assertThat(new Request(AT, AT, List.of()).validated().drivers()).isEmpty();
    }

    @Test
    void theCountersCannotStartAfterTheReport() {
        rejected(new Request(AT, AT.plusNanos(1), List.of()), "countersStartedAt");
    }

    @Test
    void theReportTimeMustBeWithinTheAdmittedDates() {
        rejected(new Request(HeldDriverActionsReport.LATEST.plusSeconds(1), AT, List.of()), "reportedAt");
    }

    @Test
    void theCountersStartMustBeWithinTheAdmittedDates() {
        rejected(new Request(AT, HeldDriverActionsReport.EARLIEST.minusNanos(1), List.of()), "countersStartedAt");
    }

    @Test
    void theOldestHeldTimeMustBeWithinTheAdmittedDates() {
        rejected(one(List.of(CASH), Instant.MAX, List.of()), "drivers[0].oldestHeldAt");
        rejected(one(List.of(CASH), Instant.MIN, List.of()), "drivers[0].oldestHeldAt");
    }

    @Test
    void requiredFieldsAndListsAreChecked() {
        rejected(new Request(null, AT, List.of()), "reportedAt");
        rejected(new Request(AT, null, List.of()), "countersStartedAt");
        rejected(new Request(AT, AT, null), "drivers");
        rejected(of(Collections.singletonList(null)), "drivers[0]");
        rejected(of(List.of(new DriverRequest(null, null, List.of(), null, null, List.of()))), "drivers[0].driverId");
        rejected(one(null, null, List.of()), "drivers[0].heldActions");
        rejected(one(List.of(), null, null), "drivers[0].expiredActionTotals");
        rejected(of(IntStream.range(0, 11)
                        .mapToObj(i -> new DriverRequest(UUID.randomUUID(), null, List.of(), null, null, List.of()))
                        .toList()),
                "drivers");
    }

    @Test
    void driversAndTypesAppearOnce() {
        UUID driver = UUID.randomUUID();
        DriverRequest entry = new DriverRequest(driver, null, List.of(), null, null, List.of());
        rejected(of(List.of(entry, entry)), "drivers[1].driverId");
        rejected(one(List.of(CASH, CASH), AT, List.of()), "drivers[0].heldActions");
        rejected(one(List.of(), null, List.of(CASH, CASH)), "drivers[0].expiredActionTotals");
        rejected(one(List.of(new Item(HeldDriverActionType.OTHER, 0)), AT, List.of()), "drivers[0].heldActions.count");
    }

    @Test
    void theOldestTimeGoesWithHeldActions() {
        rejected(one(List.of(CASH), null, List.of()), "drivers[0].oldestHeldAt");
        rejected(one(List.of(), AT, List.of()), "drivers[0].oldestHeldAt");
    }

    @Test
    void theOldestSafetyAlertTimeGoesWithAHeldSafetyAlertButMayBeMissing() {
        Item safety = new Item(HeldDriverActionType.SAFETY_ALERT, 1);
        assertThat(one(List.of(safety), AT, List.of()).validated().drivers().get(0).oldestHeldSafetyAlertAt()).isNull();
        assertThat(withSafetyTime(List.of(safety), AT).validated().drivers().get(0).oldestHeldSafetyAlertAt())
                .isEqualTo(AT);
        rejected(withSafetyTime(List.of(CASH), AT), "drivers[0].oldestHeldSafetyAlertAt");
        rejected(withSafetyTime(List.of(safety), Instant.MAX), "drivers[0].oldestHeldSafetyAlertAt");
        rejected(withSafetyTime(List.of(safety), Instant.MIN), "drivers[0].oldestHeldSafetyAlertAt");
    }

    @Test
    void theFingerprintOnlyChangesWhenTheSafetyTimeIsSent() {
        Item safety = new Item(HeldDriverActionType.SAFETY_ALERT, 1);
        UUID driver = UUID.randomUUID();
        String without = of(List.of(new DriverRequest(driver, null, List.of(safety), AT, null, List.of())))
                .validated().fingerprint();
        String with = of(List.of(new DriverRequest(driver, null, List.of(safety), AT, AT, List.of())))
                .validated().fingerprint();

        // Empreinte d'avant 3.29.0 inchangée : un rejeu à cheval sur le déploiement reste reconnu.
        assertThat(without).endsWith("|" + AT + "|{}").isNotEqualTo(with);
        assertThat(with).startsWith(without);
    }

    private static Request withSafetyTime(List<Item> held, Instant safetySince) {
        return of(List.of(new DriverRequest(UUID.randomUUID(), null, held, AT, safetySince, List.of())));
    }

    private static Request one(List<Item> held, Instant oldest, List<Item> expired) {
        return of(List.of(new DriverRequest(UUID.randomUUID(), null, held, oldest, null, expired)));
    }

    private static Request of(List<DriverRequest> drivers) {
        return new Request(AT, AT, drivers);
    }

    private static void rejected(Request request, String field) {
        assertThatThrownBy(request::validated)
                .isInstanceOfSatisfying(PositionException.class, e -> assertThat(e.field()).isEqualTo(field));
    }
}
