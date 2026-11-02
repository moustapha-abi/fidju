package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sn.fidju.account.StaffUserRules.DriverProfileInput;
import sn.fidju.shared.Language;

/** Règles du corps {@code UserCreate}, nom d'utilisateur Keycloak et curseur de {@code listUsers}. */
class StaffUserRulesTests {

    private static final DriverProfileInput PROFILE = new DriverProfileInput("FDJ-0101", "ZG-1");

    @Test
    void aDriverLogsInWithHisEmployeeNumber() {
        NewStaffUser user = StaffUserRules.newUser(
                "+221770000201", null, "Moussa", "Sané", "wo", List.of("DRIVER", "OPERATOR"), PROFILE);

        assertThat(user.driver()).isTrue();
        assertThat(user.language()).isEqualTo(Language.WO);
        assertThat(user.orderedRoles()).containsExactly(Role.DRIVER, Role.OPERATOR);
        assertThat(user.keycloakUser().username()).isEqualTo("FDJ-0101");
        assertThat(user.keycloakUser().email()).isNull();
    }

    @Test
    void anAccountWithoutTheDriverRoleUsesItsPhoneNumberAsUsername() {
        NewStaffUser user = StaffUserRules.newUser(
                "+221770000202", "awa@fidju.test", "Awa", "Diatta", null, List.of("ADMIN"), null);

        assertThat(user.driver()).isFalse();
        assertThat(user.language()).isNull();
        assertThat(user.keycloakUser().username()).isEqualTo("+221770000202");
        assertThat(user.keycloakUser().email()).isEqualTo("awa@fidju.test");
    }

    @Test
    void theDriverRoleRequiresAProfileAndOnlyItAcceptsOne() {
        assertThatThrownBy(() -> StaffUserRules.newUser(
                        "+221770000201", null, "Moussa", "Sané", null, List.of("DRIVER"), null))
                .isInstanceOfSatisfying(AccountException.class, e ->
                        assertThat(e.code()).isEqualTo(AccountException.Code.DRIVER_PROFILE_REQUIRED));
        assertThatThrownBy(() -> StaffUserRules.newUser(
                        "+221770000201", null, "Moussa", "Sané", null, List.of("SUPPORT"), PROFILE))
                .isInstanceOfSatisfying(AccountException.class, e -> {
                    assertThat(e.code()).isEqualTo(AccountException.Code.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("driverProfile");
                });
    }

    @Test
    void theFingerprintDoesNotDependOnTheOrderOfRoles() {
        NewStaffUser first = StaffUserRules.newUser(
                "+221770000202", null, "Awa", "Diatta", null, List.of("SUPPORT", "OPERATOR"), null);
        NewStaffUser second = StaffUserRules.newUser(
                "+221770000202", null, "Awa", "Diatta", null, List.of("OPERATOR", "SUPPORT"), null);

        assertThat(first.fingerprint()).isEqualTo(second.fingerprint());
    }

    @Test
    void personalDataStaysOutOfToString() {
        NewStaffUser user = StaffUserRules.newUser(
                "+221770000201", "m@fidju.test", "Moussa", "Sané", "fr", List.of("DRIVER"), PROFILE);

        assertThat(user.toString() + user.keycloakUser())
                .doesNotContain("+221770000201", "m@fidju.test", "Moussa", "Sané", "FDJ-0101", "ZG-1");
    }

    @Test
    void theCursorRoundTripsAndRefusesAnotherForm() {
        Instant createdAt = Instant.parse("2026-11-10T06:00:00.123Z");
        UUID id = UUID.randomUUID();

        assertThat(UserCursor.read(UserCursor.of(createdAt, id))).isEqualTo(new UserCursor.Key(createdAt, id));
        assertThat(UserCursor.read(null)).isNull();
        assertThatThrownBy(() -> UserCursor.read("cDE6eHg"))
                .isInstanceOfSatisfying(AccountException.class, e -> assertThat(e.field()).isEqualTo("cursor"));
        assertThatThrownBy(() -> UserCursor.read("x".repeat(513))).isInstanceOf(AccountException.class);
    }

    @Test
    void theRoleFilterAcceptsOnlyStaffRoles() {
        assertThat(StaffUserRules.roleFilter(null)).isEmpty();
        assertThat(StaffUserRules.roleFilter("FLEET_MANAGER")).contains(Role.FLEET_MANAGER);
        assertThatThrownBy(() -> StaffUserRules.roleFilter("PASSENGER")).isInstanceOf(AccountException.class);
        assertThat(StaffUserRules.pageLimit(null)).isEqualTo(20);
        assertThatThrownBy(() -> StaffUserRules.pageLimit(101)).isInstanceOf(AccountException.class);
    }
}
