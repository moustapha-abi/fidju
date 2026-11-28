import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { silentAlert } from '../../testing/tracking-fixtures';
import { ALERT_PAGE_SIZE, AlertApi } from './alert-api.service';

const URL = '/api/v1/alerts';

describe('AlertApi', () => {
  let api: AlertApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(AlertApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit une page d’alertes en GET, statuts et types répétés une fois par valeur (listAlerts)', () => {
    api
      .listAlerts({
        cursor: 'c1',
        limit: 10,
        status: ['OPEN', 'ACKNOWLEDGED'],
        type: ['TABLET_SILENT'],
        vehicleId: 'v-1',
      })
      .subscribe();

    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.method).toBe('GET');
    expect(request.request.urlWithParams).toBe(
      `${URL}?cursor=c1&limit=10&status=OPEN&status=ACKNOWLEDGED&type=TABLET_SILENT&vehicleId=v-1`,
    );
    request.flush({ items: [], nextCursor: null });
  });

  it('n’envoie aucun filtre absent ou vide', () => {
    api.listAlerts({ status: [], type: [], vehicleId: '' }).subscribe();

    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.params.keys()).toEqual([]);
    request.flush({ items: [], nextCursor: null });
  });

  it('lit toutes les pages, curseur après curseur, par pages de 100, en gardant les filtres', async () => {
    const first = silentAlert({ id: 'a-1' });
    const second = silentAlert({ id: 'a-2' });
    const result = firstValueFrom(
      api.listAllAlerts({ status: ['OPEN', 'ACKNOWLEDGED'], type: ['TABLET_SILENT'] }),
    );

    const page1 = http.expectOne((r) => r.url === URL);
    expect(ALERT_PAGE_SIZE).toBe(100);
    expect(page1.request.params.get('limit')).toBe('100');
    expect(page1.request.params.has('cursor')).toBe(false);
    page1.flush({ items: [first], nextCursor: 'page-2' });

    const page2 = http.expectOne((r) => r.url === URL);
    expect(page2.request.params.get('cursor')).toBe('page-2');
    expect(page2.request.params.get('limit')).toBe('100');
    expect(page2.request.params.getAll('status')).toEqual(['OPEN', 'ACKNOWLEDGED']);
    expect(page2.request.params.getAll('type')).toEqual(['TABLET_SILENT']);
    page2.flush({ items: [second], nextCursor: null });

    expect((await result).map((alert) => alert.id)).toEqual(['a-1', 'a-2']);
  });

  it('s’arrête sur un curseur déjà reçu plutôt que de boucler', async () => {
    const result = firstValueFrom(api.listAllAlerts());

    http.expectOne((r) => r.url === URL).flush({ items: [silentAlert()], nextCursor: 'same' });
    http.expectOne((r) => r.url === URL).flush({ items: [], nextCursor: 'same' });

    expect(await result).toHaveLength(1);
  });

  it('prend en charge une alerte en POST, avec le commentaire et la clé d’idempotence (acknowledgeAlert)', async () => {
    const acknowledged = silentAlert({
      id: 'a 1',
      status: 'ACKNOWLEDGED',
      acknowledgedAt: '2026-11-05T10:45:00Z',
      acknowledgedBy: { userId: 'u-1', role: 'OPERATOR', displayName: null },
      acknowledgementComment: 'Chauffeur joint (démo)',
    });
    const result = firstValueFrom(
      api.acknowledgeAlert('a 1', { comment: 'Chauffeur joint (démo)' }, 'cle-1'),
    );

    const request = http.expectOne(`${URL}/a%201/acknowledge`);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ comment: 'Chauffeur joint (démo)' });
    expect(request.request.headers.get('Idempotency-Key')).toBe('cle-1');
    request.flush(acknowledged);

    expect(await result).toEqual(acknowledged);
  });

  it('envoie un corps vide sans commentaire, et aucun en-tête sans clé', () => {
    api.acknowledgeAlert('a-1', {}).subscribe();

    const request = http.expectOne(`${URL}/a-1/acknowledge`);
    expect(request.request.body).toEqual({});
    expect(request.request.headers.has('Idempotency-Key')).toBe(false);
    request.flush(silentAlert({ id: 'a-1', status: 'ACKNOWLEDGED' }));
  });
});
