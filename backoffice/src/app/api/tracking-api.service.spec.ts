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
});
