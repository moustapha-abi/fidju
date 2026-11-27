import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { problem } from '../../testing/fleet-fixtures';
import { toApiError } from './problem';
import { SafetyApi, SafetySettings } from './safety-api.service';

const URL = '/api/v1/admin/safety/settings';
const SAMPLE: SafetySettings = {
  acknowledgementTimeoutSeconds: 33,
  escalationPhoneNumbers: ['+221700000001', '+221700000002'],
};

describe('SafetyApi', () => {
  let api: SafetyApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(SafetyApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit les paramètres en vigueur (getSafetySettings, 200)', async () => {
    const result = firstValueFrom(api.getSafetySettings());

    const request = http.expectOne(URL);
    expect(request.request.method).toBe('GET');
    request.flush(SAMPLE);

    expect(await result).toEqual(SAMPLE);
  });

  it('rend l’erreur 404 SAFETY_SETTINGS_NOT_SET quand rien n’a été saisi', async () => {
    const result = firstValueFrom(api.getSafetySettings());

    http
      .expectOne(URL)
      .flush(problem(404, 'SAFETY_SETTINGS_NOT_SET'), { status: 404, statusText: 'Not Found' });

    const error = toApiError(await result.catch((failure: unknown) => failure));
    expect(error.status).toBe(404);
    expect(error.code).toBe('SAFETY_SETTINGS_NOT_SET');
  });

  it('enregistre le délai et les numéros ensemble en PUT avec la clé d’idempotence', async () => {
    const result = firstValueFrom(api.updateSafetySettings(SAMPLE, 'cle-1'));

    const request = http.expectOne(URL);
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual(SAMPLE);
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
    request.flush(SAMPLE);

    expect(await result).toEqual({ settings: SAMPLE, replayed: false });
  });

  it('n’envoie pas d’en-tête Idempotency-Key sans clé (facultatif dans le contrat)', () => {
    api.updateSafetySettings(SAMPLE).subscribe();

    const request = http.expectOne(URL);
    expect(request.request.headers.has('Idempotency-Key')).toBe(false);
    request.flush(SAMPLE);
  });

  it('signale une réponse rejouée (en-tête Idempotent-Replayed: true)', async () => {
    const result = firstValueFrom(api.updateSafetySettings(SAMPLE, 'cle-1'));

    http.expectOne(URL).flush(SAMPLE, { headers: { 'Idempotent-Replayed': 'true' } });

    expect((await result).replayed).toBe(true);
  });
});
