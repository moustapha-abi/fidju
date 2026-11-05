package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.account.DriverSelection;
import sn.fidju.driver.DriverListViews.Driver;
import sn.fidju.driver.DriverListViews.DriverItem;
import sn.fidju.driver.DriverListViews.DriverPage;
import sn.fidju.driver.DriverListViews.RatedDriver;
import sn.fidju.driver.ShiftViews.VehicleSummary;

/** Règles, curseur et corps de réponse de {@code listDrivers} (L1-DSP-02, partie 2a), sans base ni contexte Spring. */
class DriverListRulesTests {

    private static final UUID A = UUID.fromString("0190d0a0-0000-7000-8000-00000000d001");
    private static final UUID B = UUID.fromString("0190d0a0-0000-7000-8000-00000000d002");
    private static final UUID C = UUID.fromString("0190d0a0-0000-7000-8000-00000000d003");

    private static final ObjectMapper JSON = new ObjectMapper();

    // ---------------------------------------------------------------- disponibilité

    @Test
    void aDriverWithoutAnOpenShiftIsOffDuty() {
        assertThat(DriverListRules.availability(false, false)).isEqualTo(DriverAvailabilityStatus.OFF_DUTY);
        // Une course active sans service ouvert ne peut pas exister ; elle ne change rien à la règle.
        assertThat(DriverListRules.availability(false, true)).isEqualTo(DriverAvailabilityStatus.OFF_DUTY);
    }

    @Test
    void aDriverInServiceIsOnRideOnlyWithAnActiveRide() {
        assertThat(DriverListRules.availability(true, true)).isEqualTo(DriverAvailabilityStatus.ON_RIDE);
        assertThat(DriverListRules.availability(true, false)).isEqualTo(DriverAvailabilityStatus.AVAILABLE);
    }

    @Test
    void theEnumFollowsTheContract() {
        assertThat(DriverAvailabilityStatus.values())
                .extracting(Enum::name)
                .containsExactly("OFF_DUTY", "AVAILABLE", "ON_RIDE");
    }

    // ---------------------------------------------------------------- note moyenne (ADR 0033)

    @Test
    void onlyFleetManagerAndAdminSeeTheRating() {
        assertThat(DriverListRules.showsRating(Set.of("ROLE_FLEET_MANAGER"))).isTrue();
        assertThat(DriverListRules.showsRating(Set.of("ROLE_ADMIN"))).isTrue();
        assertThat(DriverListRules.showsRating(Set.of("ROLE_OPERATOR", "ROLE_FLEET_MANAGER"))).isTrue();
        assertThat(DriverListRules.showsRating(Set.of("ROLE_OPERATOR"))).isFalse();
        assertThat(DriverListRules.showsRating(Set.of("ROLE_SUPPORT"))).isFalse();
        assertThat(DriverListRules.showsRating(Set.of("FLEET_MANAGER", "ADMIN"))).isFalse();
        assertThat(DriverListRules.showsRating(Set.of())).isFalse();
    }

    // ---------------------------------------------------------------- filtre

    @Test
    void withoutFilterEveryDriverIsSelected() {
        assertThat(DriverListRules.selection(null, Set.of(A, B), Set.of(A))).isEqualTo(DriverSelection.all());
    }

    @Test
    void offDutySelectsEveryDriverExceptThoseInService() {
        DriverSelection selection =
                DriverListRules.selection(DriverAvailabilityStatus.OFF_DUTY, Set.of(A, B), Set.of(A));
        assertThat(selection.mode()).isEqualTo(DriverSelection.Mode.EXCEPT);
        assertThat(selection.ids()).containsExactlyInAnyOrder(A, B);
    }

    @Test
    void onRideAndAvailableSplitTheDriversInService() {
        DriverSelection onRide = DriverListRules.selection(DriverAvailabilityStatus.ON_RIDE, Set.of(A, B, C), Set.of(A));
        assertThat(onRide.mode()).isEqualTo(DriverSelection.Mode.ONLY);
        assertThat(onRide.ids()).containsExactly(A);

        DriverSelection available =
                DriverListRules.selection(DriverAvailabilityStatus.AVAILABLE, Set.of(A, B, C), Set.of(A));
        assertThat(available.mode()).isEqualTo(DriverSelection.Mode.ONLY);
        assertThat(available.ids()).containsExactlyInAnyOrder(B, C);
    }

    @Test
    void noDriverInServiceSelectsNobodyForOnRideAndAvailable() {
        assertThat(DriverListRules.selection(DriverAvailabilityStatus.ON_RIDE, Set.of(), Set.of()).selectsNothing())
                .isTrue();
        assertThat(DriverListRules.selection(DriverAvailabilityStatus.AVAILABLE, Set.of(), Set.of()).selectsNothing())
                .isTrue();
        assertThat(DriverListRules.selection(DriverAvailabilityStatus.OFF_DUTY, Set.of(), Set.of()).selectsNothing())
                .isFalse();
    }

    // ---------------------------------------------------------------- curseur

    @Test
    void theCursorCarriesOnlyTheIdentifier() {
        String cursor = DriverListCursor.of(A);
        assertThat(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8)).isEqualTo("d1:" + A);
        assertThat(cursor).doesNotContain("=");
        assertThat(DriverListCursor.read(cursor)).isEqualTo(A);
    }

    @Test
    void anAbsentCursorStartsTheList() {
        assertThat(DriverListCursor.read(null)).isNull();
        assertThat(DriverListCursor.read("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"%%%", "bm9u", "ZDE6", "ZDE6bm9u", "czE6MDE5MGQwYTAtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDBkMDAx"})
    void anUnreadableCursorIsRefused(String cursor) {
        assertThatThrownBy(() -> DriverListCursor.read(cursor))
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("cursor");
                });
    }

    @Test
    void aNonCanonicalIdentifierIsRefused() {
        String upper = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("d1:" + A.toString().toUpperCase()).getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> DriverListCursor.read(upper)).isInstanceOf(DriverException.class);
    }

    @Test
    void aTooLongCursorIsRefused() {
        assertThatThrownBy(() -> DriverListCursor.read("a".repeat(DriverListCursor.MAX_LENGTH + 1)))
                .isInstanceOf(DriverException.class);
    }

    // ---------------------------------------------------------------- corps de réponse

    private static Driver driver(boolean inService) {
        return new Driver(
                A,
                "Prenomfictif",
                "Nomfictif",
                "+221700009999",
                "MAT-FICTIF",
                inService ? DriverAvailabilityStatus.AVAILABLE : DriverAvailabilityStatus.OFF_DUTY,
                inService ? B : null,
                inService ? new VehicleSummary(C, "ZG-999", null) : null,
                true);
    }

    @Test
    void theOperatorViewHasNoRatingKey() throws Exception {
        JsonNode node = JSON.readTree(JSON.writeValueAsString(driver(false)));
        assertThat(fieldNames(node)).containsExactly(
                "id", "firstName", "lastName", "phoneNumber", "employeeNumber", "availability", "currentShiftId",
                "currentVehicle", "enabled");
        assertThat(node.get("currentShiftId").isNull()).isTrue();
        assertThat(node.get("currentVehicle").isNull()).isTrue();
    }

    @Test
    void theFleetManagerViewWritesANullRating() throws Exception {
        JsonNode node = JSON.readTree(JSON.writeValueAsString(RatedDriver.of(driver(true), null)));
        assertThat(fieldNames(node)).containsExactly(
                "id", "firstName", "lastName", "phoneNumber", "employeeNumber", "availability", "currentShiftId",
                "currentVehicle", "averageRating", "enabled");
        assertThat(node.get("averageRating").isNull()).isTrue();
        assertThat(node.get("currentVehicle").get("plateNumber").asText()).isEqualTo("ZG-999");
        assertThat(node.get("currentVehicle").get("fleetNumber").isNull()).isTrue();
    }

    @Test
    void aPageWritesTheNextCursorEvenWhenNull() throws Exception {
        DriverPage page = new DriverPage(List.<DriverItem>of(driver(false)), null);
        JsonNode node = JSON.readTree(JSON.writeValueAsString(page));
        assertThat(fieldNames(node)).containsExactlyInAnyOrder("items", "nextCursor");
        assertThat(node.get("nextCursor").isNull()).isTrue();
        assertThat(node.get("items").get(0).has("averageRating")).isFalse();
    }

    @Test
    void toStringShowsNeitherNameNorNumber() {
        for (Object view : List.of(
                driver(true), RatedDriver.of(driver(true), null), new DriverPage(List.of(driver(false)), null))) {
            assertThat(view.toString())
                    .doesNotContain("Prenomfictif")
                    .doesNotContain("Nomfictif")
                    .doesNotContain("700009999")
                    .doesNotContain("MAT-FICTIF")
                    .contains(A.toString());
        }
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
