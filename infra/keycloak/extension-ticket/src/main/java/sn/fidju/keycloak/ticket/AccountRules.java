package sn.fidju.keycloak.ticket;

import java.util.Set;

/**
 * Règles sur le compte, une fois le ticket vérifié (ADR 0077, ADR 0086). Logique pure : les rôles effectifs
 * sont calculés par {@link KeycloakRoles}, la décision est prise ici.
 */
public final class AccountRules {

    public static final String PASSENGER = "PASSENGER";
    public static final String OFFLINE_ACCESS = "offline_access";

    /** Codes rendus au cœur (champ error_description) pour un refus portant sur le compte. */
    public static final String CODE_NOT_PASSENGER = "fidju_account_not_passenger";
    public static final String CODE_DISABLED = "fidju_account_disabled";
    public static final String CODE_ACTION_REQUIRED = "fidju_account_action_required";

    public enum Outcome {
        OK(null),
        NOT_PASSENGER(CODE_NOT_PASSENGER),
        DISABLED(CODE_DISABLED),
        ACTION_REQUIRED(CODE_ACTION_REQUIRED);

        private final String code;

        Outcome(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /** Un rôle effectif : son nom et s'il s'agit d'un rôle de client (jamais admis). */
    public record Role(String name, boolean clientRole) { }

    private AccountRules() {
    }

    /**
     * Vrai si les rôles effectifs sont {@code PASSENGER} et, au plus, le rôle par défaut du royaume et
     * {@code offline_access}, tous trois rôles de royaume. Tout rôle de client, ou tout autre rôle, est refusé.
     */
    public static boolean isPassengerOnly(Set<Role> effectiveRoles, String realmDefaultRoleName) {
        boolean passenger = false;
        for (Role role : effectiveRoles) {
            if (role.clientRole()) {
                return false;
            }
            if (PASSENGER.equals(role.name())) {
                passenger = true;
            } else if (!OFFLINE_ACCESS.equals(role.name()) && !role.name().equals(realmDefaultRoleName)) {
                return false;
            }
        }
        return passenger;
    }

    /** Le contrôle des rôles passe avant celui du compte désactivé : un compte du personnel reçoit le même motif, actif ou non. */
    public static Outcome decide(boolean passengerOnly, boolean enabled, boolean hasRequiredActions) {
        if (!passengerOnly) {
            return Outcome.NOT_PASSENGER;
        }
        if (!enabled) {
            return Outcome.DISABLED;
        }
        if (hasRequiredActions) {
            return Outcome.ACTION_REQUIRED;
        }
        return Outcome.OK;
    }
}
