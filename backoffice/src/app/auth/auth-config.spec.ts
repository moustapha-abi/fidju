import { buildOidcConfig, DEV_ISSUER, OIDC_CLIENT_ID, resolveIssuer } from './auth-config';
import { backofficeRolesFromClaims, isBackofficeRole } from './roles';

describe('Configuration OIDC', () => {
  it('prend le Keycloak de la pile de développement depuis le serveur Angular', () => {
    expect(resolveIssuer({ origin: 'http://localhost:4200' })).toBe(
      'http://localhost:8180/realms/fidju',
    );
    expect(DEV_ISSUER).toBe('http://localhost:8180/realms/fidju');
  });

  it('déduit l’émetteur de l’origine partout ailleurs (recette, production, CI)', () => {
    expect(resolveIssuer({ origin: 'https://recette.fidju.sn' })).toBe(
      'https://recette.fidju.sn/auth/realms/fidju',
    );
    expect(resolveIssuer({ origin: 'https://localhost' })).toBe(
      'https://localhost/auth/realms/fidju',
    );
    expect(resolveIssuer({ origin: 'http://localhost:4300' })).toBe(
      'http://localhost:4300/auth/realms/fidju',
    );
  });

  it('demande le code d’autorisation pour le client public du back-office', () => {
    const config = buildOidcConfig({ origin: 'https://recette.fidju.sn' });

    expect(config.clientId).toBe(OIDC_CLIENT_ID);
    expect(config.clientId).toBe('fidju-backoffice');
    expect(config.responseType).toBe('code');
    expect(config.authority).toBe('https://recette.fidju.sn/auth/realms/fidju');
    expect(config.redirectUrl).toBe('https://recette.fidju.sn/');
    expect(config.postLogoutRedirectUri).toBe('https://recette.fidju.sn/');
    expect(config.scope?.split(' ')).toContain('openid');
    expect(config.scope?.split(' ')).not.toContain('offline_access');
  });

  it('renouvelle par jeton de rafraîchissement, sans iframe ni route sécurisée de la bibliothèque', () => {
    const config = buildOidcConfig({ origin: 'https://recette.fidju.sn' });

    expect(config.silentRenew).toBe(true);
    expect(config.useRefreshToken).toBe(true);
    expect(config.startCheckSession).toBe(false);
    expect(config.silentRenewUrl).toBeUndefined();
    expect(config.secureRoutes).toEqual([]);
    expect(config.renewTimeBeforeTokenExpiresInSeconds).toBeGreaterThan(0);
  });

  it('laisse l’application choisir la page ouverte après le retour de Keycloak', () => {
    expect(
      buildOidcConfig({ origin: 'https://recette.fidju.sn' }).triggerAuthorizationResultEvent,
    ).toBe(true);
  });
});

describe('Rôles du back-office', () => {
  it('lit les rôles de royaume du jeton d’accès et ignore les autres', () => {
    const claims = {
      realm_access: { roles: ['default-roles-fidju', 'ADMIN', 'PASSENGER', 'OPERATOR'] },
    };
    expect(backofficeRolesFromClaims(claims)).toEqual(['OPERATOR', 'ADMIN']);
  });

  it('renvoie une liste vide sans rôle du back-office ou sur un jeton mal formé', () => {
    expect(backofficeRolesFromClaims({ realm_access: { roles: ['DRIVER', 'TABLET'] } })).toEqual(
      [],
    );
    expect(backofficeRolesFromClaims({ realm_access: { roles: 'ADMIN' } })).toEqual([]);
    expect(backofficeRolesFromClaims({ roles: ['ADMIN'] })).toEqual([]);
    expect(backofficeRolesFromClaims(null)).toEqual([]);
    expect(backofficeRolesFromClaims('ADMIN')).toEqual([]);
  });

  it('reconnaît les quatre rôles du back-office seulement', () => {
    for (const role of ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN']) {
      expect(isBackofficeRole(role)).toBe(true);
    }
    for (const role of ['PASSENGER', 'DRIVER', 'TABLET', 'admin', 42]) {
      expect(isBackofficeRole(role)).toBe(false);
    }
  });
});
