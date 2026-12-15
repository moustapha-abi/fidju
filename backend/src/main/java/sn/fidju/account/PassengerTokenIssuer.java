package sn.fidju.account;

import java.util.UUID;

/**
 * Émission des jetons Keycloak d'un passager dont le code SMS vient d'être vérifié (L1-ACC-01, {@code verifyOtp} ;
 * contrat, description du tag {@code account}). Les jetons sont émis et signés par Keycloak, jamais par le cœur
 * (ADR 0077, option B : ticket signé à usage unique échangé contre les jetons du client {@code fidju-passenger-app}).
 *
 * <p><b>Aucune implémentation dans cette partie.</b> La clé de signature du ticket, l'algorithme, la durée, le rejeu et
 * le mode de connexion en développement et en recette ne sont pas tranchés (ADR 0077, « Ce qui reste ouvert ») : le
 * cœur ne fournit donc ni émetteur réel ni faux émetteur qui rendrait des jetons factices. Tant qu'aucun bean de ce
 * type n'existe, {@link PassengerLoginService} refuse de démarrer une connexion, avant de toucher au code, et la route
 * {@code verifyOtp} n'est pas exposée.
 *
 * <p>Le contrat de l'implémentation : n'émettre de jetons que pour l'identifiant reçu, jamais journaliser ni le ticket,
 * ni les jetons, et lever une exception sans jeton ni donnée personnelle en cas d'échec. Keycloak refuse lui-même un
 * compte désactivé ou dont les rôles ne sont pas exactement {@code PASSENGER} (ADR 0077, décision 1) ; le cœur a déjà
 * fait ce contrôle avant d'appeler l'émetteur.
 */
interface PassengerTokenIssuer {

    /**
     * Jetons du passager.
     *
     * @param userId identifiant du compte passager (identifiant Keycloak, {@code sub} des jetons)
     * @return les jetons émis par Keycloak, tels quels
     */
    PassengerTokens issueFor(UUID userId);
}
