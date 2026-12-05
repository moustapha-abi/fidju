import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { liveStatus } from '../../testing/tracking-fixtures';
import { TrackingApi, VEHICLE_LIVE_STATUS_PAGE_SIZE } from './tracking-api.service';

const URL = '/api/v1/tracking/vehicles/positions/latest';

describe('TrackingApi', () => {
  let api: TrackingApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(TrackingApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit une page d’états en GET avec ses paramètres (listLatestVehiclePositions)', () => {
    api.listLatestVehiclePositions({ cursor: 'c1', limit: 10 }).subscribe();

    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('cursor')).toBe('c1');
    expect(request.request.params.get('limit')).toBe('10');
    request.flush({ items: [], nextCursor: null });
  });

  it('lit toutes les pages, curseur après curseur, par pages de 100', async () => {
    const first = liveStatus();
    const second = liveStatus({
      vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' },
    });
    const result = firstValueFrom(api.listAllLatestVehiclePositions());

    const page1 = http.expectOne((r) => r.url === URL);
    expect(VEHICLE_LIVE_STATUS_PAGE_SIZE).toBe(100);
    expect(page1.request.params.get('limit')).toBe('100');
    expect(page1.request.params.has('cursor')).toBe(false);
    page1.flush({ items: [first], nextCursor: 'page-2' });

    const page2 = http.expectOne((r) => r.url === URL);
    expect(page2.request.params.get('cursor')).toBe('page-2');
    expect(page2.request.params.get('limit')).toBe('100');
    page2.flush({ items: [second], nextCursor: null });

    expect((await result).map((item) => item.vehicle.plateNumber)).toEqual([
      'DEMO-ZG-01',
      'DEMO-ZG-02',
    ]);
  });

  it('s’arrête si le serveur renvoie un curseur déjà lu', async () => {
    const result = firstValueFrom(api.listAllLatestVehiclePositions());

    http.expectOne((r) => r.url === URL).flush({ items: [liveStatus()], nextCursor: 'x' });
    http.expectOne((r) => r.url === URL).flush({ items: [], nextCursor: 'x' });

    expect((await result).length).toBe(1);
  });

  it('échoue en entier si une page échoue', async () => {
    const result = firstValueFrom(api.listAllLatestVehiclePositions());

    http.expectOne((r) => r.url === URL).flush({ items: [liveStatus()], nextCursor: 'p2' });
    http.expectOne((r) => r.url === URL).flush(null, { status: 503, statusText: 'Unavailable' });

    await expect(result).rejects.toMatchObject({ status: 503 });
  });

  describe('paramètres de suivi', () => {
    const SETTINGS_URL = '/api/v1/admin/tracking/settings';
    const SETTINGS = {
      reportingIntervals: { idleSeconds: 11, onRideSeconds: 22, offDutySeconds: 33 },
      operatingHours: {
        timeZone: 'Africa/Dakar' as const,
        slots: [{ daysOfWeek: ['MONDAY' as const], opensAt: '01:00', closesAt: '02:00' }],
      },
      offDutyMovementThresholdMeters: 44,
      silentTabletThresholdSeconds: 55,
      maxBatchSize: 66,
    };

    it('lit les paramètres en GET (getTrackingSettings)', async () => {
      const result = firstValueFrom(api.getTrackingSettings());

      const request = http.expectOne(SETTINGS_URL);
      expect(request.request.method).toBe('GET');
      request.flush(SETTINGS);

      expect(await result).toEqual(SETTINGS);
    });

    it('rend le 404 TRACKING_SETTINGS_NOT_SET tel quel', async () => {
      const result = firstValueFrom(api.getTrackingSettings());

      http
        .expectOne(SETTINGS_URL)
        .flush({ code: 'TRACKING_SETTINGS_NOT_SET' }, { status: 404, statusText: 'Not Found' });

      await expect(result).rejects.toMatchObject({ status: 404 });
    });

    it('envoie les cinq valeurs en PUT avec Idempotency-Key (updateTrackingSettings)', async () => {
      const result = firstValueFrom(api.updateTrackingSettings(SETTINGS, 'cle-1'));

      const request = http.expectOne(SETTINGS_URL);
      expect(request.request.method).toBe('PUT');
      expect(request.request.body).toEqual(SETTINGS);
      expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
      request.flush(SETTINGS);

      expect(await result).toEqual({ settings: SETTINGS, replayed: false });
    });

    it('signale une réponse rejouée (Idempotent-Replayed)', async () => {
      const result = firstValueFrom(api.updateTrackingSettings(SETTINGS, 'cle-1'));

      http.expectOne(SETTINGS_URL).flush(SETTINGS, { headers: { 'Idempotent-Replayed': 'true' } });

      expect((await result).replayed).toBe(true);
    });
  });
});
