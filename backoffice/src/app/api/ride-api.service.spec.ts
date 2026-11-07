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
    api.listRides({ status: [], origin: undefined, vehicleId: '', limit: 20 }).subscribe();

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

  it('crée une course opérateur en POST avec la clé d’idempotence (createOperatorRide)', async () => {
    const body = {
      priceEstimateId: '0193f0c2-0000-7000-8000-0000000000e5',
      customerPhone: '+221770000000',
      pickup: { point: { lat: 12.5681, lng: -16.2719 } },
      dropoff: { point: { lat: 12.5797, lng: -16.2654 } },
    };
    const result = firstValueFrom(api.createOperatorRide(body, 'cle-course'));

    const request = http.expectOne('/api/v1/operator/rides');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual(body);
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-course');
    request.flush(ride({ origin: 'OPERATEUR' }), { status: 201, statusText: 'Created' });

    expect((await result).origin).toBe('OPERATEUR');
  });

  it('lit une course par son identifiant encodé (getRide)', async () => {
    const result = firstValueFrom(api.getRide('0193f0c2-0000-7000-8000-0000000000d1'));

    const request = http.expectOne('/api/v1/rides/0193f0c2-0000-7000-8000-0000000000d1');
    expect(request.request.method).toBe('GET');
    expect(request.request.body).toBeNull();
    request.flush(ride({ status: 'EN_COURSE' }));

    expect((await result).status).toBe('EN_COURSE');

    api.getRide('a/b').subscribe();
    http.expectOne('/api/v1/rides/a%2Fb').flush(ride());
  });

  describe('historique d’une course (listRideEvents)', () => {
    const EVENTS_URL = '/api/v1/rides/0193f0c2-0000-7000-8000-0000000000d1/events';

    it('lit la première page en GET, sans curseur ni corps', async () => {
      const result = firstValueFrom(
        api.listRideEvents('0193f0c2-0000-7000-8000-0000000000d1', { limit: 20 }),
      );

      const request = http.expectOne((r) => r.url === EVENTS_URL);
      expect(request.request.method).toBe('GET');
      expect(request.request.body).toBeNull();
      expect(request.request.params.keys()).toEqual(['limit']);
      expect(request.request.params.get('limit')).toBe('20');
      request.flush({ items: [], nextCursor: 'curseur-2' });

      expect(await result).toEqual({ items: [], nextCursor: 'curseur-2' });
    });

    it('envoie le curseur de la page suivante et la taille de page', () => {
      api
        .listRideEvents('0193f0c2-0000-7000-8000-0000000000d1', {
          cursor: 'curseur-2',
          limit: 20,
        })
        .subscribe();

      const request = http.expectOne((r) => r.url === EVENTS_URL);
      expect(request.request.urlWithParams).toBe(`${EVENTS_URL}?cursor=curseur-2&limit=20`);
      request.flush({ items: [], nextCursor: null });
    });

    it('n’envoie aucun paramètre absent ou vide, et encode l’identifiant', () => {
      api.listRideEvents('a/b', { cursor: '' }).subscribe();

      const request = http.expectOne('/api/v1/rides/a%2Fb/events');
      expect(request.request.params.keys()).toEqual([]);
      request.flush({ items: [], nextCursor: null });
    });
  });

  it('annule une course en POST avec le motif et la clé d’idempotence (cancelRide)', async () => {
    const result = firstValueFrom(
      api.cancelRide('0193f0c2-0000-7000-8000-0000000000d1', { reason: 'Motif (démo)' }, 'cle-1'),
    );

    const request = http.expectOne('/api/v1/rides/0193f0c2-0000-7000-8000-0000000000d1/cancel');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ reason: 'Motif (démo)' });
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
    request.flush(ride({ status: 'ANNULEE' }));

    expect((await result).status).toBe('ANNULEE');
  });

  it('encode l’identifiant de la course dans le chemin', () => {
    api.cancelRide('a/b', { reason: 'x' }, 'cle-2').subscribe();

    http.expectOne('/api/v1/rides/a%2Fb/cancel').flush(ride({ status: 'ANNULEE' }));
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
