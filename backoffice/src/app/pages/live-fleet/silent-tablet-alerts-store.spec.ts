import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { Injector } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { FakeRealtimeService, provideFakeRealtime } from '../../../testing/fake-realtime';
import { problem } from '../../../testing/fleet-fixtures';
import { silentAlert } from '../../../testing/tracking-fixtures';
import { Alert } from '../../api/alert.models';
import { provideI18n } from '../../i18n/i18n';
import { ALERTS_TOPIC } from '../../realtime/realtime.service';
import { SilentTabletAlertsStore } from './silent-tablet-alerts-store';

const ALERTS_URL = '/api/v1/alerts';

const OPEN = silentAlert({ id: 'a-1', createdAt: '2026-11-05T10:38:12Z' });
const ACKNOWLEDGED = silentAlert({
  id: 'a-1',
  createdAt: '2026-11-05T10:38:12Z',
  status: 'ACKNOWLEDGED',
  acknowledgedAt: '2026-11-05T10:41:00Z',
  acknowledgedBy: { userId: 'u-fm', role: 'FLEET_MANAGER', displayName: 'Nom à ne pas garder' },
  acknowledgementComment: 'Chauffeur joint (démo)',
});
const RESOLVED = silentAlert({ id: 'a-1', createdAt: '2026-11-05T10:38:12Z', status: 'RESOLVED' });
const OTHER = silentAlert({
  id: 'a-2',
  vehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: null },
  createdAt: '2026-11-05T10:40:00Z',
});

describe('SilentTabletAlertsStore : /topic/alerts', () => {
  let http: HttpTestingController;
  let realtime: FakeRealtimeService;
  let store: SilentTabletAlertsStore;
  let injector: Injector;

  beforeEach(() => {
    realtime = new FakeRealtimeService();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideI18n(),
        provideFakeRealtime(realtime),
        SilentTabletAlertsStore,
      ],
    });
    http = TestBed.inject(HttpTestingController);
    injector = TestBed.inject(Injector);
    store = injector.get(SilentTabletAlertsStore);
  });

  afterEach(() => http.verify());

  function expectList(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === ALERTS_URL);
  }

  function ids(): string[] {
    return store.state().items.map((alert) => alert.id);
  }

  function shown(alertId: string): Alert | undefined {
    return store.state().items.find((alert) => alert.id === alertId);
  }

  /** Chargement de l'écran, puis session ouverte et resynchronisée. */
  function loadLive(initial: Alert[], resync: Alert[] = initial) {
    store.load();
    expectList().flush({ items: initial, nextCursor: null });
    realtime.open();
    expectList().flush({ items: resync, nextCursor: null });
  }

  it('s’abonne à /topic/alerts à sa création', () => {
    expect(realtime.watched).toEqual([ALERTS_TOPIC]);
    expect(realtime.listeners).toBe(1);
  });

  it('ALERT_RAISED : une nouvelle alerte apparaît à sa place, sans relecture', () => {
    loadLive([OTHER]);

    realtime.pushAlert(OPEN);

    expect(ids()).toEqual(['a-2', 'a-1']);
    expect(shown('a-1')?.status).toBe('OPEN');
    http.expectNone((r) => r.url === ALERTS_URL);
  });

  it('ALERT_UPDATED : une alerte prise en charge prend son auteur (rôle) et son heure, sans relecture', () => {
    loadLive([OPEN]);

    realtime.pushAlert(ACKNOWLEDGED, 'ALERT_UPDATED');

    expect(shown('a-1')).toMatchObject({
      status: 'ACKNOWLEDGED',
      acknowledgedAt: '2026-11-05T10:41:00Z',
      acknowledgedBy: { role: 'FLEET_MANAGER' },
      acknowledgementComment: 'Chauffeur joint (démo)',
    });
    // Minimisation : ni identifiant ni nom de l'auteur.
    expect(shown('a-1')?.acknowledgedBy).toEqual({ role: 'FLEET_MANAGER' });
    http.expectNone((r) => r.url === ALERTS_URL);
  });

  it('RESOLVED : l’alerte close disparaît', () => {
    loadLive([OPEN, OTHER]);

    realtime.pushAlert(RESOLVED, 'ALERT_UPDATED');

    expect(ids()).toEqual(['a-2']);
  });

  it('ignore un message plus ancien que l’état appliqué', () => {
    loadLive([OPEN]);
    realtime.pushAlert(ACKNOWLEDGED, 'ALERT_UPDATED');

    // ALERT_RAISED en retard : l'alerte reste prise en charge.
    realtime.pushAlert(OPEN);
    expect(shown('a-1')?.status).toBe('ACKNOWLEDGED');

    realtime.pushAlert(RESOLVED, 'ALERT_UPDATED');
    // Message plus ancien qu'une fermeture : l'alerte ne réapparaît pas.
    realtime.pushAlert(ACKNOWLEDGED, 'ALERT_UPDATED');
    expect(ids()).toEqual([]);
  });

  it.each([
    'OUT_OF_ZONE',
    'SAFETY',
    'MAINTENANCE_DUE',
    'DRIVER_LICENSE_EXPIRING',
    'OFF_DUTY_MOVEMENT',
    'OFF_SCHEDULE_SHIFT',
  ] as const)('ignore une alerte %s sans erreur, sans rien en retenir', (type) => {
    loadLive([]);

    // ALERT_RAISED complet : chauffeur et position (fictifs) compris.
    realtime.pushAlert(silentAlert({ id: `autre-${type}`, type }));
    // Pas retenue non plus pour une relecture : la réponse REST vide reste vide.
    store.refresh(true);
    expectList().flush({ items: [], nextCursor: null });
    realtime.push(
      {
        type: 'ALERT_RAISED',
        messageId: `vide-${type}`,
        sentAt: '2026-11-05T10:42:00Z',
        data: {},
      },
      ALERTS_TOPIC,
    );

    expect(ids()).toEqual([]);
    expect(store.state().kind).toBe('loaded');
  });

  it('ne garde que les champs affichés : ni passager, ni course, ni identifiant de l’auteur', () => {
    loadLive([]);

    realtime.pushAlert({
      ...ACKNOWLEDGED,
      passenger: { id: 'p-1', phoneNumber: '+221770000000' },
    } as unknown as Alert);

    const kept = JSON.stringify(store.state().items);
    expect(kept).not.toContain('+221');
    expect(kept).not.toContain('u-fm');
    expect(kept).not.toContain('Nom à ne pas garder');
    expect(shown('a-1')).not.toHaveProperty('shiftId');
    expect(shown('a-1')).not.toHaveProperty('rideId');
  });

  it('en direct, le minuteur ne relit rien ; en coupure, il relit la liste (repli)', () => {
    loadLive([OPEN]);
    expect(store.live()).toBe(true);

    store.poll();
    http.expectNone((r) => r.url === ALERTS_URL);

    realtime.drop();
    expect(store.live()).toBe(false);
    store.poll();
    expectList().flush({ items: [OPEN, OTHER], nextCursor: null });
    expect(ids()).toEqual(['a-1', 'a-2']);
  });

  it('se resynchronise par REST à la reconnexion et retire une alerte close pendant la coupure', () => {
    loadLive([OPEN, OTHER]);
    realtime.drop();

    realtime.open();
    expectList().flush({ items: [OTHER], nextCursor: null });

    expect(ids()).toEqual(['a-2']);
  });

  it('applique aussitôt un message reçu pendant la resynchronisation, que la réponse plus ancienne ne fait pas reculer', () => {
    loadLive([OPEN]);
    realtime.drop();
    realtime.open();
    const resync = expectList();

    realtime.pushAlert(ACKNOWLEDGED, 'ALERT_UPDATED');
    expect(shown('a-1')?.status).toBe('ACKNOWLEDGED');
    realtime.pushAlert(OTHER);

    // Réponse construite avant ces deux messages.
    resync.flush({ items: [OPEN], nextCursor: null });
    expect(shown('a-1')?.status).toBe('ACKNOWLEDGED');
    expect(ids()).toEqual(['a-2', 'a-1']);
  });

  it('applique à la réponse du chargement un message reçu avant toute liste affichée', () => {
    store.load();
    const first = expectList();
    realtime.pushAlert(OPEN);
    expect(store.state().kind).toBe('loading');

    first.flush({ items: [], nextCursor: null });

    expect(ids()).toEqual(['a-1']);
  });

  it('relit après le chargement une session ouverte pendant celui-ci', () => {
    store.load();
    const first = expectList();
    realtime.open();
    http.expectNone((r) => r.url === ALERTS_URL && r !== first.request);

    first.flush({ items: [OPEN], nextCursor: null });
    expectList().flush({ items: [OPEN, OTHER], nextCursor: null });

    expect(ids()).toEqual(['a-1', 'a-2']);
  });

  it('réessaie au minuteur une resynchronisation en échec, même en direct, jusqu’à une réussite', () => {
    loadLive([OPEN], [OPEN]);
    realtime.open();
    expectList().flush(problem(503, 'SERVICE_UNAVAILABLE'), {
      status: 503,
      statusText: 'Service Unavailable',
    });
    expect(store.autoFailed()).toBe(true);

    store.poll();
    expectList().flush({ items: [OTHER], nextCursor: null });
    expect(ids()).toEqual(['a-2']);

    store.poll();
    http.expectNone((r) => r.url === ALERTS_URL);
  });

  it('n’applique plus rien après un refus d’accès', () => {
    store.load();
    expectList().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });

    realtime.pushAlert(OPEN);
    realtime.open();

    expect(store.state().kind).toBe('error');
    expect(ids()).toEqual([]);
    http.expectNone((r) => r.url === ALERTS_URL);
  });

  it('ne fait pas reculer une alerte close par la réponse d’une prise en charge', () => {
    loadLive([OPEN]);
    realtime.pushAlert(RESOLVED, 'ALERT_UPDATED');

    store.replace(ACKNOWLEDGED);

    expect(ids()).toEqual([]);
  });

  it('se désabonne et oublie tout à sa destruction', () => {
    loadLive([OPEN]);
    TestBed.resetTestingModule();
    expect(realtime.listeners).toBe(0);
  });
});
