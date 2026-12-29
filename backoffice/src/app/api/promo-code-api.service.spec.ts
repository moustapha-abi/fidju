import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { PromoCodeApi } from './promo-code-api.service';

const URL = '/api/v1/admin/promo-codes';

describe('PromoCodeApi', () => {
  let api: PromoCodeApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(PromoCodeApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('liste avec curseur, taille, état et code exact, sans les paramètres absents', () => {
    api.listPromoCodes({ limit: 20, active: false, cursor: 'c2' }).subscribe();
    const filtered = http.expectOne((request) => request.url === URL);
    expect(filtered.request.method).toBe('GET');
    expect(filtered.request.params.get('active')).toBe('false');
    expect(filtered.request.params.get('cursor')).toBe('c2');
    expect(filtered.request.params.get('limit')).toBe('20');
    expect(filtered.request.params.has('code')).toBe(false);
    filtered.flush({ items: [], nextCursor: null });

    api.listPromoCodes({ code: 'DEMO' }).subscribe();
    const searched = http.expectOne((request) => request.url === URL);
    expect(searched.request.params.get('code')).toBe('DEMO');
    expect(searched.request.params.has('active')).toBe(false);
    searched.flush({ items: [], nextCursor: null });
  });

  it('consulte, crée et modifie, avec la clé d’idempotence fournie', () => {
    api.getPromoCode('p1').subscribe();
    http.expectOne(`${URL}/p1`).flush({});

    const body = {
      code: 'DEMO',
      discountType: 'PERCENTAGE' as const,
      discountPercent: 10,
      validFrom: '2026-11-01T00:00:00.000Z',
    };
    api.createPromoCode(body, 'cle-1').subscribe();
    const created = http.expectOne(URL);
    expect(created.request.method).toBe('POST');
    expect(created.request.body).toEqual(body);
    expect(created.request.headers.get('Idempotency-Key')).toBe('cle-1');
    created.flush({});

    api.updatePromoCode('p1', { active: false }, 'cle-2').subscribe();
    const updated = http.expectOne(`${URL}/p1`);
    expect(updated.request.method).toBe('PATCH');
    expect(updated.request.body).toEqual({ active: false });
    expect(updated.request.headers.get('Idempotency-Key')).toBe('cle-2');
    updated.flush({});
  });
});
