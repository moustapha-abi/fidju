import { HttpClient, HttpErrorResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';

import { apiAuthInterceptor, isSameOriginApiRequest } from './api-auth.interceptor';
import { APP_LOCATION } from './app-location';
import { AuthService } from './auth.service';

const ORIGIN = 'https://recette.fidju.sn';

describe('Intercepteur du jeton d’accès', () => {
  let http: HttpClient;
  let controller: HttpTestingController;
  let token: string;
  let markAccountDisabled: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    markAccountDisabled = vi.fn();
    token = 'jeton-acces';
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([apiAuthInterceptor])),
        provideHttpClientTesting(),
        { provide: APP_LOCATION, useValue: { origin: ORIGIN, search: '' } },
        { provide: AuthService, useValue: { accessToken: () => of(token), markAccountDisabled } },
      ],
    });
    http = TestBed.inject(HttpClient);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => controller.verify());

  function authorizationFor(url: string): string | null {
    http.get(url).subscribe();
    const request = controller.expectOne(url);
    request.flush({});
    return request.request.headers.get('Authorization');
  }

  it('ajoute le jeton aux requêtes /api/ de même origine', () => {
    expect(authorizationFor('/api/v1/vehicles')).toBe('Bearer jeton-acces');
    expect(authorizationFor(`${ORIGIN}/api/v1/tablets`)).toBe('Bearer jeton-acces');
  });

  it('n’envoie jamais le jeton à une autre origine', () => {
    expect(authorizationFor('https://exemple.com/api/v1/vehicles')).toBeNull();
    expect(authorizationFor('//exemple.com/api/v1/vehicles')).toBeNull();
    expect(authorizationFor('http://recette.fidju.sn/api/v1/vehicles')).toBeNull();
    expect(authorizationFor('https://recette.fidju.sn.exemple.com/api/v1/vehicles')).toBeNull();
    expect(authorizationFor('https://recette.fidju.sn:8443/api/v1/vehicles')).toBeNull();
  });

  it('n’envoie pas le jeton hors de /api/ sur la même origine (Keycloak, fichiers)', () => {
    expect(authorizationFor('/auth/realms/fidju/protocol/openid-connect/token')).toBeNull();
    expect(authorizationFor('/apiv1/vehicles')).toBeNull();
    expect(authorizationFor('/api/../auth/realms/fidju')).toBeNull();
    expect(authorizationFor('/favicon.svg')).toBeNull();
  });

  it('laisse la requête partir sans en-tête quand il n’y a pas de jeton', () => {
    token = '';
    expect(authorizationFor('/api/v1/vehicles')).toBeNull();
  });
});

describe('Intercepteur : refus 403 ACCOUNT_DISABLED', () => {
  let http: HttpClient;
  let controller: HttpTestingController;
  let markAccountDisabled: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    markAccountDisabled = vi.fn();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([apiAuthInterceptor])),
        provideHttpClientTesting(),
        { provide: APP_LOCATION, useValue: { origin: ORIGIN, search: '' } },
        { provide: AuthService, useValue: { accessToken: () => of('jeton'), markAccountDisabled } },
      ],
    });
    http = TestBed.inject(HttpClient);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => controller.verify());

  /** Envoie la requête, y répond par l'erreur donnée et renvoie l'erreur reçue par l'appelant. */
  function refuse(url: string, status: number, body: object | string | null): HttpErrorResponse | null {
    let received: HttpErrorResponse | null = null;
    http.get(url).subscribe({ error: (e: HttpErrorResponse) => (received = e) });
    controller.expectOne(url).flush(body, { status, statusText: 'Refus' });
    return received;
  }

  it('403 ACCOUNT_DISABLED sur /api/ de même origine : session fermée, erreur retransmise', () => {
    const error = refuse('/api/v1/vehicles', 403, { code: 'ACCOUNT_DISABLED', status: 403 });
    expect(markAccountDisabled).toHaveBeenCalledOnce();
    expect(error?.status).toBe(403);
    expect((error?.error as { code: string }).code).toBe('ACCOUNT_DISABLED');
  });

  it('plusieurs refus simultanés : chacun est retransmis, le service reçoit chaque signal', () => {
    refuse('/api/v1/vehicles', 403, { code: 'ACCOUNT_DISABLED' });
    refuse(`${ORIGIN}/api/v1/tablets`, 403, { code: 'ACCOUNT_DISABLED' });
    expect(markAccountDisabled).toHaveBeenCalledTimes(2);
  });

  it('autres 403 et autres erreurs : traitement inchangé, erreur retransmise', () => {
    for (const [status, body] of [
      [403, { code: 'FORBIDDEN' }],
      [403, { code: 'TABLET_REVOKED' }],
      [403, 'texte'],
      [403, null],
      [401, { code: 'ACCOUNT_DISABLED' }],
      [500, { code: 'ACCOUNT_DISABLED' }],
      [404, { code: 'RESOURCE_NOT_FOUND' }],
    ] as const) {
      expect(refuse('/api/v1/vehicles', status, body)?.status).toBe(status);
    }
    expect(markAccountDisabled).not.toHaveBeenCalled();
  });

  it('autre hôte ou hors /api/ : jamais de fermeture de session', () => {
    refuse('https://keycloak.exemple.com/api/v1/x', 403, { code: 'ACCOUNT_DISABLED' });
    refuse('/auth/realms/fidju/token', 403, { code: 'ACCOUNT_DISABLED' });
    expect(markAccountDisabled).not.toHaveBeenCalled();
  });
});

describe('isSameOriginApiRequest', () => {
  it('compare l’origine complète et le chemin normalisé', () => {
    expect(isSameOriginApiRequest('/api/v1/me', ORIGIN)).toBe(true);
    expect(isSameOriginApiRequest('api/v1/me', ORIGIN)).toBe(true);
    expect(isSameOriginApiRequest('/api', ORIGIN)).toBe(false);
    expect(isSameOriginApiRequest('/\\exemple.com/api/v1/me', ORIGIN)).toBe(false);
    expect(isSameOriginApiRequest('javascript:alert(1)', ORIGIN)).toBe(false);
    expect(isSameOriginApiRequest('http://[', ORIGIN)).toBe(false);
  });
});
