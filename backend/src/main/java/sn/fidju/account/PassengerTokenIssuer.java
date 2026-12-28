package sn.fidju.account;

import java.util.UUID;

/**
 * Émission des jetons Keycloak d'un passager dont le code SMS vient d'être vérifié (L1-ACC-01, {@code verifyOtp} ;
 * contrat, description du tag {@code account}). Les jetons sont émis et signés par Keycloak, jamais par le cœur
 * (ADR 0077, option B : ticket signé à usage unique échangé contre les jetons du client {@code fidju-passenger-app}).
 *
 * <p><b>Implémentation</b> : {@link KeycloakPassengerTokenIssuer}, créée par {@link PassengerTicketConfiguration} <b>seulement
 * si la clé de signature du ticket est réglée</b> ({@code fidju.account.passenger-ticket.private-key}, ADR 0086 : « clé
 * absente : route fermée »). Sans clé, aucun bean de ce type n'existe : le cœur démarre, {@link PassengerLoginService} refuse
 * de démarrer une connexion avant de toucher au code, et la route {@code verifyOtp} reste fermée ({@code 401
 * UNAUTHENTICATED}, {@link PassengerLoginAvailability}). Le cœur ne fournit
 * pas de faux émetteur qui rendrait des jetons factices ; la connexion en développement et en recette avec le faux
 * fournisseur SMS reste à décider (ADR 0077, « Ce qui reste ouvert »).
 *
 * <p>Le contrat de l'implémentation : n'émettre de jetons que pour l'identifiant reçu, ne jamais journaliser ni le ticket,
 * ni les jetons, ni la clé, et lever une exception sans jeton ni donnée personnelle en cas d'échec : {@link
 * PassengerLoginException} quand Keycloak refuse le compte pour l'un des deux motifs que le cœur contrôle aussi (autre rôle
 * que {@code PASSENGER}, compte désactivé), {@link KeycloakAdminException} pour tout autre échec. Keycloak refuse lui-même
 * un compte désactivé ou dont les rôles ne sont pas exactement {@code PASSENGER} (ADR 0077, décision 1) ; le cœur a déjà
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
