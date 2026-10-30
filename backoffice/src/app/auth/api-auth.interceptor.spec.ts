import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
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

  beforeEach(() => {
    token = 'jeton-acces';
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([apiAuthInterceptor])),
        provideHttpClientTesting(),
        { provide: APP_LOCATION, useValue: { origin: ORIGIN, search: '' } },
        { provide: AuthService, useValue: { accessToken: () => of(token) } },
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
