import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { problem } from '../../testing/fleet-fixtures';
import { ride } from '../../testing/ride-fixtures';
import { DispatchApi } from './dispatch-api.service';
import { toApiError } from './problem';

describe('DispatchApi', () => {
  let api: DispatchApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(DispatchApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit la file des demandes sans chauffeur (listUnassignedRides)', async () => {
    const result = firstValueFrom(api.listUnassignedRides({ limit: 20 }));

    const request = http.expectOne((r) => r.url === '/api/v1/dispatch/unassigned-rides');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.keys()).toEqual(['limit']);
    expect(request.request.params.get('limit')).toBe('20');
    request.flush({ items: [ride({ status: 'DISPATCH_OPERATEUR' })], nextCursor: 'curseur-2' });

    const page = await result;
    expect(page.items).toHaveLength(1);
    expect(page.nextCursor).toBe('curseur-2');
  });

  it('envoie le curseur de la page suivante', () => {
    api.listUnassignedRides({ cursor: 'curseur-2', limit: 20 }).subscribe();

    const request = http.expectOne((r) => r.url === '/api/v1/dispatch/unassigned-rides');
    expect(request.request.params.get('cursor')).toBe('curseur-2');
    request.flush({ items: [], nextCursor: null });
  });

  it('attribue une course (assignRideManually) : PUT, corps du contrat et clé d’idempotence', async () => {
    const result = firstValueFrom(
      api.assignRideManually('course/1', { driverId: 'chauffeur-1' }, 'cle-1'),
    );

    const request = http.expectOne('/api/v1/dispatch/rides/course%2F1/assignment');
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual({ driverId: 'chauffeur-1' });
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
    request.flush(ride({ status: 'ACCEPTEE' }));

    expect((await result).status).toBe('ACCEPTEE');
  });
  describe('paramètres d’attribution', () => {
    const SETTINGS_URL = '/api/v1/admin/dispatch/settings';
    const SAMPLE = { searchRadiusMeters: 11, offerTimeoutSeconds: 22, maxAttempts: 3 };

    it('lit les paramètres en vigueur (getDispatchSettings, 200)', async () => {
      const result = firstValueFrom(api.getDispatchSettings());

      const request = http.expectOne(SETTINGS_URL);
      expect(request.request.method).toBe('GET');
      request.flush(SAMPLE);

      expect(await result).toEqual(SAMPLE);
    });

    it('rend l’erreur 404 DISPATCH_SETTINGS_NOT_SET quand rien n’a été saisi', async () => {
      const result = firstValueFrom(api.getDispatchSettings());

      http
        .expectOne(SETTINGS_URL)
        .flush(problem(404, 'DISPATCH_SETTINGS_NOT_SET'), { status: 404, statusText: 'Not Found' });

      const error = toApiError(await result.catch((failure: unknown) => failure));
      expect(error.status).toBe(404);
      expect(error.code).toBe('DISPATCH_SETTINGS_NOT_SET');
    });

    it('enregistre les trois valeurs ensemble en PUT avec la clé d’idempotence', async () => {
      const result = firstValueFrom(api.updateDispatchSettings(SAMPLE, 'cle-1'));

      const request = http.expectOne(SETTINGS_URL);
      expect(request.request.method).toBe('PUT');
      expect(request.request.body).toEqual(SAMPLE);
      expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
      request.flush(SAMPLE);

      expect(await result).toEqual({ settings: SAMPLE, replayed: false });
    });

    it('n’envoie pas d’en-tête Idempotency-Key sans clé (facultatif dans le contrat)', () => {
      api.updateDispatchSettings(SAMPLE).subscribe();

      const request = http.expectOne(SETTINGS_URL);
      expect(request.request.headers.has('Idempotency-Key')).toBe(false);
      request.flush(SAMPLE);
    });

    it('signale une réponse rejouée (en-tête Idempotent-Replayed: true)', async () => {
      const result = firstValueFrom(api.updateDispatchSettings(SAMPLE, 'cle-1'));

      http.expectOne(SETTINGS_URL).flush(SAMPLE, { headers: { 'Idempotent-Replayed': 'true' } });

      expect((await result).replayed).toBe(true);
    });
  });
});
