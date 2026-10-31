import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { zone } from '../../testing/zone-fixtures';
import { IdempotencyKey } from './idempotency';
import { ZONE_PAGE_SIZE, ZoneApi } from './zone-api.service';
import { ZoneCreate } from './zone.models';

const SQUARE = zone().geometry;

describe('ZoneApi', () => {
  let api: ZoneApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(ZoneApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit une page de zones avec ses paramètres (listZones)', () => {
    api.listZones({ limit: 50, type: 'SERVICE', cursor: 'c1' }).subscribe();

    const request = http.expectOne((r) => r.url === '/api/v1/zones');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('limit')).toBe('50');
    expect(request.request.params.get('type')).toBe('SERVICE');
    expect(request.request.params.get('cursor')).toBe('c1');
    request.flush({ items: [], nextCursor: null });
  });

  it('lit toutes les pages, curseur après curseur, par pages de 100', async () => {
    const first = zone({ id: 'z1', name: 'A' });
    const second = zone({ id: 'z2', name: 'B' });
    const result = firstValueFrom(api.listAllZones());

    const page1 = http.expectOne((r) => r.url === '/api/v1/zones');
    expect(ZONE_PAGE_SIZE).toBe(100);
    expect(page1.request.params.get('limit')).toBe('100');
    expect(page1.request.params.has('cursor')).toBe(false);
    page1.flush({ items: [first], nextCursor: 'page-2' });

    const page2 = http.expectOne((r) => r.url === '/api/v1/zones');
    expect(page2.request.params.get('cursor')).toBe('page-2');
    page2.flush({ items: [second], nextCursor: null });

    expect((await result).map((item) => item.id)).toEqual(['z1', 'z2']);
  });

  it('s’arrête si le serveur renvoie un curseur déjà lu', async () => {
    const result = firstValueFrom(api.listAllZones());

    http.expectOne((r) => r.url === '/api/v1/zones').flush({ items: [zone()], nextCursor: 'x' });
    http.expectOne((r) => r.url === '/api/v1/zones').flush({ items: [], nextCursor: 'x' });

    expect((await result).length).toBe(1);
  });

  it('crée une zone en POST avec le corps du contrat et la clé d’idempotence (createZone)', async () => {
    const body: ZoneCreate = { name: 'Zone A', type: 'SERVICE', geometry: SQUARE };
    const result = firstValueFrom(api.createZone(body, 'cle-1'));

    const request = http.expectOne('/api/v1/zones');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
    request.flush(zone({ name: 'Zone A' }), { status: 201, statusText: 'Created' });

    expect((await result).name).toBe('Zone A');
  });

  it('remplace le nom et le polygone en PUT, sans le type (updateZone)', () => {
    api.updateZone('z/1', { name: 'Zone B', geometry: SQUARE }, 'cle-2').subscribe();

    const request = http.expectOne('/api/v1/zones/z%2F1');
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual({ name: 'Zone B', geometry: SQUARE });
    expect(Object.keys(request.request.body)).not.toContain('type');
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-2');
    request.flush(zone({ name: 'Zone B' }));
  });

  it('n’envoie pas d’en-tête Idempotency-Key sans clé (facultatif dans le contrat)', () => {
    api.createZone({ name: 'Zone A', type: 'FORBIDDEN', geometry: SQUARE }).subscribe();

    const request = http.expectOne('/api/v1/zones');
    expect(request.request.headers.has('Idempotency-Key')).toBe(false);
    request.flush(zone());
  });

  it('garde la même clé pour le même corps renvoyé', () => {
    let next = 0;
    const key = new IdempotencyKey(() => `cle-${++next}`);
    const keys: (string | null)[] = [];
    for (const name of ['A', 'A', 'B']) {
      const body: ZoneCreate = { name, type: 'SERVICE', geometry: SQUARE };
      api.createZone(body, key.for(body)).subscribe({ error: () => undefined });
      const request = http.expectOne('/api/v1/zones');
      keys.push(request.request.headers.get('Idempotency-Key'));
      request.error(new ProgressEvent('error'));
    }

    expect(keys).toEqual(['cle-1', 'cle-1', 'cle-2']);
  });
});
