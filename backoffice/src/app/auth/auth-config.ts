import { LogLevel, OpenIdConfiguration } from 'angular-auth-oidc-client';

/** Client OIDC public du back-office et royaume Keycloak (`infra/keycloak/realm-fidju.json`). */
export const OIDC_CLIENT_ID = 'fidju-backoffice';
export const OIDC_REALM = 'fidju';

/**
 * Origine du serveur de développement Angular (`npm start`). C'est la seule adresse de redirection
 * déclarée sur le client `fidju-backoffice` du royaume de développement.
 */
export const DEV_SERVER_ORIGIN = 'http://localhost:4200';

/** Keycloak de la pile de développement (`infra/docker-compose.yml`, port 8180, sans préfixe). */
export const DEV_ISSUER = `http://localhost:8180/realms/${OIDC_REALM}`;

/**
 * Émetteur des jetons, déduit de l'origine de la page :
 * - servi par `npm start` (http://localhost:4200) : Keycloak de la pile de développement ;
 * - partout ailleurs (recette, puis production) : Keycloak publié sous `/auth` sur la même
 *   origine que le back-office, par le frontal (`infra/recette/caddy/Caddyfile`).
 *
 * Aucune adresse de recette ou de production n'est donc écrite dans le code : la même image
 * sert tous les environnements déployés.
 */
export function resolveIssuer(location: Pick<Location, 'origin'>): string {
  if (location.origin === DEV_SERVER_ORIGIN) {
    return DEV_ISSUER;
  }
  return `${location.origin}/auth/realms/${OIDC_REALM}`;
}

/**
 * Configuration de `angular-auth-oidc-client` : code d'autorisation avec PKCE (S256, par défaut
 * pour `responseType: 'code'`), renouvellement par jeton de rafraîchissement, sans iframe.
 */
export function buildOidcConfig(location: Pick<Location, 'origin'>): OpenIdConfiguration {
  const home = `${location.origin}/`;
  return {
    configId: OIDC_CLIENT_ID,
    authority: resolveIssuer(location),
    clientId: OIDC_CLIENT_ID,
    redirectUrl: home,
    postLogoutRedirectUri: home,
    responseType: 'code',
    // Les rôles de royaume arrivent par la portée par défaut `roles` du client.
    scope: 'openid profile',
    // Renouvellement avant l'expiration du jeton d'accès (300 s dans le royaume).
    silentRenew: true,
    useRefreshToken: true,
    renewTimeBeforeTokenExpiresInSeconds: 30,
    ignoreNonceAfterRefresh: true,
    // Pas de jeton hors ligne (`offline_access`) : la session suit celle de Keycloak.
    disableRefreshTokenOfflineAccessScopeWarning: true,
    // Pas d'iframe de contrôle de session : aucun cadre tiers, compatible avec X-Frame-Options.
    startCheckSession: false,
    // Nom de l'utilisateur lu dans le jeton d'identité, sans appel à `userinfo`.
    autoUserInfo: false,
    // Pas de navigation imposée par la bibliothèque après le retour de Keycloak : `AuthService`
    // rouvre la page demandée, ou affiche l'échec sans nouvelle tentative.
    triggerAuthorizationResultEvent: true,
    // Le jeton est ajouté par notre intercepteur, pour les seules requêtes /api/ de même origine.
    secureRoutes: [],
    logLevel: LogLevel.Warn,
  };
}
