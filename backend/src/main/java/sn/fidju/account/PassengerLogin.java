package sn.fidju.account;

import java.util.Objects;
import java.util.UUID;

/**
 * Résultat d'une connexion réussie du passager : de quoi remplir le schéma {@code TokenResponse} du contrat
 * ({@code tokenType} vaut toujours {@code Bearer}).
 *
 * <p>{@link #toString()} ne montre ni jeton ni donnée personnelle.
 *
 * @param tokens jetons émis par Keycloak
 * @param userId identifiant du compte passager
 * @param newAccount vrai si le compte vient d'être créé par cette connexion ({@code TokenResponse.newAccount})
 */
record PassengerLogin(PassengerTokens tokens, UUID userId, boolean newAccount) {

    PassengerLogin {
        Objects.requireNonNull(tokens, "tokens");
        Objects.requireNonNull(userId, "userId");
    }

    @Override
    public String toString() {
        return "PassengerLogin[userId=" + userId + ", newAccount=" + newAccount + "]";
    }
}
