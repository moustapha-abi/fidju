import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { driver, shift } from '../../testing/driver-fixtures';
import { DriverApi } from './driver-api.service';

describe('DriverApi', () => {
  let api: DriverApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(DriverApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit une page de services sans paramètre (listShifts)', async () => {
    const result = firstValueFrom(api.listShifts());

    const request = http.expectOne((r) => r.url === '/api/v1/shifts');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.keys()).toEqual([]);
    request.flush({ items: [shift()], nextCursor: null });

    const page = await result;
    expect(page.items).toHaveLength(1);
    expect(page.nextCursor).toBeNull();
  });

  it('envoie les filtres, le curseur et la taille de page du contrat', () => {
    api
      .listShifts({
        cursor: 'curseur-2',
        limit: 20,
        status: 'CLOSED',
        driverId: 'chauffeur-1',
        vehicleId: 'vehicule-1',
        from: '2026-10-01T00:00:00.000Z',
        to: '2026-10-31T00:00:00.000Z',
      })
      .subscribe();

    const request = http.expectOne((r) => r.url === '/api/v1/shifts');
    const params = request.request.params;
    expect(params.get('cursor')).toBe('curseur-2');
    expect(params.get('limit')).toBe('20');
    expect(params.get('status')).toBe('CLOSED');
    expect(params.get('driverId')).toBe('chauffeur-1');
    expect(params.get('vehicleId')).toBe('vehicule-1');
    expect(params.get('from')).toBe('2026-10-01T00:00:00.000Z');
    expect(params.get('to')).toBe('2026-10-31T00:00:00.000Z');
    request.flush({ items: [], nextCursor: null });
  });

  it('n’envoie pas les paramètres absents ou vides', () => {
    api.listShifts({ status: undefined, vehicleId: '', limit: 20 }).subscribe();

    const request = http.expectOne((r) => r.url === '/api/v1/shifts');
    expect(request.request.params.keys()).toEqual(['limit']);
    request.flush({ items: [], nextCursor: null });
  });

  it('lit les chauffeurs disponibles (listDrivers) avec le filtre et la taille de page', async () => {
    const result = firstValueFrom(api.listDrivers({ availability: 'AVAILABLE', limit: 100 }));

    const request = http.expectOne((r) => r.url === '/api/v1/drivers');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('availability')).toBe('AVAILABLE');
    expect(request.request.params.get('limit')).toBe('100');
    expect(request.request.params.has('cursor')).toBe(false);
    request.flush({ items: [driver()], nextCursor: 'curseur-2' });

    const page = await result;
    expect(page.items).toEqual([driver()]);
    expect(page.nextCursor).toBe('curseur-2');
  });

  it('retire la note moyenne et le numéro de chaque chauffeur reçu (ADR 0033)', async () => {
    const result = firstValueFrom(api.listDrivers({ availability: 'AVAILABLE' }));

    http
      .expectOne((r) => r.url === '/api/v1/drivers')
      .flush({
        items: [{ ...driver(), averageRating: 4.8, phoneNumber: '+221770000009', extra: 'x' }],
        nextCursor: null,
      });

    const [item] = (await result).items;
    expect(item).toEqual(driver());
    expect('averageRating' in item).toBe(false);
    expect('phoneNumber' in item).toBe(false);
  });

  it('rend le curseur de la page suivante', async () => {
    const result = firstValueFrom(api.listShifts({ limit: 1 }));

    http
      .expectOne((r) => r.url === '/api/v1/shifts')
      .flush({ items: [shift()], nextCursor: 'curseur-suivant' });

    expect((await result).nextCursor).toBe('curseur-suivant');
  });
});
