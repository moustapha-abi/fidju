package sn.fidju.keycloak.ticket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class AccountRulesTest {

    private static final String DEFAULT_ROLE = "default-roles-fidju";

    private static AccountRules.Role realm(String name) {
        return new AccountRules.Role(name, false);
    }

    private static AccountRules.Role client(String name) {
        return new AccountRules.Role(name, true);
    }

    private static boolean only(AccountRules.Role... roles) {
        return AccountRules.isPassengerOnly(Set.of(roles), DEFAULT_ROLE);
    }

    @Test
    void passengerAloneOrWithTheTwoTechnicalRolesIsAccepted() {
        assertTrue(only(realm("PASSENGER")));
        assertTrue(only(realm("PASSENGER"), realm(DEFAULT_ROLE)));
        assertTrue(only(realm("PASSENGER"), realm("offline_access")));
        assertTrue(only(realm("PASSENGER"), realm(DEFAULT_ROLE), realm("offline_access")));
    }

    @Test
    void anyOtherRoleIsRefused() {
        for (String other : new String[] {"DRIVER", "ADMIN", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "TABLET", "uma_authorization", "passenger"}) {
            assertFalse(only(realm("PASSENGER"), realm(other)), other);
        }
    }

    @Test
    void anyClientRoleIsRefusedEvenWhenNamedLikeAnAllowedRole() {
        assertFalse(only(realm("PASSENGER"), client("view-profile")));
        assertFalse(only(realm("PASSENGER"), client("manage-account")));
        assertFalse(only(realm("PASSENGER"), client("offline_access")));
        assertFalse(only(realm("PASSENGER"), client(DEFAULT_ROLE)));
        assertFalse(only(client("PASSENGER")));
        assertFalse(only(realm("PASSENGER"), client("PASSENGER")));
    }

    @Test
    void passengerRoleIsRequired() {
        assertFalse(only());
        assertFalse(only(realm(DEFAULT_ROLE), realm("offline_access")));
        assertFalse(only(realm("DRIVER")));
    }

    @Test
    void defaultRoleOfAnotherRealmIsNotTechnical() {
        assertFalse(only(realm("PASSENGER"), realm("default-roles-autre")));
        assertFalse(AccountRules.isPassengerOnly(Set.of(realm("PASSENGER"), realm(DEFAULT_ROLE)), null));
        assertTrue(AccountRules.isPassengerOnly(Set.of(realm("PASSENGER")), null));
    }

    @Test
    void roleCheckComesBeforeTheDisabledCheck() {
        assertEquals(AccountRules.Outcome.NOT_PASSENGER, AccountRules.decide(false, true, false));
        assertEquals(AccountRules.Outcome.NOT_PASSENGER, AccountRules.decide(false, false, false));
        assertEquals(AccountRules.Outcome.NOT_PASSENGER, AccountRules.decide(false, false, true));
        assertEquals(AccountRules.CODE_NOT_PASSENGER, AccountRules.decide(false, false, false).code());
    }

    @Test
    void disabledPassengerHasItsOwnReason() {
        assertEquals(AccountRules.Outcome.DISABLED, AccountRules.decide(true, false, false));
        assertEquals(AccountRules.Outcome.DISABLED, AccountRules.decide(true, false, true));
        assertEquals(AccountRules.CODE_DISABLED, AccountRules.Outcome.DISABLED.code());
    }

    @Test
    void requiredActionsAreRefusedNotBypassed() {
        assertEquals(AccountRules.Outcome.ACTION_REQUIRED, AccountRules.decide(true, true, true));
        assertEquals(AccountRules.CODE_ACTION_REQUIRED, AccountRules.Outcome.ACTION_REQUIRED.code());
    }

    @Test
    void activePassengerWithoutActionIsOk() {
        assertEquals(AccountRules.Outcome.OK, AccountRules.decide(true, true, false));
    }

    @Test
    void codesAreStableAndDistinct() {
        assertEquals("fidju_ticket_refused", Refusal.CODE_TICKET_REFUSED);
        assertEquals("fidju_account_not_passenger", AccountRules.CODE_NOT_PASSENGER);
        assertEquals("fidju_account_disabled", AccountRules.CODE_DISABLED);
        assertEquals("fidju_account_action_required", AccountRules.CODE_ACTION_REQUIRED);
        assertEquals("fidju_ticket_bad_signature", Refusal.BAD_SIGNATURE.eventError());
    }
}
