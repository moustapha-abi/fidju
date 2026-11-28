import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, provideRouter } from '@angular/router';

import {
  cashHandover,
  cashHandoverPayment,
  driver,
  shift,
  shiftSummary,
} from '../../../testing/driver-fixtures';
import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem } from '../../../testing/fleet-fixtures';
import { CashHandover, Driver } from '../../api/driver.models';
import { roleGuard } from '../../auth/auth.guards';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import { CASH_HANDOVER_READ_ROLES } from './cash-format';
import { CASH_HANDOVER_PAGE_SIZE, CashHandovers } from './cash-handovers';
import { expectBackHome, expectNoBackHome } from '../../../testing/back-home';

const LIST_URL = '/api/v1/cash-handovers';
const DRIVERS_URL = '/api/v1/drivers';
const NBSP = ' ';
/** Séparateur des milliers de `Intl.NumberFormat('fr-FR')` : espace fine insécable. */
const THIN = ' ';

const MODOU = driver();
const AWA = driver({
  id: '0193f0c2-0000-7000-8000-0000000000c2',
  firstName: 'Awa',
  lastName: 'Démo',
  employeeNumber: 'CH-DEMO-02',
});

/** Remise à valider : le chauffeur a déclaré 100 FCFA de moins que le montant attendu. */
const PENDING = cashHandover({ declaredAmountXof: 1800 });

const SECOND = cashHandover({
  id: '0193f0c2-0000-7000-8000-0000000000f2',
  shiftId: '0193f0c2-0000-7000-8000-0000000000b2',
  driverId: AWA.id,
  vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' },
  cashRideCount: 0,
  expectedAmountXof: 0,
  declaredAmountXof: 0,
  createdAt: '2026-10-29T23:40:00Z',
});

const SECOND_SUMMARY = shiftSummary({
  shift: shift({
    id: SECOND.shiftId,
    driverId: AWA.id,
    vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' },
  }),
});

/** Remise validée avec un manque, commentaire libre et auteur fictifs. */
const VALIDATED = cashHandover({
  id: '0193f0c2-0000-7000-8000-0000000000f3',
  status: 'VALIDATED',
  receivedAmountXof: 1800,
  discrepancyXof: -100,
  comment: 'Manque de 100 FCFA (démo) :\n<b>monnaie rendue</b> deux fois.',
  validatedBy: { userId: 'u-1', role: 'FLEET_MANAGER', displayName: 'Gestionnaire démo' },
  validatedAt: '2026-10-29T16:10:00Z',
});

/** Page d'encaissements vide : le détail lit les encaissements pour le gestionnaire et l'administrateur. */
const NO_PAYMENTS = { items: [], nextCursor: null };

/** Texte visible, un espace entre deux éléments (la ligne secondaire est un bloc à part). */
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

describe('Caisse : remises de caisse', () => {
  let fixture: ComponentFixture<CashHandovers>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function create(roles: readonly BackofficeRole[] = ['FLEET_MANAGER']) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [CashHandovers],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(CashHandovers);
    root = fixture.nativeElement as HTMLElement;
  }

  function expectList(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === LIST_URL);
  }

  function expectDrivers(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === DRIVERS_URL);
  }

  function summaryUrl(shiftId: string): string {
    return `/api/v1/shifts/${shiftId}/summary`;
  }

  /** Lecture des encaissements d'une remise (`listCashHandoverPayments`), paramètres compris. */
  function expectPayments(handoverId: string): TestRequest {
    return http.expectOne(
      (r) => r.method === 'GET' && r.url === `${LIST_URL}/${handoverId}/cash-payments`,
    );
  }

  /** Page rendue : chauffeurs et première page lus ; aucun service relu pour les véhicules. */
  async function render(
    items: CashHandover[] = [PENDING, SECOND],
    options: {
      drivers?: Driver[];
      nextCursor?: string | null;
      roles?: readonly BackofficeRole[];
    } = {},
  ) {
    create(options.roles);
    await settle();
    expectDrivers().flush({ items: options.drivers ?? [MODOU, AWA], nextCursor: null });
    expectList().flush({ items, nextCursor: options.nextCursor ?? null });
    await settle();
  }

  function rows(): HTMLTableRowElement[] {
    return Array.from(root.querySelectorAll<HTMLTableRowElement>('tbody tr'));
  }

  function button(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (item) => text(item) === label,
    );
  }

  async function choose(id: string, value: string) {
    const field = root.querySelector<HTMLSelectElement>(`#${id}`);
    if (!field) {
      throw new Error(`Champ ${id} absent`);
    }
    field.value = value;
    field.dispatchEvent(new Event('change'));
    await settle();
  }

  async function submitFilters() {
    root.querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  afterEach(() => http.verify());

  describe('accès', () => {
    it('ouvre l’entrée « Caisse » au gestionnaire de flotte et à l’administrateur seulement', () => {
      const entry = NAVIGATION.find((item) => item.path === 'caisse');
      expect(entry?.roles).toEqual(CASH_HANDOVER_READ_ROLES);

      for (const [roles, allowed] of [
        [['FLEET_MANAGER'], true],
        [['ADMIN'], true],
        [['OPERATOR'], false],
        [['SUPPORT'], false],
      ] as const) {
        create(roles);
        const snapshot = { data: { roles: entry?.roles } } as unknown as ActivatedRouteSnapshot;
        const result = TestBed.runInInjectionContext(() =>
          roleGuard(snapshot, { url: '/caisse' } as never),
        );
        expect(result === true).toBe(allowed);
        TestBed.resetTestingModule();
      }
    });
  });

  describe('liste', () => {
    it('lit par défaut les remises à valider, par pages de 20', async () => {
      create();
      await settle();
      expectDrivers().flush({ items: [MODOU], nextCursor: null });
      expect(root.querySelector('[data-testid="cash-loading"]')).not.toBeNull();

      const request = expectList();
      expect(request.request.params.get('status')).toBe('PENDING_VALIDATION');
      expect(request.request.params.get('limit')).toBe(String(CASH_HANDOVER_PAGE_SIZE));
      expect(request.request.params.has('driverId')).toBe(false);
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({ items: [], nextCursor: null });
      await settle();
    });

    it('affiche service, chauffeur, véhicule, date de fermeture, courses en espèces et montant attendu', async () => {
      await render();

      const [first, second] = rows();
      expect(rows()).toHaveLength(2);
      expect(text(first.querySelector('th'))).toBe('29/10/2026 · 15:05');
      expect(text(first.querySelector('[data-testid="cash-driver"]'))).toBe(
        'Modou Démo CH-DEMO-01',
      );
      expect(text(first.querySelector('[data-testid="cash-vehicle"]'))).toBe('DEMO-ZG-01 N° 01');
      expect(text(first.querySelector('[data-testid="cash-rides"]'))).toBe('4');
      expect(text(first.querySelector('[data-testid="cash-status"]'))).toBe('À valider');
      expect(text(second.querySelector('[data-testid="cash-vehicle"]'))).toBe('DEMO-ZG-02 N° 02');
      expect(text(second.querySelector('[data-testid="cash-driver"]'))).toBe('Awa Démo CH-DEMO-02');
    });

    it('formate les montants en francs CFA entiers à la française', async () => {
      await render([
        cashHandover({ expectedAmountXof: 1234500 }),
        cashHandover({ id: 'f-0', shiftId: SECOND.shiftId, expectedAmountXof: 0 }),
      ]);

      const [first, second] = rows();
      expect(first.querySelector('[data-testid="cash-expected"]')?.textContent?.trim()).toBe(
        `1${THIN}234${THIN}500${NBSP}FCFA`,
      );
      expect(second.querySelector('[data-testid="cash-expected"]')?.textContent?.trim()).toBe(
        `0${NBSP}FCFA`,
      );
    });

    it('n’affiche pas un montant hors contrat', async () => {
      await render([cashHandover({ expectedAmountXof: 19.5 })]);

      expect(text(rows()[0].querySelector('[data-testid="cash-expected"]'))).toBe(
        'Montant non affichable',
      );
    });

    it('affiche les dates dans le fuseau Africa/Dakar, quelle que soit l’heure UTC', async () => {
      await render([
        cashHandover({ createdAt: '2026-10-29T23:40:00Z' }),
        cashHandover({
          id: 'f-2',
          shiftId: SECOND.shiftId,
          createdAt: '2026-10-30T00:05:00+01:00',
        }),
      ]);

      expect(text(rows()[0].querySelector('th'))).toBe('29/10/2026 · 23:40');
      expect(text(rows()[1].querySelector('th'))).toBe('29/10/2026 · 23:05');
    });

    it('n’offre aucune action de validation', async () => {
      await render();

      const labels = Array.from(root.querySelectorAll('button')).map((item) => text(item));
      expect(labels.some((label) => /^valider/i.test(label))).toBe(false);
    });

    it('affiche le véhicule porté par chaque remise, sans relire les services', async () => {
      const items = Array.from({ length: 6 }, (_, index) =>
        cashHandover({ id: `f-${index}`, shiftId: `s-${index}` }),
      );
      await render(items);

      expect(http.match((r) => r.url.endsWith('/summary'))).toHaveLength(0);
      expect(text(rows()[5].querySelector('[data-testid="cash-vehicle"]'))).toBe(
        'DEMO-ZG-01 N° 01',
      );
    });

    it('affiche un véhicule sans numéro de parc, et dit qu’un véhicule absent n’est pas disponible', async () => {
      const withoutFleet = cashHandover({
        vehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: null },
      });
      const missing = { ...SECOND, vehicle: undefined } as unknown as CashHandover;
      await render([withoutFleet, missing]);

      expect(text(rows()[0].querySelector('[data-testid="cash-vehicle"]'))).toBe('DEMO-ZG-03');
      expect(text(rows()[1].querySelector('[data-testid="cash-vehicle"]'))).toBe('Non disponible');
      expect(text(rows()[1].querySelector('[data-testid="cash-expected"]'))).toBe('0 FCFA');
    });

    it('garde la liste quand les chauffeurs ne sont pas lus, et le dit', async () => {
      create();
      await settle();
      expectDrivers().flush(problem(503, 'X'), { status: 503, statusText: 'Indisponible' });
      expectList().flush({ items: [PENDING], nextCursor: null });
      await settle();

      expect(text(rows()[0].querySelector('[data-testid="cash-driver"]'))).toBe(
        'Chauffeur non trouvé',
      );
      expect(text(root.querySelector('#cash-driver-error'))).toContain('La liste des chauffeurs n');
      expect(root.querySelector('#cash-driver')?.getAttribute('aria-describedby')).toBe(
        'cash-driver-error',
      );
    });

    it('annonce le nombre de remises affichées et l’heure de lecture', async () => {
      await render();

      expect(text(root.querySelector('[data-testid="cash-summary"]'))).toMatch(
        /^2 remises affichées · liste lue le \d{2}\/\d{2}\/\d{4} · \d{2}:\d{2}$/,
      );
    });
  });

  describe('états vides', () => {
    it('dit qu’aucune remise n’est à valider', async () => {
      await render([]);

      expect(text(root.querySelector('[data-testid="cash-empty"]'))).toBe(
        'Aucune remise à valider. Une remise apparaît ici à la fermeture de chaque service.',
      );
      expect(root.querySelector('table')).toBeNull();
    });

    it('dit qu’aucune remise ne correspond aux filtres, et propose d’y revenir', async () => {
      await render([]);

      await choose('cash-status', 'VALIDATED');
      await choose('cash-driver', AWA.id);
      await submitFilters();
      const request = expectList();
      expect(request.request.params.get('status')).toBe('VALIDATED');
      expect(request.request.params.get('driverId')).toBe(AWA.id);
      request.flush({ items: [], nextCursor: null });
      await settle();

      const empty = root.querySelector('[data-testid="cash-empty"]');
      expect(text(empty?.querySelector('p'))).toBe('Aucune remise ne correspond à ces filtres.');

      empty?.querySelector('button')?.click();
      await settle();
      const reset = expectList();
      expect(reset.request.params.get('status')).toBe('PENDING_VALIDATION');
      expect(reset.request.params.has('driverId')).toBe(false);
      reset.flush({ items: [], nextCursor: null });
      await settle();
      expect(root.querySelector<HTMLSelectElement>('#cash-status')?.value).toBe(
        'PENDING_VALIDATION',
      );
    });
  });

  describe('filtres et pages', () => {
    it('lit toutes les remises, sans statut, avec « Tous les statuts »', async () => {
      await render([]);

      await choose('cash-status', '');
      await submitFilters();
      const request = expectList();
      expect(request.request.params.has('status')).toBe(false);
      request.flush({ items: [VALIDATED], nextCursor: null });
      await settle();

      expect(text(rows()[0].querySelector('[data-testid="cash-status"]'))).toBe('Validée');
    });

    it('ajoute la page suivante avec le curseur et les mêmes filtres', async () => {
      await render([PENDING], { nextCursor: 'curseur-2' });

      button('Afficher plus')?.click();
      await settle();
      const request = expectList();
      expect(request.request.params.get('cursor')).toBe('curseur-2');
      expect(request.request.params.get('status')).toBe('PENDING_VALIDATION');
      request.flush({ items: [SECOND], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(2);
      expect(button('Afficher plus')).toBeUndefined();
    });

    it.each([
      [403, false, true],
      [401, true, false],
      [500, true, false],
    ])(
      'un refus de la page suivante des remises (%i) : « Afficher plus » visible = %s, « Retour à l’accueil » = %s',
      async (status, moreVisible, backHome) => {
        await render([PENDING], { nextCursor: 'curseur-2' });
        button('Afficher plus')?.click();
        await settle();
        expectList().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'X'), {
          status,
          statusText: 'Refus',
        });
        await settle();

        expect(rows()).toHaveLength(1);
        expect(root.textContent?.includes('Afficher plus')).toBe(moreVisible);
        if (backHome) {
          expectBackHome(root);
          expect(root.textContent).not.toContain('Réessayer');
        } else {
          expectNoBackHome(root);
        }
      },
    );

    it('garde les lignes lues quand la page suivante échoue, et la relit', async () => {
      await render([PENDING], { nextCursor: 'curseur-2' });

      button('Afficher plus')?.click();
      await settle();
      expectList().flush(problem(503, 'X'), { status: 503, statusText: 'Indisponible' });
      await settle();

      expect(rows()).toHaveLength(1);
      expect(root.querySelector('.more-error [role="alert"]')).not.toBeNull();
      button('Réessayer')?.click();
      await settle();
      expect(expectList().request.params.get('cursor')).toBe('curseur-2');
    });
  });

  describe('erreurs de la liste', () => {
    async function failWith(status: number) {
      create();
      await settle();
      expectDrivers().flush({ items: [], nextCursor: null });
      expectList().flush(problem(status, 'X'), { status, statusText: 'Erreur' });
      await settle();
      return root.querySelector('[data-testid="cash-error"]');
    }

    it('refus 403 : message clair, sans « Réessayer »', async () => {
      const error = await failWith(403);

      expect(error?.getAttribute('role')).toBe('alert');
      expect(text(error)).toContain('Votre compte n');
      expect(error?.querySelector('button')).toBeNull();
      expectBackHome(root);
    });

    it('erreur du serveur : message et « Réessayer » qui relit la liste', async () => {
      const error = await failWith(503);

      expect(text(error)).toContain('Le serveur a rencontré une erreur');
      error?.querySelector('button')?.click();
      await settle();
      expectList().flush({ items: [], nextCursor: null });
      await settle();
      expect(root.querySelector('[data-testid="cash-empty"]')).not.toBeNull();
    });

    it('session expirée : propose de se reconnecter', async () => {
      const error = await failWith(401);

      error?.querySelector('button')?.click();
      expect(auth.login).toHaveBeenCalled();
    });
  });

  describe('détail', () => {
    async function open(index = 0) {
      rows()[index].querySelector<HTMLButtonElement>('[data-cash-detail]')?.click();
      await settle();
    }

    function detail(): HTMLElement | null {
      return root.querySelector('[data-testid="cash-detail"]');
    }

    function field(testId: string): string {
      return text(root.querySelector(`[data-testid="${testId}"]`));
    }

    it('relit la remise et son service, et montre ce que le contrat expose (administrateur, lecture seule)', async () => {
      await render([PENDING, SECOND], { roles: ['ADMIN'] });
      await open();

      expect(root.querySelector('dialog')).not.toBeNull();
      expect(root.querySelector('[data-testid="cash-detail-loading"]')).not.toBeNull();
      http.expectOne(`${LIST_URL}/${PENDING.id}`).flush(PENDING);
      await settle();
      expectPayments(PENDING.id).flush(NO_PAYMENTS);
      http.expectOne(summaryUrl(PENDING.shiftId)).flush(shiftSummary());
      await settle();

      expect(text(root.querySelector('.drawer-subtitle'))).toBe(
        'Service fermé le 29/10/2026 · 15:05',
      );
      expect(field('cash-detail-status')).toBe('À valider');
      expect(field('cash-detail-expected')).toBe('1 900 FCFA');
      expect(field('cash-detail-rides')).toBe('4');
      expect(field('cash-detail-declared')).toBe('1 800 FCFA');
      expect(field('cash-detail-declared-gap')).toBe('Manque de 100 FCFA');
      expect(
        root
          .querySelector('[data-testid="cash-detail-declared-gap"]')
          ?.classList.contains('gap-flag'),
      ).toBe(true);
      expect(root.querySelector('[data-testid="cash-detail-declared-note"]')).not.toBeNull();
      expect(field('cash-detail-pending')).toBe(
        'Remise en attente de validation par le gestionnaire de flotte.',
      );
      expect(field('cash-detail-driver')).toBe('Modou Démo CH-DEMO-01');
      expect(field('cash-detail-vehicle')).toBe('DEMO-ZG-01 N° 01');
      expect(field('cash-detail-ended-at')).toBe('29/10/2026 · 15:05');
      expect(field('cash-detail-ride-count')).toBe('7');
      expect(field('cash-detail-unpaid')).toBe('1');
      expect(root.querySelector('[data-testid="cash-detail-validation"]')).toBeNull();

      const labels = Array.from(detail()?.querySelectorAll('button') ?? []).map((b) => text(b));
      expect(labels.some((label) => /^valider/i.test(label))).toBe(false);
      expect(root.querySelector('[data-testid="cash-validate"]')).toBeNull();
    });

    it('n’affiche aucun avertissement quand le montant déclaré égale le montant attendu', async () => {
      await render([SECOND]);
      await open();
      http.expectOne(`${LIST_URL}/${SECOND.id}`).flush(SECOND);
      await settle();
      expectPayments(SECOND.id).flush(NO_PAYMENTS);
      http.expectOne(summaryUrl(SECOND.shiftId)).flush(SECOND_SUMMARY);
      await settle();

      expect(field('cash-detail-declared-gap')).toBe('Aucun écart');
      expect(field('cash-detail-expected')).toBe('0 FCFA');
      expect(root.querySelector('[data-testid="cash-detail-declared-note"]')).toBeNull();
    });

    it('montre la validation d’une remise validée, commentaire en texte brut', async () => {
      await render([VALIDATED]);
      await open();
      http.expectOne(`${LIST_URL}/${VALIDATED.id}`).flush(VALIDATED);
      await settle();
      expectPayments(VALIDATED.id).flush(NO_PAYMENTS);
      http.expectOne(summaryUrl(VALIDATED.shiftId)).flush(shiftSummary());
      await settle();

      expect(field('cash-detail-status')).toBe('Validée');
      expect(field('cash-detail-received')).toBe('1 800 FCFA');
      expect(field('cash-detail-discrepancy')).toBe('Manque de 100 FCFA');
      expect(
        root
          .querySelector('[data-testid="cash-detail-discrepancy"]')
          ?.classList.contains('gap-flag'),
      ).toBe(true);
      expect(
        root
          .querySelector('[data-testid="cash-detail-declared-gap"]')
          ?.classList.contains('gap-flag'),
      ).toBe(false);
      expect(field('cash-detail-validated-by')).toBe('Gestionnaire démo');
      const comment = root.querySelector('[data-testid="cash-detail-comment"]');
      expect(comment?.textContent).toBe(VALIDATED.comment);
      expect(comment?.querySelector('b')).toBeNull();
      expect(root.querySelector('[data-testid="cash-detail-pending"]')).toBeNull();
    });

    it('ne met pas en évidence un écart nul constaté à la validation', async () => {
      const exact = {
        ...VALIDATED,
        receivedAmountXof: 1900,
        discrepancyXof: 0,
        comment: null,
      };
      await render([exact]);
      await open();
      http.expectOne(`${LIST_URL}/${exact.id}`).flush(exact);
      await settle();
      expectPayments(exact.id).flush(NO_PAYMENTS);
      http.expectOne(summaryUrl(exact.shiftId)).flush(shiftSummary());
      await settle();

      expect(field('cash-detail-discrepancy')).toBe('Aucun écart');
      expect(
        root
          .querySelector('[data-testid="cash-detail-discrepancy"]')
          ?.classList.contains('gap-flag'),
      ).toBe(false);
      expect(root.querySelector('[data-testid="cash-detail-comment"]')).toBeNull();
    });

    it('nomme l’auteur par son rôle quand le nom manque', async () => {
      const unnamed = { ...VALIDATED, validatedBy: { role: 'ADMIN' as const } };
      await render([unnamed]);
      await open();
      http.expectOne(`${LIST_URL}/${unnamed.id}`).flush(unnamed);
      await settle();
      expectPayments(unnamed.id).flush(NO_PAYMENTS);
      http.expectOne(summaryUrl(unnamed.shiftId)).flush(shiftSummary());
      await settle();

      expect(field('cash-detail-validated-by')).toBe('Administrateur');
    });

    it('remise introuvable (404) : message propre, sans « Réessayer »', async () => {
      await render([PENDING]);
      await open();
      http
        .expectOne(`${LIST_URL}/${PENDING.id}`)
        .flush(problem(404, 'RESOURCE_NOT_FOUND'), { status: 404, statusText: 'Introuvable' });
      await settle();

      const error = root.querySelector('[data-testid="cash-detail-error"]');
      expect(text(error)).toContain('Cette remise de caisse est introuvable');
      expect(button('Réessayer')).toBeUndefined();
    });

    it('refus 403 : message de droits, sans « Réessayer »', async () => {
      await render([PENDING]);
      await open();
      http
        .expectOne(`${LIST_URL}/${PENDING.id}`)
        .flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Interdit' });
      await settle();

      expect(text(root.querySelector('[data-testid="cash-detail-error"]'))).toContain(
        'Votre compte n',
      );
      expect(button('Réessayer')).toBeUndefined();
    });

    it('erreur du serveur : « Réessayer » relit la remise', async () => {
      await render([PENDING]);
      await open();
      http
        .expectOne(`${LIST_URL}/${PENDING.id}`)
        .flush(problem(503, 'X'), { status: 503, statusText: 'Indisponible' });
      await settle();

      button('Réessayer')?.click();
      await settle();
      http.expectOne(`${LIST_URL}/${PENDING.id}`).flush(PENDING);
      await settle();
      expectPayments(PENDING.id).flush(NO_PAYMENTS);
      http.expectOne(summaryUrl(PENDING.shiftId)).flush(shiftSummary());
      await settle();
      expect(field('cash-detail-expected')).toBe('1 900 FCFA');
    });

    it('garde la remise quand le service n’est pas lu, et le relit à la demande', async () => {
      await render([PENDING]);
      await open();
      http.expectOne(`${LIST_URL}/${PENDING.id}`).flush(PENDING);
      await settle();
      expectPayments(PENDING.id).flush(NO_PAYMENTS);
      http
        .expectOne(summaryUrl(PENDING.shiftId))
        .flush(problem(503, 'X'), { status: 503, statusText: 'Indisponible' });
      await settle();

      expect(field('cash-detail-expected')).toBe('1 900 FCFA');
      // Le véhicule vient de la remise : il reste affiché quand le service n'est pas lu.
      expect(field('cash-detail-vehicle')).toBe('DEMO-ZG-01 N° 01');
      expect(field('cash-detail-shift-error')).toContain(
        'Le récapitulatif du service n’a pas pu être lu.'.replace('’', "'"),
      );
      root
        .querySelector<HTMLButtonElement>('[data-testid="cash-detail-shift-error"] button')
        ?.click();
      await settle();
      http.expectOne(summaryUrl(PENDING.shiftId)).flush(shiftSummary());
      await settle();
      expect(field('cash-detail-vehicle')).toBe('DEMO-ZG-01 N° 01');
    });

    it('montre le véhicule de la remise sans attendre le récapitulatif du service', async () => {
      const other = cashHandover({
        vehicle: { id: 'v-9', plateNumber: 'DEMO-ZG-09', fleetNumber: '09' },
      });
      await render([other]);
      await open();
      http.expectOne(`${LIST_URL}/${other.id}`).flush(other);
      await settle();
      expectPayments(other.id).flush(NO_PAYMENTS);

      expect(field('cash-detail-vehicle')).toBe('DEMO-ZG-09 N° 09');
      http.expectOne(summaryUrl(other.shiftId)).flush(shiftSummary());
      await settle();
      expect(field('cash-detail-vehicle')).toBe('DEMO-ZG-09 N° 09');
    });

    it('montre les encaissements en espèces au gestionnaire de flotte, sous les espèces du service', async () => {
      await render([PENDING]);
      await open();
      http.expectOne(`${LIST_URL}/${PENDING.id}`).flush(PENDING);
      await settle();
      expectPayments(PENDING.id).flush({
        items: [
          cashHandoverPayment({
            amountDueXof: 600,
            amountXof: 500,
            discrepancyXof: -100,
            discrepancyReason: 'Le passager n’avait que 500 FCFA (démo).',
          }),
        ],
        nextCursor: null,
      });
      http.expectOne(summaryUrl(PENDING.shiftId)).flush(shiftSummary());
      await settle();

      const section = root.querySelector('[data-testid="cash-payments"]');
      expect(section).not.toBeNull();
      expect(text(section?.querySelector('[data-testid="cash-payment-gap"]'))).toBe(
        'Manque de 100 FCFA',
      );
      expect(text(section?.querySelector('[data-testid="cash-payment-reason"]'))).toBe(
        'Le passager n’avait que 500 FCFA (démo).',
      );
      // Ordre du détail : espèces du service, encaissements, puis validation.
      const cash = root.querySelector('[data-testid="cash-detail-amounts"]');
      const form = root.querySelector('[data-testid="cash-validate"]');
      expect(
        cash && section && cash.compareDocumentPosition(section) & Node.DOCUMENT_POSITION_FOLLOWING,
      ).toBeTruthy();
      expect(
        form && section && section.compareDocumentPosition(form) & Node.DOCUMENT_POSITION_FOLLOWING,
      ).toBeTruthy();
    });

    it('rend le focus au bouton de la ligne à la fermeture', async () => {
      await render([PENDING]);
      const opener = rows()[0].querySelector<HTMLButtonElement>('[data-cash-detail]');
      opener?.focus();
      await open();
      http.expectOne(`${LIST_URL}/${PENDING.id}`).flush(PENDING);
      await settle();
      expectPayments(PENDING.id).flush(NO_PAYMENTS);
      http.expectOne(summaryUrl(PENDING.shiftId)).flush(shiftSummary());
      await settle();

      button('Fermer')?.click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      expect(document.activeElement).toBe(
        rows()[0].querySelector<HTMLButtonElement>('[data-cash-detail]'),
      );
    });
  });
});
