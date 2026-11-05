import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import {
  ActivatedRouteSnapshot,
  provideRouter,
  RouterStateSnapshot,
  UrlTree,
} from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem } from '../../../testing/fleet-fixtures';
import { FakeFleetMap, liveStatus } from '../../../testing/tracking-fixtures';
import { zone } from '../../../testing/zone-fixtures';
import { DriverSummary } from '../../api/ride.models';
import { VehicleLiveStatus } from '../../api/tracking.models';
import { routes } from '../../app.routes';
import { roleGuard } from '../../auth/auth.guards';
import { BACKOFFICE_ROLES, BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { FLEET_MAP_FACTORY } from './fleet-map-adapter';
import { LIVE_FLEET_READ_ROLES, LIVE_FLEET_REFRESH_SECONDS, LiveFleet } from './live-fleet';
import { driverName, formatPositionTime, markerState, positionAge } from './live-fleet-format';

const POSITIONS_URL = '/api/v1/tracking/vehicles/positions/latest';
const ZONES_URL = '/api/v1/zones';

/** Heure du poste pendant les tests : 10:42:05 à Dakar (UTC+0). */
const NOW = new Date('2026-11-05T10:42:05Z');

const NBSP = ' ';

/** Tricycle en course ; son chauffeur porte une note qui ne doit jamais sortir (ADR 0033). */
const ON_RIDE = liveStatus({
  vehicle: { id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' },
  driver: {
    id: 'd-1',
    firstName: 'Aliou',
    lastName: 'Démo',
    averageRating: 4.8,
    contactPhoneNumber: '+221770000001',
  } as DriverSummary,
  availability: 'ON_RIDE',
  lastPosition: { recordedAt: '2026-11-05T10:41:57Z', point: { lat: 12.5681, lng: -16.2733 } },
});

/** Tricycle disponible, position de 2 min. */
const AVAILABLE = liveStatus({
  vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' },
  driver: { id: 'd-2', firstName: 'Fatou', lastName: 'Démo' },
  availability: 'AVAILABLE',
  currentRideId: null,
  lastPosition: { recordedAt: '2026-11-05T10:40:05Z', point: { lat: 12.5598, lng: -16.2801 } },
});

/** Tricycle hors service qui n'a encore envoyé aucune position. */
const NO_POSITION = liveStatus({
  vehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: null },
  driver: null,
  shiftId: null,
  availability: 'OFF_DUTY',
  currentRideId: null,
  lastPosition: null,
  receivedAt: null,
});

const SERVICE_ZONE = zone({ id: 'z-1', name: 'Zone de démonstration', type: 'SERVICE' });
const FORBIDDEN_ZONE = zone({
  id: 'z-2',
  name: 'Zone interdite de démonstration',
  type: 'FORBIDDEN',
});

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

/** Texte vu à l'écran : sans les libellés réservés aux lecteurs d'écran ni les décors. */
function visible(node: Element | null | undefined): string {
  if (!node) {
    return '';
  }
  const copy = node.cloneNode(true) as Element;
  copy.querySelectorAll('.visually-hidden, [aria-hidden="true"]').forEach((item) => item.remove());
  return text(copy);
}

describe('Flotte en direct', () => {
  let fixture: ComponentFixture<LiveFleet>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;
  let map: FakeFleetMap;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'Date'] });
    vi.setSystemTime(NOW);
  });

  afterEach(() => {
    http?.verify();
    vi.useRealTimers();
  });

  async function render(roles: readonly BackofficeRole[] = ['OPERATOR']) {
    auth = new FakeAuthService(roles);
    map = new FakeFleetMap();
    TestBed.configureTestingModule({
      imports: [LiveFleet],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
        { provide: FLEET_MAP_FACTORY, useValue: map.factory() },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(LiveFleet);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
  }

  function expectPositions(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === POSITIONS_URL);
  }

  function expectZones(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === ZONES_URL);
  }

  async function load(
    items: VehicleLiveStatus[] = [ON_RIDE, AVAILABLE, NO_POSITION],
    roles: readonly BackofficeRole[] = ['OPERATOR'],
  ) {
    await render(roles);
    expectZones().flush({ items: [SERVICE_ZONE, FORBIDDEN_ZONE], nextCursor: null });
    expectPositions().flush({ items, nextCursor: null });
    await settle();
  }

  /** Un tour du minuteur de relecture automatique. */
  async function tick() {
    vi.advanceTimersByTime(LIVE_FLEET_REFRESH_SECONDS * 1000);
    await settle();
  }

  function rows(): HTMLButtonElement[] {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('[data-vehicle]'));
  }

  function row(vehicleId: string): HTMLButtonElement {
    const found = root.querySelector<HTMLButtonElement>(`[data-vehicle="${vehicleId}"]`);
    if (!found) {
      throw new Error(`Véhicule absent de la liste : ${vehicleId}`);
    }
    return found;
  }

  function part(vehicleId: string, testId: string): string {
    return visible(row(vehicleId).querySelector(`[data-testid="${testId}"]`));
  }

  function button(label: string): HTMLButtonElement {
    const found = Array.from(root.querySelectorAll('button')).find((item) => text(item) === label);
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  function hasButton(label: string): boolean {
    return Array.from(root.querySelectorAll('button')).some((item) => text(item) === label);
  }

  function announceZone(): Element {
    const zoneElement = root.querySelector('[data-testid="live-fleet-announce"]');
    if (!zoneElement) {
      throw new Error('Zone d’annonce introuvable');
    }
    return zoneElement;
  }

  /** Zone `aria-live` de la page, lue après le délai d'écriture du message. */
  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    const zoneElement = announceZone();
    expect(zoneElement.getAttribute('role')).toBe('status');
    expect(zoneElement.getAttribute('aria-live')).toBe('polite');
    return text(zoneElement);
  }

  /**
   * Relève les changements de la zone d'annonce à partir de maintenant. Le lecteur d'écran ne
   * réannonce un message que si la zone change ; aucun changement veut dire aucune annonce.
   */
  function watchAnnounce(): () => Promise<MutationRecord[]> {
    const records: MutationRecord[] = [];
    const observer = new MutationObserver((batch) => records.push(...batch));
    observer.observe(announceZone(), { childList: true, subtree: true, characterData: true });
    return async () => {
      await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
      await settle();
      records.push(...observer.takeRecords());
      observer.disconnect();
      return records;
    };
  }

  function addedText(records: MutationRecord[]): string {
    return records
      .flatMap((record) => Array.from(record.addedNodes))
      .map((node) => node.textContent ?? '')
      .join(' ')
      .replace(/\s+/g, ' ')
      .trim();
  }

  describe('chargement', () => {
    it('lit toutes les pages de listLatestVehiclePositions, par pages de 100, puis affiche la liste', async () => {
      await render();
      expectZones().flush({ items: [], nextCursor: null });
      expect(text(root.querySelector('.state-loading'))).toBe('Chargement de la flotte…');

      const first = expectPositions();
      expect(first.request.params.get('limit')).toBe('100');
      expect(first.request.params.has('cursor')).toBe(false);
      first.flush({ items: [ON_RIDE, AVAILABLE], nextCursor: 'page-2' });
      await settle();
      // Liste affichée seulement quand toutes les pages sont lues.
      expect(rows()).toHaveLength(0);

      const second = expectPositions();
      expect(second.request.params.get('cursor')).toBe('page-2');
      second.flush({ items: [NO_POSITION], nextCursor: null });
      await settle();

      expect(rows().map((item) => item.dataset['vehicle'])).toEqual(['v-1', 'v-2', 'v-3']);
      expect(await announced()).toBe('3 véhicules · positions lues à 10:42:05');
    });

    it('dessine les zones de service seulement, lues avec listZones', async () => {
      await load();

      expect(map.zones.map((item) => item.id)).toEqual(['z-1']);
      expect(root.querySelector('[data-testid="live-fleet-zones-failed"]')).toBeNull();
      // Première vue cadrée sur la zone de service, une seule fois.
      expect(map.fitted).toEqual([
        [
          [-16.28, 12.56],
          [-16.27, 12.57],
        ],
      ]);
      await tick();
      expectPositions().flush({ items: [ON_RIDE], nextCursor: null });
      await settle();
      expect(map.fitted).toHaveLength(1);
    });

    it('garde les tricycles si la zone de service ne se lit pas, et le dit', async () => {
      await render();
      expectZones().flush(null, { status: 503, statusText: 'Service Unavailable' });
      expectPositions().flush({ items: [ON_RIDE], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(1);
      expect(map.markers).toHaveLength(1);
      const note = root.querySelector('[data-testid="live-fleet-zones-failed"]');
      expect(note?.getAttribute('role')).toBe('status');
      expect(text(note)).toContain('La zone de service n’a pas pu être chargée'.replace('’', "'"));
    });

    it('affiche l’état vide quand la flotte n’a aucun véhicule', async () => {
      await load([]);

      expect(text(root.querySelector('[data-testid="live-fleet-empty"]'))).toBe(
        'Aucun véhicule dans la flotte pour le moment.',
      );
      expect(map.markers).toEqual([]);
      expect(await announced()).toBe('Aucun véhicule · liste lue à 10:42:05');
    });
  });

  describe('liste des véhicules', () => {
    it('affiche immatriculation, numéro, chauffeur, état, heure de Dakar et ancienneté', async () => {
      await load();

      expect(part('v-1', 'vehicle-plate')).toBe('DEMO-ZG-01');
      expect(visible(row('v-1'))).toContain('N° 01');
      expect(part('v-1', 'vehicle-driver')).toBe('Aliou Démo');
      expect(part('v-1', 'vehicle-state')).toBe('En course');
      expect(part('v-1', 'vehicle-position')).toBe(
        `Dernière position${NBSP}: 10:41:57 · il y a 8${NBSP}s`.replace(/\s+/g, ' '),
      );

      expect(part('v-2', 'vehicle-driver')).toBe('Fatou Démo');
      expect(part('v-2', 'vehicle-state')).toBe('Disponible');
      expect(part('v-2', 'vehicle-position')).toContain('10:40:05 · il y a 2 min');
    });

    it('annonce chaque ligne avec le libellé du chauffeur, sans le montrer à l’écran', async () => {
      await load();

      const label = row('v-1').querySelector('[data-testid="vehicle-driver"] .visually-hidden');
      expect(text(label)).toBe('Chauffeur :');
    });

    it('mentionne « Aucune position reçue » pour un véhicule sans position, sans repère sur la carte', async () => {
      await load();

      expect(part('v-3', 'vehicle-position')).toBe('Aucune position reçue');
      expect(part('v-3', 'vehicle-state')).toBe('Hors service');
      expect(part('v-3', 'vehicle-driver')).toBe('Aucun chauffeur en service');
      // Sans numéro de flotte : pas de « N° ».
      expect(visible(row('v-3'))).not.toContain('N°');
      expect(row('v-3').getAttribute('aria-disabled')).toBe('true');
      expect(row('v-3').getAttribute('aria-describedby')).toBeNull();
      expect(map.markers.map((marker) => marker.id)).toEqual(['v-1', 'v-2']);
    });

    it('le dit sous la liste quand aucun véhicule n’a de position', async () => {
      await load([NO_POSITION]);

      expect(text(root.querySelector('[data-testid="live-fleet-none-located"]'))).toContain(
        'Aucun véhicule n',
      );
    });

    it('montre le badge « Tablette silencieuse » quand silent est vrai, et le grise sur la carte', async () => {
      await load([{ ...AVAILABLE, silent: true }, ON_RIDE]);

      expect(part('v-2', 'vehicle-silent')).toBe('Tablette silencieuse');
      expect(row('v-1').querySelector('[data-testid="vehicle-silent"]')).toBeNull();
      const silentMarker = map.markers.find((marker) => marker.id === 'v-2');
      expect(silentMarker?.silentText).toBe('Tablette silencieuse');
      expect(silentMarker?.dimmed).toBe(true);
      expect(map.markers.find((marker) => marker.id === 'v-1')?.silentText).toBeNull();
      // Ni bouton « Appeler » ni alerte : ils relèvent de L1-TRK-02.
      expect(hasButton('Appeler')).toBe(false);
    });

    it('n’affiche jamais la note ni le numéro du chauffeur (ADR 0018 et 0033)', async () => {
      await load();

      const all = text(root);
      expect(all).not.toContain('4,8');
      expect(all).not.toContain('4.8');
      expect(all).not.toContain('★');
      expect(all).not.toMatch(/note/i);
      expect(all).not.toContain('770000001');
      for (const marker of map.markers) {
        expect(JSON.stringify(marker)).not.toContain('4.8');
      }
    });

    it('n’affiche aucune coordonnée brute', async () => {
      await load();

      expect(text(root)).not.toContain('12.5681');
      expect(text(root)).not.toContain('12,5681');
      expect(text(root)).not.toContain('16.2733');
    });

    it('rend chaque état du contrat par son libellé, et une valeur inconnue par un libellé fixe', async () => {
      await load([
        ON_RIDE,
        AVAILABLE,
        { ...NO_POSITION },
        liveStatus({
          vehicle: { id: 'v-4', plateNumber: 'DEMO-ZG-04', fleetNumber: '04' },
          availability: 'ON_BREAK' as VehicleLiveStatus['availability'],
        }),
      ]);

      expect(
        rows().map((item) => visible(item.querySelector('[data-testid="vehicle-state"]'))),
      ).toEqual(['En course', 'Disponible', 'Hors service', 'État inconnu']);
      expect(map.markers.map((marker) => [marker.state, marker.stateText])).toEqual([
        ['ON_RIDE', 'En course'],
        ['AVAILABLE', 'Disponible'],
        ['UNKNOWN', 'État inconnu'],
      ]);
    });

    it('écrit l’état de chaque repère en clair, avec le numéro du tricycle', async () => {
      await load([ON_RIDE, { ...AVAILABLE, availability: 'OFF_DUTY' }]);

      const [first, second] = map.markers;
      expect(first).toMatchObject({
        id: 'v-1',
        position: [-16.2733, 12.5681],
        fleetNumber: '01',
        plateNumber: 'DEMO-ZG-01',
        stateText: 'En course',
        dimmed: false,
        title: 'DEMO-ZG-01 · En course · position de 10:41:57',
      });
      // Hors service : dernière position de service, grisée.
      expect(second).toMatchObject({ fleetNumber: '02', stateText: 'Hors service', dimmed: true });
    });

    it('ne met pas l’immatriculation dans le disque quand le tricycle n’a pas de numéro', async () => {
      await load([
        { ...ON_RIDE, vehicle: { id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: null } },
      ]);

      // Disque vide, immatriculation dans l'étiquette (fleet-marker-element.ts).
      expect(map.markers[0]).toMatchObject({ fleetNumber: null, plateNumber: 'DEMO-ZG-01' });
      // Infobulle inchangée.
      expect(map.markers[0].title).toBe('DEMO-ZG-01 · En course · position de 10:41:57');
    });

    it('centre la carte sur le véhicule choisi dans la liste et le met en avant', async () => {
      await load();

      row('v-2').click();
      await settle();

      expect(map.centered).toEqual([[-16.2801, 12.5598]]);
      expect(map.selectedId).toBe('v-2');
      expect(row('v-2').getAttribute('aria-current')).toBe('true');
      expect(row('v-1').getAttribute('aria-current')).toBeNull();
      expect(row('v-2').getAttribute('aria-describedby')).toBe('live-fleet-center-hint');
      expect(text(root.querySelector('#live-fleet-center-hint'))).toBe(
        'Centre la carte sur ce véhicule.',
      );
    });

    it('ne fait rien au clic sur un véhicule sans position', async () => {
      await load();

      row('v-3').click();
      await settle();

      expect(map.centered).toEqual([]);
      expect(row('v-3').getAttribute('aria-current')).toBeNull();
    });

    it('met en avant la ligne du tricycle choisi sur la carte, sans déplacer le focus', async () => {
      await load();
      const before = document.activeElement;

      map.options.events.vehicleClicked('v-1');
      await settle();

      expect(row('v-1').getAttribute('aria-current')).toBe('true');
      expect(document.activeElement).toBe(before);
    });

    it('rend chaque ligne utilisable au clavier : un vrai bouton par véhicule', async () => {
      await load();

      for (const item of rows()) {
        expect(item.tagName).toBe('BUTTON');
        expect(item.getAttribute('type')).toBe('button');
      }
    });

    it('n’affiche aucune clé de traduction brute', async () => {
      await load();

      expect(text(root)).not.toMatch(/liveFleet\./);
    });
  });

  describe('relecture automatique', () => {
    it('relit en moins de 10 s (critère de L1-TRK-01), et l’intervalle est annoncé dans l’introduction', async () => {
      expect(LIVE_FLEET_REFRESH_SECONDS).toBeLessThan(10);
      await load();

      expect(text(root.querySelector('.page-intro'))).toContain(
        `mis à jour toutes les ${LIVE_FLEET_REFRESH_SECONDS} secondes`,
      );
    });

    it(`relit toutes les pages toutes les ${LIVE_FLEET_REFRESH_SECONDS} secondes sans effacer la liste`, async () => {
      await load();

      vi.advanceTimersByTime(LIVE_FLEET_REFRESH_SECONDS * 1000 - 1);
      await settle();
      http.expectNone((r) => r.url === POSITIONS_URL);

      vi.advanceTimersByTime(1);
      await settle();
      const first = expectPositions();
      expect(first.request.params.get('limit')).toBe('100');
      // Liste gardée pendant la lecture.
      expect(rows()).toHaveLength(3);
      expect(root.querySelector('.state-loading')).toBeNull();
      first.flush({ items: [ON_RIDE], nextCursor: 'p2' });
      await settle();
      expectPositions().flush({ items: [AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(3);
    });

    it('fait avancer l’ancienneté et l’heure de lecture à chaque relecture', async () => {
      await load();

      await tick();
      const moved = {
        ...ON_RIDE,
        lastPosition: { recordedAt: '2026-11-05T10:42:08Z', point: { lat: 12.569, lng: -16.272 } },
      };
      expectPositions().flush({ items: [moved, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();

      expect(part('v-1', 'vehicle-position')).toContain('10:42:08 · il y a 2');
      expect(part('v-2', 'vehicle-position')).toContain('il y a 2 min');
      expect(text(root.querySelector('[data-testid="live-fleet-summary"]'))).toBe(
        '3 véhicules · positions lues à 10:42:10',
      );
      expect(map.markers[0].position).toEqual([-16.272, 12.569]);
    });

    it('ne lance jamais deux lectures à la fois : une relecture lente n’est pas doublée', async () => {
      await load();

      await tick();
      const slow = expectPositions();
      await tick();
      await tick();
      // Toujours une seule requête en cours.
      http.expectNone((r) => r.url === POSITIONS_URL);
      expect(slow.cancelled).toBe(false);

      slow.flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();
      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();
    });

    it('n’annonce ni les déplacements ni une relecture sans changement d’état', async () => {
      await load();
      await announced();

      const changes = watchAnnounce();
      await tick();
      const moved = {
        ...ON_RIDE,
        lastPosition: { recordedAt: '2026-11-05T10:42:09Z', point: { lat: 12.57, lng: -16.27 } },
      };
      expectPositions().flush({ items: [moved, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();

      expect(await changes()).toHaveLength(0);
    });

    it('annonce une fois un changement d’état ou de silence, sans nom de chauffeur', async () => {
      await load();
      await announced();

      await tick();
      expectPositions().flush({
        items: [
          { ...ON_RIDE, availability: 'AVAILABLE' },
          { ...AVAILABLE, silent: true },
          NO_POSITION,
        ],
        nextCursor: null,
      });
      await settle();

      const said = await announced();
      expect(said).toBe(
        'Flotte mise à jour : DEMO-ZG-01 : disponible ; DEMO-ZG-02 : tablette silencieuse.',
      );
      expect(said).not.toContain('Aliou');
      expect(said).not.toContain('Fatou');

      // Relecture suivante identique : rien n'est réannoncé.
      const changes = watchAnnounce();
      await tick();
      expectPositions().flush({
        items: [
          { ...ON_RIDE, availability: 'AVAILABLE' },
          { ...AVAILABLE, silent: true },
          NO_POSITION,
        ],
        nextCursor: null,
      });
      await settle();
      expect(await changes()).toHaveLength(0);
    });

    it('annonce un véhicule ajouté ou retiré par le nombre de véhicules suivis', async () => {
      await load([ON_RIDE, AVAILABLE]);
      await announced();

      const changes = watchAnnounce();
      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();

      expect(addedText(await changes())).toBe('Flotte mise à jour : 3 véhicules suivis.');
      expect(await announced()).toBe('Flotte mise à jour : 3 véhicules suivis.');

      await tick();
      expectPositions().flush({ items: [AVAILABLE], nextCursor: null });
      await settle();
      expect(await announced()).toBe('Flotte mise à jour : 1 véhicule suivi.');
    });

    it('garde la liste et annonce une seule fois l’échec d’une relecture, sans alerte', async () => {
      await load();
      await announced();

      await tick();
      expectPositions().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();

      expect(rows()).toHaveLength(3);
      expect(text(root.querySelector('[data-testid="live-fleet-auto-failed"]'))).toBe(
        'La dernière relecture a échoué : les positions affichées peuvent ne plus être à jour.',
      );
      expect(await announced()).toBe(
        'La dernière relecture a échoué : les positions affichées peuvent ne plus être à jour.',
      );
      expect(root.querySelector('[role="alert"]')).toBeNull();

      // Deuxième échec de suite : la zone n'est pas touchée, rien n'est réannoncé.
      const changes = watchAnnounce();
      await tick();
      expectPositions().flush(null, { status: 0, statusText: 'Unknown Error' });
      await settle();
      expect(await changes()).toHaveLength(0);

      // Retour à la normale : annoncé une fois, avertissement retiré.
      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();
      expect(root.querySelector('[data-testid="live-fleet-auto-failed"]')).toBeNull();
      expect(await announced()).toBe('Relecture rétablie : positions de nouveau à jour.');
    });

    it.each([401, 403])(
      'traite un refus %i de la relecture comme une lecture de l’opérateur : liste effacée (#175)',
      async (status) => {
        await load();
        await announced();
        row('v-1').click();
        await settle();

        await tick();
        expectPositions().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();

        expect(rows()).toHaveLength(0);
        expect(map.markers).toEqual([]);
        expect(map.selectedId).toBeNull();
        expect(root.querySelector('[data-testid="live-fleet-summary"] p')).toBeNull();
        const alerts = root.querySelectorAll('[role="alert"]');
        expect(alerts).toHaveLength(1);
        // Une seule annonce : le message d'erreur, la zone polie est vidée.
        expect(await announced()).toBe('');
        if (status === 401) {
          expect(hasButton('Réessayer')).toBe(false);
          button('Se reconnecter').click();
          expect(auth.login).toHaveBeenCalledOnce();
        } else {
          expect(hasButton('Réessayer')).toBe(false);
          expect(hasButton('Se reconnecter')).toBe(false);
        }

        // Plus aucune relecture tant que l'accès est refusé.
        await tick();
        await tick();
        http.expectNone((r) => r.url === POSITIONS_URL);
      },
    );

    it('est suspendue quand l’onglet est masqué, et relit aussitôt à son retour', async () => {
      await load();
      const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');

      try {
        await tick();
        await tick();
        http.expectNone((r) => r.url === POSITIONS_URL);
      } finally {
        visibility.mockRestore();
      }

      // Retour sur l'onglet : lecture immédiate, sans attendre le minuteur.
      document.dispatchEvent(new Event('visibilitychange'));
      await settle();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();
    });

    it('ne double pas une lecture en cours au retour sur l’onglet', async () => {
      await load();
      await tick();
      const pending = expectPositions();

      document.dispatchEvent(new Event('visibilitychange'));
      await settle();
      http.expectNone((r) => r.url === POSITIONS_URL);

      pending.flush({ items: [ON_RIDE], nextCursor: null });
      await settle();
    });

    it('arrête le minuteur, l’écoute de l’onglet et la lecture en cours à la destruction de la page', async () => {
      await load();
      await tick();
      const pending = expectPositions();
      const clear = vi.spyOn(globalThis, 'clearInterval');
      const removed = vi.spyOn(document, 'removeEventListener');

      fixture.destroy();

      expect(pending.cancelled).toBe(true);
      expect(clear).toHaveBeenCalledOnce();
      expect(removed).toHaveBeenCalledWith('visibilitychange', expect.any(Function));
      expect(map.destroyed).toBe(true);
      clear.mockRestore();
      removed.mockRestore();
      vi.advanceTimersByTime(LIVE_FLEET_REFRESH_SECONDS * 1000 * 3);
      document.dispatchEvent(new Event('visibilitychange'));
      http.expectNone((r) => r.url === POSITIONS_URL);
    });

    it('ne touche pas au focus pendant une relecture', async () => {
      await load();
      row('v-2').focus();

      await tick();
      expectPositions().flush({
        items: [ON_RIDE, { ...AVAILABLE, availability: 'ON_RIDE' }, NO_POSITION],
        nextCursor: null,
      });
      await settle();

      expect(document.activeElement).toBe(row('v-2'));
    });

    it('oublie le véhicule choisi quand il n’a plus de position', async () => {
      await load();
      row('v-1').click();
      await settle();

      await tick();
      expectPositions().flush({
        items: [{ ...ON_RIDE, lastPosition: null }, AVAILABLE, NO_POSITION],
        nextCursor: null,
      });
      await settle();

      expect(map.selectedId).toBeNull();
      expect(row('v-1').getAttribute('aria-current')).toBeNull();
    });
  });

  describe('erreurs du chargement', () => {
    it('signale une erreur réseau une seule fois et recharge à la demande', async () => {
      await render();
      expectZones().flush({ items: [], nextCursor: null });
      expectPositions().flush(null, { status: 0, statusText: 'Unknown Error' });
      await settle();

      const alerts = root.querySelectorAll('[role="alert"]');
      expect(alerts).toHaveLength(1);
      expect(text(alerts[0])).toContain('Réessayer');
      expect(await announced()).toBe('');

      button('Réessayer').click();
      await settle();
      expectPositions().flush({ items: [ON_RIDE], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(1);
      expect(root.querySelector('[role="alert"]')).toBeNull();
    });

    it('réessaie de lui-même au tour suivant, et annonce la liste quand elle arrive', async () => {
      await render();
      expectZones().flush({ items: [], nextCursor: null });
      expectPositions().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();

      // Échec répété : le message d'erreur reste tel quel, aucune nouvelle annonce.
      const changes = watchAnnounce();
      await tick();
      expectPositions().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();
      expect(await changes()).toHaveLength(0);
      expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);

      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(2);
      expect(await announced()).toBe('2 véhicules · positions lues à 10:42:15');
    });

    it('propose de se reconnecter sur un 401 et ne relit plus', async () => {
      await render();
      expectZones().flush({ items: [], nextCursor: null });
      expectPositions().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalledOnce();
      await tick();
      http.expectNone((r) => r.url === POSITIONS_URL);
    });

    it('signale un refus 403 sans proposer de réessayer', async () => {
      await render();
      expectZones().flush({ items: [], nextCursor: null });
      expectPositions().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
      expect(hasButton('Réessayer')).toBe(false);
    });
  });

  describe('carte', () => {
    it('donne à la carte ses textes en français', async () => {
      await load();

      expect(map.options.texts.mapLabel).toBe('Carte de la flotte à Ziguinchor');
      expect(map.options.texts.attribution).toBe("© les contributeurs d'OpenStreetMap");
    });

    it('garde la liste utilisable si la carte ne peut pas s’ouvrir', async () => {
      TestBed.overrideProvider(FLEET_MAP_FACTORY, {
        useValue: () => Promise.reject(new Error('WebGL absent')),
      });
      await render();
      expectZones().flush({ items: [], nextCursor: null });
      expectPositions().flush({ items: [ON_RIDE], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(1);
      expect(text(root.querySelector('fj-fleet-map [role="alert"]'))).toContain(
        'La liste des véhicules reste disponible.',
      );
    });

    it('signale un fond de carte illisible, sans masquer les tricycles', async () => {
      await load();

      map.options.events.basemapFailed();
      await settle();

      expect(text(root.querySelector('fj-fleet-map .map-warning'))).toContain(
        'Le fond de carte de Ziguinchor n',
      );
      expect(map.markers).toHaveLength(2);
    });
  });
});

describe('Flotte en direct : format', () => {
  const now = new Date('2026-11-05T10:42:05Z');

  it('affiche l’heure de la position à la seconde dans le fuseau Africa/Dakar, pas celui du poste', () => {
    expect(formatPositionTime('2026-11-05T10:41:57Z', now)).toBe('10:41:57');
    // Même instant écrit avec un décalage : l'heure de Dakar (UTC+0).
    expect(formatPositionTime('2026-11-05T08:41:57-02:00', now)).toBe('10:41:57');
    // Autre jour à Dakar : jour et heure au format de la charte.
    expect(formatPositionTime('2026-11-04T23:59:00Z', now)).toBe('04/11/2026 · 23:59');
    expect(formatPositionTime(null, now)).toBe('');
    expect(formatPositionTime('pas une date', now)).toBe('');
  });

  it('calcule l’ancienneté arrondie à l’unité inférieure', () => {
    expect(positionAge('2026-11-05T10:42:05Z', now)?.key).toBe('liveFleet.age.now');
    // Heure en avance sur le poste : « à l'instant », jamais une durée négative.
    expect(positionAge('2026-11-05T10:42:30Z', now)?.key).toBe('liveFleet.age.now');
    expect(positionAge('2026-11-05T10:41:57Z', now)).toEqual({
      key: 'liveFleet.age.seconds',
      params: { seconds: 8 },
    });
    expect(positionAge('2026-11-05T10:39:00Z', now)).toEqual({
      key: 'liveFleet.age.minutes',
      params: { minutes: 3 },
    });
    expect(positionAge('2026-11-05T08:37:00Z', now)).toEqual({
      key: 'liveFleet.age.hours',
      params: { hours: 2, minutes: 5 },
    });
    expect(positionAge('2026-11-02T10:00:00Z', now)).toEqual({
      key: 'liveFleet.age.days',
      params: { days: 3 },
    });
    expect(positionAge(null, now)).toBeNull();
  });

  it('reconnaît les états du contrat et range toute autre valeur dans « inconnu »', () => {
    expect(markerState('ON_RIDE')).toBe('ON_RIDE');
    expect(markerState('AVAILABLE')).toBe('AVAILABLE');
    expect(markerState('OFF_DUTY')).toBe('OFF_DUTY');
    expect(markerState('PAUSE')).toBe('UNKNOWN');
  });

  it('compose le nom du chauffeur avec le prénom et le nom seulement', () => {
    expect(driverName({ id: 'd', firstName: 'Aliou', lastName: 'Démo' })).toBe('Aliou Démo');
    expect(driverName({ id: 'd', firstName: 'Aliou', lastName: null })).toBe('Aliou');
    expect(driverName({ id: 'd', firstName: 'Aliou', averageRating: 4.8 } as DriverSummary)).toBe(
      'Aliou',
    );
    expect(driverName(null)).toBeNull();
  });
});

describe('Flotte en direct : rôles', () => {
  function guard(roles: readonly BackofficeRole[]): boolean | UrlTree {
    const fake = new FakeAuthService(roles);
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideFakeAuth(fake)] });
    const route = (routes[0].children ?? []).find((child) => child.path === 'flotte');
    const snapshot = { data: route?.data ?? {} } as unknown as ActivatedRouteSnapshot;
    return TestBed.runInInjectionContext(
      () => roleGuard(snapshot, {} as RouterStateSnapshot) as boolean | UrlTree,
    );
  }

  it('reprend les rôles de listLatestVehiclePositions dans le contrat : tout le back-office', () => {
    expect(LIVE_FLEET_READ_ROLES).toEqual(BACKOFFICE_ROLES);
    expect(NAVIGATION.find((entry) => entry.path === 'flotte')?.roles).toEqual(
      LIVE_FLEET_READ_ROLES,
    );
  });

  it('sert l’écran « Flotte en direct » sur la page d’accueil, plus la page « À venir »', async () => {
    const route = (routes[0].children ?? []).find((child) => child.path === 'flotte');
    const component = await (route?.loadComponent as () => Promise<unknown>)();
    expect(component).toBe(LiveFleet);
    expect(NAVIGATION[0].path).toBe('flotte');
  });

  it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN'])(
    'ouvre l’écran au rôle %s',
    (role) => {
      expect(guard([role])).toBe(true);
    },
  );
});
