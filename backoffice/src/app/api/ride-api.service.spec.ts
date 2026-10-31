import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { problem } from '../../testing/fleet-fixtures';
import { ride } from '../../testing/ride-fixtures';
import { toApiError } from './problem';
import { RideApi } from './ride-api.service';

const RIDES_URL = '/api/v1/rides';

describe('RideApi', () => {
  let api: RideApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(RideApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit une page de courses sans paramètre (listRides)', async () => {
    const result = firstValueFrom(api.listRides());

    const request = http.expectOne((r) => r.url === RIDES_URL);
    expect(request.request.method).toBe('GET');
    expect(request.request.params.keys()).toEqual([]);
    request.flush({ items: [ride()], nextCursor: null });

    const page = await result;
    expect(page.items).toHaveLength(1);
    expect(page.nextCursor).toBeNull();
  });

  it('envoie les filtres, le curseur et la taille de page du contrat', () => {
    api
      .listRides({
        cursor: 'curseur-2',
        limit: 20,
        status: ['EN_COURSE'],
        origin: 'HELEE',
        driverId: 'chauffeur-1',
        vehicleId: 'vehicule-1',
        shiftId: 'service-1',
        customerPhone: '+221770000001',
        from: '2026-10-01T00:00:00.000Z',
        to: '2026-10-31T00:00:00.000Z',
      })
      .subscribe();

    const request = http.expectOne((r) => r.url === RIDES_URL);
    const params = request.request.params;
    expect(params.get('cursor')).toBe('curseur-2');
    expect(params.get('limit')).toBe('20');
    expect(params.getAll('status')).toEqual(['EN_COURSE']);
    expect(params.get('origin')).toBe('HELEE');
    expect(params.get('driverId')).toBe('chauffeur-1');
    expect(params.get('vehicleId')).toBe('vehicule-1');
    expect(params.get('shiftId')).toBe('service-1');
    expect(params.get('customerPhone')).toBe('+221770000001');
    expect(params.get('from')).toBe('2026-10-01T00:00:00.000Z');
    expect(params.get('to')).toBe('2026-10-31T00:00:00.000Z');
    request.flush({ items: [], nextCursor: null });
  });

  it('répète le paramètre status pour plusieurs statuts (explode: true)', () => {
    api.listRides({ status: ['ACCEPTEE', 'SUR_PLACE', 'EN_COURSE'] }).subscribe();

    const request = http.expectOne((r) => r.url === RIDES_URL);
    expect(request.request.params.getAll('status')).toEqual(['ACCEPTEE', 'SUR_PLACE', 'EN_COURSE']);
    expect(request.request.urlWithParams).toBe(
      '/api/v1/rides?status=ACCEPTEE&status=SUR_PLACE&status=EN_COURSE',
    );
    request.flush({ items: [], nextCursor: null });
  });

  it('n’envoie pas les paramètres absents ou vides', () => {
    api.listRides({ status: [], origin: undefined, customerPhone: '', limit: 20 }).subscribe();

    const request = http.expectOne((r) => r.url === RIDES_URL);
    expect(request.request.params.keys()).toEqual(['limit']);
    request.flush({ items: [], nextCursor: null });
  });

  it('rend le curseur de la page suivante', async () => {
    const result = firstValueFrom(api.listRides({ limit: 1 }));

    http
      .expectOne((r) => r.url === RIDES_URL)
      .flush({ items: [ride()], nextCursor: 'curseur-suivant' });

    expect((await result).nextCursor).toBe('curseur-suivant');
  });

  it('remonte le refus du serveur, lisible par toApiError', async () => {
    const result = firstValueFrom(api.listRides()).catch((failure: unknown) => toApiError(failure));

    http
      .expectOne((r) => r.url === RIDES_URL)
      .flush(problem(400, 'VALIDATION_ERROR', { traceId: 'trace-1' }), {
        status: 400,
        statusText: 'Bad Request',
      });

    const error = await result;
    expect(error).toMatchObject({ status: 400, code: 'VALIDATION_ERROR', traceId: 'trace-1' });
  });
});
