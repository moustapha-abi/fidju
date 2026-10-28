package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import sn.fidju.account.Role;

class ClientRolePolicyTests {

    private static final Map<String, Set<Role>> CLIENTS = Map.of(
            "fidju-passenger-app", Set.of(Role.PASSENGER),
            "fidju-driver-app", Set.of(Role.DRIVER),
            "fidju-backoffice", Set.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN),
            "fidju-dev-cli", Set.of(Role.values()));

    private static final String TABLETS = "^fidju-tablette-[a-z0-9-]+$";

    @Test
    void mapsEachApplicationClientToItsRoles() {
        ClientRolePolicy policy = new ClientRolePolicy(CLIENTS, TABLETS, false);

        assertThat(policy.allowedRoles("fidju-passenger-app")).containsExactly(Role.PASSENGER);
        assertThat(policy.allowedRoles("fidju-driver-app")).containsExactly(Role.DRIVER);
        assertThat(policy.allowedRoles("fidju-backoffice"))
                .containsExactlyInAnyOrder(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN);
    }

    @Test
    void tabletClientsGetTabletRoleOnly() {
        ClientRolePolicy policy = new ClientRolePolicy(CLIENTS, TABLETS, false);

        assertThat(policy.allowedRoles("fidju-tablette-dev-1")).containsExactly(Role.TABLET);
        assertThat(policy.allowedRoles("fidju-tablette-zig-03")).containsExactly(Role.TABLET);
        assertThat(policy.isKnownClient("fidju-tablette-")).isFalse();
        assertThat(policy.isKnownClient("x-fidju-tablette-1")).isFalse();
    }

    @Test
    void noTabletIsAcceptedWithoutPattern() {
        ClientRolePolicy policy = new ClientRolePolicy(CLIENTS, "", false);

        assertThat(policy.isKnownClient("fidju-tablette-dev-1")).isFalse();
    }

    @Test
    void missingOrUnknownClientHasNoRole() {
        ClientRolePolicy policy = new ClientRolePolicy(CLIENTS, TABLETS, true);

        assertThat(policy.allowedRoles(null)).isEmpty();
        assertThat(policy.allowedRoles(" ")).isEmpty();
        assertThat(policy.allowedRoles("fidju-backend")).isEmpty();
        assertThat(policy.isKnownClient("inconnu")).isFalse();
    }

    @Test
    void devCliIsIgnoredOutsideDevProfileEvenIfConfigured() {
        assertThat(new ClientRolePolicy(CLIENTS, TABLETS, false).isKnownClient("fidju-dev-cli")).isFalse();
    }

    @Test
    void devCliIsRefusedOutsideDevProfileEvenIfTabletPatternMatchesIt() {
        assertThat(new ClientRolePolicy(Map.of(), ".*", false).isKnownClient("fidju-dev-cli")).isFalse();
    }

    @Test
    void devCliIsAcceptedInDevProfile() {
        assertThat(new ClientRolePolicy(CLIENTS, TABLETS, true).allowedRoles("fidju-dev-cli"))
                .containsExactlyInAnyOrder(Role.values());
    }

    @Test
    void clientConfiguredWithoutRoleIsUnknown() {
        assertThat(new ClientRolePolicy(Map.of("vide", Set.of()), TABLETS, false).isKnownClient("vide")).isFalse();
    }
}
