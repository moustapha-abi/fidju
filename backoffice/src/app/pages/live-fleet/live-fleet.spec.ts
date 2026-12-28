import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ErrorHandler } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Observable } from 'rxjs';
import {
  ActivatedRouteSnapshot,
  provideRouter,
  Router,
  RouterStateSnapshot,
  UrlTree,
} from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import {
  FakeRealtimeService,
  provideFakeRealtime,
  VehiclePositionData,
} from '../../../testing/fake-realtime';
import { problem } from '../../../testing/fleet-fixtures';
import { priceEstimate } from '../../../testing/pricing-fixtures';
import { FakePlaceMap, ride } from '../../../testing/ride-fixtures';
import {
  heldAlert,
  FakeFleetMap,
  liveStatus,
  outOfZoneAlert,
  safetyAlert,
  silentAlert,
} from '../../../testing/tracking-fixtures';
import { zone } from '../../../testing/zone-fixtures';
import { Alert } from '../../api/alert.models';
import { DriverSummary } from '../../api/ride.models';
import { VehicleLiveStatus } from '../../api/tracking.models';
import { routes } from '../../app.routes';
import { roleGuard } from '../../auth/auth.guards';
import { BACKOFFICE_ROLES, BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import {
  ALERTS_TOPIC,
  FLEET_POSITIONS_TOPIC,
  REALTIME_DESTINATION_ROLES,
} from '../../realtime/realtime.service';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { FLEET_MAP_FACTORY } from './fleet-map-adapter';
import { HeldActionsStore } from './held-actions-store';
import {
  LIVE_FLEET_LIVE_CHECK_SECONDS,
  LIVE_FLEET_READ_ROLES,
  LIVE_FLEET_REFRESH_SECONDS,
  LiveFleet,
} from './live-fleet';
import { driverName, formatPositionTime, markerState, positionAge } from './live-fleet-format';
import { PLACE_MAP_FACTORY } from '../rides/new-ride/place-map-adapter';
import { CreatedRideHandoff } from '../rides/created-ride-handoff';
import { expectBackHome } from '../../../testing/back-home';
import { UNASSIGNED_REFRESH_SECONDS } from '../unassigned-rides/unassigned-rides';

const POSITIONS_URL = '/api/v1/tracking/vehicles/positions/latest';
const ZONES_URL = '/api/v1/zones';
const ALERTS_URL = '/api/v1/alerts';
const UNASSIGNED_URL = '/api/v1/dispatch/unassigned-rides';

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
  let placeMap: FakePlaceMap;
  let realtime: FakeRealtimeService;
  /** Écouteurs encore actifs sur `/topic/fleet/positions` (messages) et sur le suivi de ses sessions. */
  let positionListeners = 0;
  let positionSessionListeners = 0;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'Date'] });
    vi.setSystemTime(NOW);
  });

  afterEach(() => {
    // Relecture des alertes lancée par le dernier tour du minuteur, sans objet pour le test.
    http?.match((r) => r.url === ALERTS_URL);
    // Résumé des demandes sans chauffeur (opérateur) : testé dans `unassigned-summary.spec.ts`.
    http?.match((r) => r.url === UNASSIGNED_URL);
    http?.verify();
    vi.useRealTimers();
  });

  async function render(roles: readonly BackofficeRole[] = ['OPERATOR']) {
    auth = new FakeAuthService(roles);
    map = new FakeFleetMap();
    placeMap = new FakePlaceMap();
    realtime = new FakeRealtimeService();
    countPositionListeners(realtime);
    TestBed.configureTestingModule({
      imports: [LiveFleet],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
        provideFakeRealtime(realtime),
        { provide: FLEET_MAP_FACTORY, useValue: map.factory() },
        { provide: PLACE_MAP_FACTORY, useValue: placeMap.factory() },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(LiveFleet);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  /**
   * Compte les écouteurs de `/topic/fleet/positions` seuls (le panneau des alertes garde les siens
   * sur `/topic/alerts`), sans toucher au faux service partagé.
   */
  function countPositionListeners(service: FakeRealtimeService): void {
    positionListeners = 0;
    positionSessionListeners = 0;
    const watch = service.watch.bind(service);
    const connectedTo = service.connectedTo.bind(service);
    service.watch = (destination) =>
      destination !== FLEET_POSITIONS_TOPIC
        ? watch(destination)
        : new Observable((subscriber) => {
            positionListeners += 1;
            const subscription = watch(destination).subscribe(subscriber);
            return () => {
              positionListeners -= 1;
              subscription.unsubscribe();
            };
          });
    service.connectedTo = (destination) =>
      destination !== FLEET_POSITIONS_TOPIC
        ? connectedTo(destination)
        : new Observable<void>((subscriber) => {
            positionSessionListeners += 1;
            const subscription = connectedTo(destination).subscribe(subscriber);
            return () => {
              positionSessionListeners -= 1;
              subscription.unsubscribe();
            };
          });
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

  /** Lecture des alertes de la flotte ; celle des actions gardées est testée à part. */
  function expectAlerts(): TestRequest {
    return http.expectOne(
      (r) =>
        r.method === 'GET' &&
        r.url === ALERTS_URL &&
        !r.params.getAll('type')?.includes('HELD_DRIVER_ACTIONS'),
    );
  }

  async function load(
    items: VehicleLiveStatus[] = [ON_RIDE, AVAILABLE, NO_POSITION],
    roles: readonly BackofficeRole[] = ['OPERATOR'],
    alerts: Alert[] = [],
  ) {
    await render(roles);
    expectZones().flush({ items: [SERVICE_ZONE, FORBIDDEN_ZONE], nextCursor: null });
    expectPositions().flush({ items, nextCursor: null });
    expectAlerts().flush({ items: alerts, nextCursor: null });
    // Actions gardées (gestionnaire de flotte) : aucune, testées à part.
    http
      .match((r) => r.url === ALERTS_URL)
      .forEach((r) => r.flush({ items: [], nextCursor: null }));
    // Résumé des demandes sans chauffeur (opérateur) : aucune demande, testé à part.
    http
      .match((r) => r.method === 'GET' && r.url === UNASSIGNED_URL)
      .forEach((r) => r.flush({ items: [], nextCursor: null }));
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

  describe('course pour un client qui appelle (L1-RID-02)', () => {
    const CREATE = 'Créer une course pour un client';
    const OPERATOR_RIDES_URL = '/api/v1/operator/rides';
    const ESTIMATES_URL = '/api/v1/pricing/estimates';
    const PHONE = '+221770000000';
    const CREATED = ride({
      id: 'r-new',
      origin: 'OPERATEUR',
      status: 'RECHERCHE',
      passenger: { id: null, displayName: 'Client DÉMO', phoneNumber: PHONE },
      vehicle: null,
      driver: null,
    });

    /** `scrollIntoView` n'existe pas dans le DOM de test : il est simulé. */
    const nativeScrollIntoView = Object.getOwnPropertyDescriptor(
      Element.prototype,
      'scrollIntoView',
    );

    beforeEach(() => {
      Object.defineProperty(Element.prototype, 'scrollIntoView', {
        configurable: true,
        writable: true,
        value: vi.fn(),
      });
    });

    /** Espionne le renvoi, sans route dans ce test. */
    function watchNavigation() {
      return vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    }

    afterEach(() => {
      if (nativeScrollIntoView) {
        Object.defineProperty(Element.prototype, 'scrollIntoView', nativeScrollIntoView);
      } else {
        delete (Element.prototype as Partial<Element>).scrollIntoView;
      }
    });

    function drawer(): HTMLDialogElement | null {
      return root.querySelector('dialog');
    }

    function drawerButton(label: string): HTMLButtonElement {
      const found = Array.from(drawer()?.querySelectorAll('button') ?? []).find(
        (item) => text(item) === label,
      );
      if (!found) {
        throw new Error(`Bouton du volet introuvable : ${label}`);
      }
      return found;
    }

    async function open() {
      const opener = button(CREATE);
      opener.focus();
      opener.click();
      await settle();
    }

    async function type(id: string, value: string) {
      const input = drawer()?.querySelector(`#${id}`) as HTMLInputElement;
      input.value = value;
      input.dispatchEvent(new Event('input'));
      await settle();
    }

    async function submit() {
      drawer()?.querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
    }

    /** Volet ouvert, numéro et points saisis, tarif affiché, puis création envoyée. */
    async function sendRide(): Promise<TestRequest> {
      await open();
      await type('new-ride-phone', '77 000 00 00');
      placeMap.click([-16.2719, 12.5681]);
      await settle();
      placeMap.click([-16.2654, 12.5797]);
      await settle();
      await submit();
      http
        .expectOne((r) => r.url === ESTIMATES_URL)
        .flush(priceEstimate(), { status: 201, statusText: 'Created' });
      await settle();
      await submit();
      return http.expectOne((r) => r.method === 'POST' && r.url === OPERATOR_RIDES_URL);
    }

    it('montre le bouton à l’opérateur, dans l’en-tête', async () => {
      await load();
      expect(text(root.querySelector('.page-header button'))).toBe(CREATE);
      expect(drawer()).toBeNull();
    });

    it.each(BACKOFFICE_ROLES.filter((role) => role !== 'OPERATOR'))(
      'ne montre pas le bouton au rôle %s',
      async (role) => {
        await load([ON_RIDE], [role]);
        expect(hasButton(CREATE)).toBe(false);
      },
    );

    it('ouvre le volet sur la flotte, puis rend le focus au bouton à la fermeture, sans rien envoyer', async () => {
      await load();
      await open();
      expect(text(drawer()?.querySelector('.drawer-title'))).toBe('Nouvelle course');
      expect(text(drawer()?.querySelector('.drawer-subtitle'))).toBe('Pour un client qui appelle');
      expect(rows()).toHaveLength(3);

      drawerButton('Fermer').click();
      await settle();
      expect(drawer()).toBeNull();
      expect(document.activeElement).toBe(button(CREATE));
      http.expectNone((r) => r.method === 'POST');
    });

    it('après la création, ferme le volet et renvoie vers « Courses », sans rien de la course', async () => {
      await load();
      const navigate = watchNavigation();
      const request = await sendRide();
      request.flush(CREATED, { status: 201, statusText: 'Created' });
      await settle();

      expect(drawer()).toBeNull();
      expect(navigate.mock.calls).toEqual([[['/courses']]]);
      const handoff = TestBed.inject(CreatedRideHandoff);
      expect(handoff.take()).toBe(true);
      expect(handoff.take()).toBe(false);
    });

    it('renvoi vers « Courses » refusé : le message de création n’est plus dû', async () => {
      await load();
      const navigate = watchNavigation().mockResolvedValue(false);
      const request = await sendRide();
      request.flush(CREATED, { status: 201, statusText: 'Created' });
      await settle();

      expect(navigate).toHaveBeenCalledTimes(1);
      expect(TestBed.inject(CreatedRideHandoff).take()).toBe(false);
    });

    it('renvoi vers « Courses » en échec : le message n’est plus dû et l’erreur est signalée', async () => {
      await load();
      const failure = new Error('chargement de la page impossible');
      watchNavigation().mockRejectedValue(failure);
      const report = vi
        .spyOn(TestBed.inject(ErrorHandler), 'handleError')
        .mockImplementation(() => undefined);
      const request = await sendRide();
      request.flush(CREATED, { status: 201, statusText: 'Created' });
      await settle();

      expect(report).toHaveBeenCalledWith(failure);
      expect(TestBed.inject(CreatedRideHandoff).take()).toBe(false);
    });

    it('ne ferme pas le volet pendant l’envoi ; coupure : même clé au renvoi, puis « Courses » à la fermeture, sans envoi', async () => {
      await load();
      const navigate = watchNavigation();
      const first = await sendRide();
      expect(drawerButton('Fermer').disabled).toBe(true);
      drawer()?.dispatchEvent(new Event('cancel', { cancelable: true }));
      await settle();
      expect(drawer()).not.toBeNull();

      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();
      await submit();
      const second = http.expectOne((r) => r.url === OPERATOR_RIDES_URL);
      expect(second.request.headers.get('Idempotency-Key')).toBe(
        first.request.headers.get('Idempotency-Key'),
      );
      second.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();
      expect(navigate).not.toHaveBeenCalled();

      drawerButton('Fermer').click();
      await settle();
      expect(drawer()).toBeNull();
      expect(navigate.mock.calls).toEqual([[['/courses']]]);
      expect(TestBed.inject(CreatedRideHandoff).take()).toBe(false);
      http.expectNone((r) => r.method === 'POST');
    });

    it('reste sur la flotte quand le volet se ferme après un refus sans issue inconnue', async () => {
      await load();
      const navigate = watchNavigation();
      const request = await sendRide();
      request.flush(problem(422, 'INVALID_PHONE_NUMBER'), { status: 422, statusText: 'Refus' });
      await settle();

      drawerButton('Fermer').click();
      await settle();
      expect(drawer()).toBeNull();
      expect(navigate).not.toHaveBeenCalled();
    });

    it.each([401, 403])(
      'un refus %i à l’envoi ferme le volet, efface la flotte et affiche le refus',
      async (status) => {
        await load();
        const request = await sendRide();
        request.flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: 'Refus',
        });
        await settle();

        expect(drawer()).toBeNull();
        expect(rows()).toHaveLength(0);
        expect(root.querySelector('[data-testid="live-fleet-error"]')).not.toBeNull();
        expect(hasButton('Se reconnecter')).toBe(status === 401);
        await tick();
        http.expectNone((r) => r.url === POSITIONS_URL || r.method === 'POST');
      },
    );

    it('abandonne la relecture en cours au refus : sa réponse ne réaffiche pas la flotte', async () => {
      await load();
      const request = await sendRide();
      await tick();
      const reread = expectPositions();
      request.flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Refus' });
      await settle();

      expect(reread.cancelled).toBe(true);
      expect(rows()).toHaveLength(0);
    });

    it('ferme le volet quand la relecture de la flotte est refusée', async () => {
      await load();
      await open();
      await tick();
      expectPositions().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Refus' });
      await settle();

      expect(drawer()).toBeNull();
      expect(rows()).toHaveLength(0);
      http.expectNone((r) => r.method === 'POST');
    });
  });

  describe('chargement', () => {
    it('lit toutes les pages de listLatestVehiclePositions, par pages de 100, puis affiche la liste', async () => {
      await render();
      expectZones().flush({ items: [], nextCursor: null });
      expect(text(root.querySelector('.list-block .state-loading'))).toBe(
        'Chargement de la flotte…',
      );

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

    it('nomme la zone de service dans la légende, hors de la carte (#263)', async () => {
      await load();

      // La carte n'écrit plus le nom au centre de la zone (`zoneLabels: false`) : la légende le
      // donne, sans la zone interdite.
      const legend = root.querySelector('[data-testid="live-fleet-legend-zone"]');
      expect(legend?.textContent?.trim()).toBe('Zone de service : Zone de démonstration');
      expect(visible(root.querySelector('[data-testid="live-fleet-legend"]'))).not.toContain(
        'Zone interdite',
      );
    });

    it('garde la légende avant la carte dans la page (ordre de lecture), affichée dessous', async () => {
      await render();
      expectZones().flush(null, { status: 503, statusText: 'Service Unavailable' });
      expectPositions().flush({ items: [ON_RIDE], nextCursor: null });
      await settle();

      const block = root.querySelector('.map-block');
      expect(
        Array.from(block?.children ?? []).map(
          (child) => child.getAttribute('data-testid') ?? child.tagName.toLowerCase(),
        ),
      ).toEqual(['h2', 'live-fleet-legend', 'live-fleet-zones-failed', 'fj-fleet-map']);
    });

    it('garde les tricycles si la zone de service ne se lit pas, et le dit', async () => {
      await render();
      expectZones().flush(null, { status: 503, statusText: 'Service Unavailable' });
      expectPositions().flush({ items: [ON_RIDE], nextCursor: null });
      await settle();
      expect(text(root.querySelector('[data-testid="live-fleet-legend-zone"]'))).toBe(
        'Zone de service',
      );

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
    it('relit en moins de 10 s en repli (critère de L1-TRK-01) ; l’intervalle est dit par le badge du repli, pas par la phrase', async () => {
      expect(LIVE_FLEET_REFRESH_SECONDS).toBeLessThan(10);
      await load();

      // En attendant le direct, aucun intervalle n'est annoncé.
      expect(text(root.querySelector('[data-testid="live-fleet-mode"]'))).not.toMatch(/toutes les/);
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

    it('annonce une fois un changement d’état, sans nom de chauffeur ni tablette silencieuse', async () => {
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
      // La tablette silencieuse est annoncée par son panneau, pas une seconde fois ici.
      expect(said).toBe('Flotte mise à jour : DEMO-ZG-01 : disponible.');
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
      // Minuteur de la page, et minuteur du résumé des demandes sans chauffeur (opérateur).
      expect(clear).toHaveBeenCalledTimes(2);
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
      expectBackHome(root);
    });
  });

  describe('tablettes silencieuses', () => {
    /** Tablette silencieuse avec sa dernière position connue. */
    const WITH_POSITION = silentAlert({
      id: 'a-1',
      vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' },
      driver: {
        id: 'd-2',
        firstName: 'Fatou',
        lastName: 'DÉMO',
        averageRating: 4.6,
        contactPhoneNumber: '+221770000002',
      } as DriverSummary,
      position: { lat: 12.5598, lng: -16.2801 },
      positionRecordedAt: '2026-11-05T10:36:40Z',
      createdAt: '2026-11-05T10:38:12Z',
    });

    /** Tablette silencieuse sans aucune position connue. */
    const WITHOUT_POSITION = silentAlert({
      id: 'a-2',
      vehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: null },
      driver: { id: 'd-3', firstName: 'Moussa', lastName: 'DÉMO' },
      position: null,
      positionRecordedAt: null,
      createdAt: '2026-11-05T10:40:00Z',
    });

    function panel(): Element {
      const found = root.querySelector('[data-testid="silent-alerts"]');
      if (!found) {
        throw new Error('Panneau des tablettes silencieuses introuvable');
      }
      return found;
    }

    function alertRows(): HTMLButtonElement[] {
      return Array.from(root.querySelectorAll<HTMLButtonElement>('[data-alert]'));
    }

    function alertRow(alertId: string): HTMLButtonElement {
      const found = root.querySelector<HTMLButtonElement>(`[data-alert="${alertId}"]`);
      if (!found) {
        throw new Error(`Alerte absente du panneau : ${alertId}`);
      }
      return found;
    }

    function alertPart(alertId: string, testId: string): string {
      return visible(alertRow(alertId).querySelector(`[data-testid="${testId}"]`));
    }

    /** Zone `aria-live` du panneau, lue après le délai d'écriture du message. */
    async function alertsAnnounced(): Promise<string> {
      await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
      await settle();
      const zoneElement = root.querySelector('[data-testid="silent-alerts-announce"]');
      expect(zoneElement?.getAttribute('role')).toBe('status');
      expect(zoneElement?.getAttribute('aria-live')).toBe('polite');
      return text(zoneElement);
    }

    it('lit les alertes TABLET_SILENT, SAFETY, OUT_OF_ZONE et HELD_SAFETY_ALERT ouvertes et prises en charge, toutes les pages, par pages de 100', async () => {
      await render();
      expectZones().flush({ items: [], nextCursor: null });
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      expect(text(panel().querySelector('.state-loading'))).toBe(
        'Chargement des tablettes silencieuses…',
      );

      const first = expectAlerts();
      expect(first.request.params.getAll('status')).toEqual(['OPEN', 'ACKNOWLEDGED']);
      expect(first.request.params.getAll('type')).toEqual([
        'TABLET_SILENT',
        'SAFETY',
        'OUT_OF_ZONE',
        'HELD_SAFETY_ALERT',
      ]);
      expect(first.request.params.get('limit')).toBe('100');
      expect(first.request.params.has('cursor')).toBe(false);
      first.flush({ items: [WITH_POSITION], nextCursor: 'page-2' });
      await settle();
      expect(alertRows()).toHaveLength(0);

      const second = expectAlerts();
      expect(second.request.params.get('cursor')).toBe('page-2');
      expect(second.request.params.getAll('status')).toEqual(['OPEN', 'ACKNOWLEDGED']);
      second.flush({ items: [WITHOUT_POSITION], nextCursor: null });
      await settle();

      expect(alertRows().map((item) => item.dataset['alert'])).toEqual(['a-1', 'a-2']);
      expect(visible(panel().querySelector('[data-testid="silent-alerts-summary"]'))).toBe(
        '2 alertes · liste lue à 10:42:05',
      );
      expect(await alertsAnnounced()).toBe('2 tablettes silencieuses.');
    });

    it('affiche véhicule, chauffeur, début de l’alerte et dernière position connue, à l’heure de Dakar', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITH_POSITION]);

      expect(alertPart('a-1', 'alert-vehicle')).toContain('DEMO-ZG-02');
      expect(alertPart('a-1', 'alert-vehicle')).toContain('N° 02');
      expect(alertPart('a-1', 'alert-status')).toBe('À traiter');
      expect(alertPart('a-1', 'alert-driver')).toBe('Fatou DÉMO');
      expect(alertPart('a-1', 'alert-since')).toBe('Alerte depuis 10:38:12 · il y a 3 min');
      expect(alertPart('a-1', 'alert-position')).toBe('Dernière position connue : 10:36:40');
      expect(text(alertRow('a-1').querySelector('.visually-hidden'))).toBe('Chauffeur :');
    });

    it('n’affiche aucune autre donnée du chauffeur ni aucune coordonnée brute', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITH_POSITION]);

      const shown = text(panel());
      expect(shown).not.toContain('4,6');
      expect(shown).not.toContain('4.6');
      expect(shown).not.toContain('770000002');
      expect(shown).not.toContain('12.5598');
      expect(shown).not.toContain('-16.2801');
      expect(shown).not.toContain('d-2');
    });

    it('dessine la dernière position connue sur la carte, distincte du repère du tricycle', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITH_POSITION, WITHOUT_POSITION]);

      expect(map.alerts).toEqual([
        {
          id: 'a-1',
          position: [-16.2801, 12.5598],
          label: 'Dernière position connue',
          title: 'DEMO-ZG-02 · tablette silencieuse · dernière position connue à 10:36:40',
        },
      ]);
      expect(map.selectedAlertId).toBeNull();
      expect(visible(root.querySelector('[data-testid="live-fleet-legend"]'))).toContain(
        'Cercle en pointillé : dernière position connue d’une tablette silencieuse'.replace(
          '’',
          "'",
        ),
      );
    });

    it('centre la carte sur la dernière position connue de l’alerte choisie', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITH_POSITION]);
      row('v-1').click();
      await settle();

      alertRow('a-1').click();
      await settle();

      expect(map.centered.at(-1)).toEqual([-16.2801, 12.5598]);
      expect(map.selectedAlertId).toBe('a-1');
      // Le véhicule choisi avant n'est plus mis en avant : une seule sélection à la fois.
      expect(map.selectedId).toBeNull();
      expect(alertRow('a-1').getAttribute('aria-current')).toBe('true');
      expect(alertRow('a-1').getAttribute('aria-describedby')).toBe('silent-alerts-center-hint');
      expect(text(root.querySelector('#silent-alerts-center-hint'))).toBe(
        'Centre la carte sur la dernière position connue.',
      );

      // Choisir ensuite un véhicule retire la mise en avant de l'alerte.
      row('v-1').click();
      await settle();
      expect(map.selectedAlertId).toBeNull();
      expect(alertRow('a-1').getAttribute('aria-current')).toBeNull();
    });

    it('alerte de sécurité : bandeau en tête, repère rouge distinct sur la carte, séparée des tablettes silencieuses', async () => {
      await load(
        [ON_RIDE, AVAILABLE],
        ['OPERATOR'],
        [safetyAlert({ id: 's-1', createdAt: '2026-11-05T10:42:00Z' }), WITH_POSITION],
      );

      const banner = root.querySelector('[data-testid="safety-alerts"]');
      expect(banner).not.toBeNull();
      // Le bandeau précède la carte et la liste des tablettes silencieuses.
      expect(banner?.compareDocumentPosition(root.querySelector('.live-layout') as Node) ?? 0).toBe(
        Node.DOCUMENT_POSITION_FOLLOWING,
      );
      expect(root.querySelectorAll('[data-safety-alert]')).toHaveLength(1);
      expect(alertRows().map((row) => row.dataset['alert'])).toEqual(['a-1']);
      expect(map.alerts.find((marker) => marker.id === 's-1')).toEqual({
        id: 's-1',
        kind: 'safety',
        position: [-16.2801, 12.5598],
        label: 'Alerte de sécurité',
        title: 'DEMO-ZG-02 · alerte de sécurité · position relevée à 10:41:50',
      });
      expect(map.alerts.find((marker) => marker.id === 'a-1')?.kind).toBeUndefined();
    });

    it('la carte prend la hauteur restante sous le bandeau et se redimensionne', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], []);
      const host = root.querySelector<HTMLElement>('fj-fleet-map');
      vi.spyOn(host as HTMLElement, 'getBoundingClientRect').mockReturnValue({
        top: 500,
      } as DOMRect);
      const before = map.resizes;
      expect(host?.style.getPropertyValue('--fj-fleet-map-height')).toBe('');

      realtime.pushAlert(safetyAlert({ id: 's-1' }));
      await settle();

      // Fenêtre de jsdom (768 px) moins le haut de la carte (500) et la marge (12).
      expect(host?.style.getPropertyValue('--fj-fleet-map-height')).toBe('256px');
      expect(map.resizes).toBeGreaterThan(before);
      const during = map.resizes;

      realtime.pushAlert(safetyAlert({ id: 's-1', status: 'RESOLVED' }), 'ALERT_UPDATED');
      await settle();

      expect(host?.style.getPropertyValue('--fj-fleet-map-height')).toBe('');
      expect(map.resizes).toBeGreaterThan(during);
    });

    it('« Voir sur la carte » amène la carte à l’écran', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [safetyAlert({ id: 's-1' })]);
      const scroll = vi.fn();
      (root.querySelector('fj-fleet-map') as HTMLElement).scrollIntoView = scroll;

      root.querySelector<HTMLButtonElement>('[data-testid="safety-locate"]')?.click();
      await settle();

      expect(scroll).toHaveBeenCalledWith({ block: 'nearest' });
    });

    it('« Voir sur la carte » centre la carte sur l’alerte de sécurité', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [safetyAlert({ id: 's-1' })]);

      root.querySelector<HTMLButtonElement>('[data-testid="safety-locate"]')?.click();
      await settle();

      expect(map.centered.at(-1)).toEqual([-16.2801, 12.5598]);
      expect(map.selectedAlertId).toBe('s-1');
    });

    describe('recentrage à l’arrivée d’une alerte de sécurité (proposition 67)', () => {
      const NEW_ALERT = safetyAlert({ id: 's-2', createdAt: '2026-11-05T10:43:00Z' });

      it('repère hors de la vue : carte recentrée après son redimensionnement, sans la choisir', async () => {
        await load([ON_RIDE, AVAILABLE]);
        map.inView = false;
        const before = map.resizes;

        realtime.pushAlert(NEW_ALERT);
        await settle();

        expect(map.panned.map((call) => call.position)).toEqual([[-16.2801, 12.5598]]);
        expect(map.panned[0].resizes).toBeGreaterThan(before);
        expect(map.centered).toEqual([]);
        expect(map.selectedAlertId).toBeNull();
      });

      it('repère dans la vue : la carte ne bouge pas', async () => {
        await load([ON_RIDE, AVAILABLE]);

        realtime.pushAlert(NEW_ALERT);
        await settle();

        expect(map.alerts.map((marker) => marker.id)).toEqual(['s-2']);
        expect(map.panned).toEqual([]);
        expect(map.centered).toEqual([]);
      });

      it('alerte sans position : aucun recentrage', async () => {
        await load([ON_RIDE, AVAILABLE]);
        map.inView = false;

        realtime.pushAlert({ ...NEW_ALERT, position: null, positionRecordedAt: null });
        await settle();

        expect(root.querySelectorAll('[data-safety-alert]')).toHaveLength(1);
        expect(map.panned).toEqual([]);
      });

      it('mise à jour (ALERT_UPDATED), même d’une alerte encore inconnue : aucun recentrage', async () => {
        await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [safetyAlert({ id: 's-1' })]);
        map.inView = false;

        realtime.pushAlert(
          safetyAlert({ id: 's-1', escalatedBySmsAt: '2026-11-05T10:44:00Z' }),
          'ALERT_UPDATED',
        );
        realtime.pushAlert(NEW_ALERT, 'ALERT_UPDATED');
        await settle();

        expect(root.querySelectorAll('[data-safety-alert]')).toHaveLength(2);
        expect(map.panned).toEqual([]);
      });

      it('chargement initial et « Détails » : aucun recentrage', async () => {
        await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [safetyAlert({ id: 's-1' })]);
        map.inView = false;

        root.querySelector<HTMLButtonElement>('[data-testid="safety-details"]')?.click();
        await settle();

        expect(map.panned).toEqual([]);
      });

      it('une seule fois par arrivée : ni au dépliage ni au redimensionnement de la fenêtre', async () => {
        await load([ON_RIDE, AVAILABLE]);
        map.inView = false;
        realtime.pushAlert(NEW_ALERT);
        await settle();

        root.querySelector<HTMLButtonElement>('[data-testid="safety-details"]')?.click();
        await settle();
        window.dispatchEvent(new Event('resize'));
        await settle();

        expect(map.panned).toHaveLength(1);
      });
    });

    it('écrit « Dernière position inconnue » pour une alerte sans position, sans repère ni centrage', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITHOUT_POSITION]);

      expect(alertPart('a-2', 'alert-position')).toBe('Dernière position inconnue');
      expect(alertPart('a-2', 'alert-vehicle')).toBe('DEMO-ZG-03');
      expect(alertRow('a-2').getAttribute('aria-disabled')).toBe('true');
      expect(alertRow('a-2').getAttribute('aria-describedby')).toBeNull();
      expect(map.alerts).toEqual([]);

      alertRow('a-2').click();
      await settle();
      expect(map.centered).toEqual([]);
      expect(alertRow('a-2').getAttribute('aria-current')).toBeNull();
    });

    it('écrit l’heure inconnue d’une position sans horodatage, et les cas sans véhicule ni chauffeur', async () => {
      await load(
        [ON_RIDE],
        ['OPERATOR'],
        [
          silentAlert({
            id: 'a-3',
            status: 'ACKNOWLEDGED',
            vehicle: null,
            driver: null,
            positionRecordedAt: null,
          }),
        ],
      );

      expect(alertPart('a-3', 'alert-position')).toBe('Dernière position connue : heure inconnue');
      expect(alertPart('a-3', 'alert-vehicle')).toBe('Véhicule inconnu');
      expect(alertPart('a-3', 'alert-driver')).toBe('Aucun chauffeur indiqué');
      expect(alertPart('a-3', 'alert-status')).toBe('Prise en charge');
      expect(map.alerts[0].title).toBe(
        'Véhicule inconnu · tablette silencieuse · dernière position connue',
      );
    });

    it('rend les textes reçus en texte brut, jamais en HTML', async () => {
      const hostile = '<img src="x" data-injected="1">';
      await load(
        [ON_RIDE],
        ['OPERATOR'],
        [
          silentAlert({
            id: 'a-4',
            vehicle: { id: 'v-9', plateNumber: hostile, fleetNumber: '<b>9</b>' },
            driver: { id: 'd-9', firstName: hostile, lastName: '<script>x</script>' },
          }),
        ],
      );

      expect(panel().querySelector('[data-injected]')).toBeNull();
      expect(panel().querySelector('b, script')).toBeNull();
      expect(alertPart('a-4', 'alert-driver')).toBe(`${hostile} <script>x</script>`);
      expect(alertPart('a-4', 'alert-vehicle')).toContain(hostile);
    });

    it('affiche un état vide sobre quand aucune tablette n’est silencieuse', async () => {
      await load([ON_RIDE], ['OPERATOR'], []);

      expect(text(root.querySelector('[data-testid="silent-alerts-empty"]'))).toBe(
        'Aucune tablette silencieuse',
      );
      expect(panel().querySelector('[role="alert"]')).toBeNull();
      expect(map.alerts).toEqual([]);
      expect(await alertsAnnounced()).toBe('Aucune tablette silencieuse.');
    });

    it('fait disparaître une alerte résolue à la relecture suivante, et l’annonce', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITH_POSITION]);
      await alertsAnnounced();
      alertRow('a-1').click();
      await settle();

      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      expectAlerts().flush({ items: [], nextCursor: null });
      await settle();

      expect(alertRows()).toHaveLength(0);
      expect(text(root.querySelector('[data-testid="silent-alerts-empty"]'))).toBe(
        'Aucune tablette silencieuse',
      );
      expect(map.alerts).toEqual([]);
      expect(map.selectedAlertId).toBeNull();
      const said = await alertsAnnounced();
      expect(said).toBe('Tablettes silencieuses mises à jour : DEMO-ZG-02 : alerte close.');
      expect(said).not.toContain('Fatou');
    });

    it('n’affiche jamais une alerte RESOLVED, même renvoyée par le serveur', async () => {
      await load(
        [ON_RIDE],
        ['OPERATOR'],
        [WITH_POSITION, silentAlert({ id: 'a-5', status: 'RESOLVED' })],
      );

      expect(alertRows().map((item) => item.dataset['alert'])).toEqual(['a-1']);
      expect(map.alerts.map((item) => item.id)).toEqual(['a-1']);
    });

    it('annonce une nouvelle tablette silencieuse par son immatriculation, une seule fois', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], []);
      await alertsAnnounced();

      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      expectAlerts().flush({ items: [WITH_POSITION], nextCursor: null });
      await settle();

      expect(alertRows()).toHaveLength(1);
      expect(await alertsAnnounced()).toBe(
        'Tablettes silencieuses mises à jour : DEMO-ZG-02 : tablette silencieuse.',
      );

      // Relecture identique : la zone n'est pas touchée.
      const zoneElement = root.querySelector('[data-testid="silent-alerts-announce"]');
      const records: MutationRecord[] = [];
      const observer = new MutationObserver((batch) => records.push(...batch));
      observer.observe(zoneElement as Node, {
        childList: true,
        subtree: true,
        characterData: true,
      });
      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      expectAlerts().flush({ items: [WITH_POSITION], nextCursor: null });
      await settle();
      await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
      records.push(...observer.takeRecords());
      observer.disconnect();
      expect(records).toHaveLength(0);
    });

    it('relit les alertes au rythme des positions, en une seule requête, jamais une par alerte', async () => {
      await load(
        [ON_RIDE, AVAILABLE],
        ['OPERATOR'],
        [WITH_POSITION, WITHOUT_POSITION, silentAlert({ id: 'a-6' })],
      );

      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      const reread = http.match((r) => r.url.startsWith(ALERTS_URL));
      expect(reread).toHaveLength(1);
      expect(reread[0].request.url).toBe(ALERTS_URL);
      reread[0].flush({ items: [WITH_POSITION], nextCursor: null });
      await settle();
      expect(alertRows()).toHaveLength(1);

      // Relecture lente : pas de seconde requête tant que la première n'a pas répondu.
      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      const slow = expectAlerts();
      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      http.expectNone((r) => r.url === ALERTS_URL);
      slow.flush({ items: [WITH_POSITION], nextCursor: null });
      await settle();
    });

    it('garde la dernière liste connue quand une relecture échoue, et le signale une fois', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITH_POSITION]);
      await alertsAnnounced();

      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      expectAlerts().flush(null, { status: 0, statusText: 'Unknown Error' });
      await settle();

      expect(alertRows()).toHaveLength(1);
      expect(map.alerts).toHaveLength(1);
      expect(text(root.querySelector('[data-testid="silent-alerts-auto-failed"]'))).toBe(
        'La dernière relecture des alertes a échoué : la liste affichée peut ne plus être à jour.',
      );
      expect(panel().querySelector('[role="alert"]')).toBeNull();
      expect(await alertsAnnounced()).toBe(
        'La dernière relecture des alertes a échoué : la liste affichée peut ne plus être à jour.',
      );

      // Retour à la normale : avertissement retiré, annoncé une fois.
      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      expectAlerts().flush({ items: [WITH_POSITION], nextCursor: null });
      await settle();
      expect(root.querySelector('[data-testid="silent-alerts-auto-failed"]')).toBeNull();
      expect(await alertsAnnounced()).toBe(
        'Relecture des alertes rétablie : liste de nouveau à jour.',
      );
    });

    it('signale l’échec du premier chargement dans le panneau, sans toucher à la flotte', async () => {
      await render();
      expectZones().flush({ items: [], nextCursor: null });
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      expectAlerts().flush(null, { status: 0, statusText: 'Unknown Error' });
      await settle();

      const error = root.querySelector('[data-testid="silent-alerts-error"]');
      expect(error?.getAttribute('role')).toBe('alert');
      expect(text(error)).toContain('Les tablettes silencieuses n');
      expect(rows()).toHaveLength(2);

      const retry = Array.from(panel().querySelectorAll('button')).find(
        (item) => text(item) === 'Réessayer',
      );
      retry?.click();
      await settle();
      expectAlerts().flush({ items: [WITH_POSITION], nextCursor: null });
      await settle();
      expect(alertRows()).toHaveLength(1);
      expect(root.querySelector('[data-testid="silent-alerts-error"]')).toBeNull();
    });

    it('efface la liste sur un refus 401, propose de se reconnecter et ne relit plus les alertes', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITH_POSITION]);

      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      expectAlerts().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(alertRows()).toHaveLength(0);
      expect(map.alerts).toEqual([]);
      const reconnect = Array.from(panel().querySelectorAll('button')).find(
        (item) => text(item) === 'Se reconnecter',
      );
      reconnect?.click();
      expect(auth.login).toHaveBeenCalledOnce();

      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      http.expectNone((r) => r.url === ALERTS_URL);
    });

    it('ne relit pas les alertes tant que l’onglet est masqué', async () => {
      await load([ON_RIDE], ['OPERATOR'], [WITH_POSITION]);
      const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
      try {
        await tick();
        http.expectNone((r) => r.url === ALERTS_URL);
      } finally {
        visibility.mockRestore();
      }
    });

    it('rend chaque alerte utilisable au clavier : un vrai bouton par alerte', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITH_POSITION, WITHOUT_POSITION]);

      for (const item of alertRows()) {
        expect(item.tagName).toBe('BUTTON');
        expect(item.getAttribute('type')).toBe('button');
      }
      expect(panel().querySelector('h2')?.textContent?.trim()).toBe('Tablettes silencieuses');
      expect(panel().getAttribute('aria-labelledby')).toBe('silent-alerts-title');
      expect(text(panel())).not.toMatch(/liveFleet\./);
    });

    it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN'])(
      'montre le panneau au rôle %s',
      async (role) => {
        await load([ON_RIDE], [role], [WITH_POSITION]);
        expect(alertRows()).toHaveLength(1);
      },
    );

    describe('mises à jour poussées (/topic/alerts)', () => {
      /** Session ouverte : resynchronisation des véhicules et des alertes, puis direct. */
      async function goLiveWith(alerts: Alert[]) {
        realtime.open();
        await settle();
        expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
        expectAlerts().flush({ items: alerts, nextCursor: null });
        await settle();
        // Badge « Tablette silencieuse » relu si les véhicules en alerte ont changé.
        badgeRereads();
      }

      /** Relectures de la liste des véhicules lancées pour le badge, sans objet pour le test. */
      function badgeRereads() {
        for (const request of http.match((r) => r.url === POSITIONS_URL)) {
          request.flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
        }
      }

      it('dit « à jour en direct » sous le titre et ne relit plus les alertes au minuteur', async () => {
        await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITH_POSITION]);
        expect(visible(panel().querySelector('[data-testid="silent-alerts-summary"]'))).toBe(
          '1 alerte · liste lue à 10:42:05',
        );

        await goLiveWith([WITH_POSITION, WITHOUT_POSITION]);
        expect(visible(panel().querySelector('[data-testid="silent-alerts-summary"]'))).toBe(
          '2 alertes · à jour en direct',
        );

        await tick();
        http.expectNone((r) => r.url === ALERTS_URL);
      });

      it('affiche, met à jour et retire une alerte poussée, sans relecture, et l’annonce', async () => {
        await load([ON_RIDE, AVAILABLE], ['OPERATOR'], []);
        await goLiveWith([]);

        realtime.pushAlert(WITH_POSITION);
        await settle();
        expect(alertRows().map((item) => item.dataset['alert'])).toEqual(['a-1']);
        expect(alertPart('a-1', 'alert-status')).toBe('À traiter');
        expect(map.alerts.map((item) => item.id)).toEqual(['a-1']);
        expect(await alertsAnnounced()).toBe(
          'Tablettes silencieuses mises à jour : DEMO-ZG-02 : tablette silencieuse.',
        );
        badgeRereads();

        realtime.pushAlert(
          {
            ...WITH_POSITION,
            status: 'ACKNOWLEDGED',
            acknowledgedAt: '2026-11-05T10:42:00Z',
            acknowledgedBy: { userId: 'u-fm', role: 'FLEET_MANAGER', displayName: 'Nom' },
            acknowledgementComment: 'Chauffeur joint (démo)',
          },
          'ALERT_UPDATED',
        );
        await settle();
        expect(alertPart('a-1', 'alert-status')).toBe('Prise en charge');
        expect(
          visible(alertRow('a-1').closest('li')?.querySelector('[data-testid="alert-ack"]')),
        ).toBe('Prise en charge à 10:42:00 · Gestionnaire de flotte');
        expect(text(panel())).not.toContain('Nom');

        realtime.pushAlert({ ...WITH_POSITION, status: 'RESOLVED' }, 'ALERT_UPDATED');
        await settle();
        expect(alertRows()).toHaveLength(0);
        expect(map.alerts).toHaveLength(0);
        expect(await alertsAnnounced()).toBe(
          'Tablettes silencieuses mises à jour : DEMO-ZG-02 : alerte close.',
        );
        badgeRereads();
        http.expectNone((r) => r.url === ALERTS_URL);
      });

      it('réunit dans une annonce deux alertes poussées à moins de 100 ms (#263)', async () => {
        await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITH_POSITION]);
        await goLiveWith([WITH_POSITION]);

        realtime.pushAlert({ ...WITH_POSITION, status: 'RESOLVED' }, 'ALERT_UPDATED');
        realtime.pushAlert(WITHOUT_POSITION);
        realtime.pushAlert(WITHOUT_POSITION);
        await settle();

        expect(alertRows().map((item) => item.dataset['alert'])).toEqual(['a-2']);
        const said = await alertsAnnounced();
        expect(said).toBe(
          'Tablettes silencieuses mises à jour : DEMO-ZG-02 : alerte close ; DEMO-ZG-03 : tablette silencieuse.',
        );
        for (const hidden of ['Fatou', 'Moussa', 'DÉMO', '12.', '-16.', '+221']) {
          expect(said).not.toContain(hidden);
        }
        badgeRereads();
        http.expectNone((r) => r.url === ALERTS_URL);
      });

      it('ignore les autres types d’alerte de /topic/alerts', async () => {
        await load([ON_RIDE, AVAILABLE], ['OPERATOR'], []);
        await goLiveWith([]);

        for (const type of [
          'MAINTENANCE_DUE',
          'OFF_DUTY_MOVEMENT',
          'OFF_SCHEDULE_SHIFT',
        ] as const) {
          realtime.pushAlert(silentAlert({ id: `autre-${type}`, type }));
        }
        await settle();

        expect(alertRows()).toHaveLength(0);
        expect(root.querySelector('[data-testid="zone-alerts-list"]')).toBeNull();
        expect(text(panel().querySelector('[data-testid="silent-alerts-empty"]'))).toBe(
          'Aucune tablette silencieuse',
        );
      });

      it('relit les alertes toutes les 5 s pendant une coupure, puis les resynchronise à la reconnexion', async () => {
        await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [WITH_POSITION]);
        await goLiveWith([WITH_POSITION]);

        realtime.drop();
        await settle();
        await tick();
        expectAlerts().flush({ items: [WITH_POSITION, WITHOUT_POSITION], nextCursor: null });
        badgeRereads();
        await settle();
        expect(alertRows()).toHaveLength(2);
        expect(visible(panel().querySelector('[data-testid="silent-alerts-summary"]'))).toBe(
          '2 alertes · liste lue à 10:42:10',
        );

        // Alerte close pendant la coupure : la resynchronisation la retire.
        await goLiveWith([WITHOUT_POSITION]);
        expect(alertRows().map((item) => item.dataset['alert'])).toEqual(['a-2']);
      });
    });
  });

  describe('mises à jour poussées (/topic/fleet/positions)', () => {
    /** Point de test dans Ziguinchor (pas une position réelle). */
    const MOVED = { lat: 12.5702, lng: -16.2655 };

    /** Message `VEHICLE_POSITION` du véhicule `item`, point enregistré à `recordedAt`. */
    function positionOf(
      item: VehicleLiveStatus,
      recordedAt: string,
      changes: Partial<VehiclePositionData> = {},
    ): VehiclePositionData {
      return {
        vehicleId: item.vehicle.id,
        fleetNumber: item.vehicle.fleetNumber ?? null,
        driverId: item.driver?.id ?? null,
        shiftId: item.shiftId ?? null,
        availability: item.availability,
        currentRideId: item.currentRideId ?? null,
        position: {
          recordedAt,
          point: MOVED,
          source: 'TABLET',
          speedMetersPerSecond: 6.4,
          headingDegrees: 182,
          accuracyMeters: 8,
        },
        receivedAt: recordedAt,
        ...changes,
      };
    }

    async function push(data: VehiclePositionData) {
      realtime.pushPosition(data);
      await settle();
    }

    /** Abonnement ouvert : la page relit la flotte (resynchronisation), servie par `items`. */
    async function goLive(items: VehicleLiveStatus[] = [ON_RIDE, AVAILABLE, NO_POSITION]) {
      realtime.open();
      await settle();
      expectPositions().flush({ items, nextCursor: null });
      await settle();
    }

    function modeLine(): Element | null {
      return root.querySelector('[data-testid="live-fleet-mode"]');
    }

    async function modeAnnounced(): Promise<string> {
      await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
      await settle();
      const zoneElement = root.querySelector('[data-testid="live-fleet-mode-announce"]');
      expect(zoneElement?.getAttribute('role')).toBe('status');
      expect(zoneElement?.getAttribute('aria-live')).toBe('polite');
      return text(zoneElement);
    }

    function marker(vehicleId: string) {
      return map.markers.find((item) => item.id === vehicleId);
    }

    it('s’abonne à /topic/fleet/positions et /topic/alerts à l’ouverture et se désabonne à la sortie de la page', async () => {
      await load();
      // Le panneau des tablettes silencieuses suit /topic/alerts (`FleetAlertsStore`).
      expect([...realtime.watched].sort()).toEqual([FLEET_POSITIONS_TOPIC, ALERTS_TOPIC].sort());
      expect(realtime.listeners).toBe(2);

      fixture.destroy();

      expect(realtime.listeners).toBe(0);
    });

    it('ouvre l’abonnement à tous les rôles qui voient la page, administrateur compris', () => {
      expect(REALTIME_DESTINATION_ROLES[FLEET_POSITIONS_TOPIC]).toEqual(LIVE_FLEET_READ_ROLES);
      expect(LIVE_FLEET_READ_ROLES).toEqual(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN']);
    });

    it('dit le mode actif sous l’introduction et n’annonce que ses changements', async () => {
      await load();
      expect(text(root.querySelector('[data-testid="live-fleet-intro"]'))).toBe(
        'Position et état de chaque tricycle. Choisissez un véhicule pour centrer la carte sur lui.',
      );
      // Attente de la première connexion : badge neutre, relecture en attendant.
      expect(modeLine()?.getAttribute('data-mode')).toBe('pending');
      expect(modeLine()?.querySelector('.mode-badge')?.classList).toContain('mode-pending');
      expect(text(modeLine())).toBe(`Connexion au direct…`.replace(/\s+/g, ' '));

      // Premier mode établi : déjà dit par la ligne du mode, pas annoncé.
      await goLive();
      expect(modeLine()?.getAttribute('data-mode')).toBe('live');
      expect(modeLine()?.querySelector('.mode-badge')?.classList).toContain('mode-live');
      expect(text(modeLine())).toBe(
        `En direct Chaque nouvelle position, chaque tablette devenue silencieuse ou de nouveau active, chaque sortie de zone et chaque alerte de sécurité s'affichent dès leur réception. L'état des véhicules est aussi relu toutes les 30${NBSP}secondes.`.replace(
          /\s+/g,
          ' ',
        ),
      );
      expect(await modeAnnounced()).toBe('');

      realtime.drop();
      await settle();
      expect(modeLine()?.getAttribute('data-mode')).toBe('fallback');
      expect(modeLine()?.querySelector('.mode-badge')?.classList).toContain('mode-fallback');
      expect(text(modeLine())).toBe(
        `Relecture toutes les ${LIVE_FLEET_REFRESH_SECONDS}${NBSP}s Le direct est indisponible${NBSP}: les positions, l'état des véhicules, les tablettes silencieuses, les sorties de zone et les alertes de sécurité sont relus automatiquement.`.replace(
          /\s+/g,
          ' ',
        ),
      );
      expect(await modeAnnounced()).toBe(
        'Direct interrompu : la flotte, les tablettes silencieuses, les sorties de zone et les alertes de sécurité sont relues toutes les 5 secondes.',
      );

      await goLive();
      expect(await modeAnnounced()).toBe(
        "Direct rétabli : les positions, les tablettes silencieuses, les sorties de zone et les alertes de sécurité s'affichent dès leur réception.",
      );

      // Les positions reçues ne touchent pas à cette zone.
      await push(positionOf(ON_RIDE, '2026-11-05T10:42:03Z'));
      expect(await modeAnnounced()).toContain('Direct rétabli');
    });

    it.each([401, 403])(
      'après un refus %i, remplace la pastille et la phrase de relecture par « Relecture automatique suspendue » et n’annonce plus de relecture (#337)',
      async (status) => {
        await load();
        await goLive();
        realtime.drop();
        await settle();
        expect(text(modeLine()?.querySelector('.mode-badge'))).toBe(
          `Relecture toutes les 5${NBSP}s`.replace(/\s+/g, ' '),
        );
        await modeAnnounced();

        await tick();
        expectPositions().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();

        expect(modeLine()?.getAttribute('data-mode')).toBe('paused');
        expect(text(modeLine()?.querySelector('.mode-badge'))).toBe(
          'Relecture automatique suspendue',
        );
        expect(text(modeLine()?.querySelector('.mode-badge + span'))).toBe(
          "La flotte n'est plus relue automatiquement tant que l'accès à cette page est refusé.",
        );
        expect(text(modeLine())).not.toContain('toutes les');
        expect(text(modeLine())).not.toContain('Le direct est indisponible');
        expect(text(modeLine())).not.toContain('En direct');

        // Un retour du direct pendant le refus n'annonce pas de relecture qui n'a pas lieu.
        realtime.open();
        await settle();
        expect(await modeAnnounced()).not.toContain('Direct rétabli');
        expect(text(modeLine()?.querySelector('.mode-badge'))).toBe(
          'Relecture automatique suspendue',
        );
      },
    );

    it('déplace le repère et met à jour la ligne du véhicule, sans relecture ni annonce', async () => {
      await load();
      await goLive();
      const before = await announced();

      await push(positionOf(ON_RIDE, '2026-11-05T10:42:03Z'));

      expect(marker('v-1')).toMatchObject({
        position: [MOVED.lng, MOVED.lat],
        title: 'DEMO-ZG-01 · En course · position de 10:42:03',
      });
      expect(part('v-1', 'vehicle-position')).toBe(
        `Dernière position${NBSP}: 10:42:03 · il y a 2${NBSP}s`.replace(/\s+/g, ' '),
      );
      // Chauffeur et autres véhicules inchangés.
      expect(part('v-1', 'vehicle-driver')).toBe('Aliou Démo');
      expect(marker('v-2')?.position).toEqual([-16.2801, 12.5598]);
      http.expectNone((r) => r.url === POSITIONS_URL);
      expect(await announced()).toBe(before);
    });

    it('n’affiche jamais la vitesse, le cap, la précision ni les coordonnées reçues', async () => {
      await load();
      await goLive();

      await push(positionOf(ON_RIDE, '2026-11-05T10:42:03Z'));

      const shown = text(root);
      expect(shown).not.toContain('12.5702');
      expect(shown).not.toContain('-16.2655');
      expect(shown).not.toContain('6.4');
      expect(shown).not.toContain('182');
    });

    it('ignore un point plus ancien ou identique à celui affiché : le repère ne recule jamais', async () => {
      await load();
      await goLive();

      await push(positionOf(ON_RIDE, '2026-11-05T10:42:03Z'));
      // En retard : enregistré avant le point affiché.
      await push(
        positionOf(ON_RIDE, '2026-11-05T10:42:00Z', {
          position: { recordedAt: '2026-11-05T10:42:00Z', point: { lat: 12.56, lng: -16.28 } },
          availability: 'AVAILABLE',
        }),
      );
      // Identique au point affiché, autre message.
      await push(
        positionOf(ON_RIDE, '2026-11-05T10:42:03Z', {
          position: { recordedAt: '2026-11-05T10:42:03Z', point: { lat: 12.56, lng: -16.28 } },
        }),
      );
      // Plus ancien que la position lue par REST, jamais appliqué.
      await push(
        positionOf(AVAILABLE, '2026-11-05T10:39:00Z', {
          position: { recordedAt: '2026-11-05T10:39:00Z', point: { lat: 12.56, lng: -16.28 } },
        }),
      );

      expect(marker('v-1')?.position).toEqual([MOVED.lng, MOVED.lat]);
      expect(part('v-1', 'vehicle-state')).toBe('En course');
      expect(marker('v-2')?.position).toEqual([-16.2801, 12.5598]);
      http.expectNone((r) => r.url === POSITIONS_URL);
    });

    it('annonce un changement d’état porté par une position, sans nom de chauffeur', async () => {
      await load();
      await goLive();
      await announced();

      await push(
        positionOf(ON_RIDE, '2026-11-05T10:42:03Z', {
          availability: 'AVAILABLE',
          currentRideId: null,
        }),
      );

      expect(part('v-1', 'vehicle-state')).toBe('Disponible');
      expect(marker('v-1')?.state).toBe('AVAILABLE');
      const said = await announced();
      expect(said).toBe('Flotte mise à jour : DEMO-ZG-01 : disponible.');
      expect(said).not.toContain('Aliou');
    });

    it('relit toute la flotte pour un véhicule absent de la liste, puis l’affiche', async () => {
      await load([ON_RIDE, AVAILABLE]);
      await goLive([ON_RIDE, AVAILABLE]);
      const added = liveStatus({
        vehicle: { id: 'v-9', plateNumber: 'DEMO-ZG-09', fleetNumber: '09' },
        driver: { id: 'd-9', firstName: 'Binta', lastName: 'Démo' },
        lastPosition: {
          recordedAt: '2026-11-05T10:41:59Z',
          point: { lat: 12.5651, lng: -16.271 },
        },
      });

      await push(positionOf(added, '2026-11-05T10:42:03Z'));
      // Rien n'est affiché du message seul : ni immatriculation ni nom à montrer.
      expect(rows()).toHaveLength(2);

      // La réponse est plus ancienne que le message : le point poussé l'emporte.
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE, added], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(3);
      expect(part('v-9', 'vehicle-plate')).toBe('DEMO-ZG-09');
      expect(part('v-9', 'vehicle-driver')).toBe('Binta Démo');
      expect(marker('v-9')?.position).toEqual([MOVED.lng, MOVED.lat]);
      expect(await announced()).toBe('Flotte mise à jour : 3 véhicules suivis.');
      http.expectNone((r) => r.url === POSITIONS_URL);
    });

    it('relit la flotte au lieu d’attribuer la position à l’ancien chauffeur (nouveau service)', async () => {
      await load();
      await goLive();

      await push(
        positionOf(AVAILABLE, '2026-11-05T10:42:03Z', { driverId: 'd-7', shiftId: 's-7' }),
      );

      // Rien n'est appliqué sous le nom de l'ancien chauffeur.
      expect(part('v-2', 'vehicle-driver')).toBe('Fatou Démo');
      expect(marker('v-2')?.position).toEqual([-16.2801, 12.5598]);
      const reread = expectPositions();
      reread.flush({
        items: [
          ON_RIDE,
          {
            ...AVAILABLE,
            driver: { id: 'd-7', firstName: 'Moussa', lastName: 'Démo' },
            shiftId: 's-7',
            lastPosition: { recordedAt: '2026-11-05T10:42:03Z', point: MOVED },
          },
          NO_POSITION,
        ],
        nextCursor: null,
      });
      await settle();

      expect(part('v-2', 'vehicle-driver')).toBe('Moussa Démo');
      expect(marker('v-2')?.position).toEqual([MOVED.lng, MOVED.lat]);
    });

    it('n’affiche jamais une position marquée hors service ; le tricycle hors service reste grisé à sa dernière position de service', async () => {
      const offDuty = { ...AVAILABLE, availability: 'OFF_DUTY' as const, shiftId: null };
      await load([ON_RIDE, offDuty]);
      await goLive([ON_RIDE, offDuty]);
      expect(marker('v-2')).toMatchObject({ position: [-16.2801, 12.5598], dimmed: true });

      await push(positionOf(offDuty, '2026-11-05T10:42:03Z'));

      expect(marker('v-2')).toMatchObject({ position: [-16.2801, 12.5598], dimmed: true });
      // L'état du véhicule est relu par REST.
      expectPositions().flush({ items: [ON_RIDE, offDuty], nextCursor: null });
      await settle();
      expect(marker('v-2')).toMatchObject({ position: [-16.2801, 12.5598], dimmed: true });
      expect(part('v-2', 'vehicle-state')).toBe('Hors service');
    });

    it('ignore un message d’un autre type ou hors du contrat', async () => {
      await load();
      await goLive();

      await push(positionOf(ON_RIDE, '2026-11-05T10:42:03Z', {}));
      const shownAt = marker('v-1')?.title;
      realtime.pushPosition(positionOf(ON_RIDE, '2026-11-05T10:42:04Z'), 'DRIVER_POSITION');
      realtime.pushPosition({
        ...positionOf(ON_RIDE, '2026-11-05T10:42:04Z'),
        position: { recordedAt: '2026-11-05T10:42:04Z', point: { lat: 120, lng: 0 } },
      });
      realtime.pushPosition({
        ...positionOf(ON_RIDE, 'pas une date'),
        availability: 'PARTI',
      });
      await settle();

      expect(marker('v-1')?.title).toBe(shownAt);
      http.expectNone((r) => r.url === POSITIONS_URL);
    });

    it(`arrête la relecture toutes les ${LIVE_FLEET_REFRESH_SECONDS} s en direct, celle des alertes comprise, et contrôle l’état toutes les ${LIVE_FLEET_LIVE_CHECK_SECONDS} s`, async () => {
      await load();
      await goLive();
      // Resynchronisation des tablettes silencieuses à l'abonnement de /topic/alerts.
      expectAlerts().flush({ items: [], nextCursor: null });
      await settle();

      for (let elapsed = LIVE_FLEET_REFRESH_SECONDS; elapsed < LIVE_FLEET_LIVE_CHECK_SECONDS;) {
        await tick();
        elapsed += LIVE_FLEET_REFRESH_SECONDS;
        http.expectNone((r) => r.url === POSITIONS_URL);
        // Les tablettes silencieuses sont poussées par /topic/alerts : plus de relecture.
        http.expectNone((r) => r.url === ALERTS_URL);
      }

      // Relecture de contrôle : un service fermé passe hors service, sans position poussée.
      await tick();
      http.expectNone((r) => r.url === ALERTS_URL);
      expectPositions().flush({
        items: [ON_RIDE, { ...AVAILABLE, availability: 'OFF_DUTY', shiftId: null }, NO_POSITION],
        nextCursor: null,
      });
      await settle();
      expect(part('v-2', 'vehicle-state')).toBe('Hors service');
      expect(marker('v-2')?.dimmed).toBe(true);
    });

    it('relit les véhicules dès que la liste des tablettes silencieuses change, pour leur badge', async () => {
      await load();
      await goLive();
      expectAlerts().flush({ items: [], nextCursor: null });
      await settle();

      // Alerte poussée par /topic/alerts.
      realtime.pushAlert(silentAlert({ id: 'a-1', vehicle: AVAILABLE.vehicle }));
      await settle();

      expectPositions().flush({
        items: [ON_RIDE, { ...AVAILABLE, silent: true }, NO_POSITION],
        nextCursor: null,
      });
      await settle();
      expect(part('v-2', 'vehicle-silent')).toBe('Tablette silencieuse');
      expect(marker('v-2')?.dimmed).toBe(true);

      // Même véhicule, alerte prise en charge : pas de nouvelle relecture.
      realtime.pushAlert(
        silentAlert({
          id: 'a-1',
          vehicle: AVAILABLE.vehicle,
          status: 'ACKNOWLEDGED',
          acknowledgedAt: '2026-11-05T10:42:00Z',
          acknowledgedBy: { role: 'OPERATOR' },
        }),
        'ALERT_UPDATED',
      );
      await settle();
      http.expectNone((r) => r.url === POSITIONS_URL);

      // Alerte close (retour des positions) : le badge est relu.
      realtime.pushAlert(
        silentAlert({ id: 'a-1', vehicle: AVAILABLE.vehicle, status: 'RESOLVED' }),
        'ALERT_UPDATED',
      );
      await settle();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();
      expect(part('v-2', 'vehicle-silent')).toBe('');
    });

    it('reprend la relecture pendant une coupure, puis relit l’état à la reconnexion et revient au direct', async () => {
      await load();
      await goLive();

      realtime.drop();
      await settle();
      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();

      // Reconnexion : relecture aussitôt, sans attendre le minuteur, puis plus de relecture.
      realtime.open();
      await settle();
      const resync = expectPositions();
      expect(resync.request.params.get('limit')).toBe('100');
      resync.flush({
        items: [{ ...ON_RIDE, availability: 'AVAILABLE' }, AVAILABLE, NO_POSITION],
        nextCursor: null,
      });
      await settle();
      expect(part('v-1', 'vehicle-state')).toBe('Disponible');
      expect(modeLine()?.getAttribute('data-mode')).toBe('live');

      await tick();
      http.expectNone((r) => r.url === POSITIONS_URL);
    });

    it('passe en relecture quand le serveur refuse l’abonnement (ERROR), sans toucher au reste', async () => {
      await load();
      realtime.refuse(FLEET_POSITIONS_TOPIC);
      realtime.open();
      await settle();

      // Pas de resynchronisation : l'abonnement n'est pas ouvert.
      http.expectNone((r) => r.url === POSITIONS_URL);
      expect(modeLine()?.getAttribute('data-mode')).toBe('fallback');
      expect(text(modeLine())).toMatch(/^Relecture toutes les 5 s/);

      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(3);
    });

    it('garde un point poussé pendant la relecture de reconnexion si la réponse est plus ancienne', async () => {
      await load();
      realtime.open();
      await settle();
      const resync = expectPositions();

      // Reçu pendant la lecture, liste déjà affichée : appliqué aussitôt.
      await push(positionOf(ON_RIDE, '2026-11-05T10:42:03Z'));
      expect(marker('v-1')?.position).toEqual([MOVED.lng, MOVED.lat]);
      resync.flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();

      expect(marker('v-1')?.position).toEqual([MOVED.lng, MOVED.lat]);
      expect(part('v-1', 'vehicle-position')).toContain('10:42:03');

      // Relecture de contrôle encore plus ancienne : le repère ne recule pas.
      vi.advanceTimersByTime(LIVE_FLEET_LIVE_CHECK_SECONDS * 1000);
      await settle();
      http
        .match((r) => r.url === ALERTS_URL)
        .forEach((request) => request.flush({ items: [], nextCursor: null }));
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();
      expect(marker('v-1')?.position).toEqual([MOVED.lng, MOVED.lat]);
    });

    /** Relecture de contrôle lancée en direct, réponse retenue. */
    async function startLiveCheck(): Promise<TestRequest> {
      vi.advanceTimersByTime(LIVE_FLEET_LIVE_CHECK_SECONDS * 1000);
      await settle();
      http
        .match((r) => r.url === ALERTS_URL)
        .forEach((request) => request.flush({ items: [], nextCursor: null }));
      await settle();
      return expectPositions();
    }

    it('déplace le repère aussitôt pendant une relecture de contrôle lente, et la réponse plus ancienne ne le fait pas reculer (L1-TRK-01)', async () => {
      await load();
      await goLive();
      const check = await startLiveCheck();

      // Réponse REST retenue : la position poussée s'affiche sans attendre (critère des 10 s).
      await push(positionOf(ON_RIDE, '2026-11-05T10:42:30Z', { availability: 'AVAILABLE' }));
      expect(marker('v-1')).toMatchObject({
        position: [MOVED.lng, MOVED.lat],
        state: 'AVAILABLE',
        title: 'DEMO-ZG-01 · Disponible · position de 10:42:30',
      });
      expect(part('v-1', 'vehicle-position')).toContain('10:42:30');
      expect(await announced()).toBe('Flotte mise à jour : DEMO-ZG-01 : disponible.');
      // Jamais deux lectures à la fois.
      http.expectNone((r) => r.url === POSITIONS_URL);

      // Réponse partie avant le message, plus ancienne : le repère ne recule pas, rien de réannoncé.
      check.flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();
      expect(marker('v-1')).toMatchObject({ position: [MOVED.lng, MOVED.lat], state: 'AVAILABLE' });
      expect(part('v-1', 'vehicle-position')).toContain('10:42:30');
      expect(part('v-1', 'vehicle-state')).toBe('Disponible');
      expect(await announced()).toBe('Flotte mise à jour : DEMO-ZG-01 : disponible.');
      http.expectNone((r) => r.url === POSITIONS_URL);
    });

    it('relit après la relecture en cours, sans lecture en parallèle, pour un message qui demande une relecture', async () => {
      await load();
      await goLive();
      const check = await startLiveCheck();

      // Autre chauffeur pendant la relecture : rien d'appliqué, aucune deuxième requête.
      await push(
        positionOf(AVAILABLE, '2026-11-05T10:42:30Z', { driverId: 'd-7', shiftId: 's-7' }),
      );
      expect(part('v-2', 'vehicle-driver')).toBe('Fatou Démo');
      expect(marker('v-2')?.position).toEqual([-16.2801, 12.5598]);
      http.expectNone((r) => r.url === POSITIONS_URL);

      // Réponse partie avant le nouveau service : relecture aussitôt après.
      check.flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();
      expect(part('v-2', 'vehicle-driver')).toBe('Fatou Démo');
      expectPositions().flush({
        items: [
          ON_RIDE,
          {
            ...AVAILABLE,
            driver: { id: 'd-7', firstName: 'Moussa', lastName: 'Démo' },
            shiftId: 's-7',
            lastPosition: { recordedAt: '2026-11-05T10:42:30Z', point: MOVED },
          },
          NO_POSITION,
        ],
        nextCursor: null,
      });
      await settle();
      expect(part('v-2', 'vehicle-driver')).toBe('Moussa Démo');
      expect(marker('v-2')?.position).toEqual([MOVED.lng, MOVED.lat]);
      http.expectNone((r) => r.url === POSITIONS_URL);
    });

    it('attend la fin de la première lecture pour appliquer un message, sans liste à mettre à jour', async () => {
      await render();
      expectZones().flush({ items: [SERVICE_ZONE], nextCursor: null });
      expectAlerts().flush({ items: [], nextCursor: null });
      const first = expectPositions();

      await push(positionOf(ON_RIDE, '2026-11-05T10:42:03Z'));
      expect(rows()).toHaveLength(0);
      expect(map.markers).toHaveLength(0);

      // Réponse plus ancienne que le message : le point poussé s'applique à la liste lue.
      first.flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(3);
      expect(marker('v-1')?.position).toEqual([MOVED.lng, MOVED.lat]);
      expect(part('v-1', 'vehicle-position')).toContain('10:42:03');
      http.expectNone((r) => r.url === POSITIONS_URL);
    });

    it('réessaie au tour suivant une resynchronisation en échec, abonnement toujours ouvert', async () => {
      await load();
      realtime.open();
      await settle();
      expectPositions().flush(problem(503, 'SERVICE_UNAVAILABLE'), {
        status: 503,
        statusText: 'Service Unavailable',
      });
      await settle();
      expect(root.querySelector('[data-testid="live-fleet-auto-failed"]')).not.toBeNull();

      await tick();
      expectAlerts().flush({ items: [], nextCursor: null });
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE, NO_POSITION], nextCursor: null });
      await settle();
      expect(root.querySelector('[data-testid="live-fleet-auto-failed"]')).toBeNull();

      await tick();
      http.expectNone((r) => r.url === POSITIONS_URL);
    });

    describe('direct fermé à tout refus 401 ou 403 (#463)', () => {
      function refusal(status: number) {
        return [
          problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'),
          { status, statusText: status === 401 ? 'Unauthorized' : 'Forbidden' },
        ] as const;
      }

      function refusePositions(status: number): void {
        const [body, options] = refusal(status);
        expectPositions().flush(body, options);
      }

      /** Positions gardées par la page : dernier état connu et positions en attente. */
      function kept(): { known: number; received: number } {
        const page = fixture.componentInstance as unknown as {
          known: { size: number };
          received: Map<string, unknown>;
        };
        return { known: page.known.size, received: page.received.size };
      }

      function expectLiveClosed(): void {
        expect(positionListeners).toBe(0);
        expect(positionSessionListeners).toBe(0);
        expect(kept()).toEqual({ known: 0, received: 0 });
      }

      /** Rien ne revient à l'écran : ni position poussée, ni session rouverte, ni requête. */
      async function expectNothingComesBack(): Promise<void> {
        await push(positionOf(ON_RIDE, '2026-11-05T10:42:30Z'));
        await push(positionOf(AVAILABLE, '2026-11-05T10:42:31Z', { availability: 'OFF_DUTY' }));
        realtime.open();
        await settle();
        http.expectNone((r) => r.url === POSITIONS_URL);
        expect(rows()).toHaveLength(0);
        expect(map.markers).toEqual([]);
        expect(kept()).toEqual({ known: 0, received: 0 });
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
      }

      it.each([401, 403])('lecture initiale refusée (%i) : abonnement fermé', async (status) => {
        await render();
        expectZones().flush({ items: [], nextCursor: null });
        expect(positionListeners).toBe(1);
        expect(positionSessionListeners).toBe(1);
        refusePositions(status);
        await settle();

        expectLiveClosed();
        await expectNothingComesBack();
      });

      it.each([401, 403])(
        'relecture automatique refusée (%i) : abonnement fermé',
        async (status) => {
          await load();
          expect(positionListeners).toBe(1);
          await tick();
          refusePositions(status);
          await settle();

          expectLiveClosed();
          await expectNothingComesBack();
        },
      );

      it.each([401, 403])('resynchronisation refusée (%i) : abonnement fermé', async (status) => {
        await load();
        await goLive();
        await push(positionOf(ON_RIDE, '2026-11-05T10:42:03Z'));
        realtime.open();
        await settle();
        refusePositions(status);
        await settle();

        expectLiveClosed();
        await expectNothingComesBack();
      });

      it.each([401, 403])(
        'resynchronisation lancée par un message OFF_DUTY refusée (%i) : abonnement fermé',
        async (status) => {
          await load();
          await goLive();
          await push(positionOf(AVAILABLE, '2026-11-05T10:42:06Z', { availability: 'OFF_DUTY' }));
          refusePositions(status);
          await settle();

          expectLiveClosed();
          await expectNothingComesBack();
        },
      );

      it.each([401, 403])(
        'lecture complète réussie après un refus %i : abonnement rouvert une seule fois',
        async (status) => {
          await load();
          await goLive();
          realtime.open();
          await settle();
          refusePositions(status);
          await settle();
          expectLiveClosed();

          const page = fixture.componentInstance as unknown as { load(): void };
          page.load();
          await settle();
          expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
          await settle();
          expect(positionListeners).toBe(1);
          expect(positionSessionListeners).toBe(1);
          expect(rows()).toHaveLength(2);

          // Une lecture réussie de plus ne double pas l'abonnement.
          page.load();
          await settle();
          expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
          await settle();
          expect(positionListeners).toBe(1);
          expect(positionSessionListeners).toBe(1);

          // Le direct fonctionne de nouveau.
          await push(positionOf(ON_RIDE, '2026-11-05T10:42:40Z'));
          expect(marker('v-1')?.position).toEqual([MOVED.lng, MOVED.lat]);
        },
      );

      it('relecture refusée : aucun abonnement rouvert par le minuteur', async () => {
        await load();
        await tick();
        refusePositions(403);
        await settle();
        expectLiveClosed();
        expect(rows()).toHaveLength(0);
      });

      it.each([500, 0])('erreur %i sans refus : liste et abonnement conservés', async (status) => {
        await load();
        await goLive();
        await push(positionOf(AVAILABLE, '2026-11-05T10:42:03Z'));
        realtime.drop();
        await settle();
        await tick();
        expectPositions().flush(null, { status, statusText: 'Erreur' });
        await settle();

        expect(rows()).toHaveLength(3);
        expect(positionListeners).toBe(1);
        expect(positionSessionListeners).toBe(1);
        expect(kept().known).toBe(1);
        await push(positionOf(ON_RIDE, '2026-11-05T10:42:40Z'));
        expect(marker('v-1')?.position).toEqual([MOVED.lng, MOVED.lat]);
      });

      it('première lecture en erreur 500 : abonnement conservé', async () => {
        await render();
        expectZones().flush({ items: [], nextCursor: null });
        expectPositions().flush(null, { status: 500, statusText: 'Erreur' });
        await settle();

        expect(positionListeners).toBe(1);
        expect(positionSessionListeners).toBe(1);
      });
    });
  });

  describe('sorties de zone', () => {
    const EXIT = outOfZoneAlert({ id: 'z-1' });
    const EXIT_WITHOUT_POSITION = outOfZoneAlert({
      id: 'z-2',
      vehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: null },
      position: null,
      positionRecordedAt: null,
    });

    function zonePanel(): Element {
      const found = root.querySelector('[data-testid="zone-alerts"]');
      if (!found) {
        throw new Error('Panneau des sorties de zone introuvable');
      }
      return found;
    }

    function zoneRows(): HTMLButtonElement[] {
      return Array.from(zonePanel().querySelectorAll<HTMLButtonElement>('button[data-alert]'));
    }

    it('affiche le panneau « Sorties de zone » avec les sorties ouvertes, une seule lecture des alertes', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [EXIT]);

      expect(text(zonePanel().querySelector('h2'))).toBe('Sorties de zone');
      expect(zoneRows().map((item) => item.dataset['alert'])).toEqual(['z-1']);
      expect(visible(zonePanel().querySelector('[data-testid="alert-exit"]'))).toContain(
        'Sortie de la zone de service à 10:37:30',
      );
      // Le panneau des tablettes silencieuses ne montre pas la sortie de zone.
      expect(
        root.querySelector('[data-testid="silent-alerts-list"] [data-alert="z-1"]'),
      ).toBeNull();
      expect(text(root.querySelector('[data-testid="silent-alerts-empty"]'))).toBe(
        'Aucune tablette silencieuse',
      );
    });

    it('affiche un état vide sobre sans sortie de zone', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], []);

      expect(text(zonePanel().querySelector('[data-testid="zone-alerts-empty"]'))).toBe(
        'Aucune sortie de zone en cours',
      );
    });

    it('dessine le premier point hors zone sur la carte, distinct des autres alertes, sans coordonnée en texte', async () => {
      await load(
        [ON_RIDE, AVAILABLE],
        ['OPERATOR'],
        [EXIT, EXIT_WITHOUT_POSITION, silentAlert({ id: 'a-1' })],
      );

      expect(map.alerts.map((marker) => [marker.id, marker.kind])).toEqual([
        ['z-1', 'zone'],
        ['a-1', undefined],
      ]);
      expect(map.alerts[0]).toEqual({
        id: 'z-1',
        kind: 'zone',
        position: [-16.2005, 12.5712],
        label: 'Sortie de zone',
        title: 'DEMO-ZG-02 · sortie de zone · premier point hors zone relevé à 10:37:30',
      });
      expect(text(zonePanel())).not.toMatch(/12[.,]57|-?16[.,]20/);
      expect(visible(root.querySelector('[data-testid="live-fleet-legend"]'))).toContain(
        'Cercle plein jaune foncé : premier point hors zone d’une sortie de zone'.replace('’', "'"),
      );
    });

    it('une sortie prise en charge lue au chargement n’est ni dans le panneau ni sur la carte', async () => {
      await load(
        [ON_RIDE, AVAILABLE],
        ['OPERATOR'],
        [EXIT, outOfZoneAlert({ id: 'z-3', status: 'ACKNOWLEDGED' })],
      );

      expect(zoneRows().map((item) => item.dataset['alert'])).toEqual(['z-1']);
      expect(map.alerts.map((marker) => marker.id)).toEqual(['z-1']);
    });

    it('ALERT_UPDATED vers ACKNOWLEDGED retire la ligne et le marqueur, et l’annonce', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [EXIT]);
      realtime.open();
      await settle();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      expectAlerts().flush({ items: [EXIT], nextCursor: null });
      await settle();
      for (const request of http.match((r) => r.url === POSITIONS_URL)) {
        request.flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      }
      expect(map.alerts.map((marker) => marker.id)).toEqual(['z-1']);

      realtime.pushAlert({ ...EXIT, status: 'ACKNOWLEDGED' }, 'ALERT_UPDATED');
      await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
      await settle();

      expect(zoneRows()).toHaveLength(0);
      expect(map.alerts).toEqual([]);
      const said = text(zonePanel().querySelector('[data-testid="zone-alerts-announce"]'));
      expect(said).toBe(
        'Sorties de zone mises à jour : DEMO-ZG-02 : sortie de zone prise en charge.',
      );
    });

    it('« localiser » centre la carte sur le premier point hors zone et met la ligne en avant', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [EXIT]);

      zoneRows()[0].click();
      await settle();

      expect(map.centered.at(-1)).toEqual([-16.2005, 12.5712]);
      expect(map.selectedAlertId).toBe('z-1');
      expect(zoneRows()[0].getAttribute('aria-current')).toBe('true');
    });

    it('propose la prise en charge aux opérateurs', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [EXIT]);
      expect(zonePanel().querySelectorAll('[data-testid="alert-ack-open"]')).toHaveLength(1);
    });

    it('ne propose pas la prise en charge au support, qui voit pourtant la sortie de zone', async () => {
      await load([ON_RIDE, AVAILABLE], ['SUPPORT'], [EXIT]);

      expect(zoneRows()).toHaveLength(1);
      expect(zonePanel().querySelectorAll('[data-testid="alert-ack-open"]')).toHaveLength(0);
    });

    it('refus 403 de la lecture : le panneau le dit sans coordonnée ni liste', async () => {
      await render(['OPERATOR']);
      expectZones().flush({ items: [], nextCursor: null });
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      expectAlerts().flush(problem(403, 'ACCESS_DENIED'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(zonePanel().querySelector('[data-testid="zone-alerts-error"]'))).toBe(
        "Les sorties de zone n'ont pas pu être lues.",
      );
      expect(zoneRows()).toHaveLength(0);
      expect(map.alerts).toEqual([]);
    });

    it('refus 401 de la lecture : le panneau est vidé, sans nouvelle lecture', async () => {
      await render(['OPERATOR']);
      expectZones().flush({ items: [], nextCursor: null });
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      expectAlerts().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(zonePanel().querySelector('[data-testid="zone-alerts-error"]')).not.toBeNull();
      expect(zoneRows()).toHaveLength(0);
      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      http.expectNone((r) => r.url === ALERTS_URL);
    });

    it('relit les alertes en repli, une seule requête pour les quatre types, et retire une sortie close', async () => {
      await load([ON_RIDE, AVAILABLE], ['OPERATOR'], [EXIT]);

      await tick();
      expectPositions().flush({ items: [ON_RIDE, AVAILABLE], nextCursor: null });
      const reread = expectAlerts();
      expect(reread.request.params.getAll('type')).toEqual([
        'TABLET_SILENT',
        'SAFETY',
        'OUT_OF_ZONE',
        'HELD_SAFETY_ALERT',
      ]);
      reread.flush({ items: [], nextCursor: null });
      await settle();

      expect(zoneRows()).toHaveLength(0);
      expect(map.alerts).toEqual([]);
    });
  });

  describe('demandes sans chauffeur (résumé)', () => {
    const SUMMARY = '[data-testid="unassigned-summary"]';

    it('l’opérateur voit le résumé, lu par l’API des demandes sans chauffeur, en tête de la colonne de droite', async () => {
      await render(['OPERATOR']);
      expectZones().flush({ items: [SERVICE_ZONE], nextCursor: null });
      expectPositions().flush({ items: [ON_RIDE], nextCursor: null });
      expectAlerts().flush({ items: [], nextCursor: null });
      const queue = http.expectOne((r) => r.method === 'GET' && r.url === UNASSIGNED_URL);
      expect(queue.request.params.get('limit')).toBe('20');
      queue.flush({
        items: [{ id: 'r-1', status: 'DISPATCH_OPERATEUR', createdAt: '2026-11-05T10:12:05Z' }],
        nextCursor: null,
      });
      await settle();

      const summary = root.querySelector(SUMMARY);
      expect(summary).not.toBeNull();
      expect(text(summary?.querySelector('h2'))).toBe('Demandes sans chauffeur');
      expect(text(summary?.querySelector('[data-testid="unassigned-summary-count"]'))).toBe(
        '1 demande en attente',
      );
      expect(root.querySelector('.side')?.firstElementChild?.tagName.toLowerCase()).toBe(
        'fj-unassigned-summary',
      );
    });

    it.each<BackofficeRole>(['FLEET_MANAGER', 'SUPPORT', 'ADMIN'])(
      'le rôle %s ne voit pas le résumé et n’appelle pas l’API des demandes',
      async (role) => {
        await load([ON_RIDE], [role]);
        expect(root.querySelector(SUMMARY)).toBeNull();
        http.expectNone((r) => r.url === UNASSIGNED_URL);
        vi.advanceTimersByTime(UNASSIGNED_REFRESH_SECONDS * 1000);
        await settle();
        // Relectures de la flotte déjà dues : sans objet ici.
        http.match((r) => r.url === POSITIONS_URL || r.url === ZONES_URL);
        http.expectNone((r) => r.url === UNASSIGNED_URL);
      },
    );
  });

  describe('actions gardées sur un téléphone (rôle)', () => {
    const PANEL = 'fj-held-actions';

    it('montre le panneau au gestionnaire de flotte, en tête de la colonne de droite', async () => {
      await load([ON_RIDE], ['FLEET_MANAGER']);
      expect(root.querySelector('.side')?.firstElementChild?.tagName.toLowerCase()).toBe(PANEL);
      expect(realtime.watched).toContain('/topic/alerts/driver-activity');
    });

    it('se désabonne et vide la liste quand le rôle est retiré en cours de session', async () => {
      await render(['FLEET_MANAGER']);
      expectZones().flush({ items: [SERVICE_ZONE], nextCursor: null });
      expectPositions().flush({ items: [ON_RIDE], nextCursor: null });
      expectAlerts().flush({ items: [], nextCursor: null });
      http.expectOne((r) => r.url === ALERTS_URL).flush({ items: [heldAlert()], nextCursor: null });
      await settle();
      const store = fixture.debugElement.injector.get(HeldActionsStore);
      expect(root.querySelectorAll('fj-held-actions li[data-alert]')).toHaveLength(1);
      const listeners = realtime.listeners;
      const sessionListeners = realtime.sessionListeners;

      auth.signIn(['OPERATOR']);
      await settle();
      http
        .match((r) => r.url === UNASSIGNED_URL)
        .forEach((r) => r.flush({ items: [], nextCursor: null }));

      expect(root.querySelector(PANEL)).toBeNull();
      expect(store.state().items).toEqual([]);
      expect(realtime.listeners).toBe(listeners - 1);
      expect(realtime.sessionListeners).toBe(sessionListeners - 1);
    });

    it.each(BACKOFFICE_ROLES.filter((role) => role !== 'FLEET_MANAGER'))(
      'ni panneau, ni lecture, ni abonnement pour le rôle %s',
      async (role) => {
        await load([ON_RIDE], [role]);
        expect(root.querySelector(PANEL)).toBeNull();
        expect(realtime.watched).not.toContain('/topic/alerts/driver-activity');
        http.expectNone((r) => !!r.params.getAll('type')?.includes('HELD_DRIVER_ACTIONS'));
      },
    );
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
