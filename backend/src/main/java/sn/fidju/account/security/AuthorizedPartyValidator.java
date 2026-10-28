package sn.fidju.account.security;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Refuse un jeton dont le client émetteur ({@code azp}) est absent ou inconnu dans cet environnement : la requête
 * reçoit alors {@code 401 UNAUTHENTICATED}. Le motif n'est pas renvoyé au client.
 */
final class AuthorizedPartyValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error REJECTED =
            new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "Client émetteur non autorisé", null);

    private final ClientRolePolicy policy;

    AuthorizedPartyValidator(ClientRolePolicy policy) {
        this.policy = policy;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        return policy.isKnownClient(jwt.getClaimAsString(KeycloakRoleConverter.AUTHORIZED_PARTY_CLAIM))
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(REJECTED);
    }
}
