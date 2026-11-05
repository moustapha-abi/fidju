import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';

import { landmark } from '../../testing/ride-fixtures';
import {
  LANDMARK_MAX_PAGES,
  LANDMARK_PAGE_SIZE,
  LandmarkApi,
  LandmarkList,
} from './landmark-api.service';

const URL = '/api/v1/places/landmarks';

describe('LandmarkApi', () => {
  let api: LandmarkApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(LandmarkApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit une page de repères avec ses paramètres (listLandmarks)', () => {
    api.listLandmarks({ limit: 50, cursor: 'c1' }).subscribe();

    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('limit')).toBe('50');
    expect(request.request.params.get('cursor')).toBe('c1');
    request.flush({ items: [], nextCursor: null });
  });

  it('n’envoie pas de paramètre absent', () => {
    api.listLandmarks().subscribe();

    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.params.keys()).toEqual([]);
    request.flush({ items: [], nextCursor: null });
  });

  it('suit les pages jusqu’à la dernière, par pages de 100 (maximum du contrat)', async () => {
    const result = firstValueFrom(api.listAllLandmarks());

    const page1 = http.expectOne((r) => r.url === URL);
    expect(LANDMARK_PAGE_SIZE).toBe(100);
    expect(page1.request.params.get('limit')).toBe('100');
    expect(page1.request.params.has('cursor')).toBe(false);
    page1.flush({ items: [landmark({ id: 'l1' })], nextCursor: 'page-2' });

    const page2 = http.expectOne((r) => r.url === URL);
    expect(page2.request.params.get('cursor')).toBe('page-2');
    expect(page2.request.params.get('limit')).toBe('100');
    page2.flush({ items: [landmark({ id: 'l2' })], nextCursor: null });

    const list: LandmarkList = await result;
    expect(list.items.map((item) => item.id)).toEqual(['l1', 'l2']);
    expect(list.complete).toBe(true);
    expect(list.stoppedBy).toBeNull();
  });

  it('s’arrête après 10 pages (1 000 repères au plus) et dit la liste incomplète', async () => {
    expect(LANDMARK_MAX_PAGES).toBe(10);
    const result = firstValueFrom(api.listAllLandmarks());

    for (let page = 1; page <= LANDMARK_MAX_PAGES; page++) {
      http
        .expectOne((r) => r.url === URL)
        .flush({ items: [landmark({ id: `l${page}` })], nextCursor: `page-${page + 1}` });
    }
    // Aucune onzième requête : vérifié par `http.verify`.

    const list = await result;
    expect(list.items).toHaveLength(LANDMARK_MAX_PAGES);
    expect(list.complete).toBe(false);
    expect(list.stoppedBy).toBe('limit');
  });

  it('s’arrête si le serveur renvoie un curseur déjà lu', async () => {
    const result = firstValueFrom(api.listAllLandmarks());

    http.expectOne((r) => r.url === URL).flush({ items: [landmark()], nextCursor: 'x' });
    http.expectOne((r) => r.url === URL).flush({ items: [], nextCursor: 'x' });

    const list = await result;
    expect(list.items).toHaveLength(1);
    expect(list.complete).toBe(false);
    expect(list.stoppedBy).toBe('cursor');
  });

  it('repart de la première page à chaque abonnement', async () => {
    const lecture = api.listAllLandmarks(1);
    const first = firstValueFrom(lecture);
    http.expectOne((r) => r.url === URL).flush({ items: [landmark()], nextCursor: 'suite' });
    expect((await first).complete).toBe(false);

    const second = firstValueFrom(lecture);
    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.params.has('cursor')).toBe(false);
    request.flush({ items: [landmark()], nextCursor: null });
    expect((await second).complete).toBe(true);
  });

  it('transmet l’échec d’une page', async () => {
    const result = firstValueFrom(api.listAllLandmarks());
    http.expectOne((r) => r.url === URL).flush({ items: [landmark()], nextCursor: 'p2' });
    http
      .expectOne((r) => r.url === URL)
      .flush({ status: 500 }, { status: 500, statusText: 'Server Error' });

    await expect(result).rejects.toMatchObject({ status: 500 });
  });
});
