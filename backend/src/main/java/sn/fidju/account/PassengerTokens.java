package sn.fidju.account;

import java.util.Objects;

/**
 * Jetons émis par Keycloak pour un passager, transmis tels quels (schéma {@code TokenResponse} du contrat, sans
 * {@code tokenType} ni {@code userId} ni {@code newAccount}, ajoutés par {@link PassengerLogin}).
 *
 * <p>{@link #toString()} ne montre aucun jeton.
 *
 * @param accessToken jeton d'accès
 * @param refreshToken jeton de renouvellement
 * @param idToken jeton d'identité, ou {@code null}
 * @param expiresIn durée de vie du jeton d'accès, en secondes
 * @param refreshExpiresIn durée de vie du jeton de renouvellement, en secondes
 */
record PassengerTokens(String accessToken, String refreshToken, String idToken, int expiresIn, int refreshExpiresIn) {

    PassengerTokens {
        Objects.requireNonNull(accessToken, "accessToken");
        Objects.requireNonNull(refreshToken, "refreshToken");
    }

    @Override
    public String toString() {
        return "PassengerTokens[expiresIn=" + expiresIn + ", refreshExpiresIn=" + refreshExpiresIn + "]";
    }
}
