package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Curseur de la liste des services, fermeture d'un service et empreintes d'idempotence, sans base. */
class ShiftCursorAndEntityTests {

    private static final UUID ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000042");
    private static final Instant T0 = Instant.parse("2026-10-30T07:00:00.120Z");

    private static String encode(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    // ---------------------------------------------------------------- curseur

    @Test
    void cursorRoundTrips() {
        ShiftCursor.Key key = ShiftCursor.read(ShiftCursor.of(T0, ID));
        assertThat(key.startedAt()).isEqualTo(T0);
        assertThat(key.id()).isEqualTo(ID);
    }

    @Test
    void absentOrEmptyCursorIsTheFirstPage() {
        assertThat(ShiftCursor.read(null)).isNull();
        assertThat(ShiftCursor.read("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"pas un curseur !", "AAAA", "czE6"})
    void unreadableCursorIsRefused(String cursor) {
        assertInvalid(cursor);
    }

    @Test
    void cursorOfAnotherListOrWithANonCanonicalIdIsRefused() {
        assertInvalid(encode("f1:" + ID + ":" + T0));
        assertInvalid(encode("v1:" + ID + ":" + T0));
        assertInvalid(encode("s1:" + ID.toString().toUpperCase() + ":" + T0));
        assertInvalid(encode("s1:" + ID + ":hier"));
    }

    @Test
    void tooLongCursorIsRefused() {
        assertInvalid("A".repeat(ShiftCursor.MAX_LENGTH + 1));
    }

    private static void assertInvalid(String cursor) {
        assertThatThrownBy(() -> ShiftCursor.read(cursor))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("cursor");
                });
    }

    // ---------------------------------------------------------------- fermeture

    @Test
    void closingRecordsTheEndAndTheDeviceTime() {
        ShiftEntity shift = ShiftEntity.of(ID, UUID.randomUUID(), UUID.randomUUID(), T0, 1_000, null);
        Instant device = T0.plusSeconds(60);
        shift.close(T0.plusSeconds(3_600), 1_042, device);

        assertThat(shift.isOpen()).isFalse();
        assertThat(shift.status()).isEqualTo(ShiftStatus.CLOSED);
        assertThat(shift.endedAt()).isEqualTo(T0.plusSeconds(3_600));
        assertThat(shift.endOdometerKm()).isEqualTo(1_042L);
        assertThat(shift.endOccurredAt()).isEqualTo(device);
        assertThat(shift.startOdometerKm()).isEqualTo(1_000L);
    }

    @Test
    void theEndIsNeverBeforeTheStartEvenIfTheServerClockWentBack() {
        ShiftEntity shift = ShiftEntity.of(ID, UUID.randomUUID(), UUID.randomUUID(), T0, 0, null);
        shift.close(T0.minusSeconds(5), 0, null);
        assertThat(shift.endedAt()).isEqualTo(T0);
    }

    @Test
    void aShiftClosesOnlyOnceAndNeverBelowItsStart() {
        ShiftEntity shift = ShiftEntity.of(ID, UUID.randomUUID(), UUID.randomUUID(), T0, 100, null);
        assertThatThrownBy(() -> shift.close(T0, 99, null)).isInstanceOf(IllegalArgumentException.class);
        shift.close(T0, 100, null);
        assertThatThrownBy(() -> shift.close(T0, 200, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anOpenShiftHasNoClosingAuthorAndTheDriverClosureIsMarkedAsSuch() {
        ShiftEntity shift = ShiftEntity.of(ID, UUID.randomUUID(), UUID.randomUUID(), T0, 1_000, null);
        assertThat(shift.closedBy()).isNull();
        assertThat(shift.closedByUserId()).isNull();

        shift.close(T0.plusSeconds(60), 1_010, null);

        assertThat(shift.closedBy()).isEqualTo(ShiftClosedBy.DRIVER);
        assertThat(shift.closedByUserId()).isNull();
    }

    @Test
    void aManagerClosureRecordsTheRoleAndTheManagerWithoutAnyDeviceTime() {
        UUID manager = UUID.randomUUID();
        ShiftEntity shift = ShiftEntity.of(ID, UUID.randomUUID(), UUID.randomUUID(), T0, 1_000, null);

        shift.closeByManager(T0.plusSeconds(3_600), 1_042, manager);

        assertThat(shift.isOpen()).isFalse();
        assertThat(shift.closedBy()).isEqualTo(ShiftClosedBy.FLEET_MANAGER);
        assertThat(shift.closedByUserId()).isEqualTo(manager);
        assertThat(shift.endedAt()).isEqualTo(T0.plusSeconds(3_600));
        assertThat(shift.endOdometerKm()).isEqualTo(1_042L);
        assertThat(shift.endOccurredAt()).isNull();
    }

    @Test
    void aManagerClosureNeedsTheManagerAndKeepsTheRulesOfAnyClosure() {
        ShiftEntity shift = ShiftEntity.of(ID, UUID.randomUUID(), UUID.randomUUID(), T0, 100, null);
        assertThatThrownBy(() -> shift.closeByManager(T0, 100, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> shift.closeByManager(T0, 99, UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(shift.isOpen()).isTrue();

        shift.closeByManager(T0, 100, UUID.randomUUID());
        assertThatThrownBy(() -> shift.closeByManager(T0, 100, UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> shift.close(T0, 100, null)).isInstanceOf(IllegalStateException.class);
        assertThat(shift.closedBy()).isEqualTo(ShiftClosedBy.FLEET_MANAGER);
    }

    @Test
    void aShiftBelongsToItsDriverOnly() {
        UUID driver = UUID.randomUUID();
        ShiftEntity shift = ShiftEntity.of(ID, driver, UUID.randomUUID(), T0, 0, null);
        assertThat(shift.belongsTo(driver)).isTrue();
        assertThat(shift.belongsTo(UUID.randomUUID())).isFalse();
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void lockKeyDependsOnTheCallerAndTheKey() {
        UUID caller = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        assertThat(ShiftIdempotency.lockKey(caller, key)).isEqualTo(ShiftIdempotency.lockKey(caller, key));
        assertThat(ShiftIdempotency.lockKey(caller, key)).isNotEqualTo(ShiftIdempotency.lockKey(UUID.randomUUID(), key));
        assertThat(ShiftIdempotency.lockKey(caller, key)).isNotEqualTo(ShiftIdempotency.lockKey(caller, UUID.randomUUID()));
    }

    @Test
    void requestHashIsASha256() {
        assertThat(ShiftIdempotency.sha256("openShift\nx")).hasSize(32);
        assertThat(ShiftIdempotency.sha256("a")).isNotEqualTo(ShiftIdempotency.sha256("b"));
    }
}
