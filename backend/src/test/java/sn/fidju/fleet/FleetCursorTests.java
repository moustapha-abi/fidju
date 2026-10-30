package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Curseurs opaques de pagination et taille de page, sans base. */
class FleetCursorTests {

    private static final UUID ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");

    @Test
    void vehicleCursorReadsBackItsKey() {
        String cursor = FleetCursor.vehicle("DK-1234-A", ID);

        assertThat(cursor).doesNotContain("DK-1234-A").matches("[A-Za-z0-9_-]+");
        assertThat(FleetCursor.readVehicle(cursor)).isEqualTo(new FleetCursor.VehicleKey("DK-1234-A", ID));
    }

    @Test
    void tabletCursorReadsBackItsKey() {
        Instant createdAt = Instant.parse("2026-10-30T09:15:00.123Z");
        String cursor = FleetCursor.tablet(createdAt, ID);

        assertThat(FleetCursor.readTablet(cursor)).isEqualTo(new FleetCursor.TabletKey(createdAt, ID));
    }

    @Test
    void plateWithColonsAndAccentsSurvives() {
        String cursor = FleetCursor.vehicle("ZG:É-01", ID);

        assertThat(FleetCursor.readVehicle(cursor).plateNumber()).isEqualTo("ZG:É-01");
    }

    @Test
    void absentOrEmptyCursorMeansFirstPage() {
        assertThat(FleetCursor.readVehicle(null)).isNull();
        assertThat(FleetCursor.readVehicle("")).isNull();
        assertThat(FleetCursor.readTablet(null)).isNull();
        assertThat(FleetCursor.readTablet("")).isNull();
    }

    @Test
    void cursorOfTheOtherListIsRefused() {
        String vehicleCursor = FleetCursor.vehicle("DK-1234-A", ID);
        String tabletCursor = FleetCursor.tablet(Instant.parse("2026-10-30T09:15:00Z"), ID);

        assertInvalid(() -> FleetCursor.readTablet(vehicleCursor));
        assertInvalid(() -> FleetCursor.readVehicle(tabletCursor));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "pas un curseur !",
        "djE6",
        "djE6MDE5MGQwYTAtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDAxOg"
    })
    void unreadableVehicleCursorIsRefused(String cursor) {
        assertInvalid(() -> FleetCursor.readVehicle(cursor));
    }

    @Test
    void malformedIdentifierIsRefused() {
        assertInvalid(() -> FleetCursor.readVehicle(raw("v1:0190d0a0-0000-7000-8000-00000000000z:DK-1")));
        // UUID.fromString accepterait cette forme abrégée ; le curseur exige la forme canonique.
        assertInvalid(() -> FleetCursor.readVehicle(raw("v1:0000000000000001-1-1-1-0000000000001:DK-1")));
    }

    @Test
    void plateLongerThanTheContractIsRefused() {
        assertInvalid(() -> FleetCursor.readVehicle(raw("v1:" + ID + ":" + "A".repeat(21))));
    }

    @Test
    void malformedTabletDateIsRefused() {
        assertInvalid(() -> FleetCursor.readTablet(raw("t1:" + ID + ":hier")));
    }

    @Test
    void cursorLongerThanTheContractIsRefused() {
        assertInvalid(() -> FleetCursor.readVehicle("A".repeat(FleetCursor.MAX_LENGTH + 1)));
    }

    @Test
    void pageLimitDefaultsTo20AndStaysWithin1And100() {
        assertThat(FleetRules.pageLimit(null)).isEqualTo(20);
        assertThat(FleetRules.pageLimit(1)).isEqualTo(1);
        assertThat(FleetRules.pageLimit(100)).isEqualTo(100);
        for (int limit : new int[] {0, -1, 101}) {
            assertThatThrownBy(() -> FleetRules.pageLimit(limit))
                    .isInstanceOfSatisfying(FleetException.class, e -> {
                        assertThat(e.code()).isEqualTo(FleetErrorCode.VALIDATION_ERROR);
                        assertThat(e.field()).isEqualTo("limit");
                    });
        }
    }

    private static String raw(String decoded) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(decoded.getBytes(StandardCharsets.UTF_8));
    }

    private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable read) {
        assertThatThrownBy(read).isInstanceOfSatisfying(FleetException.class, e -> {
            assertThat(e.code()).isEqualTo(FleetErrorCode.VALIDATION_ERROR);
            assertThat(e.field()).isEqualTo("cursor");
        });
    }
}
