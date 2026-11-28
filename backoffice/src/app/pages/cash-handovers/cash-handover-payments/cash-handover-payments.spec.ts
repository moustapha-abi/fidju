import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { cashHandover, cashHandoverPayment } from '../../../../testing/driver-fixtures';
import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { expectBackHome, expectNoBackHome } from '../../../../testing/back-home';
import { problem } from '../../../../testing/fleet-fixtures';
import { CashHandover, CashHandoverPayment } from '../../../api/driver.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { CASH_HANDOVER_PAYMENT_ROLES } from '../cash-format';
import { CASH_PAYMENT_PAGE_SIZE, CashHandoverPayments } from './cash-handover-payments';

const HANDOVER = cashHandover({ cashRideCount: 4, expectedAmountXof: 1900 });
const PAYMENTS_URL = `/api/v1/cash-handovers/${HANDOVER.id}/cash-payments`;
const NBSP = '\u00a0';
/** Séparateur des milliers de `Intl.NumberFormat('fr-FR')` : espace fine insécable. */
const THIN = '\u202f';

/** Manque : le chauffeur a déclaré 100 FCFA de moins que le montant dû, motif fictif. */
const SHORTFALL = cashHandoverPayment({
  paymentId: 'p-1',
  rideId: 'r-1',
  collectedAt: '2026-10-29T08:15:00Z',
  amountDueXof: 600,
  amountXof: 500,
  discrepancyXof: -100,
  discrepancyReason: 'Le passager n’avait que 500 FCFA (démo).',
});

/** Excédent de 200 FCFA, motif libre avec balises et retour à la ligne (démo). */
const SURPLUS = cashHandoverPayment({
  paymentId: 'p-2',
  rideId: 'r-2',
  collectedAt: '2026-10-30T00:05:00+01:00',
  amountDueXof: 1000,
  amountXof: 1200,
  discrepancyXof: 200,
  discrepancyReason: 'Pourboire laissé :\n<b>gardé</b> dans la caisse (démo).',
});

/** Sans écart ni motif. */
const EXACT = cashHandoverPayment({
  paymentId: 'p-3',
  rideId: 'r-3',
  collectedAt: '2026-10-29T12:40:00Z',
  amountDueXof: 300,
  amountXof: 300,
  discrepancyXof: 0,
  discrepancyReason: null,
});

/** Texte visible, un espace entre deux éléments. */
function text(node: Element | null | undefined): string {
  if (!node) {
    return '';
  }
  const parts: string[] = [];
  const walker = node.ownerDocument.createTreeWalker(node, NodeFilter.SHOW_TEXT);
  for (let current = walker.nextNode(); current; current = walker.nextNode()) {
    parts.push(current.textContent ?? '');
  }
  return parts.join(' ').replace(/\s+/g, ' ').trim();
}

describe('Caisse : encaissements en espèces d’une remise', () => {
  let fixture: ComponentFixture<CashHandoverPayments>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function create(
    roles: readonly BackofficeRole[] = ['FLEET_MANAGER'],
    handover: CashHandover = HANDOVER,
  ) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [CashHandoverPayments],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(CashHandoverPayments);
    fixture.componentRef.setInput('handover', handover);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  function expectPayments(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === PAYMENTS_URL);
  }

  /** Composant créé, première page reçue. */
  async function render(
    items: CashHandoverPayment[] = [SHORTFALL, SURPLUS, EXACT],
    options: { nextCursor?: string | null; roles?: readonly BackofficeRole[] } = {},
  ) {
    await create(options.roles);
    expectPayments().flush({ items, nextCursor: options.nextCursor ?? null });
    await settle();
  }

  function items(): HTMLElement[] {
    return Array.from(root.querySelectorAll<HTMLElement>('[data-cash-payment]'));
  }

  function field(item: Element | undefined, testId: string): string {
    return text(item?.querySelector(`[data-testid="${testId}"]`));
  }

  function button(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (item) => text(item) === label,
    );
  }

  afterEach(() => http?.verify());

  describe('rôles', () => {
    it('suit les rôles du contrat pour listCashHandoverPayments', () => {
      expect(CASH_HANDOVER_PAYMENT_ROLES).toEqual(['FLEET_MANAGER', 'ADMIN']);
    });

    it('lit les encaissements pour l’administrateur', async () => {
      await render([SHORTFALL], { roles: ['ADMIN'] });

      expect(items()).toHaveLength(1);
      expect(field(items()[0], 'cash-payment-reason')).toBe(SHORTFALL.discrepancyReason);
    });

    for (const role of ['OPERATOR', 'SUPPORT'] as const) {
      it(`ne lance aucune lecture et n’affiche rien pour le rôle ${role}`, async () => {
        await create([role]);

        http.expectNone((r) => r.url.includes('/cash-payments'));
        expect(root.querySelector('[data-testid="cash-payments"]')).toBeNull();
        expect(root.textContent?.trim()).toBe('');
      });
    }
  });

  describe('lecture', () => {
    it('lit la première page de la remise, par pages de 20, sans curseur', async () => {
      await create();

      const request = expectPayments();
      expect(request.request.params.get('limit')).toBe(String(CASH_PAYMENT_PAGE_SIZE));
      expect(request.request.params.has('cursor')).toBe(false);
      const section = root.querySelector('[data-testid="cash-payments"]');
      expect(section?.getAttribute('aria-busy')).toBe('true');
      expect(text(root.querySelector('[data-testid="cash-payments-loading"]'))).toBe(
        'Chargement des encaissements en espèces…',
      );
      request.flush({ items: [], nextCursor: null });
      await settle();
      expect(section?.getAttribute('aria-busy')).toBe('false');
    });

    it('montre heure, montant dû, montant déclaré, écart et motif de chaque encaissement', async () => {
      await render();

      const [shortfall, surplus, exact] = items();
      expect(items()).toHaveLength(3);
      expect(text(root.querySelector('[data-testid="cash-payments-count"]'))).toBe(
        '3 encaissements affichés sur 4',
      );

      expect(field(shortfall, 'cash-payment-time')).toBe('Encaissé le 29/10/2026 · 08:15');
      expect(field(shortfall, 'cash-payment-due')).toBe('600 FCFA');
      expect(field(shortfall, 'cash-payment-declared')).toBe('500 FCFA');
      expect(field(shortfall, 'cash-payment-gap')).toBe('Manque de 100 FCFA');
      expect(field(shortfall, 'cash-payment-reason')).toBe(
        'Le passager n’avait que 500 FCFA (démo).',
      );

      expect(field(surplus, 'cash-payment-gap')).toBe('Excédent de 200 FCFA');
      expect(field(exact, 'cash-payment-gap')).toBe('Aucun écart');
    });

    it('met en évidence un écart négatif ou positif, pas un écart nul', async () => {
      await render();

      const flagged = items().map((item) =>
        item.querySelector('[data-testid="cash-payment-gap"]')?.classList.contains('gap-flag'),
      );
      expect(flagged).toEqual([true, true, false]);
    });

    it('affiche l’heure dans le fuseau Africa/Dakar, quel que soit le décalage reçu', async () => {
      await render([SURPLUS]);

      expect(field(items()[0], 'cash-payment-time')).toBe('Encaissé le 29/10/2026 · 23:05');
    });

    it('formate les montants en francs CFA entiers à la française', async () => {
      await render([
        cashHandoverPayment({
          amountDueXof: 1234500,
          amountXof: 1234000,
          discrepancyXof: -500,
          discrepancyReason: 'Démo',
        }),
      ]);

      const item = items()[0];
      expect(item.querySelector('[data-testid="cash-payment-due"]')?.textContent?.trim()).toBe(
        `1${THIN}234${THIN}500${NBSP}FCFA`,
      );
      expect(item.querySelector('[data-testid="cash-payment-gap"]')?.textContent?.trim()).toBe(
        `Manque de 500${NBSP}FCFA`,
      );
    });

    it('n’affiche pas un montant hors contrat (décimal, négatif ou absent)', async () => {
      await render([
        {
          ...SHORTFALL,
          amountDueXof: 600.5,
          amountXof: -1,
          discrepancyXof: undefined as unknown as number,
        },
      ]);

      const item = items()[0];
      expect(field(item, 'cash-payment-due')).toBe('Montant non affichable');
      expect(field(item, 'cash-payment-declared')).toBe('Montant non affichable');
      expect(field(item, 'cash-payment-gap')).toBe('Montant non affichable');
    });

    it('dit qu’aucun motif n’a été saisi quand il est absent ou vide', async () => {
      await render([EXACT, { ...SHORTFALL, paymentId: 'p-9', discrepancyReason: '   ' }]);

      for (const item of items()) {
        expect(field(item, 'cash-payment-no-reason')).toBe('Aucun motif saisi');
        expect(item.querySelector('[data-testid="cash-payment-reason"]')).toBeNull();
      }
    });

    it('rend le motif en texte brut, tel quel, sans l’écrire dans la console', async () => {
      const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((name) =>
        vi.spyOn(console, name),
      );
      await render([SURPLUS]);

      const reason = items()[0].querySelector('[data-testid="cash-payment-reason"]');
      expect(reason?.textContent).toBe(SURPLUS.discrepancyReason);
      expect(reason?.querySelector('b')).toBeNull();
      for (const spy of spies) {
        const written = spy.mock.calls.flat().map((value) => String(value));
        expect(written.some((value) => value.includes('Pourboire'))).toBe(false);
        spy.mockRestore();
      }
    });

    it('état vide : le dit, sans liste ni compteur', async () => {
      await render([]);

      expect(text(root.querySelector('[data-testid="cash-payments-empty"]'))).toBe(
        'Aucune course de ce service n’a été payée en espèces.'.replace('’', "'"),
      );
      expect(root.querySelector('ol')).toBeNull();
      expect(root.querySelector('[data-testid="cash-payments-count"]')).toBeNull();
    });

    it('annonce le nombre d’encaissements affichés', async () => {
      vi.useFakeTimers();
      try {
        await create();
        expectPayments().flush({ items: [SHORTFALL], nextCursor: null });
        fixture.detectChanges();
        vi.runAllTimers();
        fixture.detectChanges();

        expect(text(root.querySelector('[data-testid="cash-payments-announce"]'))).toBe(
          '1 encaissement affiché sur 4',
        );
      } finally {
        vi.useRealTimers();
      }
    });
  });

  describe('pages', () => {
    it('ajoute la page suivante avec le curseur, puis retire « Afficher plus »', async () => {
      await render([SHORTFALL], { nextCursor: 'curseur-2' });

      const more = button('Afficher plus d’encaissements'.replace('’', "'"));
      expect(more).toBeDefined();
      more?.focus();
      more?.click();
      await settle();
      expect(more?.getAttribute('aria-disabled')).toBe('true');
      expect(text(more)).toBe('Chargement…');

      const request = expectPayments();
      expect(request.request.params.get('cursor')).toBe('curseur-2');
      expect(request.request.params.get('limit')).toBe(String(CASH_PAYMENT_PAGE_SIZE));
      request.flush({ items: [SURPLUS, EXACT], nextCursor: null });
      await settle();

      expect(items().map((item) => item.dataset['cashPayment'])).toEqual(['p-1', 'p-2', 'p-3']);
      expect(root.querySelector('[data-testid="cash-payments-more"]')).toBeNull();
      expect(text(root.querySelector('[data-testid="cash-payments-count"]'))).toBe(
        '3 encaissements affichés sur 4',
      );
      // Le bouton a disparu : le focus va au premier encaissement ajouté.
      expect(document.activeElement).toBe(items()[1]);
    });

    it('ignore un second clic pendant la lecture de la page suivante', async () => {
      await render([SHORTFALL], { nextCursor: 'curseur-2' });

      const more = root.querySelector<HTMLButtonElement>('[data-testid="cash-payments-more"]');
      more?.click();
      await settle();
      more?.click();
      await settle();

      expectPayments().flush({ items: [], nextCursor: null });
      await settle();
    });

    it.each([
      [403, false, true],
      [401, true, false],
      [500, true, false],
    ])(
      'un refus de la page suivante des encaissements (%i) : « Afficher plus » visible = %s, « Retour à l’accueil » = %s',
      async (status, moreVisible, backHome) => {
        await render([SHORTFALL], { nextCursor: 'curseur-2' });
        root.querySelector<HTMLButtonElement>('[data-testid="cash-payments-more"]')?.click();
        await settle();
        expectPayments().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'X'), {
          status,
          statusText: 'Refus',
        });
        await settle();

        expect(items()).toHaveLength(1);
        expect(root.querySelector('[data-testid="cash-payments-more"]') !== null).toBe(moreVisible);
        if (backHome) {
          expectBackHome(root);
          expect(root.textContent).not.toContain('Réessayer');
        } else {
          expectNoBackHome(root);
        }
      },
    );

    it('garde les encaissements lus quand la page suivante échoue, et la relit', async () => {
      await render([SHORTFALL], { nextCursor: 'curseur-2' });

      root.querySelector<HTMLButtonElement>('[data-testid="cash-payments-more"]')?.click();
      await settle();
      expectPayments().flush(problem(503, 'X'), { status: 503, statusText: 'Indisponible' });
      await settle();

      expect(items()).toHaveLength(1);
      const error = root.querySelector('[data-testid="cash-payments-more-error"]');
      expect(error?.querySelector('[role="alert"]')).not.toBeNull();
      button('Réessayer')?.click();
      await settle();
      const retry = expectPayments();
      expect(retry.request.params.get('cursor')).toBe('curseur-2');
      retry.flush({ items: [SURPLUS], nextCursor: null });
      await settle();
      expect(items()).toHaveLength(2);
      expect(root.querySelector('[data-testid="cash-payments-more-error"]')).toBeNull();
    });
  });

  describe('erreurs', () => {
    async function failWith(status: number) {
      await create();
      const request = expectPayments();
      if (status === 0) {
        request.error(new ProgressEvent('error'));
      } else {
        request.flush(problem(status, 'X'), { status, statusText: 'Erreur' });
      }
      await settle();
      return root.querySelector('[data-testid="cash-payments-error"]');
    }

    it('refus 403 : message de droits annoncé, sans « Réessayer »', async () => {
      const error = await failWith(403);

      expect(error?.querySelector('[role="alert"]')).not.toBeNull();
      expect(text(error)).toContain('Votre compte n');
      expect(error?.querySelector('button')).toBeNull();
    });

    it('remise introuvable (404) : message propre, sans « Réessayer »', async () => {
      const error = await failWith(404);

      expect(text(error)).toContain('Les encaissements de cette remise sont introuvables');
      expect(error?.querySelector('button')).toBeNull();
    });

    it('coupure réseau : message clair et « Réessayer » qui relit la première page', async () => {
      const error = await failWith(0);

      expect(text(error)).toContain('Le serveur ne répond pas. Vérifiez la connexion');
      button('Réessayer')?.click();
      await settle();
      const retry = expectPayments();
      expect(retry.request.params.has('cursor')).toBe(false);
      retry.flush({ items: [EXACT], nextCursor: null });
      await settle();
      expect(items()).toHaveLength(1);
    });

    it('n’affiche jamais le message reçu du serveur', async () => {
      await create();
      expectPayments().flush(problem(503, 'X', { detail: 'Motif interne <script>' }), {
        status: 503,
        statusText: 'Indisponible',
      });
      await settle();

      expect(root.textContent).not.toContain('Motif interne');
    });

    it('session expirée : propose de se reconnecter', async () => {
      const error = await failWith(401);

      error?.querySelector('button')?.click();
      expect(auth.login).toHaveBeenCalled();
    });
  });

  describe('relecture', () => {
    it('relit les encaissements quand les montants de la remise changent', async () => {
      await render([SHORTFALL]);

      fixture.componentRef.setInput(
        'handover',
        cashHandover({ cashRideCount: 5, expectedAmountXof: 2400 }),
      );
      await settle();
      expectPayments().flush({ items: [SHORTFALL, EXACT], nextCursor: null });
      await settle();
      expect(text(root.querySelector('[data-testid="cash-payments-count"]'))).toBe(
        '2 encaissements affichés sur 5',
      );
    });

    it('ne relit pas les encaissements d’une remise validée aux mêmes montants', async () => {
      await render([SHORTFALL]);

      fixture.componentRef.setInput('handover', {
        ...HANDOVER,
        status: 'VALIDATED',
        receivedAmountXof: 1800,
        discrepancyXof: -100,
        comment: 'Démo',
      });
      await settle();
      http.expectNone((r) => r.url === PAYMENTS_URL);
      expect(items()).toHaveLength(1);
    });
  });
});
