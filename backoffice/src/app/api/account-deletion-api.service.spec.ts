import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { AccountDeletionApi } from './account-deletion-api.service';

const REQUESTS = '/api/v1/admin/account-deletion-requests';

describe('AccountDeletionApi', () => {
  let api: AccountDeletionApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(AccountDeletionApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('cherche un compte par le corps de la requête, jamais par l’adresse', () => {
    api.lookUp('+221770000012').subscribe();

    const request = http.expectOne('/api/v1/admin/passenger-accounts/lookup');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ phoneNumber: '+221770000012' });
    expect(request.request.urlWithParams).not.toContain('770000012');
    request.flush({});
  });

  it('lit la liste avec les filtres fournis, sans les valeurs absentes', () => {
    api.list({ overdue: true, limit: 50 }).subscribe();

    const request = http.expectOne((r) => r.url === REQUESTS);
    expect(request.request.params.keys().sort()).toEqual(['limit', 'overdue']);
    expect(request.request.params.get('overdue')).toBe('true');
    request.flush({ items: [], nextCursor: null });
  });

  it('lit une demande par son identifiant', () => {
    api.get('d 1').subscribe();

    http.expectOne(`${REQUESTS}/d%201`).flush({});
  });

  it('lance la suppression avec la clé d’idempotence', () => {
    const body = {
      userId: 'u-1',
      channel: 'EMAIL' as const,
      requestReference: 'DEMO-SUP-0004',
      receivedAt: '2026-12-28T09:00:00.000Z',
    };
    api.create(body, 'cle-1').subscribe();

    const request = http.expectOne(REQUESTS);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
    request.flush({});
  });
});
