import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../testing/fake-realtime';
import { driver } from '../../../testing/driver-fixtures';
import { problem } from '../../../testing/fleet-fixtures';
import { ride } from '../../../testing/ride-fixtures';
import { Ride } from '../../api/ride.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { FLEET_RIDES_TOPIC } from '../../realtime/realtime.service';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import {
  UNASSIGNED_PUSH_ANNOUNCE_MS,
  UNASSIGNED_REFRESH_SECONDS,
  UnassignedRides,
} from './unassigned-rides';

const QUEUE_URL = '/api/v1/dispatch/unassigned-rides';
const DRIVERS_URL = '/api/v1/drivers';
const NOW = new Date('2026-11-28T10:30:00Z');
const NBSP = ' ';

function waiting(id: string, createdAt: string, overrides: Partial<Ride> = {}): Ride {
  return ride({
    id,
    origin: 'APP',
    status: 'DISPATCH_OPERATEUR',
    passenger: { id: null, displayName: `Client DÉMO ${id}`, phoneNumber: '+221770000001' },
    driver: null,
    vehicle: null,
    pickup: { point: { lat: 12.5681, lng: -16.2719 }, label: `Départ ${id} (démo)` },
    dropoff: { point: { lat: 12.5797, lng: -16.2654 }, label: `Arrivée ${id} (démo)` },
    amountDueXof: 500,
    createdAt,
    ...overrides,
  });
}

const A = waiting('r-1', '2026-11-28T09:15:00Z');
const B = waiting('r-2', '2026-11-28T10:00:00Z');
const C = waiting('r-3', '2026-11-28T10:20:00Z');

/** Même course, état plus récent (`revision` supérieure). */
function newer(item: Ride, changes: Partial<Ride> = {}): Ride {
  return { ...item, ...changes, revision: item.revision + 1 };
}

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

/** Texte tel qu'écrit : espaces ordinaires réduites, espaces insécables gardées. */
function typed(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/[ \t\n\r]+/g, ' ').trim();
}

describe('Demandes sans chauffeur : mises à jour poussées (/topic/fleet/rides)', () => {
  let fixture: ComponentFixture<UnassignedRides>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let realtime: FakeRealtimeService;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(NOW);
  });

  afterEach(() => {
    http.verify();
    vi.useRealTimers();
  });

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function render(roles: readonly BackofficeRole[] = ['OPERATOR']) {
    realtime = new FakeRealtimeService();
    TestBed.configureTestingModule({
      imports: [UnassignedRides],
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
    fixture = TestBed.createComponent(UnassignedRides);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  function expectQueue(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === QUEUE_URL);
  }

  function noQueueRead() {
    http.expectNone((r) => r.url === QUEUE_URL);
  }

  async function load(items: Ride[] = [A, B], nextCursor: string | null = null) {
    await render();
    expectQueue().flush({ items, nextCursor });
    await settle();
  }

  /** Session ouverte : la page relit la première page (resynchronisation), servie par `items`. */
  async function goLive(items: Ride[], nextCursor: string | null = null) {
    realtime.open();
    await settle();
    expectQueue().flush({ items, nextCursor });
    await settle();
  }

  async function push(item: Ride, type = 'RIDE_STATUS_CHANGED') {
    realtime.pushRide(item, type);
    await settle();
  }

  async function tick() {
    vi.advanceTimersByTime(UNASSIGNED_REFRESH_SECONDS * 1000);
    await settle();
  }

  function ids(): string[] {
    return Array.from(root.querySelectorAll('tbody tr')).map(
      (row) => row.getAttribute('data-ride-row') ?? '',
    );
  }

  function row(id: string): HTMLElement {
    return root.querySelector(`[data-ride-row="${id}"]`) as HTMLElement;
  }

  function summary(): string {
    return text(root.querySelector('[data-testid="unassigned-summary"]'));
  }

  function modeText(): string {
    return typed(root.querySelector('[data-testid="unassigned-mode"]'));
  }

  function modeOf(): string | null {
    return root.querySelector('[data-testid="unassigned-mode"]')?.getAttribute('data-mode') ?? null;
  }

  async function announced(testid = 'unassigned-announce'): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    return text(root.querySelector(`[data-testid="${testid}"]`));
  }

  async function modeAnnounced(): Promise<string> {
    const zone = () => root.querySelector('[data-testid="unassigned-mode-announce"]');
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    expect(zone()?.getAttribute('role')).toBe('status');
    expect(zone()?.getAttribute('aria-live')).toBe('polite');
    return text(zone());
  }

  function dialog(): HTMLDialogElement | null {
    return root.querySelector('dialog');
  }

  async function openAssign(id: string, drivers = [driver({ id: 'd-1', firstName: 'Aliou' })]) {
    (root.querySelector(`[data-assign-ride="${id}"]`) as HTMLButtonElement).click();
    await settle();
    http
      .expectOne((r) => r.method === 'GET' && r.url === DRIVERS_URL)
      .flush({ items: drivers, nextCursor: null });
    await settle();
  }

  async function openCancel(id: string) {
    (root.querySelector(`[data-cancel-ride="${id}"]`) as HTMLButtonElement).click();
    await settle();
  }

  function closeButton(): HTMLButtonElement | undefined {
    return Array.from(dialog()?.querySelectorAll('button') ?? []).find(
      (item) => text(item) === 'Fermer',
    ) as HTMLButtonElement | undefined;
  }

  describe('abonnement', () => {
    it('s’abonne à /topic/fleet/rides et se désabonne à la destruction de la page', async () => {
      await load();
      expect(realtime.watched).toEqual([FLEET_RIDES_TOPIC]);
      expect(realtime.listeners).toBe(1);

      fixture.destroy();

      expect(realtime.listeners).toBe(0);
    });

    it.each<BackofficeRole>(['FLEET_MANAGER', 'SUPPORT', 'ADMIN'])(
      'n’ouvre aucune connexion pour le rôle %s, qui n’est pas admis à la file',
      async (role) => {
        await render([role]);
        expectQueue().flush({ items: [A], nextCursor: null });
        await settle();

        expect(realtime.watched).toEqual([]);
        expect(realtime.listeners).toBe(0);
        expect(modeOf()).toBe('fallback');
      },
    );

    it('relit la file à chaque ouverture de session, sans l’effacer', async () => {
      await load([A, B]);
      realtime.open();
      await settle();

      expect(ids()).toEqual(['r-1', 'r-2']);
      expectQueue().flush({ items: [A, B, C], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1', 'r-2', 'r-3']);
    });
  });

  describe('mode', () => {
    it('dit le mode actif sous l’introduction et n’annonce que ses changements', async () => {
      await load([A, B]);
      expect(modeOf()).toBe('pending');
      expect(
        root.querySelector('[data-testid="unassigned-mode"] .mode-badge')?.classList,
      ).toContain('mode-pending');
      expect(modeText()).toBe(
        `Connexion au direct… Le direct est indisponible${NBSP}: la liste est relue toutes les ${UNASSIGNED_REFRESH_SECONDS}${NBSP}secondes, et à tout moment avec «${NBSP}Actualiser${NBSP}». Elle n'est pas relue pendant qu'un volet est ouvert, qu'une lecture est en cours ou que plusieurs pages sont affichées.`,
      );
      // L'introduction ne promet plus une relecture périodique.
      expect(typed(root.querySelector('[data-testid="unassigned-intro"]'))).not.toContain(
        'relue toutes les',
      );

      // Premier mode établi à l'ouverture de la page : dit par la ligne du mode, pas annoncé.
      await goLive([A, B]);
      expect(modeOf()).toBe('live');
      expect(
        root.querySelector('[data-testid="unassigned-mode"] .mode-badge')?.classList,
      ).toContain('mode-live');
      expect(modeText()).toBe(
        `En direct Chaque nouvelle demande s'affiche dès qu'elle arrive, et une demande attribuée ou annulée quitte la liste aussitôt. «${NBSP}Actualiser${NBSP}» relit la liste à tout moment. Si la connexion est coupée, la liste est relue toutes les ${UNASSIGNED_REFRESH_SECONDS}${NBSP}secondes.`,
      );
      expect(await modeAnnounced()).toBe('');

      realtime.drop();
      await settle();
      expect(modeOf()).toBe('fallback');
      expect(modeText()).toContain(
        `Relecture toutes les ${UNASSIGNED_REFRESH_SECONDS}${NBSP}s Le direct est indisponible`,
      );
      expect(await modeAnnounced()).toBe(
        `Mises à jour en direct interrompues : la liste est relue toutes les ${UNASSIGNED_REFRESH_SECONDS} secondes.`,
      );

      await goLive([A, B]);
      expect(await modeAnnounced()).toBe(
        `Mises à jour en direct rétablies : chaque changement de demande s'affiche dès qu'il a lieu.`,
      );

      // Les messages eux-mêmes ne touchent pas à cette zone.
      await push(newer(B, { status: 'ACCEPTEE' }));
      expect(await modeAnnounced()).toBe(
        `Mises à jour en direct rétablies : chaque changement de demande s'affiche dès qu'il a lieu.`,
      );
    });

    it('revient à la relecture toutes les 30 s quand l’abonnement est refusé', async () => {
      await load([A, B]);
      await goLive([A, B]);
      realtime.refuse(FLEET_RIDES_TOPIC);
      await settle();
      expect(modeOf()).toBe('fallback');
      expect(modeText()).toContain(`Relecture toutes les ${UNASSIGNED_REFRESH_SECONDS}${NBSP}s`);

      await tick();
      expectQueue().flush({ items: [A], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1']);
    });

    it.each([401, 403])(
      'après un refus %i, aucun mode de relecture n’est affiché ni annoncé (#337)',
      async (status) => {
        await load([A, B]);
        await goLive([A, B]);
        // Session rouverte : resynchronisation, refusée.
        realtime.open();
        await settle();
        expectQueue().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();

        expect(modeOf()).toBe('paused');
        expect(typed(root.querySelector('[data-testid="unassigned-mode"] .mode-badge'))).toBe(
          'Relecture automatique suspendue',
        );
        expect(typed(root)).not.toContain('est relue toutes les');

        realtime.drop();
        await settle();
        expect(modeOf()).toBe('paused');
        expect(await modeAnnounced()).toBe('');
        expect(ids()).toEqual([]);

        // Ni relecture ni ligne sans geste de l'utilisateur, minuteur et flux compris.
        await push(newer(B, { status: 'DISPATCH_OPERATEUR' }));
        await tick();
        noQueueRead();
        expect(ids()).toEqual([]);
      },
    );
  });

  describe('refus d’accès', () => {
    it.each([401, 403])(
      'après un refus %i, l’abonnement est fermé, et « Réessayer » le rouvre quand la lecture réussit',
      async (status) => {
        await load([A, B]);
        await goLive([A, B]);
        expect(realtime.listeners).toBe(1);

        realtime.open();
        await settle();
        expectQueue().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();
        expect(ids()).toEqual([]);
        expect(realtime.listeners).toBe(0);

        // Un message poussé n'atteint plus la page : ni ligne, ni dernier état connu.
        await push(waiting('r-9', '2026-11-28T10:30:00Z', { revision: 1 }));
        expect(ids()).toEqual([]);

        // Lecture complète réussie : l'abonnement est rouvert, et les messages s'appliquent.
        (
          root.querySelector('[data-testid="unassigned-refresh"]') as HTMLButtonElement | null
        )?.click();
        await settle();
        expectQueue().flush({ items: [A, B], nextCursor: null });
        await settle();
        expect(realtime.listeners).toBe(1);
        await push(newer(A, { status: 'ACCEPTEE' }));
        expect(ids()).toEqual(['r-2']);
      },
    );
  });

  describe('refus de la page suivante', () => {
    it.each([401, 403])(
      'un refus %i de « Afficher plus » ferme l’abonnement : aucune ligne n’est ajoutée par un message',
      async (status) => {
        await load([A], 'curseur-2');
        await goLive([A], 'curseur-2');
        expect(realtime.listeners).toBe(1);

        (
          Array.from(root.querySelectorAll('button')).find(
            (item) => text(item) === 'Afficher plus',
          ) as HTMLButtonElement
        ).click();
        await settle();
        expectQueue().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: 'Refus',
        });
        await settle();

        expect(ids()).toEqual([]);
        expect(realtime.listeners).toBe(0);
        await push(waiting('r-9', '2026-11-28T09:30:00Z', { revision: 1 }));
        expect(ids()).toEqual([]);
        noQueueRead();
      },
    );
  });

  describe('file', () => {
    it('ne relit plus toutes les 30 s en direct, et reprend pendant une coupure', async () => {
      await load([A, B]);
      await goLive([A, B]);

      await tick();
      await tick();
      noQueueRead();

      realtime.drop();
      await settle();
      await tick();
      expectQueue().flush({ items: [A, B, C], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1', 'r-2', 'r-3']);

      // Reconnexion : relecture, puis mises à jour poussées sans nouvelle relecture périodique.
      await goLive([A, B, C]);
      await tick();
      noQueueRead();
    });

    it('ajoute une demande qui passe à DISPATCH_OPERATEUR à sa place, sans relecture, et l’annonce une fois', async () => {
      await load([A, C]);
      await goLive([A, C]);

      const middle = waiting('r-9', '2026-11-28T10:05:00Z', { revision: 1 });
      const last = waiting('r-10', '2026-11-28T10:25:00Z', { revision: 1 });
      await push(middle);
      await push(last);

      expect(ids()).toEqual(['r-1', 'r-9', 'r-3', 'r-10']);
      expect(text(row('r-9'))).toContain('Client DÉMO r-9');
      expect(text(row('r-9'))).toContain('Départ r-9 (démo)');
      expect(text(row('r-9'))).toContain('Arrivée r-9 (démo)');
      expect(text(row('r-9'))).toContain('500 FCFA');
      expect(text(row('r-9'))).toContain('Attribuer');
      noQueueRead();
      await new Promise((resolve) => setTimeout(resolve, UNASSIGNED_PUSH_ANNOUNCE_MS));
      expect(await announced()).toBe('Liste mise à jour en direct : 4 demandes en attente.');
    });

    it('retire une demande attribuée ou annulée ailleurs, et l’annonce', async () => {
      await load([A, B, C]);
      await goLive([A, B, C]);

      await push(newer(B, { status: 'ACCEPTEE' }));
      expect(ids()).toEqual(['r-1', 'r-3']);
      await push(newer(C, { status: 'ANNULEE' }));
      expect(ids()).toEqual(['r-1']);
      noQueueRead();
      await new Promise((resolve) => setTimeout(resolve, UNASSIGNED_PUSH_ANNOUNCE_MS));
      expect(await announced()).toBe('Liste mise à jour en direct : 1 demande en attente.');
    });

    it('annonce l’arrivée de la dernière demande attribuée : plus aucune demande', async () => {
      await load([A]);
      await goLive([A]);
      await push(newer(A, { status: 'ACCEPTEE' }));
      expect(ids()).toEqual([]);
      expect(text(root.querySelector('[data-testid="unassigned-empty"]'))).toContain(
        'Aucune demande sans chauffeur',
      );
      await new Promise((resolve) => setTimeout(resolve, UNASSIGNED_PUSH_ANNOUNCE_MS));
      expect(await announced()).toBe(
        'Liste mise à jour en direct : plus aucune demande en attente.',
      );
    });

    it('met à jour la ligne (RIDE_UPDATED), sans relecture ni annonce', async () => {
      await load([A, B]);
      await goLive([A, B]);
      const before = await announced();

      await push(
        newer(B, {
          dropoff: { point: { lat: 12.58, lng: -16.27 }, label: 'Nouvelle arrivée (démo)' },
        }),
        'RIDE_UPDATED',
      );

      expect(text(row('r-2'))).toContain('Nouvelle arrivée (démo)');
      expect(ids()).toEqual(['r-1', 'r-2']);
      noQueueRead();
      expect(await announced()).toBe(before);
    });

    it('ignore une course qui n’attend pas l’opérateur', async () => {
      await load([A]);
      await goLive([A]);

      await push(waiting('r-7', '2026-11-28T10:10:00Z', { status: 'RECHERCHE', revision: 1 }));
      await push(waiting('r-8', '2026-11-28T10:11:00Z', { status: 'DEMANDEE', revision: 1 }));

      expect(ids()).toEqual(['r-1']);
    });

    it('ignore un message plus ancien ou identique à la ligne affichée', async () => {
      await load([A, B]);
      await goLive([A, B]);

      await push(newer(B, { status: 'ACCEPTEE' }));
      expect(ids()).toEqual(['r-1']);
      // En retard : revision inférieure, même si version est plus grande. La course ne revient pas.
      await push({ ...B, version: B.version + 5 });
      expect(ids()).toEqual(['r-1']);

      // Identique à la ligne affichée : ignoré, la ligne n'est pas remplacée.
      const edited = newer(A, { dropoff: null });
      await push(edited);
      await push({ ...edited, dropoff: { point: { lat: 1, lng: 2 }, label: 'Autre (démo)' } });
      expect(text(row('r-1'))).not.toContain('Autre (démo)');
    });

    it('une réponse REST plus ancienne qu’un message reçu garde l’état poussé', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await push(
        newer(B, {
          dropoff: { point: { lat: 12.58, lng: -16.27 }, label: 'Arrivée poussée (démo)' },
        }),
      );

      (document.activeElement as HTMLElement | null)?.blur();
      (root.querySelector('[data-testid="unassigned-refresh"]') as HTMLButtonElement).click();
      await settle();
      // Réponse partie avant le message : plus ancienne que l'état connu.
      expectQueue().flush({ items: [A, B], nextCursor: null });
      await settle();

      expect(text(row('r-2'))).toContain('Arrivée poussée (démo)');
    });

    it('applique à la réponse les messages reçus pendant une lecture', async () => {
      await load([A, B]);
      await goLive([A, B]);
      (root.querySelector('[data-testid="unassigned-refresh"]') as HTMLButtonElement).click();
      await settle();

      // Pendant la lecture : B attribuée ailleurs, D nouvelle.
      await push(newer(B, { status: 'ACCEPTEE' }));
      await push(waiting('r-9', '2026-11-28T10:30:00Z', { revision: 1 }));
      expectQueue().flush({ items: [A, B], nextCursor: null });
      await settle();

      expect(ids()).toEqual(['r-1', 'r-9']);
    });

    it('ne journalise rien dans la console, ni le nom ni le numéro du client', async () => {
      const spies = (['log', 'info', 'debug', 'warn', 'error'] as const).map((name) =>
        vi.spyOn(console, name).mockImplementation(() => undefined),
      );
      try {
        await load([A]);
        await goLive([A]);
        await push(waiting('r-9', '2026-11-28T10:30:00Z', { revision: 1 }));
        await push(newer(A, { status: 'ACCEPTEE' }));
        realtime.drop();
        await settle();
        for (const spy of spies) {
          expect(spy).not.toHaveBeenCalled();
        }
      } finally {
        spies.forEach((spy) => spy.mockRestore());
      }
    });

    it('déplace le focus quand la ligne qui l’avait sort de la liste', async () => {
      await load([A, B]);
      await goLive([A, B]);
      (root.querySelector('[data-assign-ride="r-1"]') as HTMLButtonElement).focus();

      await push(newer(A, { status: 'ACCEPTEE' }));
      await settle();

      expect(ids()).toEqual(['r-2']);
      expect(document.activeElement).toBe(root.querySelector('[data-assign-ride="r-2"]'));
    });
  });

  describe('pagination', () => {
    it('ignore une demande plus récente que la page lue, et ajoute une demande placée avant', async () => {
      await load([A, B], 'curseur-2');
      await goLive([A, B], 'curseur-2');

      await push(waiting('r-9', '2026-11-28T10:40:00Z', { revision: 1 }));
      expect(ids()).toEqual(['r-1', 'r-2']);

      await push(waiting('r-8', '2026-11-28T09:30:00Z', { revision: 1 }));
      expect(ids()).toEqual(['r-1', 'r-8', 'r-2']);
    });

    it('en direct avec plusieurs pages, rien n’est suspendu : ni note, ni annonce de suspension', async () => {
      await load([A], 'curseur-2');
      await goLive([A], 'curseur-2');
      (
        Array.from(root.querySelectorAll('button')).find(
          (item) => text(item) === 'Afficher plus',
        ) as HTMLButtonElement
      ).click();
      await settle();
      expectQueue().flush({ items: [B], nextCursor: null });
      await settle();

      expect(root.querySelector('.read-at-note')).toBeNull();
      expect(await announced()).not.toContain('suspendue');
    });

    it('à la resynchronisation, revient à la première page et l’annonce', async () => {
      await load([A], 'curseur-2');
      (
        Array.from(root.querySelectorAll('button')).find(
          (item) => text(item) === 'Afficher plus',
        ) as HTMLButtonElement
      ).click();
      await settle();
      expectQueue().flush({ items: [B], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1', 'r-2']);

      realtime.open();
      await settle();
      expectQueue().flush({ items: [A, B], nextCursor: null });
      await settle();

      expect(await announced()).toBe(
        'Liste resynchronisée avec le direct : retour à la première page, 2 demandes en attente.',
      );
    });
  });

  describe('volet ouvert', () => {
    it('n’ajoute ni ne retire aucune ligne derrière un volet, relit la liste à sa fermeture', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await openCancel('r-2');

      await push(waiting('r-9', '2026-11-28T10:30:00Z', { revision: 1 }));
      await push(newer(A, { status: 'ACCEPTEE' }));

      // La demande 9 n'est pas ajoutée, la demande 1 reste affichée avec son nouvel état.
      expect(ids()).toEqual(['r-1', 'r-2']);
      await tick();
      // Seul le contrôle d'accès du volet lit la file, une ligne à la fois.
      const probe = expectQueue();
      expect(probe.request.params.get('limit')).toBe('1');
      probe.flush({ items: [], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1', 'r-2']);

      (
        Array.from(dialog()?.querySelectorAll('button') ?? []).find(
          (item) => text(item) === 'Garder la course',
        ) as HTMLButtonElement | undefined
      )?.click();
      await settle();
      expect(dialog()).toBeNull();
      expectQueue().flush({ items: [B, waiting('r-9', '2026-11-28T10:30:00Z')], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-2', 'r-9']);
    });

    it('attribution : la course prise ailleurs le dit clairement et ne propose plus d’attribuer', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await openAssign('r-2');
      expect(dialog()?.querySelector('[data-testid="assign-drivers"]')).not.toBeNull();

      await push(newer(B, { status: 'ACCEPTEE' }));

      const message = dialog()?.querySelector('[data-testid="assign-no-longer-awaiting"]');
      expect(typed(message)).toBe(
        `Cette course n'attend plus d'attribution${NBSP}: elle vient d'être attribuée, annulée ou modifiée depuis un autre poste. Fermez ce volet${NBSP}: la liste des demandes est à jour.`,
      );
      expect(message?.getAttribute('role')).toBe('status');
      expect(document.activeElement).toBe(message);
      expect(dialog()?.querySelector('[data-testid="assign-drivers"]')).toBeNull();
      expect(dialog()?.querySelector('input[type="radio"]')).toBeNull();
      const labels = Array.from(dialog()?.querySelectorAll('button') ?? []).map((item) =>
        text(item),
      );
      expect(labels).not.toContain('Attribuer la course');
      expect(closeButton()).toBeDefined();
      // La ligne ouverte reste derrière le volet, avec le nouvel état.
      expect(ids()).toEqual(['r-1', 'r-2']);
    });

    it('attribution : à la fermeture, la liste est relue et la course n’y est plus', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await openAssign('r-2');
      await push(newer(B, { status: 'ACCEPTEE' }));
      noQueueRead();

      closeButton()?.click();
      await settle();

      expect(dialog()).toBeNull();
      expectQueue().flush({ items: [A], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1']);
      expect(document.activeElement).toBe(root.querySelector('[data-assign-ride="r-1"]'));
    });

    it('attribution : une course encore en attente garde le choix des chauffeurs', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await openAssign('r-2');

      // Mise à jour d'une autre information : la course attend toujours l'opérateur.
      await push(newer(B, { dropoff: null }), 'RIDE_UPDATED');

      expect(dialog()?.querySelector('[data-testid="assign-no-longer-awaiting"]')).toBeNull();
      expect(dialog()?.querySelector('[data-testid="assign-drivers"]')).not.toBeNull();
    });

    it('attribution par cet opérateur : le message de l’attribution reçu avant la réponse n’efface pas le volet', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await openAssign('r-2');
      (dialog()?.querySelector('[data-driver="d-1"] input') as HTMLInputElement).click();
      await settle();
      dialog()?.querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      const request = http.expectOne(
        (r) => r.method === 'PUT' && r.url === '/api/v1/dispatch/rides/r-2/assignment',
      );

      const accepted = newer(B, {
        status: 'ACCEPTEE',
        driver: { id: 'd-1', firstName: 'Aliou', lastName: 'Démo' },
      });
      await push(accepted);
      expect(dialog()?.querySelector('[data-testid="assign-no-longer-awaiting"]')).toBeNull();
      expect(dialog()?.querySelector('[data-testid="assign-drivers"]')).not.toBeNull();

      request.flush(accepted);
      await settle();

      expect(dialog()).toBeNull();
      expect(ids()).toEqual(['r-1']);
      expect(text(root.querySelector('.notice-zone'))).toContain('Course attribuée à');
      // Un message a été retenu pendant le volet : la liste est relue à sa fermeture, et la course
      // attribuée n'y revient pas.
      expectQueue().flush({ items: [A], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1']);
    });

    it('annulation : la course prise ailleurs est signalée avec son nouveau statut', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await openCancel('r-2');
      expect(dialog()?.querySelector('[data-testid="cancel-no-longer-awaiting"]')).toBeNull();

      await push(newer(B, { status: 'ACCEPTEE' }));

      expect(typed(dialog()?.querySelector('[data-testid="cancel-no-longer-awaiting"]'))).toBe(
        `Cette course n'attend plus d'attribution${NBSP}: son statut est maintenant «${NBSP}Acceptée${NBSP}». Vérifiez le récapitulatif avant d'annuler.`,
      );
      expect(text(dialog()?.querySelector('[data-testid="cancel-ride-recap"]'))).toContain(
        'Acceptée',
      );
    });

    it('resynchronisation en direct : un volet ouvert reporte la relecture à sa fermeture', async () => {
      await load([A, B]);
      await openCancel('r-1');

      realtime.open();
      await settle();
      noQueueRead();

      (
        Array.from(dialog()?.querySelectorAll('button') ?? []).find(
          (item) => text(item) === 'Garder la course',
        ) as HTMLButtonElement
      ).click();
      await settle();
      expectQueue().flush({ items: [A, B, C], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1', 'r-2', 'r-3']);
      expect(summary()).toContain('3 demandes en attente');
    });
  });
});
