import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { expectBackHome, expectNoBackHome } from '../../../../testing/back-home';
import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../../testing/fake-realtime';
import { problem } from '../../../../testing/fleet-fixtures';
import { ride } from '../../../../testing/ride-fixtures';
import { DriverSummary, Ride } from '../../../api/ride.models';
import { APP_LOCATION } from '../../../auth/app-location';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { RealtimeService, rideStatusTopic } from '../../../realtime/realtime.service';
import { STOMP_CLIENT_FACTORY, StompClientOptions } from '../../../realtime/stomp-client';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import { RIDES_REFRESH_SECONDS } from '../rides';
import { RIDE_DETAIL_REFRESH_SECONDS } from '../ride-format';
import { RideDetail } from './ride-detail';

const RIDE_ID = '0193f0c2-0000-7000-8000-0000000000d1';
const RIDE_URL = `/api/v1/rides/${RIDE_ID}`;
const TOPIC = rideStatusTopic(RIDE_ID);

/** Course acceptée, chauffeur et véhicule fictifs (révision 4, version 3). */
const ACCEPTED: Ride = ride({
  id: RIDE_ID,
  status: 'ACCEPTEE',
  version: 3,
  revision: 4,
  driver: { id: 'd-1', firstName: 'Aliou', lastName: 'Démo' } as DriverSummary,
  vehicle: { id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' },
  createdAt: '2026-10-31T09:10:00Z',
  acceptedAt: '2026-10-31T09:11:00Z',
});

/** Même course, état suivant : le chauffeur est sur place. */
const ON_SITE: Ride = {
  ...ACCEPTED,
  status: 'SUR_PLACE',
  version: 4,
  revision: 5,
  arrivedAt: '2026-10-31T09:18:00Z',
};

/** Puis en course. */
const ONGOING: Ride = {
  ...ON_SITE,
  status: 'EN_COURSE',
  version: 5,
  revision: 6,
  startedAt: '2026-10-31T09:20:00Z',
};

/** Motif d'annulation avec du balisage : il doit rester du texte. */
const REASON = 'Client injoignable (démo) <b>ne pas interpréter</b>';

const CANCELLED: Ride = {
  ...ACCEPTED,
  status: 'ANNULEE',
  version: 4,
  revision: 5,
  cancellation: {
    cancelledBy: { userId: 'u-9', role: 'OPERATOR', displayName: 'Opérateur Démo' },
    reason: REASON,
    fromStatus: 'ACCEPTEE',
    cancelledAt: '2026-10-31T09:52:00Z',
  },
  cancelledAt: '2026-10-31T09:52:00Z',
};

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Détail d’une course : mises à jour poussées (/topic/rides/{rideId}/status)', () => {
  let fixture: ComponentFixture<RideDetail>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let realtime: FakeRealtimeService;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(new Date('2026-11-29T10:30:00Z'));
  });

  afterEach(() => {
    // Historique et paiements ont leurs propres suites : leurs lectures sont écartées ici.
    http.match((r) => r.url.endsWith('/events') || r.url.endsWith('/payments'));
    http.verify();
    vi.useRealTimers();
  });

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function create(roles: readonly BackofficeRole[] = ['OPERATOR']) {
    realtime = new FakeRealtimeService();
    TestBed.configureTestingModule({
      imports: [RideDetail],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(roles)),
        provideFakeRealtime(realtime),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(RideDetail);
    fixture.componentRef.setInput('rideId', RIDE_ID);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  function expectRide(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === RIDE_URL);
  }

  function noRideRead() {
    http.expectNone((r) => r.method === 'GET' && r.url === RIDE_URL);
  }

  async function render(served: Ride = ACCEPTED) {
    await create();
    expectRide().flush(served);
    await settle();
  }

  /** Session ouverte : la course est relue (rattrapage), servie par `served`. */
  async function goLive(served: Ride = ACCEPTED) {
    realtime.open();
    await settle();
    expectRide().flush(served);
    await settle();
  }

  async function push(item: Ride, type = 'RIDE_STATUS_CHANGED') {
    realtime.pushRide(item, type, TOPIC);
    await settle();
  }

  async function tick(seconds = RIDE_DETAIL_REFRESH_SECONDS) {
    vi.advanceTimersByTime(seconds * 1000);
    await settle();
  }

  function field(testId: string): string {
    return text(root.querySelector(`[data-testid="${testId}"]`));
  }

  function status(): string {
    return field('ride-detail-status');
  }

  function modeNode(): Element | null {
    return root.querySelector('[data-testid="ride-detail-mode"]');
  }

  async function announced(zone = 'ride-detail-announce'): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    const node = root.querySelector(`[data-testid="${zone}"]`);
    expect(node?.getAttribute('role')).toBe('status');
    expect(node?.getAttribute('aria-live')).toBe('polite');
    return text(node);
  }

  function refuse(request: TestRequest, code: number) {
    request.flush(problem(code, code === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
      status: code,
      statusText: 'Refus',
    });
  }

  function expectLiveClosed(): void {
    expect(realtime.listeners).toBe(0);
    expect(realtime.sessionListeners).toBe(0);
  }

  describe('abonnement', () => {
    it('s’abonne à /topic/rides/{rideId}/status à l’ouverture, avant la lecture', async () => {
      await create();

      expect(realtime.watched).toEqual([TOPIC]);
      expect(realtime.listeners).toBe(1);
      expect(realtime.sessionListeners).toBe(1);
      expectRide().flush(ACCEPTED);
      await settle();
      // Une seule lecture à l'ouverture, aucune relecture de rattrapage.
      noRideRead();
    });

    it('se désabonne à la fermeture du volet', async () => {
      await render();
      expect(realtime.listeners).toBe(1);

      fixture.destroy();

      expectLiveClosed();
    });

    it('se désabonne aussi quand la première lecture n’a pas abouti, et l’abandonne', async () => {
      await create();

      fixture.destroy();

      expectLiveClosed();
      expect(expectRide().cancelled).toBe(true);
    });

    it('n’affiche rien des messages d’une autre course, d’un autre type ou incohérents', async () => {
      await render();
      const other = { ...ONGOING, id: '0193f0c2-0000-7000-8000-0000000000e2' };

      await push(other);
      await push(ONGOING, 'DISPATCH_OFFER');
      await push(ONGOING, 'TYPE_INCONNU');
      realtime.push(
        {
          type: 'RIDE_STATUS_CHANGED',
          messageId: 'incoherent-1',
          sentAt: '2026-10-31T10:30:00Z',
          data: { rideId: RIDE_ID, revision: 99, ride: ONGOING },
        },
        TOPIC,
      );
      await settle();

      expect(status()).toBe('Acceptée');
    });
  });

  describe('mises à jour sans action de l’opérateur', () => {
    it('met à jour le statut, les étapes, le chauffeur, le véhicule et annonce le statut', async () => {
      await render();
      expect(status()).toBe('Acceptée');
      expect(field('ride-detail-assignment')).toContain('Aliou');

      await push({
        ...ONGOING,
        driver: { id: 'd-2', firstName: 'Fatou', lastName: 'Démo' } as DriverSummary,
        vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' },
      });

      expect(status()).toBe('En course');
      expect(field('ride-detail-assignment')).toContain('Fatou');
      expect(field('ride-detail-assignment')).toContain('DEMO-ZG-02');
      expect(field('ride-detail-assignment')).not.toContain('Aliou');
      expect(field('ride-detail-steps')).toContain('Client pris en charge le');
      expect(await announced()).toBe('Statut de la course modifié : En course.');
    });

    it('affiche le motif d’une annulation reçue, rendu comme du texte', async () => {
      await render();

      await push(CANCELLED);

      expect(status()).toBe('Annulée');
      expect(field('ride-detail-reason')).toBe(REASON);
      expect(root.querySelector('[data-testid="ride-detail-reason"] b')).toBeNull();
      expect(field('ride-detail-cancelled-by')).toBe("Opérateur d'exploitation");
      expect(field('ride-detail-from-status')).toBe('Acceptée');
      expect(await announced()).toBe('Statut de la course modifié : Annulée.');
    });

    it('RIDE_UPDATED : met à jour sans annoncer de changement de statut', async () => {
      await render();
      await announced();

      await push(
        { ...ACCEPTED, revision: 5, vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02' } },
        'RIDE_UPDATED',
      );

      expect(status()).toBe('Acceptée');
      expect(field('ride-detail-assignment')).toContain('DEMO-ZG-02');
      expect(await announced()).toBe('Détail de la course affiché.');
    });

    it('ne déplace pas le focus et garde le détail en place', async () => {
      await render();
      const panel = root.querySelector<HTMLElement>('[data-testid="ride-detail"]');
      panel?.focus();

      await push(ON_SITE);
      await push(ONGOING);

      expect(document.activeElement).toBe(panel);
      expect(root.querySelector('[data-testid="ride-detail"]')).toBe(panel);
    });

    it('n’affiche pas le temps d’arrivée estimé, pas encore publié', async () => {
      await render();

      await push({ ...ON_SITE, pickupEtaSeconds: 240 } as Ride);

      expect(text(root)).not.toContain('240');
      expect(text(root).toLowerCase()).not.toContain('estimé');
    });
  });

  describe('règle de fusion par revision (section 2)', () => {
    it('ignore un message dont la revision est inférieure ou égale à celle affichée', async () => {
      await render();
      await push(ONGOING);
      expect(status()).toBe('En course');

      await push({ ...ON_SITE, revision: 5 });
      await push({ ...ACCEPTED, revision: 6, status: 'ANNULEE' });
      await push({ ...ACCEPTED, revision: 3 });

      expect(status()).toBe('En course');
    });

    it('la revision décide, pas la version', async () => {
      await render();

      // `version` plus grande mais `revision` plus ancienne : ignoré.
      await push({ ...ON_SITE, version: 99, revision: 4 });
      expect(status()).toBe('Acceptée');
      // `version` identique mais `revision` plus récente : appliqué.
      await push({ ...ON_SITE, version: 3, revision: 5 });
      expect(status()).toBe('Sur place');
    });

    it('un message reçu pendant la première lecture plus récent que la réponse l’emporte', async () => {
      await create();
      await push(ONGOING);
      expect(root.querySelector('[data-testid="ride-detail-loading"]')).not.toBeNull();

      expectRide().flush(ON_SITE);
      await settle();

      expect(status()).toBe('En course');
    });

    it('un message reçu pendant la première lecture plus ancien que la réponse est écarté', async () => {
      await create();
      await push(ACCEPTED);

      expectRide().flush(ONGOING);
      await settle();

      expect(status()).toBe('En course');
    });

    it('une réponse de getRide plus ancienne que l’état reçu est ignorée', async () => {
      await render();
      await push(ONGOING);

      // Relecture périodique du repli, servie avec un état antérieur au message.
      realtime.drop();
      await tick();
      expectRide().flush(ON_SITE);
      await settle();

      expect(status()).toBe('En course');
    });

    it('une relecture à la revision supérieure (course anonymisée, sans message) est appliquée', async () => {
      await render();
      await goLive({ ...ACCEPTED, revision: 9, status: 'PAYEE' });

      expect(status()).toBe('Payée');
    });
  });

  describe('historique', () => {
    it('relit l’historique quand la version de la course avance, pas quand seule la revision avance', async () => {
      await render();
      http.expectOne((r) => r.url === `${RIDE_URL}/events`).flush({ items: [], nextCursor: null });
      await settle();

      await push({ ...ACCEPTED, revision: 5 }, 'RIDE_UPDATED');
      http.expectNone((r) => r.url === `${RIDE_URL}/events`);

      await push({ ...ON_SITE, revision: 6 });
      http.expectOne((r) => r.url === `${RIDE_URL}/events`).flush({ items: [], nextCursor: null });
      await settle();
    });
  });

  describe('mode du direct', () => {
    it('dit que le direct est en cours de connexion, puis établi', async () => {
      await render();
      expect(modeNode()?.getAttribute('data-mode')).toBe('pending');
      expect(text(modeNode())).toContain('Connexion au direct…');

      await goLive();

      expect(modeNode()?.getAttribute('data-mode')).toBe('live');
      expect(text(modeNode())).toContain('En direct');
      expect(text(modeNode())).toContain(
        "Le statut, le chauffeur, le véhicule, les paiements et l'historique",
      );
    });

    it("l'introduction du direct ne parle pas de relecture, celle de la relecture le fait", async () => {
      await render();
      await goLive();

      const sentence = () => text(modeNode()?.querySelector('.mode-badge + span') ?? null);
      expect(sentence()).toBe(
        "Le statut, le chauffeur, le véhicule, les paiements et l'historique se mettent à jour dès qu'ils changent.",
      );
      expect(sentence()).not.toMatch(/relu|relecture|secondes/i);

      realtime.drop();
      await settle();

      expect(text(modeNode()?.querySelector('.mode-badge') ?? null)).toBe(
        'Relecture toutes les 30 s',
      );
      expect(sentence()).toBe('Le direct est indisponible : la course est relue automatiquement.');
      // La cadence n'est dite qu'une fois : par le badge.
      expect(sentence()).not.toMatch(/30/);
    });

    it('relecture toutes les 30 s sans direct, annoncée une fois au changement de mode', async () => {
      await render();
      await goLive();
      expect(await announced('ride-detail-mode-announce')).toBe('');

      realtime.drop();
      await settle();

      expect(text(modeNode())).toContain('Relecture toutes les 30 s');
      expect(await announced('ride-detail-mode-announce')).toBe(
        'Mises à jour en direct interrompues : la course est relue toutes les 30 secondes.',
      );

      await goLive();
      expect(text(modeNode())).toContain('En direct');
      expect(await announced('ride-detail-mode-announce')).toBe(
        "Mises à jour en direct rétablies : la course se met à jour dès qu'elle change.",
      );
    });

    it('la relecture du repli a le rythme de « Courses »', () => {
      expect(RIDE_DETAIL_REFRESH_SECONDS).toBe(RIDES_REFRESH_SECONDS);
    });

    it('en direct, aucune relecture périodique', async () => {
      await render();
      await goLive();

      await tick();
      await tick();

      noRideRead();
    });

    it('sans direct, la course est relue toutes les 30 s sans être effacée', async () => {
      await render();
      realtime.drop();
      await settle();

      await tick();
      expect(root.querySelector('[data-testid="ride-detail-loading"]')).toBeNull();
      expect(status()).toBe('Acceptée');
      expectRide().flush(ON_SITE);
      await settle();
      expect(status()).toBe('Sur place');
      expect(await announced()).toBe('Statut de la course modifié : Sur place.');
    });

    it('abonnement refusé (ERROR FORBIDDEN) : repli sur la relecture, comme les autres écrans', async () => {
      await render();
      await goLive();

      realtime.refuse(TOPIC);
      await settle();
      expect(text(modeNode())).toContain('Relecture toutes les 30 s');

      await tick();
      expectRide().flush(ON_SITE);
      await settle();
      expect(status()).toBe('Sur place');
    });

    it('onglet masqué : aucune relecture', async () => {
      await render();
      realtime.drop();
      await settle();
      const hidden = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');

      await tick();

      noRideRead();
      hidden.mockRestore();
    });

    it('une relecture en cours n’est pas doublée par le minuteur', async () => {
      await render();
      realtime.drop();
      await settle();

      await tick();
      const pending = expectRide();
      await tick();
      noRideRead();
      pending.flush(ACCEPTED);
      await settle();
    });
  });

  describe('reconnexion', () => {
    it('relit la course après chaque reconnexion pour rattraper ce qui a été perdu', async () => {
      await render();
      await goLive(ACCEPTED);
      expect(status()).toBe('Acceptée');

      realtime.drop();
      await settle();
      await goLive(ONGOING);

      expect(status()).toBe('En course');
      expect(await announced()).toBe('Statut de la course modifié : En course.');
    });

    it('session ouverte pendant la première lecture : une relecture suit sa réponse', async () => {
      await create();
      realtime.open();
      await settle();

      expectRide().flush(ACCEPTED);
      await settle();
      expectRide().flush(ON_SITE);
      await settle();

      expect(status()).toBe('Sur place');
    });

    it('session ouverte pendant une relecture : une autre la suit', async () => {
      await render();
      realtime.open();
      await settle();
      const first = expectRide();
      realtime.open();
      await settle();
      noRideRead();

      first.flush(ON_SITE);
      await settle();
      expectRide().flush(ONGOING);
      await settle();

      expect(status()).toBe('En course');
    });

    it('relecture de reconnexion en échec : course gardée, note, puis réessai au tour suivant', async () => {
      await render();
      realtime.open();
      await settle();
      expectRide().flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Erreur' });
      await settle();

      expect(status()).toBe('Acceptée');
      expect(field('ride-detail-refresh-failed')).toContain('La dernière relecture a échoué');
      expect(root.querySelector('[role="alert"]')).toBeNull();
      expect(await announced()).toContain('La dernière relecture a échoué');
      // Direct toujours ouvert, et les messages continuent d'arriver.
      await push(ON_SITE);
      expect(status()).toBe('Sur place');

      await tick();
      expectRide().flush(ON_SITE);
      await settle();
      expect(root.querySelector('[data-testid="ride-detail-refresh-failed"]')).toBeNull();
      await tick();
      noRideRead();
    });
  });

  describe('refus 401 ou 403 : direct fermé', () => {
    /** Course effacée, direct fermé, et rien ne revient à l'écran. */
    async function expectErased() {
      expectLiveClosed();
      expect(root.querySelector('[data-testid="ride-detail-status"]')).toBeNull();
      expect(text(root)).not.toContain('DEMO-ZG-01');
      expect(text(root)).not.toContain('Aliou');
      realtime.pushRide(ONGOING, 'RIDE_STATUS_CHANGED', TOPIC);
      realtime.open();
      await settle();
      noRideRead();
      expect(root.querySelector('[data-testid="ride-detail-status"]')).toBeNull();
    }

    function buttonLabelled(label: string): HTMLButtonElement | undefined {
      return Array.from(root.querySelectorAll('button')).find((b) => text(b) === label);
    }

    it('403 à la première lecture : direct fermé, « Retour à l’accueil », ni réessai ni course', async () => {
      await create();
      refuse(expectRide(), 403);
      await settle();

      expect(root.querySelector('[role="alert"]')).not.toBeNull();
      expectBackHome(root);
      expect(buttonLabelled('Réessayer')).toBeUndefined();
      await expectErased();
    });

    it('401 à la première lecture : direct fermé, « Se reconnecter », pas de « Retour à l’accueil »', async () => {
      await create();
      refuse(expectRide(), 401);
      await settle();

      expectNoBackHome(root);
      expect(buttonLabelled('Se reconnecter')).toBeDefined();
      await expectErased();
    });

    it.each([401, 403])(
      'relecture de reconnexion refusée (%i) : course effacée, direct fermé',
      async (code) => {
        await render();
        realtime.open();
        await settle();
        refuse(expectRide(), code);
        await settle();

        if (code === 403) {
          expectBackHome(root);
        } else {
          expectNoBackHome(root);
        }
        await expectErased();
      },
    );

    it.each([401, 403])(
      'relecture du repli refusée (%i) : course effacée, direct fermé',
      async (code) => {
        await render();
        realtime.drop();
        await settle();
        await tick();
        refuse(expectRide(), code);
        await settle();

        await expectErased();
      },
    );

    it('une erreur 500 à la première lecture laisse le direct ouvert et « Réessayer » relit', async () => {
      await create();
      expectRide().flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Erreur' });
      await settle();

      expect(realtime.listeners).toBe(1);
      expectNoBackHome(root);
      // Un message reçu pendant l'échec n'affiche rien : l'erreur reste.
      await push(ONGOING);
      expect(root.querySelector('[data-testid="ride-detail-status"]')).toBeNull();

      buttonLabelled('Réessayer')?.click();
      await settle();
      expectRide().flush(ACCEPTED);
      await settle();
      expect(status()).toBe('Acceptée');
    });
  });

  describe('confidentialité', () => {
    it('n’écrit rien de la course dans la console', async () => {
      const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((level) =>
        vi.spyOn(console, level).mockImplementation(() => undefined),
      );
      await render();
      await goLive();
      await push(ONGOING);
      await push(CANCELLED);
      realtime.drop();
      await tick();
      refuse(expectRide(), 403);
      await settle();

      for (const spy of spies) {
        const written = JSON.stringify(spy.mock.calls);
        expect(written).not.toContain('DEMO-ZG');
        expect(written).not.toContain('Aliou');
        expect(written).not.toContain('Client injoignable');
        spy.mockRestore();
      }
    });
  });
});

describe('Détail d’une course : direct selon le rôle (service réel)', () => {
  let http: HttpTestingController;
  let created: StompClientOptions[];

  async function open(role: BackofficeRole): Promise<ComponentFixture<RideDetail>> {
    created = [];
    TestBed.configureTestingModule({
      imports: [RideDetail],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService([role])),
        {
          provide: APP_LOCATION,
          useValue: { origin: 'https://recette.example', search: '', assign: vi.fn() },
        },
        {
          provide: STOMP_CLIENT_FACTORY,
          useValue: (options: StompClientOptions) => {
            created.push(options);
            return { activate: vi.fn(), deactivate: vi.fn(), subscribe: vi.fn() };
          },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(RideDetail);
    fixture.componentRef.setInput('rideId', RIDE_ID);
    fixture.detectChanges();
    await fixture.whenStable();
    http.expectOne((r) => r.url === RIDE_URL).flush(ACCEPTED);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture;
  }

  afterEach(() => {
    http.match((r) => r.url.endsWith('/events') || r.url.endsWith('/payments'));
    http.verify();
  });

  it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'])(
    'rôle %s : le direct est ouvert',
    async (role) => {
      const fixture = await open(role);

      expect(created).toHaveLength(1);
      expect(TestBed.inject(RealtimeService).modeOf(TOPIC)()).toBe('pending');
      fixture.destroy();
    },
  );

  /** Entrées par destination gardées par le service (état interne, vérifié pour les fuites). */
  function kept(): { modes: number; sessions: number } {
    const internal = TestBed.inject(RealtimeService) as unknown as {
      destinationModes: Map<string, unknown>;
      destinationSessions: Map<string, unknown>;
    };
    return { modes: internal.destinationModes.size, sessions: internal.destinationSessions.size };
  }

  it('fermeture normale : aucune entrée de destination ne reste dans le service', async () => {
    const fixture = await open('OPERATOR');
    expect(kept()).toEqual({ modes: 1, sessions: 1 });

    fixture.destroy();

    expect(kept()).toEqual({ modes: 0, sessions: 0 });
  });

  it('refus 403 : le volet reste ouvert en erreur, sans entrée recréée dans le service', async () => {
    created = [];
    TestBed.configureTestingModule({
      imports: [RideDetail],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(['OPERATOR'])),
        {
          provide: APP_LOCATION,
          useValue: { origin: 'https://recette.example', search: '', assign: vi.fn() },
        },
        {
          provide: STOMP_CLIENT_FACTORY,
          useValue: () => ({ activate: vi.fn(), deactivate: vi.fn(), subscribe: vi.fn() }),
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(RideDetail);
    fixture.componentRef.setInput('rideId', RIDE_ID);
    fixture.detectChanges();
    await fixture.whenStable();
    expect(kept()).toEqual({ modes: 1, sessions: 1 });

    http
      .expectOne((r) => r.url === RIDE_URL)
      .flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Refus' });
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).querySelector('[role="alert"]')).not.toBeNull();
    expect(kept()).toEqual({ modes: 0, sessions: 0 });
    fixture.destroy();
    expect(kept()).toEqual({ modes: 0, sessions: 0 });
  });

  it('rôle ADMIN : aucune connexion, repli sur la relecture', async () => {
    const fixture = await open('ADMIN');

    expect(created).toHaveLength(0);
    const mode = (fixture.nativeElement as HTMLElement).querySelector(
      '[data-testid="ride-detail-mode"]',
    );
    expect(mode?.getAttribute('data-mode')).toBe('fallback');
    expect(text(mode)).toContain('Relecture toutes les 30 s');
    fixture.destroy();
  });
});
