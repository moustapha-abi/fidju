import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { expectBackHome, expectNoBackHome } from '../../../../testing/back-home';
import { problem } from '../../../../testing/fleet-fixtures';
import { payment } from '../../../../testing/payment-fixtures';
import { Payment, PaymentFailureReason } from '../../../api/payment.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import { RIDE_PAYMENT_REASON_ROLES, RIDE_PAYMENT_ROLES } from '../ride-format';
import { RIDE_PAYMENTS_PAGE_SIZE, RidePayments } from './ride-payments';
import { RidePaymentsFeed } from './ride-payments-feed';

const RIDE_ID = '0193f0c2-0000-7000-8000-0000000000d1';
const PAYMENTS_URL = `/api/v1/rides/${RIDE_ID}/payments`;

/** Motif fictif, texte libre du chauffeur, avec du HTML qui ne doit jamais être interprété. */
const REASON = 'Monnaie rendue en moins <b>ne pas interpréter</b>';

/** Wave d'abord abandonné, puis encaissement en espèces avec un manque (données fictives). */
const WAVE_CANCELLED = payment({
  id: 'p-1',
  method: 'WAVE',
  status: 'CANCELLED',
  amountXof: 1500,
  amountDueXof: 1500,
  createdAt: '2026-11-08T09:05:00Z',
  completedAt: '2026-11-08T09:20:00Z',
});
const CASH_SHORT = payment({
  id: 'p-2',
  method: 'CASH',
  status: 'SUCCEEDED',
  amountXof: 1400,
  amountDueXof: 1500,
  createdAt: '2026-11-08T09:25:00Z',
  completedAt: '2026-11-08T09:25:00Z',
  discrepancyReason: REASON,
});
const WAVE_PENDING = payment({
  id: 'p-3',
  method: 'WAVE',
  status: 'PENDING',
  amountXof: 1500,
  amountDueXof: 1500,
  createdAt: '2026-11-08T09:30:00Z',
  completedAt: null,
});

/** Texte visible, un espace entre deux éléments. */
function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/[ \t\r\n]+/g, ' ').trim();
}

describe('Courses : paiements d’une course', () => {
  let fixture: ComponentFixture<RidePayments>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function create(roles: readonly BackofficeRole[] = ['OPERATOR']) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [RidePayments],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(RidePayments);
    fixture.componentRef.setInput('rideId', RIDE_ID);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  function expectPayments(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === PAYMENTS_URL);
  }

  async function render(
    items: Payment[],
    options: { nextCursor?: string | null; roles?: readonly BackofficeRole[] } = {},
  ) {
    await create(options.roles);
    expectPayments().flush({ items, nextCursor: options.nextCursor ?? null });
    await settle();
  }

  function cards(): HTMLElement[] {
    return Array.from(root.querySelectorAll<HTMLElement>('[data-ride-payment]'));
  }

  function field(card: Element | undefined, testId: string): string {
    return text(card?.querySelector(`[data-testid="${testId}"]`));
  }

  function button(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (item) => text(item) === label,
    );
  }

  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    const zone = root.querySelector('[data-testid="ride-payments-announce"]');
    expect(zone?.getAttribute('role')).toBe('status');
    expect(zone?.getAttribute('aria-live')).toBe('polite');
    return text(zone);
  }

  afterEach(() => http?.verify());

  describe('rôles', () => {
    it('suit les rôles de listRidePayments au back-office', () => {
      expect(RIDE_PAYMENT_ROLES).toEqual(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN']);
      expect(RIDE_PAYMENT_REASON_ROLES).toEqual(['FLEET_MANAGER', 'ADMIN']);
    });

    for (const role of RIDE_PAYMENT_ROLES) {
      it(`lit les paiements pour le rôle ${role}`, async () => {
        await render([WAVE_PENDING], { roles: [role] });

        expect(cards()).toHaveLength(1);
      });
    }

    it('ne lance aucune lecture et n’affiche rien pour un compte sans rôle de la route', async () => {
      await create([]);

      http.expectNone((r) => r.url.includes('/payments'));
      expect(root.querySelector('[data-testid="ride-payments"]')).toBeNull();
      expect(root.textContent?.trim()).toBe('');
    });
  });

  describe('liste', () => {
    it('lit la première page sans curseur, annonce le chargement, puis le nombre de paiements', async () => {
      await create();

      const request = expectPayments();
      expect(request.request.params.get('limit')).toBe(String(RIDE_PAYMENTS_PAGE_SIZE));
      expect(request.request.params.has('cursor')).toBe(false);
      const section = root.querySelector('[data-testid="ride-payments"]');
      expect(section?.getAttribute('aria-busy')).toBe('true');
      expect(text(root.querySelector('[data-testid="ride-payments-loading"]'))).toBe(
        'Chargement des paiements…',
      );
      expect(await announced()).toBe('Chargement des paiements…');

      request.flush({ items: [WAVE_CANCELLED, CASH_SHORT, WAVE_PENDING], nextCursor: null });
      await settle();
      expect(section?.getAttribute('aria-busy')).toBe('false');
      expect(await announced()).toBe('3 paiements affichés.');
      expect(text(root.querySelector('h3'))).toBe('Paiements');
    });

    it('affiche une carte par paiement : mode, état, montant, dates à Dakar', async () => {
      await render([WAVE_CANCELLED, CASH_SHORT, WAVE_PENDING]);

      const [wave, cash, pending] = cards();
      expect(field(wave, 'ride-payment-method')).toBe('Wave');
      expect(field(wave, 'ride-payment-status')).toBe('Abandonné');
      expect(field(wave, 'ride-payment-amount')).toBe('1 500 FCFA');
      expect(field(wave, 'ride-payment-created-at')).toBe('08/11/2026 · 09:05');
      expect(field(wave, 'ride-payment-completed-at')).toBe('08/11/2026 · 09:20');

      expect(field(cash, 'ride-payment-method')).toBe('Espèces');
      expect(field(cash, 'ride-payment-status')).toBe('Réussi');
      expect(field(pending, 'ride-payment-status')).toBe('En attente');
      // Pas de fin tant que le paiement est en attente.
      expect(pending.querySelector('[data-testid="ride-payment-completed-at"]')).toBeNull();
      expect(root.querySelector('ul')?.getAttribute('aria-label')).toBe(
        'Paiements de la course, du plus ancien au plus récent',
      );
    });

    it('formate les montants en FCFA entiers, avec séparateur de milliers insécable', async () => {
      await render([payment({ method: 'WAVE', amountXof: 1234567, refundedAmountXof: 2500 })]);

      const amount = field(cards()[0], 'ride-payment-amount');
      expect(amount).toBe('1 234 567 FCFA');
      expect(amount).not.toMatch(/[.,]\d/);
      expect(field(cards()[0], 'ride-payment-refunded')).toBe('2 500 FCFA');
    });

    it('affiche l’heure à Dakar quel que soit le décalage reçu', async () => {
      await render([payment({ createdAt: '2026-11-08T00:05:00+01:00', completedAt: null })]);

      expect(field(cards()[0], 'ride-payment-created-at')).toBe('07/11/2026 · 23:05');
    });

    it('classe les cartes par date de création croissante, même servies dans le désordre', async () => {
      await render([WAVE_PENDING, CASH_SHORT, WAVE_CANCELLED]);

      expect(cards().map((card) => field(card, 'ride-payment-status'))).toEqual([
        'Abandonné',
        'Réussi',
        'En attente',
      ]);
    });

    it('dit l’écart d’un encaissement en espèces : manque, excédent ou aucun écart', async () => {
      await render([
        CASH_SHORT,
        payment({
          id: 'p-4',
          method: 'CASH',
          amountXof: 1700,
          amountDueXof: 1500,
          createdAt: '2026-11-08T09:40:00Z',
        }),
        payment({
          id: 'p-5',
          method: 'CASH',
          amountXof: 1500,
          amountDueXof: 1500,
          createdAt: '2026-11-08T09:50:00Z',
        }),
      ]);

      const [shortfall, surplus, none] = cards();
      expect(field(shortfall, 'ride-payment-due')).toBe('1 500 FCFA');
      expect(field(shortfall, 'ride-payment-gap')).toBe('Manque de 100 FCFA');
      expect(field(surplus, 'ride-payment-gap')).toBe('Excédent de 200 FCFA');
      expect(field(none, 'ride-payment-gap')).toBe('Aucun écart');
    });

    it('n’affiche ni montant dû ni écart pour un paiement mobile, ni sans montant dû connu', async () => {
      await render([
        WAVE_PENDING,
        payment({ id: 'p-6', method: 'CASH', amountXof: 1500, amountDueXof: null }),
      ]);

      for (const card of cards()) {
        expect(card.querySelector('[data-testid="ride-payment-due"]')).toBeNull();
        expect(card.querySelector('[data-testid="ride-payment-gap"]')).toBeNull();
      }
    });

    it('rend un mode ou un état inconnu par un libellé fixe, et un montant illisible comme tel', async () => {
      await render([
        payment({
          method: 'CHEQUE' as Payment['method'],
          status: 'LOST' as Payment['status'],
          amountXof: 1.5,
        }),
      ]);

      expect(field(cards()[0], 'ride-payment-method')).toBe('Mode inconnu');
      expect(field(cards()[0], 'ride-payment-status')).toBe('État inconnu');
      expect(field(cards()[0], 'ride-payment-amount')).toBe('Montant non affichable');
    });

    it('n’affiche ni identifiant, ni référence du fournisseur, ni adresse de paiement, ni auteur', async () => {
      await render([
        {
          ...WAVE_PENDING,
          providerReference: 'WAVE-REF-SECRET',
          checkoutUrl: 'https://pay.wave.example/secret',
          recordedBy: { userId: 'u-secret', role: 'DRIVER', displayName: 'Chauffeur Secret' },
        } as Payment,
      ]);

      const shown = root.textContent ?? '';
      expect(shown).not.toContain('WAVE-REF-SECRET');
      expect(shown).not.toContain('pay.wave.example');
      expect(shown).not.toContain('Chauffeur Secret');
      expect(shown).not.toContain('u-secret');
      expect(shown).not.toContain(WAVE_PENDING.id);
    });
  });

  describe('auteur d’un paiement lu par REST', () => {
    it('retire l’identifiant de compte du flux pour tous les canaux', async () => {
      const feed = new RidePaymentsFeed();
      await create();
      fixture.componentRef.setInput('feed', feed);
      await settle();
      const author = { userId: 'u-secret', role: 'DRIVER', displayName: 'Modou DÉMO' };
      expectPayments().flush({
        items: [
          { ...WAVE_PENDING, channel: 'ONLINE_CHECKOUT', recordedBy: author },
          { ...CASH_SHORT, recordedBy: author },
          {
            ...WAVE_CANCELLED,
            id: 'p-qr',
            channel: 'MERCHANT_QR_DECLARATION',
            recordedBy: author,
          },
        ],
        nextCursor: null,
      });
      await settle();

      for (const item of feed.items()) {
        expect(item.recordedBy).toEqual({ role: 'DRIVER', displayName: 'Modou DÉMO' });
      }
      expect(JSON.stringify(feed.items())).not.toContain('u-secret');
      expect(root.textContent ?? '').not.toContain('u-secret');
    });
  });

  describe('motif d’écart', () => {
    for (const role of ['FLEET_MANAGER', 'ADMIN'] as const) {
      it(`est montré tel quel au rôle ${role}, sans interpréter le HTML`, async () => {
        await render([CASH_SHORT], { roles: [role] });

        expect(field(cards()[0], 'ride-payment-reason')).toBe(
          `Motif d'écart saisi par le chauffeur ${REASON}`,
        );
        expect(root.querySelector('b')).toBeNull();
      });
    }

    for (const role of ['OPERATOR', 'SUPPORT'] as const) {
      it(`n’est jamais montré au rôle ${role}, même s’il figurait dans la réponse`, async () => {
        await render([CASH_SHORT], { roles: [role] });

        expect(root.querySelector('[data-testid="ride-payment-reason"]')).toBeNull();
        expect(root.textContent).not.toContain('Monnaie rendue');
      });
    }

    it('n’est pas montré quand il est absent, nul ou vide', async () => {
      await render(
        [
          { ...CASH_SHORT, id: 'a', discrepancyReason: undefined },
          { ...CASH_SHORT, id: 'b', discrepancyReason: null },
          { ...CASH_SHORT, id: 'c', discrepancyReason: '   ' },
        ],
        { roles: ['FLEET_MANAGER'] },
      );

      expect(root.querySelector('[data-testid="ride-payment-reason"]')).toBeNull();
    });
  });

  describe('liste vide', () => {
    it('dit qu’aucun paiement n’est enregistré, et l’annonce', async () => {
      await render([]);

      expect(text(root.querySelector('[data-testid="ride-payments-empty"]'))).toBe(
        'Aucun paiement enregistré pour cette course.',
      );
      expect(root.querySelector('ul')).toBeNull();
      expect(await announced()).toBe('Aucun paiement enregistré pour cette course.');
    });
  });

  describe('erreurs', () => {
    it('affiche l’échec dans la section, sans prendre le focus, et réessaie', async () => {
      await create();
      const focused = document.activeElement;
      expectPayments().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();

      const failure = root.querySelector('[data-testid="ride-payments-error"]');
      expect(failure?.querySelectorAll('[role="alert"]')).toHaveLength(1);
      expect(text(failure?.querySelector('.alert-text'))).toContain('Le serveur a rencontré');
      expect(document.activeElement).toBe(focused);
      expect(root.querySelector('[data-testid="ride-payments"]')?.getAttribute('aria-busy')).toBe(
        'false',
      );

      button('Réessayer')?.click();
      await settle();
      expect(root.querySelector('[data-testid="ride-payments-error"]')).toBeNull();
      expectPayments().flush({ items: [WAVE_PENDING], nextCursor: null });
      await settle();
      expect(cards()).toHaveLength(1);
    });

    it('propose de réessayer après une coupure réseau', async () => {
      await create();
      expectPayments().error(new ProgressEvent('error'));
      await settle();

      expect(button('Réessayer')).toBeDefined();
    });

    it('refus 403 : message d’accès refusé, sans « Réessayer »', async () => {
      await create();
      expectPayments().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(root.querySelector('[data-testid="ride-payments-error"] .alert-text'))).toContain(
        "Votre compte n'a pas le droit",
      );
      expect(button('Réessayer')).toBeUndefined();
    });

    it('session expirée (401) : propose de se reconnecter, sans « Réessayer »', async () => {
      await create();
      expectPayments().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(button('Réessayer')).toBeUndefined();
      button('Se reconnecter')?.click();
      expect(auth.login).toHaveBeenCalled();
    });

    it('course introuvable (404) : message neutre, sans « Réessayer »', async () => {
      await create();
      expectPayments().flush(problem(404, 'RESOURCE_NOT_FOUND'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();

      expect(text(root.querySelector('[data-testid="ride-payments-error"] .alert-text'))).toBe(
        'Les paiements de cette course ne sont pas disponibles.',
      );
      expect(button('Réessayer')).toBeUndefined();
    });

    it('n’affiche jamais le message reçu du serveur', async () => {
      await create();
      expectPayments().flush(
        { ...problem(500, 'INTERNAL_ERROR'), detail: 'Trace interne : secret-xyz' },
        { status: 500, statusText: 'Server Error' },
      );
      await settle();

      expect(root.textContent).not.toContain('secret-xyz');
    });
  });

  describe('pages suivantes', () => {
    it('ajoute la page suivante sous les paiements affichés, par curseur', async () => {
      await render([WAVE_CANCELLED], { nextCursor: 'suite' });
      expect(cards()).toHaveLength(1);

      button('Afficher plus de paiements')?.click();
      await settle();
      const next = expectPayments();
      expect(next.request.params.get('cursor')).toBe('suite');
      next.flush({ items: [WAVE_CANCELLED, CASH_SHORT], nextCursor: null });
      await settle();

      expect(cards()).toHaveLength(2);
      expect(button('Afficher plus de paiements')).toBeUndefined();
    });

    it.each([
      [403, true],
      [401, false],
    ])(
      'un refus d’accès de la page suivante des paiements (%i) : liste vidée, flux fermé, « Retour à l’accueil » = %s',
      async (status, backHome) => {
        const feed = new RidePaymentsFeed();
        await create();
        fixture.componentRef.setInput('feed', feed);
        await settle();
        expectPayments().flush({ items: [WAVE_CANCELLED], nextCursor: 'suite' });
        await settle();
        button('Afficher plus de paiements')?.click();
        await settle();
        expectPayments().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: 'Refus',
        });
        await settle();

        expect(cards()).toHaveLength(0);
        expect(feed.items()).toEqual([]);
        expect(button('Afficher plus de paiements')).toBeUndefined();
        if (backHome) {
          expectBackHome(root);
        } else {
          expectNoBackHome(root);
        }
        // Un message reçu ensuite n'affiche rien.
        feed.apply(CASH_SHORT, 'message');
        await settle();
        expect(cards()).toHaveLength(0);
      },
    );

    it('un refus 500 de la page suivante garde les paiements et « Afficher plus »', async () => {
      await render([WAVE_CANCELLED], { nextCursor: 'suite' });
      button('Afficher plus de paiements')?.click();
      await settle();
      expectPayments().flush(problem(500, 'X'), { status: 500, statusText: 'Erreur' });
      await settle();

      expect(cards()).toHaveLength(1);
      expect(button('Afficher plus de paiements')).toBeDefined();
      expectNoBackHome(root);
    });

    it('en cas d’échec de la page suivante, garde les paiements et réessaie cette page', async () => {
      await render([WAVE_CANCELLED], { nextCursor: 'suite' });

      button('Afficher plus de paiements')?.click();
      await settle();
      expectPayments().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();

      expect(cards()).toHaveLength(1);
      expect(root.querySelector('[data-testid="ride-payments-more-error"]')).not.toBeNull();
      button('Réessayer')?.click();
      await settle();
      expect(expectPayments().request.params.get('cursor')).toBe('suite');
    });
  });

  describe('flux des paiements reçus par message (règle 4)', () => {
    async function renderWith(feed: RidePaymentsFeed, items: Payment[]) {
      await create();
      fixture.componentRef.setInput('feed', feed);
      await settle();
      expectPayments().flush({ items, nextCursor: null });
      await settle();
    }

    it('affiche les mises à jour du flux, et un paiement inconnu à sa place', async () => {
      const feed = new RidePaymentsFeed();
      await renderWith(feed, [WAVE_CANCELLED]);

      feed.apply({ ...WAVE_CANCELLED, status: 'SUCCEEDED', revision: 2 }, 'message');
      feed.apply({ ...CASH_SHORT, id: 'p-0', createdAt: '2026-11-08T09:00:00Z' }, 'message');
      await settle();

      expect(cards().map((card) => card.getAttribute('data-payment-method'))).toEqual([
        'CASH',
        'WAVE',
      ]);
      expect(field(cards()[1], 'ride-payment-status')).toBe('Réussi');
    });

    it('un paiement reçu avant la première lecture l’emporte sur une réponse plus ancienne', async () => {
      const feed = new RidePaymentsFeed();
      feed.apply({ ...WAVE_PENDING, status: 'FAILED', revision: 2 }, 'message');
      await create();
      fixture.componentRef.setInput('feed', feed);
      await settle();
      expect(cards()).toHaveLength(0);

      expectPayments().flush({ items: [WAVE_PENDING], nextCursor: null });
      await settle();

      expect(cards()).toHaveLength(1);
      expect(field(cards()[0], 'ride-payment-status')).toBe('Refusé');
    });

    it('la section n’annonce que ses lectures, pas les messages (le volet les annonce)', async () => {
      const feed = new RidePaymentsFeed();
      await renderWith(feed, [WAVE_CANCELLED]);
      expect(await announced()).toBe('1 paiement affiché.');

      feed.apply({ ...WAVE_CANCELLED, status: 'SUCCEEDED', revision: 2 }, 'message');
      await settle();

      expect(await announced()).toBe('1 paiement affiché.');
    });

    it('un refus de la première page ferme le flux : rien ne s’affiche ensuite', async () => {
      const feed = new RidePaymentsFeed();
      await create();
      fixture.componentRef.setInput('feed', feed);
      await settle();
      expectPayments().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      feed.apply(WAVE_PENDING, 'message');
      await settle();

      expect(cards()).toHaveLength(0);
      expect(feed.items()).toEqual([]);
    });
  });

  describe('déclaration « payé par Wave » par le QR du tricycle', () => {
    const DECLARED = payment({
      id: 'p-qr',
      method: 'WAVE',
      channel: 'MERCHANT_QR_DECLARATION',
      status: 'SUCCEEDED',
      amountXof: 500,
      amountDueXof: 500,
      createdAt: '2026-11-08T09:25:00Z',
      completedAt: '2026-11-08T09:25:00Z',
      declaredAt: '2026-11-08T09:25:00Z',
      recordedBy: { role: 'DRIVER', displayName: 'Modou DÉMO' },
      vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' },
    });

    it('dit Wave, déclaré par le chauffeur par le QR du tricycle, non confirmé par Wave', async () => {
      await render([DECLARED]);
      const card = cards()[0];
      expect(field(card, 'ride-payment-method')).toBe('Wave');
      expect(field(card, 'ride-payment-declaration-badge')).toBe('Déclaré par le chauffeur');
      expect(field(card, 'ride-payment-declaration-note')).toContain(
        'Déclaration du chauffeur par le QR du tricycle, non confirmée par Wave.',
      );
      expect(field(card, 'ride-payment-status')).toBe('Déclaré payé');
      expect(card.getAttribute('data-payment-channel')).toBe('MERCHANT_QR_DECLARATION');
    });

    it('donne montant, chauffeur, tricycle, heure sur le téléphone et heure de réception', async () => {
      await render([DECLARED]);
      const card = cards()[0];
      expect(field(card, 'ride-payment-amount')).toContain('500');
      expect(field(card, 'ride-payment-driver')).toBe('Modou DÉMO');
      expect(field(card, 'ride-payment-vehicle')).toBe('02\u00a0· DEMO-ZG-02');
      expect(field(card, 'ride-payment-declared-at')).not.toBe('');
      expect(field(card, 'ride-payment-created-at')).not.toBe('');
      expect(field(card, 'ride-payment-completed-at')).toBe('');
      // Fuseau Africa/Dakar (UTC en novembre) et heures égales.
      expect(field(card, 'ride-payment-declared-at')).toBe(field(card, 'ride-payment-created-at'));
      expect(text(card)).toContain('Reçu le (heure du serveur, fait foi)');
    });

    it('montre les deux heures quand la déclaration a été rejouée', async () => {
      await render([
        { ...DECLARED, declaredAt: '2026-11-08T09:12:00Z', createdAt: '2026-11-08T10:40:00Z' },
      ]);
      const card = cards()[0];
      const declaredAt = field(card, 'ride-payment-declared-at');
      const receivedAt = field(card, 'ride-payment-created-at');
      expect(declaredAt).not.toBe(receivedAt);
      expect(declaredAt).toContain('09:12');
      expect(receivedAt).toContain('10:40');
    });

    it('omet l’heure sur le téléphone, le chauffeur et le tricycle quand ils manquent', async () => {
      await render([{ ...DECLARED, declaredAt: null, recordedBy: null, vehicle: null }]);
      const card = cards()[0];
      expect(field(card, 'ride-payment-declared-at')).toBe('');
      expect(field(card, 'ride-payment-driver')).toBe('');
      expect(field(card, 'ride-payment-vehicle')).toBe('');
      expect(field(card, 'ride-payment-created-at')).not.toBe('');
    });

    it('affiche le nom du chauffeur comme du texte, jamais comme du HTML', async () => {
      await render([{ ...DECLARED, recordedBy: { role: 'DRIVER', displayName: '<b>Modou</b>' } }]);
      const card = cards()[0];
      expect(card.querySelector('[data-testid="ride-payment-driver"] b')).toBeNull();
      expect(field(card, 'ride-payment-driver')).toBe('<b>Modou</b>');
    });

    it('garde l’affichage du paiement Wave en ligne (ONLINE_CHECKOUT)', async () => {
      await render([{ ...WAVE_CANCELLED, channel: 'ONLINE_CHECKOUT' }]);
      const card = cards()[0];
      expect(field(card, 'ride-payment-method')).toBe('Wave');
      expect(field(card, 'ride-payment-declaration')).toBe('');
      expect(field(card, 'ride-payment-status')).toBe('Abandonné');
      expect(field(card, 'ride-payment-driver')).toBe('');
      expect(text(card)).toContain('Lancé le');
      expect(card.getAttribute('data-payment-channel')).toBeNull();
    });

    it('lit un canal absent selon le mode : espèces puis Wave en ligne', async () => {
      await render([CASH_SHORT, WAVE_PENDING]);
      const [cash, wave] = cards();
      for (const card of [cash, wave]) {
        expect(field(card, 'ride-payment-declaration')).toBe('');
        expect(text(card)).toContain('Lancé le');
      }
      expect(field(cash, 'ride-payment-method')).toBe('Espèces');
      expect(field(cash, 'ride-payment-gap')).not.toBe('');
      expect(field(wave, 'ride-payment-status')).toBe('En attente');
    });

    it('tolère un canal inconnu : affichage ordinaire, sans erreur', async () => {
      await render([{ ...WAVE_PENDING, channel: 'CANAL_FUTUR' }]);
      const card = cards()[0];
      expect(field(card, 'ride-payment-method')).toBe('Wave');
      expect(field(card, 'ride-payment-declaration')).toBe('');
      expect(field(card, 'ride-payment-status')).toBe('En attente');
    });

    it('apparaît en direct par le flux, sans régression des autres cartes', async () => {
      const feed = new RidePaymentsFeed();
      await create();
      fixture.componentRef.setInput('feed', feed);
      await settle();
      expectPayments().flush({ items: [CASH_SHORT], nextCursor: null });
      await settle();
      expect(cards()).toHaveLength(1);

      feed.apply(DECLARED, 'message');
      await settle();

      expect(cards()).toHaveLength(2);
      const card = cards()[1];
      expect(field(card, 'ride-payment-declaration-badge')).toBe('Déclaré par le chauffeur');
      expect(field(card, 'ride-payment-driver')).toBe('Modou DÉMO');
      expect(field(cards()[0], 'ride-payment-method')).toBe('Espèces');
    });
  });

  describe('cause d’un paiement refusé', () => {
    const causes: [string | null, string][] = [
      ['PROVIDER_DECLINED', 'Refusé par Wave.'],
      ['PROVIDER_ERROR', 'Cause non précisée.'],
      ['insufficient-funds', 'Cause non précisée.'],
      [null, 'Cause non précisée.'],
    ];
    for (const [code, label] of causes) {
      it(`affiche le libellé de ${code}, jamais le code`, async () => {
        await render([
          payment({
            method: 'WAVE',
            status: 'FAILED',
            failureReason: code as PaymentFailureReason | null,
          }),
        ]);

        expect(field(cards()[0], 'ride-payment-failure')).toBe(`Cause de l’échec\u00a0: ${label}`);
        expect(text(root)).not.toContain(code ?? 'PROVIDER_');
      });
    }

    it('n’affiche aucune cause pour un paiement qui n’est pas refusé', async () => {
      await render([WAVE_PENDING]);
      expect(root.querySelector('[data-testid="ride-payment-failure"]')).toBeNull();
    });
  });

  describe('console', () => {
    it('ne journalise rien, motif et montants compris', async () => {
      const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((method) =>
        vi.spyOn(console, method).mockImplementation(() => undefined),
      );
      try {
        await render([CASH_SHORT], { roles: ['FLEET_MANAGER'] });
        for (const spy of spies) {
          expect(spy).not.toHaveBeenCalled();
        }
      } finally {
        spies.forEach((spy) => spy.mockRestore());
      }
    });
  });
});
