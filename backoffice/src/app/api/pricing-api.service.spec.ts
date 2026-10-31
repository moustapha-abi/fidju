import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { fare, fareRecord, priceEstimate } from '../../testing/pricing-fixtures';
import { IdempotencyKey } from './idempotency';
import { PricingApi } from './pricing-api.service';

describe('PricingApi', () => {
  let api: PricingApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(PricingApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit le tarif en vigueur (getCurrentFare)', async () => {
    const result = firstValueFrom(api.getCurrentFare());

    const request = http.expectOne('/api/v1/pricing/fare');
    expect(request.request.method).toBe('GET');
    expect(request.request.body).toBeNull();
    request.flush(fare());

    expect((await result).priceXof).toBe(500);
  });

  it('modifie le tarif en PUT avec la clé d’idempotence (updateFare)', async () => {
    const result = firstValueFrom(api.updateFare({ priceXof: 600 }, 'cle-1'));

    const request = http.expectOne('/api/v1/admin/pricing/fare');
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual({ priceXof: 600 });
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
    request.flush(fareRecord({ priceXof: 600 }));

    expect((await result).priceXof).toBe(600);
  });

  it('n’envoie pas d’en-tête Idempotency-Key sans clé (facultatif dans le contrat)', () => {
    api.updateFare({ priceXof: 600 }).subscribe();

    const request = http.expectOne('/api/v1/admin/pricing/fare');
    expect(request.request.headers.has('Idempotency-Key')).toBe(false);
    request.flush(fareRecord({ priceXof: 600 }));
  });

  it('renvoie la même clé pour le même montant, une nouvelle pour un autre montant', () => {
    let next = 0;
    const key = new IdempotencyKey(() => `cle-${++next}`);
    const headers: (string | null)[] = [];
    for (const priceXof of [600, 600, 700]) {
      const body = { priceXof };
      api.updateFare(body, key.for(body)).subscribe({ error: () => undefined });
      const request = http.expectOne('/api/v1/admin/pricing/fare');
      headers.push(request.request.headers.get('Idempotency-Key'));
      request.error(new ProgressEvent('error'));
    }

    expect(headers).toEqual(['cle-1', 'cle-1', 'cle-2']);
  });

  it('lit l’historique sans curseur, puis avec le curseur de la page précédente', () => {
    api.listFareHistory({ limit: 20 }).subscribe();
    const first = http.expectOne((r) => r.url === '/api/v1/admin/pricing/fares');
    expect(first.request.method).toBe('GET');
    expect(first.request.params.has('cursor')).toBe(false);
    expect(first.request.params.get('limit')).toBe('20');
    first.flush({ items: [fareRecord()], nextCursor: 'page-2' });

    api.listFareHistory({ cursor: 'page-2', limit: 20 }).subscribe();
    const second = http.expectOne((r) => r.url === '/api/v1/admin/pricing/fares');
    expect(second.request.params.get('cursor')).toBe('page-2');
    expect(second.request.params.get('limit')).toBe('20');
    second.flush({ items: [], nextCursor: null });
  });

  it('demande une estimation en POST avec la clé d’idempotence (createPriceEstimate)', async () => {
    const body = {
      pickup: { lat: 12.5681, lng: -16.2719 },
      dropoff: { lat: 12.5797, lng: -16.2654 },
    };
    const result = firstValueFrom(api.createPriceEstimate(body, 'cle-estimation'));

    const request = http.expectOne('/api/v1/pricing/estimates');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-estimation');
    request.flush(priceEstimate(), { status: 201, statusText: 'Created' });

    expect((await result).priceXof).toBe(500);
  });

  it('n’envoie aucun paramètre vide', () => {
    api.listFareHistory({ cursor: '' }).subscribe();

    const request = http.expectOne((r) => r.url === '/api/v1/admin/pricing/fares');
    expect(request.request.params.keys()).toEqual([]);
    request.flush({ items: [], nextCursor: null });
  });
});
