package sn.fidju.keycloak.ticket;

import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.Authenticator;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.representations.idm.OAuth2ErrorRepresentation;

/**
 * Flux « direct grant » du client public de l'app passager : seul le ticket signé par le cœur ouvre une session.
 * Aucun identifiant, mot de passe ou code n'est lu.
 *
 * <p>Ni le ticket, ni un nom d'utilisateur, ni un numéro n'est écrit dans les événements : seulement le motif.
 */
final class PassengerTicketAuthenticator implements Authenticator {

    static final String TICKET_PARAMETER = "fidju_ticket";

    private final long startedAtSeconds;

    PassengerTicketAuthenticator(long startedAtSeconds) {
        this.startedAtSeconds = startedAtSeconds;
    }

    @Override
    public void authenticate(AuthenticationFlowContext context) {
        Map<String, String> config = context.getAuthenticatorConfig() == null ? Map.of() : context.getAuthenticatorConfig().getConfig();
        KeycloakSession session = context.getSession();
        RealmModel realm = context.getRealm();

        // 1. Le client : le flux ne vaut que pour le client configuré.
        String expectedClient = config.get(PassengerTicketAuthenticatorFactory.CLIENT_ID);
        if (expectedClient == null || expectedClient.isBlank()) {
            refuseTicket(context, Refusal.BAD_CONFIGURATION);
            return;
        }
        if (!expectedClient.equals(context.getAuthenticationSession().getClient().getClientId())) {
            refuseTicket(context, Refusal.WRONG_CLIENT);
            return;
        }

        // 2. Le paramètre : un seul, rien d'autre n'est lu (ni username, ni password, ni totp).
        List<String> values = context.getHttpRequest().getDecodedFormParameters().get(TICKET_PARAMETER);
        if (values == null || values.isEmpty() || values.get(0) == null || values.get(0).isEmpty()) {
            refuseTicket(context, Refusal.NO_PARAMETER);
            return;
        }
        if (values.size() != 1) {
            refuseTicket(context, Refusal.AMBIGUOUS_PARAMETER);
            return;
        }

        // 3. Le ticket : signature, revendications, dates, usage unique.
        TicketKeys keys = TicketKeys.parse(splitKeys(config.get(PassengerTicketAuthenticatorFactory.PUBLIC_KEYS)));
        String realmId = realm.getId();
        TicketValidator validator = new TicketValidator(
                config.get(PassengerTicketAuthenticatorFactory.ISSUER),
                config.get(PassengerTicketAuthenticatorFactory.AUDIENCE),
                keys,
                startedAtSeconds,
                (jti, ttl) -> session.singleUseObjects().putIfAbsent("fidju-ticket." + realmId + "." + jti, ttl));
        TicketValidator.Result result = validator.validate(values.get(0), Instant.now().getEpochSecond());
        if (result instanceof TicketValidator.Result.Refused refused) {
            refuseTicket(context, refused.reason());
            return;
        }

        // 4. Le compte. À partir d'ici le ticket est authentique : les motifs sur le compte peuvent être rendus.
        UserModel user = session.users().getUserById(realm, ((TicketValidator.Result.Accepted) result).subject());
        if (user == null) {
            refuseTicket(context, Refusal.UNKNOWN_SUBJECT);
            return;
        }
        Optional<Set<AccountRules.Role>> roles = KeycloakRoles.effective(realm, user);
        String defaultRole = realm.getDefaultRole() == null ? null : realm.getDefaultRole().getName();
        boolean passengerOnly = user.getServiceAccountClientLink() == null
                && roles.isPresent() && AccountRules.isPassengerOnly(roles.get(), defaultRole);
        AccountRules.Outcome outcome = AccountRules.decide(passengerOnly, user.isEnabled(), user.getRequiredActionsStream().findAny().isPresent());
        if (outcome != AccountRules.Outcome.OK) {
            // Identifiant Keycloak opaque du compte (jamais son nom) : on sait pour qui, sans nom ni numéro.
            context.getEvent().user(user.getId()).error("fidju_account_" + outcome.name().toLowerCase(java.util.Locale.ROOT));
            context.failure(AuthenticationFlowError.INVALID_USER, error(outcome.code()));
            return;
        }

        context.setUser(user);
        context.success();
    }

    private static List<String> splitKeys(String raw) {
        return raw == null || raw.isBlank() ? List.of() : Arrays.asList(raw.split("##", -1));
    }

    private static void refuseTicket(AuthenticationFlowContext context, Refusal reason) {
        context.getEvent().error(reason.eventError());
        context.failure(AuthenticationFlowError.INVALID_CREDENTIALS, error(Refusal.CODE_TICKET_REFUSED));
    }

    private static Response error(String code) {
        return Response.status(Response.Status.BAD_REQUEST)
                .header("Cache-Control", "no-store")
                .header("Pragma", "no-cache")
                .entity(new OAuth2ErrorRepresentation("invalid_grant", code))
                .type(MediaType.APPLICATION_JSON_TYPE)
                .build();
    }

    @Override
    public void action(AuthenticationFlowContext context) {
        // Flux en un seul passage : aucune action de suivi.
    }

    @Override
    public boolean requiresUser() {
        return false;
    }

    @Override
    public boolean configuredFor(KeycloakSession session, RealmModel realm, UserModel user) {
        return true;
    }

    @Override
    public void setRequiredActions(KeycloakSession session, RealmModel realm, UserModel user) {
        // Aucune action requise à poser.
    }

    @Override
    public void close() {
        // Rien à libérer.
    }
}
