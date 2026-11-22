import { Location } from '@angular/common';
import { provideLocationMocks } from '@angular/common/testing';
import { TestBed } from '@angular/core/testing';
import {
  EventTypes,
  LoginResponse,
  OidcSecurityService,
  PublicEventsService,
} from 'angular-auth-oidc-client';
import { firstValueFrom, Observable, of, throwError } from 'rxjs';

import { APP_LOCATION } from './app-location';
import {
  AuthService,
  isAuthorizationCallback,
  RETURN_URL_STORAGE_KEY,
  sanitizeReturnUrl,
  sessionFromClaims,
} from './auth.service';

const ID_CLAIMS = {
  preferred_username: 'gestionnaire-test',
  given_name: 'Awa',
  family_name: 'Diatta',
};
const END_SESSION_URL =
  'https://recette.fidju.sn/auth/realms/fidju/protocol/openid-connect/logout?id_token_hint=x';
const ACCESS_CLAIMS = { realm_access: { roles: ['default-roles-fidju', 'FLEET_MANAGER'] } };

class FakeOidc {
  response: Observable<LoginResponse> = of({
    isAuthenticated: true,
    userData: ID_CLAIMS,
    accessToken: 'jeton-acces',
    idToken: 'jeton-identite',
  });
  idClaims: unknown = ID_CLAIMS;
  accessClaims: unknown = ACCESS_CLAIMS;
  token = 'jeton-acces';

  checkAuth = vi.fn(() => this.response);
  authorize = vi.fn();
  /** Par défaut, Keycloak annonce une fin de session : la bibliothèque appelle `urlHandler`. */
  logoff = vi.fn(
    (_configId?: string, options?: { urlHandler?: (url: string) => void }): Observable<unknown> => {
      options?.urlHandler?.(END_SESSION_URL);
      return of(null);
    },
  );
  logoffLocal = vi.fn();
  getAccessToken = vi.fn(() => of(this.token));
  forceRefreshSession = vi.fn(
    (): Observable<LoginResponse> =>
      of({
        isAuthenticated: true,
        userData: ID_CLAIMS,
        accessToken: 'jeton-renouvele',
        idToken: 'jeton-identite',
      }),
  );
  getPayloadFromIdToken = vi.fn(() => of(this.idClaims));
  getPayloadFromAccessToken = vi.fn(() => of(this.accessClaims));
}

function notAuthenticated(): Observable<LoginResponse> {
  return of({ isAuthenticated: false, userData: null, accessToken: '', idToken: '' });
}

describe('AuthService', () => {
  let oidc: FakeOidc;
  let assign: ReturnType<typeof vi.fn>;

  function setup(search = '') {
    oidc = new FakeOidc();
    assign = vi.fn();
    TestBed.configureTestingModule({
      providers: [
        provideLocationMocks(),
        { provide: OidcSecurityService, useValue: oidc },
        {
          provide: APP_LOCATION,
          useValue: { origin: 'https://recette.fidju.sn', search, assign },
        },
      ],
    });
    return TestBed.inject(AuthService);
  }

  beforeEach(() => sessionStorage.clear());

  it('ouvre la session avec le nom et les rôles lus dans les jetons', async () => {
    const auth = setup();

    await auth.initialize();

    expect(auth.status()).toBe('authenticated');
    expect(auth.session()).toEqual({
      username: 'gestionnaire-test',
      displayName: 'Awa Diatta',
      roles: ['FLEET_MANAGER'],
    });
    expect(auth.hasBackofficeRole()).toBe(true);
    expect(auth.hasAnyRole(['FLEET_MANAGER', 'ADMIN'])).toBe(true);
    expect(auth.hasAnyRole(['OPERATOR'])).toBe(false);
  });

  it('reste sans session quand aucun jeton n’est en mémoire, sans partir seul vers Keycloak', async () => {
    const auth = setup();
    oidc.response = notAuthenticated();

    await auth.initialize();

    expect(auth.status()).toBe('unauthenticated');
    expect(auth.session()).toBeNull();
    expect(oidc.authorize).not.toHaveBeenCalled();
  });

  it('rouvre la page demandée avant la connexion, au retour de Keycloak', async () => {
    const auth = setup('?code=abc&state=xyz&session_state=s');
    sessionStorage.setItem(RETURN_URL_STORAGE_KEY, '/vehicules-tablettes');

    await auth.initialize();

    expect(TestBed.inject(Location).path()).toBe('/vehicules-tablettes');
    expect(sessionStorage.getItem(RETURN_URL_STORAGE_KEY)).toBeNull();
  });

  it('passe en erreur sans relancer la connexion quand le retour de Keycloak est refusé', async () => {
    const auth = setup('?error=access_denied&state=xyz');
    oidc.response = notAuthenticated();

    await auth.initialize();

    expect(auth.status()).toBe('error');
    expect(oidc.authorize).not.toHaveBeenCalled();
    expect(TestBed.inject(Location).path()).toBe('/');
  });

  it('ne laisse rien de la tentative refusée dans le navigateur', async () => {
    const auth = setup('?error=access_denied&state=xyz');
    oidc.response = notAuthenticated();
    sessionStorage.setItem(
      'fidju.oidc.login.fidju-backoffice',
      JSON.stringify({ authStateControl: 'xyz', authNonce: 'n', codeVerifier: 'v' }),
    );
    sessionStorage.setItem(RETURN_URL_STORAGE_KEY, '/caisse');

    await auth.initialize();

    expect(oidc.logoffLocal).toHaveBeenCalledOnce();
    expect(sessionStorage.length).toBe(0);
  });

  it('passe en erreur quand la vérification du code échoue', async () => {
    const auth = setup('?code=abc&state=xyz');
    oidc.response = throwError(() => new Error('jeton invalide'));

    await auth.initialize();

    expect(auth.status()).toBe('error');
  });

  it('part vers Keycloak en retenant la page à rouvrir', () => {
    const auth = setup();

    auth.login('/caisse');

    expect(auth.status()).toBe('redirecting');
    expect(oidc.authorize).toHaveBeenCalledOnce();
    expect(sessionStorage.getItem(RETURN_URL_STORAGE_KEY)).toBe('/caisse');
  });

  it('refuse de retenir une adresse hors de l’application', () => {
    const auth = setup();

    auth.login('//exemple.com/piege');

    expect(sessionStorage.getItem(RETURN_URL_STORAGE_KEY)).toBe('/');
  });

  it('se déconnecte par Keycloak (fin de session)', async () => {
    const auth = setup();
    await auth.initialize();

    auth.logout();

    expect(oidc.logoff).toHaveBeenCalledOnce();
    expect(assign).toHaveBeenCalledWith(END_SESSION_URL);
    expect(oidc.logoffLocal).not.toHaveBeenCalled();
    expect(auth.status()).toBe('signingOut');
  });

  it('ferme la session localement quand Keycloak n’annonce pas de fin de session', async () => {
    const auth = setup();
    await auth.initialize();
    // Pas d'`end_session_endpoint` : la bibliothèque termine sans appeler `urlHandler`.
    oidc.logoff.mockReturnValue(of(null));
    sessionStorage.setItem('fidju.oidc.login.fidju-backoffice', '{"authStateControl":"x"}');

    auth.logout();

    expect(assign).not.toHaveBeenCalled();
    expect(oidc.logoffLocal).toHaveBeenCalledOnce();
    expect(auth.status()).toBe('unauthenticated');
    expect(auth.session()).toBeNull();
    expect(sessionStorage.length).toBe(0);
  });

  it('efface la session locale si la déconnexion par Keycloak échoue', async () => {
    const auth = setup();
    await auth.initialize();
    oidc.logoff.mockReturnValue(throwError(() => new Error('réseau')));

    auth.logout();

    expect(oidc.logoffLocal).toHaveBeenCalledOnce();
    expect(auth.status()).toBe('unauthenticated');
    expect(auth.session()).toBeNull();
  });

  it('marque la session expirée quand le renouvellement échoue', async () => {
    const auth = setup();
    await auth.initialize();

    TestBed.inject(PublicEventsService).fireEvent(EventTypes.SilentRenewFailed);

    expect(auth.status()).toBe('expired');
  });

  it('relit les rôles après un renouvellement des jetons', async () => {
    const auth = setup();
    await auth.initialize();
    oidc.accessClaims = { realm_access: { roles: ['ADMIN'] } };

    TestBed.inject(PublicEventsService).fireEvent(EventTypes.NewAuthenticationResult);
    await Promise.resolve();
    await Promise.resolve();

    expect(auth.roles()).toEqual(['ADMIN']);
  });

  it('renouvellement forcé : émet le nouveau jeton demandé à Keycloak', async () => {
    const auth = setup();
    await auth.initialize();

    const token = await firstValueFrom(auth.renewAccessToken());

    expect(oidc.forceRefreshSession).toHaveBeenCalledOnce();
    expect(token).toBe('jeton-renouvele');
    expect(token).not.toBe(oidc.token);
  });

  it('renouvellement forcé : un jeton identique à l’ancien est un échec (null)', async () => {
    const auth = setup();
    await auth.initialize();
    oidc.forceRefreshSession.mockReturnValueOnce(
      of({ isAuthenticated: true, userData: ID_CLAIMS, accessToken: oidc.token, idToken: 'x' }),
    );

    expect(await firstValueFrom(auth.renewAccessToken())).toBeNull();
  });

  it('compte désactivé : jetons effacés, état final, aucune redirection avant le clic', async () => {
    const auth = setup();
    await auth.initialize();

    auth.markAccountDisabled();

    expect(oidc.logoffLocal).toHaveBeenCalledOnce();
    expect(auth.status()).toBe('disabled');
    expect(auth.session()).toBeNull();
    expect(oidc.authorize).not.toHaveBeenCalled();
    expect(assign).not.toHaveBeenCalled();

    // Refus simultanés ou répétés : un seul passage à l'état final, aucune redirection.
    auth.markAccountDisabled();
    expect(oidc.logoffLocal).toHaveBeenCalledOnce();
    expect(auth.status()).toBe('disabled');
    expect(oidc.authorize).not.toHaveBeenCalled();

    auth.login('/');
    expect(oidc.authorize).toHaveBeenCalledOnce();
  });

  it('renouvellement forcé : émet null quand Keycloak refuse (erreur ou session non ouverte)', async () => {
    const auth = setup();
    await auth.initialize();

    oidc.forceRefreshSession.mockReturnValueOnce(throwError(() => new Error('invalid_grant')));
    expect(await firstValueFrom(auth.renewAccessToken())).toBeNull();

    oidc.forceRefreshSession.mockReturnValueOnce(notAuthenticated());
    expect(await firstValueFrom(auth.renewAccessToken())).toBeNull();
  });

  it('signInAgain : jetons effacés, session fermée, départ vers la connexion', async () => {
    const auth = setup();
    await auth.initialize();
    sessionStorage.setItem('fidju.oidc.login.authStateControl', '{}');

    auth.signInAgain('/');

    expect(oidc.logoffLocal).toHaveBeenCalledOnce();
    expect(sessionStorage.getItem('fidju.oidc.login.authStateControl')).toBeNull();
    expect(auth.session()).toBeNull();
    expect(auth.status()).toBe('redirecting');
    expect(oidc.authorize).toHaveBeenCalledOnce();
  });

  it('signInAgain sans adresse : rouvre la page courante après la connexion', async () => {
    const auth = setup();
    await auth.initialize();
    TestBed.inject(Location).go('/flotte');

    auth.signInAgain();

    expect(sessionStorage.getItem(RETURN_URL_STORAGE_KEY)).toBe('/flotte');
  });

  it('fournit le jeton d’accès courant', async () => {
    const auth = setup();

    expect(await firstValueFrom(auth.accessToken())).toBe('jeton-acces');
  });
});

describe('Fonctions de session', () => {
  it('reconnaît un retour de Keycloak', () => {
    expect(isAuthorizationCallback('?code=a&state=b')).toBe(true);
    expect(isAuthorizationCallback('?error=login_required&state=b')).toBe(true);
    expect(isAuthorizationCallback('?code=a')).toBe(false);
    expect(isAuthorizationCallback('')).toBe(false);
  });

  it('choisit le nom affiché', () => {
    expect(sessionFromClaims({ name: 'Awa Diatta', preferred_username: 'a' }, {}).displayName).toBe(
      'Awa Diatta',
    );
    expect(sessionFromClaims({ preferred_username: 'admin-test' }, {}).displayName).toBe(
      'admin-test',
    );
    expect(sessionFromClaims(null, null)).toEqual({ username: '', displayName: '', roles: [] });
  });

  it('ne garde que les chemins internes', () => {
    expect(sanitizeReturnUrl('/caisse?jour=2026-10-30')).toBe('/caisse?jour=2026-10-30');
    expect(sanitizeReturnUrl('https://exemple.com')).toBe('/');
    expect(sanitizeReturnUrl('//exemple.com')).toBe('/');
    expect(sanitizeReturnUrl('/\\exemple.com')).toBe('/');
    expect(sanitizeReturnUrl(null)).toBe('/');
  });
});
