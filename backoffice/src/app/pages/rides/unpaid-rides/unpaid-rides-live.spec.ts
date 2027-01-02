import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../../testing/fake-realtime';
import { problem } from '../../../../testing/fleet-fixtures';
import { payment, unpaidRide } from '../../../../testing/payment-fixtures';
import { ride } from '../../../../testing/ride-fixtures';
import { UnpaidRide } from '../../../api/payment.models';
import { Ride } from '../../../api/ride.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { FLEET_RIDES_TOPIC, RealtimeEnvelope } from '../../../realtime/realtime.service';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import {
  UNPAID_ACCESS_CHECK_SECONDS,
  UNPAID_PUSH_ANNOUNCE_MS,
  UNPAID_REFRESH_SECONDS,
  UnpaidRides,
} from './unpaid-rides';
import { discardSupportAlerts } from '../../../../testing/support-banner';

const UNPAID_URL = '/api/v1/payments/unpaid-rides';
const RIDE_URL = '/api/v1/rides';
const NOW = new Date('2026-11-30T10:30:00Z');
const NBSP = '\u00a0';

/** Course terminée non payée (sans paiement, dans le délai), `revision` 4. */
function unpaid(id: string, completedAt: string, overrides: Partial<UnpaidRide> = {}): UnpaidRide {
  return unpaidRide({
    ride: ride({
      id,
      status: 'TERMINEE',
      paymentMethod: 'WAVE',
      driver: { id: 'd-1', firstName: 'Modou', lastName: 'DÉMO' },
      vehicle: { id: 'v-1', plateNumber: `DEMO-${id}`, fleetNumber: '01' },
      amountDueXof: 1500,
      completedAt,
      revision: 4,
    }),
    ...overrides,
  });
}

const A = unpaid('r-1', '2026-11-30T08:00:00Z');
const B = unpaid('r-2', '2026-11-30T09:00:00Z', {
  lastPayment: payment({ rideId: 'r-2', status: 'FAILED' }),
});
const C = unpaid('r-3', '2026-11-30T10:00:00Z');

/** Même course, état plus récent (`revision` supérieure). */
function newer(item: UnpaidRide | Ride, changes: Partial<Ride> = {}): Ride {
  const base = 'ride' in item ? item.ride : item;
  return { ...base, ...changes, revision: base.revision + 1 };
}

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

/** Texte tel qu'écrit : espaces ordinaires réduites, espaces insécables gardées. */
function typed(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/[ \t\n\r]+/g, ' ').trim();
}

describe('Courses non payées : mises à jour poussées (/topic/fleet/rides)', () => {
  let fixture: ComponentFixture<UnpaidRides>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let realtime: FakeRealtimeService;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(NOW);
  });

  afterEach(() => {
    discardSupportAlerts(http);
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
      imports: [UnpaidRides],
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
    fixture = TestBed.createComponent(UnpaidRides);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  function expectUnpaid(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === UNPAID_URL);
  }

  function noUnpaidRead() {
    http.expectNone((r) => r.url === UNPAID_URL);
  }

  async function load(items: UnpaidRide[] = [A, B], nextCursor: string | null = null) {
    await render();
    expectUnpaid().flush({ items, nextCursor });
    await settle();
  }

  /** Session ouverte : la page relit la première page (resynchronisation), servie par `items`. */
  async function goLive(items: UnpaidRide[], nextCursor: string | null = null) {
    realtime.open();
    await settle();
    expectUnpaid().flush({ items, nextCursor });
    await settle();
  }

  async function push(item: Ride, type = 'RIDE_STATUS_CHANGED') {
    realtime.pushRide(item, type);
    await settle();
  }

  /** `PAYMENT_TIMEOUT` (`websocket.md`, 3.4) : la course n'est pas modifiée, `revision` est la sienne. */
  async function pushTimeout(item: Ride, extra: Partial<RealtimeEnvelope['data']> = {}) {
    realtime.push(
      {
        type: 'PAYMENT_TIMEOUT',
        messageId: `timeout-${item.id}-${item.revision}-${Math.random()}`,
        sentAt: '2026-11-30T10:31:00Z',
        data: {
          rideId: item.id,
          revision: item.revision,
          paymentMethod: item.paymentMethod,
          amountDueXof: item.amountDueXof,
          deadlineAt: '2026-11-30T10:30:30Z',
          lastPaymentStatus: null,
          ride: item,
          ...extra,
        },
      },
      FLEET_RIDES_TOPIC,
    );
    await settle();
  }

  async function tick() {
    vi.advanceTimersByTime(UNPAID_REFRESH_SECONDS * 1000);
    await settle();
  }

  function ids(): string[] {
    return Array.from(root.querySelectorAll('[data-unpaid-detail]')).map(
      (item) => item.getAttribute('data-unpaid-detail') ?? '',
    );
  }

  function rows(): number {
    return root.querySelectorAll('tbody tr').length;
  }

  function rowOf(id: string): HTMLElement {
    return root.querySelector(`[data-unpaid-detail="${id}"]`)?.closest('tr') as HTMLElement;
  }

  function overdueOf(id: string): string {
    return text(rowOf(id).querySelector('[data-testid="unpaid-overdue"]'));
  }

  function modeText(): string {
    return typed(root.querySelector('[data-testid="unpaid-mode"]'));
  }

  function modeOf(): string | null {
    return root.querySelector('[data-testid="unpaid-mode"]')?.getAttribute('data-mode') ?? null;
  }

  async function announced(testid = 'unpaid-announce'): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    return text(root.querySelector(`[data-testid="${testid}"]`));
  }

  async function pushAnnounced(): Promise<string> {
    await new Promise((resolve) =>
      setTimeout(resolve, UNPAID_PUSH_ANNOUNCE_MS + 2 * ANNOUNCE_DELAY_MS),
    );
    await settle();
    return text(root.querySelector('[data-testid="unpaid-announce"]'));
  }

  describe('abonnement', () => {
    it('s’abonne à /topic/fleet/rides et se désabonne à la destruction de la page', async () => {
      await load();
      expect(realtime.watched).toEqual([FLEET_RIDES_TOPIC]);
      expect(realtime.listeners).toBe(1);
      expect(realtime.sessionListeners).toBe(1);

      fixture.destroy();

      expect(realtime.listeners).toBe(0);
      expect(realtime.sessionListeners).toBe(0);
    });

    it('relit la première page à chaque ouverture de session, sans l’effacer', async () => {
      await load([A, B]);
      realtime.open();
      await settle();

      expect(ids()).toEqual(['r-1', 'r-2']);
      expectUnpaid().flush({ items: [A, B, C], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1', 'r-2', 'r-3']);
    });

    it('relit de nouveau la première page à chaque reconnexion', async () => {
      await load([A, B]);
      await goLive([A, B]);
      realtime.drop();
      await settle();
      // Pendant la coupure : une course payée, que le courtier ne rejoue pas.
      realtime.open();
      await settle();
      expectUnpaid().flush({ items: [B], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-2']);
    });
  });

  describe('mode', () => {
    it('dit le mode actif sous l’introduction et n’annonce que ses changements', async () => {
      await load([A, B]);
      expect(modeOf()).toBe('pending');
      expect(root.querySelector('[data-testid="unpaid-mode"] .mode-badge')?.classList).toContain(
        'mode-pending',
      );
      expect(modeText()).toBe(
        `Connexion au direct… «${NBSP}Actualiser${NBSP}» relit la liste à tout moment.`,
      );

      // Premier mode établi à l'ouverture de la page : dit par la ligne du mode, pas annoncé.
      await goLive([A, B]);
      expect(modeOf()).toBe('live');
      expect(root.querySelector('[data-testid="unpaid-mode"] .mode-badge')?.classList).toContain(
        'mode-live',
      );
      expect(typed(root.querySelector('[data-testid="unpaid-mode"] .mode-badge'))).toBe(
        'En direct',
      );
      expect(await announced('unpaid-mode-announce')).toBe('');

      realtime.drop();
      await settle();
      expect(modeOf()).toBe('fallback');
      expect(modeText()).toContain(
        `Relecture toutes les ${UNPAID_REFRESH_SECONDS}${NBSP}s Le direct est indisponible`,
      );
      const zone = root.querySelector('[data-testid="unpaid-mode-announce"]');
      expect(zone?.getAttribute('role')).toBe('status');
      expect(zone?.getAttribute('aria-live')).toBe('polite');
      expect(await announced('unpaid-mode-announce')).toBe(
        `Mises à jour en direct interrompues : la liste est relue toutes les ${UNPAID_REFRESH_SECONDS} secondes.`,
      );

      await goLive([A, B]);
      expect(await announced('unpaid-mode-announce')).toBe(
        `Mises à jour en direct rétablies : chaque changement de course s'affiche dès qu'il a lieu.`,
      );
    });

    it('revient à la relecture toutes les 30 s quand l’abonnement est refusé', async () => {
      await load([A, B]);
      await goLive([A, B]);
      realtime.refuse(FLEET_RIDES_TOPIC);
      await settle();
      expect(modeOf()).toBe('fallback');

      await tick();
      expectUnpaid().flush({ items: [A], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1']);
    });
  });

  describe('flux', () => {
    it('entrée : TERMINEE d’une course absente relit la première page (dernier paiement)', async () => {
      await load([A, B]);
      await goLive([A, B]);

      await push(newer(C, {}), 'RIDE_STATUS_CHANGED');
      // Le message ne porte pas le dernier paiement : la page est relue, la ligne vient d'elle.
      expectUnpaid().flush({
        items: [
          A,
          B,
          { ...C, ride: newer(C), lastPayment: payment({ rideId: 'r-3', status: 'PENDING' }) },
        ],
        nextCursor: null,
      });
      await settle();

      expect(ids()).toEqual(['r-1', 'r-2', 'r-3']);
      expect(text(rowOf('r-3').querySelector('[data-testid="unpaid-last-payment"]'))).toContain(
        'En attente',
      );
      expect(await announced()).toBe('Liste relue : 3 courses non payées.');
    });

    it('sortie : PAYEE retire la ligne, sans relecture, et l’annonce', async () => {
      await load([A, B]);
      await goLive([A, B]);

      await push(newer(B, { status: 'PAYEE' }));

      expect(ids()).toEqual(['r-1']);
      noUnpaidRead();
      expect(await pushAnnounced()).toBe(
        'Liste mise à jour en direct : 1 course non payée, dont 0 avec délai dépassé.',
      );
    });

    it('sortie de la dernière ligne : liste vide annoncée', async () => {
      await load([A]);
      await goLive([A]);

      await push(newer(A, { status: 'PAYEE' }));

      expect(ids()).toEqual([]);
      expect(root.querySelector('[data-testid="unpaid-empty"]')).not.toBeNull();
      expect(await pushAnnounced()).toBe(
        'Liste mise à jour en direct : plus aucune course non payée.',
      );
    });

    it('retard : PAYMENT_TIMEOUT marque la course « Délai dépassé », sans relecture', async () => {
      await load([A, B]);
      await goLive([A, B]);
      expect(overdueOf('r-1')).toBe('Dans le délai');

      await pushTimeout(A.ride);

      expect(overdueOf('r-1')).toBe('Délai dépassé');
      expect(overdueOf('r-2')).toBe('Dans le délai');
      expect(ids()).toEqual(['r-1', 'r-2']);
      noUnpaidRead();
      expect(await pushAnnounced()).toBe(
        'Liste mise à jour en direct : 2 courses non payées, dont 1 avec délai dépassé.',
      );
    });

    it('retard : un PAYMENT_TIMEOUT d’une course absente et inconnue relit la première page', async () => {
      await load([A, B]);
      await goLive([A, B]);

      await pushTimeout(C.ride);
      // Course jamais vue : elle a pu entrer dans la liste, la première page le dit.
      expectUnpaid().flush({ items: [A, B], nextCursor: null });
      await settle();

      expect(ids()).toEqual(['r-1', 'r-2']);
    });

    it('retard : filtre « Délai dépassé », un PAYMENT_TIMEOUT d’une course connue mais absente relit la liste', async () => {
      await load([A, B]);
      await goLive([A, B]);
      const select = root.querySelector('#unpaid-overdue') as HTMLSelectElement;
      select.value = 'true';
      select.dispatchEvent(new Event('change'));
      root.querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      const filtered = expectUnpaid();
      expect(filtered.request.params.get('overdue')).toBe('true');
      filtered.flush({ items: [], nextCursor: null });
      await settle();

      // La course se termine : elle est connue de la page, mais pas encore en retard, donc hors filtre.
      const ended = newer(C);
      await push(ended);
      expectUnpaid().flush({ items: [], nextCursor: null });
      await settle();
      expect(ids()).toEqual([]);

      // Son délai est dépassé, même révision : seule la relecture filtrée la fait entrer.
      await pushTimeout(ended);
      const late = expectUnpaid();
      expect(late.request.params.get('overdue')).toBe('true');
      late.flush({ items: [{ ...C, ride: ended, overdue: true }], nextCursor: null });
      await settle();

      expect(ids()).toEqual(['r-3']);
    });

    it('retard : un PAYMENT_TIMEOUT d’une course absente et déjà connue plus récente est ignoré', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await push(newer(C, { status: 'PAYEE' }));
      noUnpaidRead();

      await pushTimeout(C.ride);

      noUnpaidRead();
      expect(ids()).toEqual(['r-1', 'r-2']);
    });

    it('retard : un PAYMENT_TIMEOUT dont la course est plus ancienne que la ligne est ignoré', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await push(newer(A, { amountDueXof: 1600 }));
      expectUnpaid().flush({ items: [A, B], nextCursor: null });
      await settle();

      // `revision` 4 du message, ligne à 5 : le retard se lit sur l'état plus récent.
      await pushTimeout(A.ride);

      expect(overdueOf('r-1')).toBe('Dans le délai');
    });

    it('retard : un PAYMENT_TIMEOUT sans identifiant ou à révision invalide est ignoré', async () => {
      await load([A, B]);
      await goLive([A, B]);

      await pushTimeout(A.ride, { rideId: 12 });
      await pushTimeout(A.ride, { revision: 'x' });

      expect(overdueOf('r-1')).toBe('Dans le délai');
    });

    it('message plus ancien ou identique ignoré par revision', async () => {
      await load([A, B]);
      await goLive([A, B]);

      // Même revision : ignoré, même avec un autre statut.
      await push({ ...B.ride, status: 'PAYEE' });
      expect(ids()).toEqual(['r-1', 'r-2']);
      // Plus ancien : ignoré.
      await push({ ...B.ride, status: 'PAYEE', revision: 3 });
      expect(ids()).toEqual(['r-1', 'r-2']);
      noUnpaidRead();

      // Plus récent : retire la ligne ; un état plus ancien reçu ensuite ne la remet pas.
      await push(newer(B, { status: 'PAYEE' }));
      expect(ids()).toEqual(['r-1']);
      await push({ ...B.ride, revision: 4 });
      expect(ids()).toEqual(['r-1']);
      noUnpaidRead();
    });

    it('une course absente qui n’est pas TERMINEE est ignorée', async () => {
      await load([A, B]);
      await goLive([A, B]);

      await push(ride({ id: 'r-9', status: 'EN_COURSE', revision: 7 }));
      await push(ride({ id: 'r-8', status: 'PAYEE', revision: 7 }));

      expect(ids()).toEqual(['r-1', 'r-2']);
      noUnpaidRead();
    });

    it('une relecture plus ancienne que le dernier état connu ne remet pas une course payée', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await push(newer(B, { status: 'PAYEE' }));
      expect(ids()).toEqual(['r-1']);

      // Lecture lancée avant le paiement, répondue après le message.
      realtime.open();
      await settle();
      expectUnpaid().flush({ items: [A, B], nextCursor: null });
      await settle();

      expect(ids()).toEqual(['r-1']);
    });

    it('messages reçus pendant une lecture : appliqués à sa réponse', async () => {
      await load([A, B]);
      await goLive([A, B]);

      realtime.open();
      await settle();
      const reading = expectUnpaid();
      await push(newer(B, { status: 'PAYEE' }));
      await pushTimeout(A.ride);
      // Rien n'est appliqué avant la réponse.
      expect(ids()).toEqual(['r-1', 'r-2']);

      reading.flush({ items: [A, B], nextCursor: null });
      await settle();

      expect(ids()).toEqual(['r-1']);
      expect(overdueOf('r-1')).toBe('Délai dépassé');
    });

    it('une révision de plus d’une ligne affichée relit la première page (dernier paiement)', async () => {
      await load([A, B]);
      await goLive([A, B]);

      await push(newer(A, { amountDueXof: 1500 }), 'RIDE_UPDATED');
      expectUnpaid().flush({
        items: [
          { ...A, ride: newer(A), lastPayment: payment({ rideId: 'r-1', status: 'PENDING' }) },
          B,
        ],
        nextCursor: null,
      });
      await settle();

      expect(text(rowOf('r-1').querySelector('[data-testid="unpaid-last-payment"]'))).toContain(
        'En attente',
      );
    });
  });

  describe('pagination', () => {
    it('une course terminée après la dernière ligne lue, d’autres pages restant, n’est pas relue', async () => {
      await load([A, B], 'p2');
      await goLive([A, B], 'p2');

      await push(newer(C, {}));

      noUnpaidRead();
      expect(ids()).toEqual(['r-1', 'r-2']);
    });

    it('une course terminée avant la dernière ligne lue relit la première page', async () => {
      await load([B, C], 'p2');
      await goLive([B, C], 'p2');

      await push(newer(A, {}));
      expectUnpaid().flush({ items: [{ ...A, ride: newer(A) }, B, C], nextCursor: 'p2' });
      await settle();

      expect(ids()).toEqual(['r-1', 'r-2', 'r-3']);
    });

    it('à la resynchronisation, la liste revient à la première page et l’annonce', async () => {
      await load([A, B], 'p2');
      await goLive([A, B], 'p2');
      (root.querySelector('.more button') as HTMLButtonElement).click();
      await settle();
      http
        .expectOne((r) => r.url === UNPAID_URL && r.params.get('cursor') === 'p2')
        .flush({ items: [C], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1', 'r-2', 'r-3']);

      realtime.open();
      await settle();
      expectUnpaid().flush({ items: [A, B], nextCursor: 'p2' });
      await settle();

      expect(ids()).toEqual(['r-1', 'r-2']);
      expect(await announced()).toBe(
        'Liste resynchronisée avec le direct : retour à la première page, 2 courses non payées.',
      );
    });
  });

  describe('repli en relecture périodique', () => {
    it('relit la première page toutes les 30 s hors direct, sans effacer la liste', async () => {
      await load([A, B]);
      await tick();
      expect(ids()).toEqual(['r-1', 'r-2']);
      expectUnpaid().flush({ items: [A, B, C], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1', 'r-2', 'r-3']);
    });

    it('ne relit rien en direct, et reprend à la coupure', async () => {
      await load([A, B]);
      await goLive([A, B]);

      await tick();
      noUnpaidRead();

      realtime.drop();
      await settle();
      await tick();
      expectUnpaid().flush({ items: [A], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1']);
    });

    it('ne relit pas pendant que plusieurs pages sont affichées, et le dit une fois', async () => {
      await load([A, B], 'p2');
      (root.querySelector('.more button') as HTMLButtonElement).click();
      await settle();
      http
        .expectOne((r) => r.params.get('cursor') === 'p2')
        .flush({ items: [C], nextCursor: null });
      await settle();
      expect(await announced()).toBe(
        'Page suivante affichée. Relecture automatique suspendue tant que plusieurs pages sont affichées : utilisez « Actualiser ».',
      );

      await tick();
      noUnpaidRead();
    });

    it('en direct, une resynchronisation en échec est réessayée au tour suivant', async () => {
      await load([A, B]);
      realtime.open();
      await settle();
      expectUnpaid().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();
      expect(ids()).toEqual(['r-1', 'r-2']);
      expect(root.querySelector('.read-at-warning')).not.toBeNull();

      await tick();
      expectUnpaid().flush({ items: [A, B, C], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1', 'r-2', 'r-3']);
      expect(root.querySelector('.read-at-warning')).toBeNull();
    });

    it('ne relit pas onglet masqué', async () => {
      await load([A, B]);
      const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
      try {
        await tick();
        noUnpaidRead();
      } finally {
        visibility.mockRestore();
      }
    });
  });

  describe('volet de détail ouvert', () => {
    async function openDetail(id: string) {
      (root.querySelector(`[data-unpaid-detail="${id}"]`) as HTMLButtonElement).click();
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDE_URL}/${id}`)
        .flush({ ...A.ride, id });
      await settle();
      // Paiements et historique du volet : pages vides.
      http
        .match(
          (r) => r.url === `${RIDE_URL}/${id}/payments` || r.url === `${RIDE_URL}/${id}/events`,
        )
        .forEach((request) => request.flush({ items: [], nextCursor: null }));
      await settle();
    }

    async function closeDrawer() {
      const close = Array.from(root.querySelectorAll('dialog button')).find(
        (item) => text(item) === 'Fermer',
      ) as HTMLButtonElement;
      close.click();
      await settle();
    }

    it('garde la ligne payée derrière le volet et relit la liste à sa fermeture', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await openDetail('r-2');

      await push(newer(B, { status: 'PAYEE' }));
      expect(ids()).toEqual(['r-1', 'r-2']);
      noUnpaidRead();

      await closeDrawer();
      expectUnpaid().flush({ items: [A], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1']);
    });

    it('n’ajoute pas de ligne derrière le volet : relecture à la fermeture', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await openDetail('r-1');

      await push(newer(C, {}));
      noUnpaidRead();

      await closeDrawer();
      expectUnpaid().flush({ items: [A, B, { ...C, ride: newer(C) }], nextCursor: null });
      await settle();
      expect(ids()).toEqual(['r-1', 'r-2', 'r-3']);
    });

    it('marque le retard même volet ouvert, et garde le contrôle d’accès du volet', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await openDetail('r-1');

      await pushTimeout(A.ride);
      expect(overdueOf('r-1')).toBe('Délai dépassé');

      // Contrôle d'accès inchangé : le détail est relu à la cadence de « Courses », la liste pas.
      vi.advanceTimersByTime(UNPAID_ACCESS_CHECK_SECONDS * 1000);
      await settle();
      http.expectOne((r) => r.method === 'GET' && r.url === `${RIDE_URL}/r-1`).flush({ ...A.ride });
      noUnpaidRead();
    });

    it('refus 403 du contrôle d’accès : liste effacée, abonnement fermé, plus aucun message', async () => {
      await load([A, B]);
      await goLive([A, B]);
      await openDetail('r-1');

      vi.advanceTimersByTime(UNPAID_ACCESS_CHECK_SECONDS * 1000);
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDE_URL}/r-1`)
        .flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(realtime.listeners).toBe(0);
      expect(ids()).toEqual([]);
      expect(root.querySelector('[data-testid="unpaid-error"]')).not.toBeNull();
      expect(modeOf()).toBe('paused');
      await push(newer(C, {}));
      await tick();
      noUnpaidRead();
      expect(ids()).toEqual([]);
    });
  });

  describe('refus d’accès', () => {
    it.each([401, 403])(
      'refus %i d’une relecture : liste effacée, abonnement fermé, plus de relecture',
      async (status) => {
        await load([A, B]);
        await goLive([A, B]);
        realtime.open();
        await settle();
        expectUnpaid().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();

        expect(ids()).toEqual([]);
        expect(realtime.listeners).toBe(0);
        expect(modeOf()).toBe('paused');
        expect(typed(root.querySelector('[data-testid="unpaid-mode"] .mode-badge'))).toBe(
          'Relecture automatique suspendue',
        );

        realtime.drop();
        await settle();
        expect(modeOf()).toBe('paused');
        expect(await announced('unpaid-mode-announce')).toBe('');
        await push(newer(C, {}));
        await tick();
        noUnpaidRead();
        expect(ids()).toEqual([]);
      },
    );

    it.each([401, 403])(
      'refus %i de « Afficher plus » : liste effacée, abonnement fermé',
      async (status) => {
        await load([A, B], 'p2');
        await goLive([A, B], 'p2');
        (root.querySelector('.more button') as HTMLButtonElement).click();
        await settle();
        http
          .expectOne((r) => r.url === UNPAID_URL && r.params.get('cursor') === 'p2')
          .flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
            status,
            statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
          });
        await settle();

        expect(ids()).toEqual([]);
        expect(root.querySelector('[data-testid="unpaid-error"]')).not.toBeNull();
        expect(realtime.listeners).toBe(0);
        expect(modeOf()).toBe('paused');
        await push(newer(C, {}));
        await tick();
        noUnpaidRead();
        expect(ids()).toEqual([]);
      },
    );

    it('aucune annonce groupée ne part après un refus', async () => {
      await load([A, B]);
      await goLive([A, B]);
      // Retrait en attente d'annonce (regroupée sur 2 s), puis refus d'une relecture.
      await push(newer(B, { status: 'PAYEE' }));
      realtime.open();
      await settle();
      expectUnpaid().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(await pushAnnounced()).toBe('');
      expect(ids()).toEqual([]);
    });

    it('sans rôle admis à /topic/fleet/rides (ADMIN) : aucun abonnement, aucun message appliqué', async () => {
      await render(['ADMIN']);
      expectUnpaid().flush({ items: [A, B], nextCursor: null });
      await settle();

      expect(realtime.watched).toEqual([]);
      expect(realtime.listeners).toBe(0);
      expect(realtime.sessionListeners).toBe(0);
      await push(newer(B, { status: 'PAYEE' }));
      await pushTimeout(A.ride);
      expect(rows()).toBe(2);
      expect(root.querySelector('.overdue-yes')).toBeNull();
      // Relecture périodique, comme avant le direct.
      await tick();
      expectUnpaid().flush({ items: [A], nextCursor: null });
      await settle();
      expect(rows()).toBe(1);
    });

    it('« Réessayer » après un refus rouvre l’abonnement', async () => {
      await load([A, B]);
      await goLive([A, B]);
      realtime.open();
      await settle();
      expectUnpaid().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();
      expect(realtime.listeners).toBe(0);

      realtime.mode.set('live');
      (root.querySelector('[data-testid="unpaid-refresh"]') as HTMLButtonElement).click();
      await settle();
      expectUnpaid().flush({ items: [A], nextCursor: null });
      await settle();

      expect(realtime.listeners).toBe(1);
      expect(ids()).toEqual(['r-1']);
    });
  });
});
