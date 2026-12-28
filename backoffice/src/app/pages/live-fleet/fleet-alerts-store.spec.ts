import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { Injector } from '@angular/core';
import { Observable } from 'rxjs';
import { TestBed } from '@angular/core/testing';

import { FakeRealtimeService, provideFakeRealtime } from '../../../testing/fake-realtime';
import { problem } from '../../../testing/fleet-fixtures';
import { outOfZoneAlert, safetyAlert, silentAlert } from '../../../testing/tracking-fixtures';
import { Alert } from '../../api/alert.models';
import { provideI18n } from '../../i18n/i18n';
import { ALERTS_TOPIC } from '../../realtime/realtime.service';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { FleetAlertsStore } from './fleet-alerts-store';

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

describe('FleetAlertsStore : /topic/alerts', () => {
  let http: HttpTestingController;
  let realtime: FakeRealtimeService;
  let store: FleetAlertsStore;
  let injector: Injector;
  /** Écouteurs encore actifs sur le suivi des sessions de `/topic/alerts`. */
  let sessionListeners = 0;

  beforeEach(() => {
    realtime = new FakeRealtimeService();
    sessionListeners = 0;
    const connectedTo = realtime.connectedTo.bind(realtime);
    realtime.connectedTo = (destination) =>
      new Observable<void>((subscriber) => {
        sessionListeners += 1;
        const subscription = connectedTo(destination).subscribe(subscriber);
        return () => {
          sessionListeners -= 1;
          subscription.unsubscribe();
        };
      });
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideI18n(),
        provideFakeRealtime(realtime),
        FleetAlertsStore,
      ],
    });
    http = TestBed.inject(HttpTestingController);
    injector = TestBed.inject(Injector);
    store = injector.get(FleetAlertsStore);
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
    expect(sessionListeners).toBe(1);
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

  describe('direct fermé à tout refus 401 ou 403 (#465)', () => {
    const SAFETY = safetyAlert({ id: 's-1', createdAt: '2026-11-05T10:39:00Z' });

    function refuse(status: number): void {
      expectList().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
        status,
        statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
      });
    }

    /** Alertes reçues gardées par le magasin (identifiants et rangs de `AlertFeed`). */
    function remembered(): number {
      return (store as unknown as { feed: { ranks: Map<string, number> } }).feed.ranks.size;
    }

    function expectLiveClosed(): void {
      expect(realtime.listeners).toBe(0);
      expect(sessionListeners).toBe(0);
      expect(remembered()).toBe(0);
    }

    /** Rien ne revient : ni alerte poussée, ni session rouverte, ni requête. */
    function expectNothingComesBack(): void {
      realtime.pushAlert(OPEN);
      realtime.pushAlert(SAFETY);
      realtime.open();
      expect(store.state().kind).toBe('error');
      expect(ids()).toEqual([]);
      expect(remembered()).toBe(0);
      http.expectNone((r) => r.url === ALERTS_URL);
    }

    it.each([401, 403])('lecture initiale refusée (%i) : abonnement fermé', (status) => {
      store.load();
      realtime.pushAlert(OPEN);
      expect(remembered()).toBe(1);
      refuse(status);

      expectLiveClosed();
      expectNothingComesBack();
    });

    it.each([401, 403])('relecture automatique refusée (%i) : abonnement fermé', (status) => {
      store.load();
      expectList().flush({ items: [OPEN], nextCursor: null });
      realtime.pushAlert(OTHER);
      expect(remembered()).toBeGreaterThan(0);
      store.refresh();
      refuse(status);

      expectLiveClosed();
      expectNothingComesBack();
    });

    it.each([401, 403])('resynchronisation refusée (%i) : abonnement fermé', (status) => {
      store.load();
      expectList().flush({ items: [OPEN], nextCursor: null });
      realtime.open();
      refuse(status);

      expectLiveClosed();
      expectNothingComesBack();
    });

    it.each([401, 403])(
      'lecture complète réussie après un refus %i : abonnement rouvert une seule fois',
      (status) => {
        loadLive([OPEN]);
        store.refresh();
        refuse(status);
        expectLiveClosed();

        store.load();
        expectList().flush({ items: [OPEN], nextCursor: null });
        expect(realtime.listeners).toBe(1);
        expect(sessionListeners).toBe(1);
        expect(ids()).toEqual(['a-1']);

        // Une lecture réussie de plus ne double pas l'abonnement.
        store.load();
        expectList().flush({ items: [OPEN], nextCursor: null });
        expect(realtime.listeners).toBe(1);
        expect(sessionListeners).toBe(1);

        // Le direct fonctionne de nouveau.
        realtime.pushAlert(OTHER);
        expect(ids()).toEqual(['a-2', 'a-1']);
      },
    );

    it.each([500, 0])('erreur %i sans refus : liste et abonnement conservés', (status) => {
      loadLive([OPEN]);
      store.refresh();
      expectList().flush(null, { status, statusText: 'Erreur' });

      expect(ids()).toEqual(['a-1']);
      expect(realtime.listeners).toBe(1);
      expect(sessionListeners).toBe(1);
      expect(remembered()).toBeGreaterThan(0);
      realtime.pushAlert(OTHER);
      expect(ids()).toEqual(['a-2', 'a-1']);
    });

    it('première lecture en erreur 500 : abonnement conservé', () => {
      store.load();
      expectList().flush(null, { status: 500, statusText: 'Erreur' });

      expect(store.state().kind).toBe('error');
      expect(realtime.listeners).toBe(1);
      expect(sessionListeners).toBe(1);
    });
  });

  describe('sorties de zone (OUT_OF_ZONE)', () => {
    const ZONE = outOfZoneAlert({ id: 'z-1', createdAt: '2026-11-05T10:37:32Z' });

    it('sépare les sorties de zone des tablettes silencieuses et des alertes de sécurité', () => {
      loadLive([OPEN, ZONE, safetyAlert({ id: 's-1' })]);

      expect(store.outOfZone().map((alert) => alert.id)).toEqual(['z-1']);
      expect(store.silent().map((alert) => alert.id)).toEqual(['a-1']);
      expect(store.safety().map((alert) => alert.id)).toEqual(['s-1']);
    });

    it('ALERT_RAISED, ALERT_UPDATED puis RESOLVED : apparaît, prend son statut, disparaît, sans relecture', () => {
      loadLive([]);

      realtime.pushAlert(ZONE);
      expect(store.outOfZone().map((alert) => alert.id)).toEqual(['z-1']);

      realtime.pushAlert({ ...ZONE, status: 'RESOLVED' }, 'ALERT_UPDATED');
      expect(store.outOfZone()).toEqual([]);
      http.expectNone((r) => r.url === ALERTS_URL);
    });

    it('prise en charge (ADR 0063, décision 4) : une sortie ACKNOWLEDGED lue au chargement est absente', () => {
      loadLive([ZONE, outOfZoneAlert({ id: 'z-2', status: 'ACKNOWLEDGED' })]);

      expect(store.outOfZone().map((alert) => alert.id)).toEqual(['z-1']);
      expect(store.shownItems().map((alert) => alert.id)).toEqual(['z-1']);
    });

    it('ALERT_UPDATED vers ACKNOWLEDGED retire la sortie, et l’annonce comme prise en charge', () => {
      vi.useFakeTimers();
      try {
        loadLive([ZONE]);
        realtime.pushAlert({ ...ZONE, status: 'ACKNOWLEDGED' }, 'ALERT_UPDATED');
        vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);

        expect(store.outOfZone()).toEqual([]);
        expect(store.shownItems()).toEqual([]);
        expect(JSON.stringify(store.zoneAnnouncement.current())).toContain('DEMO-ZG-02');
        expect(JSON.stringify(store.zoneAnnouncement.current())).not.toContain('Fatou');
      } finally {
        vi.useRealTimers();
      }
    });

    it('ne change rien pour une tablette silencieuse ou une alerte de sécurité prise en charge', () => {
      loadLive([
        silentAlert({ id: 'a-1', status: 'ACKNOWLEDGED' }),
        safetyAlert({ id: 's-1', status: 'ACKNOWLEDGED' }),
      ]);

      expect(store.silent().map((alert) => alert.id)).toEqual(['a-1']);
      expect(store.safety().map((alert) => alert.id)).toEqual(['s-1']);
      expect(store.shownItems()).toHaveLength(2);
    });

    it('la prise en charge rendue par le serveur (replace) retire la sortie', () => {
      loadLive([ZONE]);
      store.replace({ ...ZONE, status: 'ACKNOWLEDGED' });

      expect(store.outOfZone()).toEqual([]);
    });

    it('n’invente aucune fermeture : une sortie de zone reste affichée tant que le serveur ne la ferme pas', () => {
      loadLive([ZONE]);
      store.refresh(true);
      expectList().flush({ items: [ZONE], nextCursor: null });

      expect(store.outOfZone().map((alert) => alert.id)).toEqual(['z-1']);
    });

    it('annonce par immatriculation, sans nom de chauffeur ni coordonnée', () => {
      vi.useFakeTimers();
      try {
        loadLive([]);
        realtime.pushAlert(ZONE);
        vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);

        const said = JSON.stringify(store.zoneAnnouncement.current());
        expect(said).toContain('liveFleet.zone.announce.changed');
        expect(said).toContain('DEMO-ZG-02');
        for (const hidden of ['Fatou', 'DÉMO', '12.57', '-16.20']) {
          expect(said).not.toContain(hidden);
        }
      } finally {
        vi.useRealTimers();
      }
    });
  });

  describe('alertes de sécurité (SAFETY)', () => {
    const SAFE = safetyAlert({ id: 's-1', createdAt: '2026-11-05T10:42:00Z' });

    it('lit les quatre types en une seule requête', () => {
      store.load();
      const request = expectList();
      expect(request.request.params.getAll('type')).toEqual([
        'TABLET_SILENT',
        'SAFETY',
        'OUT_OF_ZONE',
        'HELD_SAFETY_ALERT',
      ]);
      request.flush({ items: [], nextCursor: null });
    });

    it('garde une alerte SAFETY de la liste et la sépare des tablettes silencieuses', () => {
      loadLive([OTHER, SAFE]);

      expect(store.safety().map((alert) => alert.id)).toEqual(['s-1']);
      expect(store.silent().map((alert) => alert.id)).toEqual(['a-2']);
    });

    it('ALERT_RAISED : une alerte SAFETY apparaît aussitôt, sans relecture, avec ses champs utiles', () => {
      loadLive([OTHER]);

      realtime.pushAlert(SAFE);

      expect(store.safety()).toEqual([
        expect.objectContaining({
          id: 's-1',
          type: 'SAFETY',
          status: 'OPEN',
          rideId: SAFE.rideId,
          position: { lat: 12.5598, lng: -16.2801 },
          positionRecordedAt: '2026-11-05T10:41:50Z',
          raisedBy: { role: 'PASSENGER', displayName: 'Aminata' },
          passenger: { id: SAFE.passenger?.id, displayName: 'Aminata' },
          driver: expect.objectContaining({ firstName: 'Fatou' }),
        }),
      ]);
      http.expectNone((r) => r.url === ALERTS_URL);
    });

    it('ne garde jamais de numéro de téléphone, même si le serveur en rendait un', () => {
      loadLive([]);
      const withPhone = {
        ...SAFE,
        passenger: { id: 'p-1', displayName: 'Aminata', phoneNumber: '+221770000000' },
        raisedBy: {
          userId: 'u-1',
          role: 'PASSENGER',
          displayName: 'Aminata',
          phoneNumber: '+221770000000',
        },
        driver: {
          id: 'd-1',
          firstName: 'Fatou',
          lastName: 'DÉMO',
          contactPhoneNumber: '+221780000000',
        },
      };

      realtime.pushAlert(withPhone as unknown as Alert);

      const kept = JSON.stringify(store.safety());
      expect(kept).not.toContain('221770000000');
      expect(kept).not.toContain('221780000000');
      expect(kept).not.toContain('phone');
      expect(kept).not.toContain('Phone');
      expect(store.safety()[0].passenger).toEqual({ id: 'p-1', displayName: 'Aminata' });
      expect(store.safety()[0].raisedBy).toEqual({ role: 'PASSENGER', displayName: 'Aminata' });
    });

    it('la lecture REST garde aussi l’alerte sans numéro', () => {
      store.load();
      expectList().flush({
        items: [{ ...SAFE, passenger: { ...SAFE.passenger, phoneNumber: '+221770000000' } }],
        nextCursor: null,
      });

      expect(JSON.stringify(store.safety())).not.toContain('221770000000');
    });

    it('ALERT_UPDATED : l’accusé de réception donne le statut, le rôle et l’heure ; le SMS d’escalade est gardé', () => {
      loadLive([SAFE]);

      realtime.pushAlert(
        safetyAlert({
          id: 's-1',
          createdAt: SAFE.createdAt,
          status: 'ACKNOWLEDGED',
          acknowledgedAt: '2026-11-05T10:45:10Z',
          acknowledgedBy: { userId: 'u-op', role: 'OPERATOR', displayName: 'Nom à ne pas garder' },
          escalatedBySmsAt: '2026-11-05T10:44:00Z',
        }),
        'ALERT_UPDATED',
      );

      expect(store.safety()[0]).toMatchObject({
        status: 'ACKNOWLEDGED',
        acknowledgedAt: '2026-11-05T10:45:10Z',
        acknowledgedBy: { role: 'OPERATOR' },
        escalatedBySmsAt: '2026-11-05T10:44:00Z',
      });
      expect(store.safety()[0].acknowledgedBy).toEqual({ role: 'OPERATOR' });
    });

    it('annonce une alerte SAFETY apparue dans la zone assertive, sans toucher à celle des tablettes', () => {
      vi.useFakeTimers();
      try {
        loadLive([]);
        store.announcement.set(null);

        realtime.pushAlert(SAFE);
        vi.advanceTimersByTime(ANNOUNCE_DELAY_MS + 1);

        expect(store.urgent.current()).toEqual({
          key: 'liveFleet.safety.announce.changed',
          params: {
            changes: 'alerte de sécurité de DEMO-ZG-02, déclenchée par le passager',
          },
        });
        expect(store.announcement.current()).toBeNull();
      } finally {
        vi.useRealTimers();
      }
    });

    it('une tablette silencieuse apparue n’emploie pas la zone assertive', () => {
      vi.useFakeTimers();
      try {
        loadLive([]);

        realtime.pushAlert(OPEN);
        vi.advanceTimersByTime(ANNOUNCE_DELAY_MS + 1);

        expect(store.urgent.current()).toBeNull();
        expect(store.announcement.current()?.key).toBe('liveFleet.alerts.announce.changed');
      } finally {
        vi.useRealTimers();
      }
    });

    it('le résumé d’une lecture ne compte que les tablettes silencieuses', () => {
      vi.useFakeTimers();
      try {
        store.load();
        expectList().flush({ items: [SAFE, OTHER], nextCursor: null });
        vi.advanceTimersByTime(ANNOUNCE_DELAY_MS + 1);

        expect(store.announcement.current()?.key).toBe('liveFleet.alerts.announce.one');
      } finally {
        vi.useRealTimers();
      }
    });

    describe('alertes déjà présentes à la première liste', () => {
      const ACKED = safetyAlert({ id: 's-9', status: 'ACKNOWLEDGED' });

      function urgentAfterDelay() {
        vi.advanceTimersByTime(ANNOUNCE_DELAY_MS + 1);
        return store.urgent.current();
      }

      it('annonce une alerte reçue par le flux pendant le chargement, une seule fois', () => {
        vi.useFakeTimers();
        try {
          store.load();
          const first = expectList();
          realtime.pushAlert(SAFE);
          expect(store.urgent.pending()).toBeNull();

          first.flush({ items: [], nextCursor: null });

          expect(urgentAfterDelay()).toEqual({
            key: 'liveFleet.safety.announce.pendingOne',
            params: { count: '1' },
          });
          store.urgent.set(null);
          vi.advanceTimersByTime(ANNOUNCE_DELAY_MS + 1);
          expect(store.urgent.current()).toBeNull();
        } finally {
          vi.useRealTimers();
        }
      });

      it('annonce les alertes à accuser de la réponse initiale, au pluriel s’il y en a plusieurs', () => {
        vi.useFakeTimers();
        try {
          store.load();
          expectList().flush({
            items: [SAFE, safetyAlert({ id: 's-2' }), ACKED],
            nextCursor: null,
          });

          expect(urgentAfterDelay()).toEqual({
            key: 'liveFleet.safety.announce.pendingMany',
            params: { count: '2' },
          });
        } finally {
          vi.useRealTimers();
        }
      });

      it('annonce une alerte qui apparaît à la relecture réussie après un échec du chargement', () => {
        vi.useFakeTimers();
        try {
          store.load();
          expectList().flush(problem(503, 'SERVICE_UNAVAILABLE'), {
            status: 503,
            statusText: 'Service Unavailable',
          });
          expect(store.state().kind).toBe('error');
          realtime.pushAlert(SAFE);
          expect(store.urgent.pending()).toBeNull();

          store.refresh();
          expectList().flush({ items: [SAFE], nextCursor: null });

          expect(urgentAfterDelay()).toEqual({
            key: 'liveFleet.safety.announce.pendingOne',
            params: { count: '1' },
          });
        } finally {
          vi.useRealTimers();
        }
      });

      it('n’annonce pas deux fois : alerte du flux puis relecture qui la rend', () => {
        vi.useFakeTimers();
        try {
          loadLive([]);
          realtime.pushAlert(SAFE);
          expect(urgentAfterDelay()?.key).toBe('liveFleet.safety.announce.changed');
          store.urgent.set(null);
          vi.advanceTimersByTime(ANNOUNCE_DELAY_MS + 1);

          store.refresh();
          expectList().flush({ items: [SAFE], nextCursor: null });

          expect(store.urgent.pending()).toBeNull();
          expect(urgentAfterDelay()).toBeNull();
        } finally {
          vi.useRealTimers();
        }
      });

      it('n’annonce rien quand toutes les alertes de sécurité sont accusées', () => {
        vi.useFakeTimers();
        try {
          store.load();
          expectList().flush({ items: [ACKED, OTHER], nextCursor: null });

          expect(store.urgent.pending()).toBeNull();
          expect(urgentAfterDelay()).toBeNull();
        } finally {
          vi.useRealTimers();
        }
      });
    });

    it('ALERT_UPDATED d’escalade à statut inchangé : l’heure du SMS apparaît sans relecture', () => {
      loadLive([SAFE]);

      realtime.pushAlert({ ...SAFE, escalatedBySmsAt: '2026-11-05T10:44:00Z' }, 'ALERT_UPDATED');

      expect(store.safety()[0]).toMatchObject({
        status: 'OPEN',
        escalatedBySmsAt: '2026-11-05T10:44:00Z',
      });
      http.expectNone((r) => r.url === ALERTS_URL);
    });

    it('une alerte SAFETY close disparaît', () => {
      loadLive([SAFE]);

      realtime.pushAlert({ ...SAFE, status: 'RESOLVED' }, 'ALERT_UPDATED');

      expect(store.safety()).toEqual([]);
    });
  });
});
