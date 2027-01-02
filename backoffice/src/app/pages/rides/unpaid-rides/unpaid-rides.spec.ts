import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../../testing/fake-realtime';
import { problem } from '../../../../testing/fleet-fixtures';
import { payment, unpaidRide } from '../../../../testing/payment-fixtures';
import { ride } from '../../../../testing/ride-fixtures';
import { Payment, UnpaidRide } from '../../../api/payment.models';
import { DriverSummary, PassengerSummary } from '../../../api/ride.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { formatInteger } from '../../../shared/format.pipes';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import { RidesPage } from '../rides-page';
import { UNPAID_RIDE_ROLES } from '../rides-tabs';
import { RIDES_REFRESH_SECONDS } from '../rides';
import {
  paymentStatusKey,
  UNPAID_ACCESS_CHECK_SECONDS,
  UNPAID_PAGE_SIZE,
  UnpaidRides,
} from './unpaid-rides';
import { expectBackHome, expectNoBackHome } from '../../../../testing/back-home';
import { discardSupportAlerts } from '../../../../testing/support-banner';

const UNPAID_URL = '/api/v1/payments/unpaid-rides';
const RIDES_URL = '/api/v1/rides';

/** Motif d'écart et client servis par le cœur, qui ne doivent jamais apparaître à l'écran. */
const SECRET_REASON = 'MOTIF-ECART-CONFIDENTIEL';
const CUSTOMER: PassengerSummary = {
  id: 'p-1',
  displayName: 'Client CONFIDENTIEL',
  phoneNumber: '+221770000009',
};

/** Course Wave terminée, paiement en attente, délai dépassé, chauffeur servi. */
const WAVE_OVERDUE = unpaidRide({
  ride: ride({
    id: 'r-1',
    status: 'TERMINEE',
    paymentMethod: 'WAVE',
    passenger: CUSTOMER,
    driver: { id: 'd-1', firstName: 'Modou', lastName: 'DÉMO' } as DriverSummary,
    vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' },
    amountDueXof: 1500,
    completedAt: '2026-11-08T09:00:00Z',
  }),
  lastPayment: { ...payment({ rideId: 'r-1' }), discrepancyReason: SECRET_REASON } as Payment,
  overdue: true,
});

/** Course en espèces, sans paiement, chauffeur non servi (`driver: null`), dans le délai. */
const CASH_NO_DRIVER = unpaidRide({
  ride: ride({
    id: 'r-2',
    status: 'TERMINEE',
    paymentMethod: 'CASH',
    driver: null,
    vehicle: null,
    amountDueXof: 500,
    completedAt: '2026-11-08T10:30:00Z',
  }),
  lastPayment: null,
  overdue: false,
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

describe('Courses non payées', () => {
  let fixture: ComponentFixture<UnpaidRides>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function render(roles: readonly BackofficeRole[] = ['OPERATOR']) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [UnpaidRides],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
        provideFakeRealtime(new FakeRealtimeService()),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(UnpaidRides);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectUnpaid(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === UNPAID_URL);
  }

  async function load(
    items: UnpaidRide[] = [WAVE_OVERDUE, CASH_NO_DRIVER],
    nextCursor: string | null = null,
    roles: readonly BackofficeRole[] = ['OPERATOR'],
  ) {
    await render(roles);
    expectUnpaid().flush({ items, nextCursor });
    await settle();
  }

  function cell(index: number, testId: string): string {
    const row = root.querySelectorAll('tbody tr')[index];
    return visible(row.querySelector(`[data-testid="${testId}"]`));
  }

  function cellOf(index: number, testId: string): Element | null {
    return root.querySelectorAll('tbody tr')[index].querySelector(`[data-testid="${testId}"]`);
  }

  /** Textes des lignes d'une cellule (éléments `span` empilés). */
  function lines(index: number, testId: string): string[] {
    return Array.from(cellOf(index, testId)?.querySelectorAll(':scope > span') ?? []).map(text);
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

  async function choose(selector: string, value: string) {
    const field = root.querySelector(selector) as HTMLSelectElement;
    field.value = value;
    field.dispatchEvent(new Event('change'));
    await settle();
  }

  afterEach(() => {
    discardSupportAlerts(http);
    http.verify();
  });

  describe('liste', () => {
    it('lit la première page avec la taille de page, sans filtre', async () => {
      await render();
      const request = expectUnpaid();
      expect(request.request.params.get('limit')).toBe(String(UNPAID_PAGE_SIZE));
      expect(request.request.params.has('overdue')).toBe(false);
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({ items: [], nextCursor: null });
      await settle();
    });

    it('affiche l’état de chargement, puis les colonnes du critère d’acceptation', async () => {
      await render();
      expect(text(root.querySelector('.state-loading'))).toContain(
        'Chargement des courses non payées…',
      );
      expectUnpaid().flush({ items: [WAVE_OVERDUE, CASH_NO_DRIVER], nextCursor: null });
      await settle();

      const headers = Array.from(root.querySelectorAll('thead th')).map(text);
      expect(headers).toEqual([
        'Terminée le',
        'Véhicule',
        'Chauffeur',
        'Montant dû',
        'Mode choisi',
        'Dernier paiement',
        'Délai',
      ]);
      expect(root.querySelectorAll('tbody tr')).toHaveLength(2);

      // Heure de fin dans le fuseau Africa/Dakar (UTC+0).
      expect(cell(0, 'unpaid-completed-at')).toBe('08/11/2026 · 09:00');
      expect(lines(0, 'unpaid-vehicle')).toEqual(['DEMO-ZG-02', 'N° 02']);
      expect(cell(0, 'unpaid-driver')).toBe('Modou DÉMO');
      // Séparateur des milliers à la française, réduit à une espace par `text()`.
      expect(cell(0, 'unpaid-amount')).toBe(`${formatInteger(1500).replace(/\s/g, ' ')} FCFA`);
      expect(cell(0, 'unpaid-method')).toBe('Wave');
      expect(lines(0, 'unpaid-last-payment')).toEqual(['En attente', 'Wave · 08/11/2026 · 09:05']);
      expect(cell(0, 'unpaid-overdue')).toBe('Délai dépassé');

      expect(cell(1, 'unpaid-method')).toBe('Espèces');
      expect(cell(1, 'unpaid-last-payment')).toBe('Aucune tentative');
      expect(cell(1, 'unpaid-overdue')).toBe('Dans le délai');
      expect(text(root.querySelector('[data-testid="unpaid-count"]'))).toBe('2');
      expect(text(root.querySelector('[data-testid="unpaid-summary"]'))).toContain(
        '2 courses affichées',
      );
    });

    it('rend un tiret, annoncé « Non renseigné », pour un chauffeur ou un véhicule non servis', async () => {
      await load();
      expect(text(cellOf(1, 'unpaid-driver')?.querySelector('[aria-hidden="true"]'))).toBe('—');
      expect(text(cellOf(1, 'unpaid-vehicle')?.querySelector('[aria-hidden="true"]'))).toBe('—');
      const driverCell = root
        .querySelectorAll('tbody tr')[1]
        .querySelector('[data-testid="unpaid-driver"]');
      expect(text(driverCell?.querySelector('.visually-hidden'))).toBe('Non renseigné');
    });

    it('annonce le résumé de lecture au lecteur d’écran', async () => {
      await load();
      await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
      await settle();
      expect(text(root.querySelector('[data-testid="unpaid-announce"]'))).toContain(
        '2 courses affichées',
      );
    });

    it('n’affiche jamais le motif d’écart du dernier paiement, même servi au gestionnaire', async () => {
      await load([WAVE_OVERDUE], null, ['FLEET_MANAGER']);
      expect(root.textContent).not.toContain(SECRET_REASON);
    });

    it('n’affiche ni le nom ni le numéro du client', async () => {
      await load();
      expect(root.textContent).not.toContain('Client CONFIDENTIEL');
      expect(root.textContent).not.toContain('77 000 00 09');
      expect(root.textContent).not.toContain('770000009');
    });

    it('a un libellé pour chaque état de paiement du contrat, et un libellé fixe sinon', () => {
      expect(paymentStatusKey('FAILED')).toBe('unpaidRides.paymentStatus.FAILED');
      expect(paymentStatusKey('AUTRE')).toBe('unpaidRides.paymentStatus.unknown');
    });
  });

  describe('vide', () => {
    it('affiche « Aucune course terminée non payée. » sans tableau', async () => {
      await load([]);
      expect(root.querySelector('table')).toBeNull();
      expect(text(root.querySelector('[data-testid="unpaid-empty"]'))).toBe(
        'Aucune course terminée non payée.',
      );
      expect(text(root.querySelector('[data-testid="unpaid-count"]'))).toBe('0');
    });
  });

  describe('filtres', () => {
    it('envoie overdue et paymentMethod, puis affiche le vide filtré', async () => {
      await load();
      await choose('#unpaid-overdue', 'true');
      await choose('#unpaid-method', 'CASH');
      root.querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();

      const request = expectUnpaid();
      expect(request.request.params.get('overdue')).toBe('true');
      expect(request.request.params.get('paymentMethod')).toBe('CASH');
      request.flush({ items: [], nextCursor: null });
      await settle();
      expect(text(root.querySelector('[data-testid="unpaid-empty"]'))).toBe(
        'Aucune course non payée ne correspond à ces filtres.',
      );
    });

    it('envoie overdue=false pour « Dans le délai », et « Effacer le filtre » relit sans filtre', async () => {
      await load();
      await choose('#unpaid-overdue', 'false');
      root.querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      const filtered = expectUnpaid();
      expect(filtered.request.params.get('overdue')).toBe('false');
      expect(filtered.request.params.has('paymentMethod')).toBe(false);
      filtered.flush({ items: [CASH_NO_DRIVER], nextCursor: null });
      await settle();

      button('Effacer le filtre').click();
      await settle();
      const reset = expectUnpaid();
      expect(reset.request.params.has('overdue')).toBe(false);
      reset.flush({ items: [], nextCursor: null });
      await settle();
    });
  });

  describe('erreurs', () => {
    it('401 : propose de se reconnecter, sans « Réessayer »', async () => {
      await render();
      expectUnpaid().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();
      const alert = root.querySelector('[data-testid="unpaid-error"]');
      expect(alert?.getAttribute('role')).toBe('alert');
      expect(text(alert)).toContain("Votre session n'est plus valide");
      expect(hasButton('Réessayer')).toBe(false);
      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalled();
    });

    it('403 : explique le refus, sans « Réessayer » ni tableau', async () => {
      await render();
      expectUnpaid().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();
      expect(text(root.querySelector('[data-testid="unpaid-error"]'))).toContain(
        "Votre compte n'a pas le droit",
      );
      expect(hasButton('Réessayer')).toBe(false);
      expect(root.querySelector('table')).toBeNull();
      expectBackHome(root);
    });

    it('réseau : « Réessayer » relit la première page', async () => {
      await render();
      expectUnpaid().error(new ProgressEvent('error'));
      await settle();
      expect(text(root.querySelector('[data-testid="unpaid-error"]'))).toContain(
        'Le serveur ne répond pas',
      );
      button('Réessayer').click();
      await settle();
      expectUnpaid().flush({ items: [WAVE_OVERDUE], nextCursor: null });
      await settle();
      expect(root.querySelectorAll('tbody tr')).toHaveLength(1);
    });
  });

  describe('pagination', () => {
    it('« Afficher plus » lit la page suivante avec le curseur et les filtres, et l’ajoute', async () => {
      await render();
      expectUnpaid().flush({ items: [WAVE_OVERDUE], nextCursor: 'curseur-2' });
      await settle();
      expect(text(root.querySelector('[data-testid="unpaid-count"]'))).toBe('1+');

      button('Afficher plus').click();
      await settle();
      const next = expectUnpaid();
      expect(next.request.params.get('cursor')).toBe('curseur-2');
      expect(next.request.params.get('limit')).toBe(String(UNPAID_PAGE_SIZE));
      // Une course déjà affichée n'est pas répétée.
      next.flush({ items: [WAVE_OVERDUE, CASH_NO_DRIVER], nextCursor: null });
      await settle();

      expect(root.querySelectorAll('tbody tr')).toHaveLength(2);
      expect(hasButton('Afficher plus')).toBe(false);
    });

    it.each([401, 403])(
      '« Afficher plus » refusé (%i) : liste effacée, erreur de page affichée',
      async (status) => {
        await render();
        expectUnpaid().flush({ items: [WAVE_OVERDUE], nextCursor: 'curseur-2' });
        await settle();

        button('Afficher plus').click();
        await settle();
        expectUnpaid().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: 'Refus',
        });
        await settle();

        expect(root.querySelectorAll('tbody tr')).toHaveLength(0);
        expect(root.querySelector('[data-testid="unpaid-error"]')).not.toBeNull();
        expect(hasButton('Afficher plus')).toBe(false);
        expect(text(root)).not.toContain('CONFIDENTIEL');
        if (status === 403) {
          expectBackHome(root.querySelector('[data-testid="unpaid-error"]') as HTMLElement);
        } else {
          expectNoBackHome(root);
          expect(hasButton('Se reconnecter')).toBe(true);
        }
      },
    );

    it('« Afficher plus » en erreur 500 : liste gardée, « Réessayer » et « Afficher plus » visibles', async () => {
      await render();
      expectUnpaid().flush({ items: [WAVE_OVERDUE], nextCursor: 'curseur-2' });
      await settle();

      button('Afficher plus').click();
      await settle();
      expectUnpaid().flush(problem(500, 'X'), { status: 500, statusText: 'Refus' });
      await settle();

      expect(root.querySelectorAll('tbody tr')).toHaveLength(1);
      expect(hasButton('Afficher plus')).toBe(true);
      expectNoBackHome(root);
    });

    it('un échec d’« Afficher plus » garde la liste et « Réessayer » relance la page suivante', async () => {
      await render();
      expectUnpaid().flush({ items: [WAVE_OVERDUE], nextCursor: 'curseur-2' });
      await settle();

      button('Afficher plus').click();
      await settle();
      expectUnpaid().error(new ProgressEvent('error'));
      await settle();
      expect(root.querySelectorAll('tbody tr')).toHaveLength(1);

      button('Réessayer').click();
      await settle();
      const retry = expectUnpaid();
      expect(retry.request.params.get('cursor')).toBe('curseur-2');
      retry.flush({ items: [CASH_NO_DRIVER], nextCursor: null });
      await settle();
      expect(root.querySelectorAll('tbody tr')).toHaveLength(2);
    });
  });

  describe('contrôle d’accès du volet de détail', () => {
    const RIDE_URL = `${RIDES_URL}/r-1`;
    const TICK = UNPAID_ACCESS_CHECK_SECONDS * 1000;

    beforeEach(() => {
      vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] });
    });

    afterEach(() => {
      vi.useRealTimers();
    });

    async function openDetail() {
      await load();
      root.querySelector<HTMLButtonElement>('[data-unpaid-detail="r-1"]')?.click();
      await settle();
      // Lecture du volet lui-même (RideDetail), servie une fois.
      http
        .expectOne((r) => r.method === 'GET' && r.url === RIDE_URL)
        .flush({ ...WAVE_OVERDUE.ride });
      await settle();
      // Paiements et historique du volet : pages vides.
      http
        .match((r) => r.url === `${RIDE_URL}/payments` || r.url === `${RIDE_URL}/events`)
        .forEach((request) => request.flush({ items: [], nextCursor: null }));
      await settle();
    }

    function expectCheck(): TestRequest {
      return http.expectOne((r) => r.method === 'GET' && r.url === RIDE_URL);
    }

    function refuse(request: TestRequest, status: number) {
      request.flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
        status,
        statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
      });
    }

    async function closeDrawer() {
      const close = Array.from(root.querySelectorAll('dialog button')).find(
        (item) => text(item) === 'Fermer',
      ) as HTMLButtonElement;
      close.click();
      await settle();
    }

    it('reprend la cadence de « Courses »', () => {
      expect(UNPAID_ACCESS_CHECK_SECONDS).toBe(RIDES_REFRESH_SECONDS);
    });

    it('relit la course du volet à chaque tour, réponse jetée', async () => {
      await openDetail();
      for (let turn = 0; turn < 2; turn++) {
        vi.advanceTimersByTime(TICK);
        await settle();
        expectCheck().flush({ ...WAVE_OVERDUE.ride, amountDueXof: 9999 });
        await settle();
      }
      expect(root.querySelector('dialog')).not.toBeNull();
      expect(root.textContent).not.toContain('9999');
      http.expectNone((r) => r.url === UNPAID_URL);
    });

    it('aucun contrôle volet fermé : la liste seule est relue (repli)', async () => {
      await load();
      vi.advanceTimersByTime(TICK);
      await settle();
      http.expectNone((r) => r.url.startsWith(RIDES_URL));
      expectUnpaid().flush({ items: [WAVE_OVERDUE], nextCursor: null });
      await settle();
    });

    it('aucun contrôle onglet masqué, reprise au tour suivant', async () => {
      await openDetail();
      const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
      try {
        vi.advanceTimersByTime(TICK * 2);
        await settle();
        http.expectNone((r) => r.url === RIDE_URL);
      } finally {
        visibility.mockRestore();
      }
      vi.advanceTimersByTime(TICK);
      await settle();
      expectCheck().flush({ ...WAVE_OVERDUE.ride });
    });

    it('un seul contrôle en vol', async () => {
      await openDetail();
      vi.advanceTimersByTime(TICK);
      await settle();
      const first = expectCheck();
      vi.advanceTimersByTime(TICK * 2);
      await settle();
      http.expectNone((r) => r.url === RIDE_URL);
      first.flush({ ...WAVE_OVERDUE.ride });
      await settle();
      vi.advanceTimersByTime(TICK);
      await settle();
      expectCheck().flush({ ...WAVE_OVERDUE.ride });
    });

    it.each([401, 403])(
      'refus %i : volet fermé, liste et client effacés, erreur affichée, plus de requête',
      async (status) => {
        await openDetail();
        vi.advanceTimersByTime(TICK);
        await settle();
        refuse(expectCheck(), status);
        await settle();

        expect(root.querySelector('dialog')).toBeNull();
        expect(root.querySelector('fj-ride-detail')).toBeNull();
        expect(root.querySelector('tbody')).toBeNull();
        expect(root.querySelector('[data-testid="unpaid-error"]')).not.toBeNull();
        expect(hasButton('Se reconnecter')).toBe(status === 401);
        const banner = root.querySelector('[data-testid="unpaid-error"]');
        expect(banner?.getAttribute('role')).toBe('alert');
        expect(document.activeElement).toBe(banner);
        expect(root.textContent).not.toContain('CONFIDENTIEL');
        expect(root.textContent).not.toContain('770000009');
        expect(root.textContent).not.toContain('DEMO-ZG-02');
        const state = JSON.stringify(
          (fixture.componentInstance as unknown as { state: () => unknown }).state(),
        );
        expect(state).not.toContain('CONFIDENTIEL');
        expect(state).not.toContain('770000009');
        expect(state).not.toContain('r-1');

        vi.advanceTimersByTime(TICK * 3);
        await settle();
        http.expectNone((r) => r.url.startsWith(RIDES_URL) || r.url === UNPAID_URL);
      },
    );

    it('erreur 500 : volet gardé, nouvel essai au tour suivant', async () => {
      await openDetail();
      vi.advanceTimersByTime(TICK);
      await settle();
      expectCheck().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();
      expect(root.querySelector('dialog')).not.toBeNull();
      expect(root.querySelector('[data-testid="unpaid-error"]')).toBeNull();

      vi.advanceTimersByTime(TICK);
      await settle();
      expectCheck().flush({ ...WAVE_OVERDUE.ride });
      await settle();
      expect(root.querySelector('dialog')).not.toBeNull();
    });

    it('fermeture avant la réponse : contrôle abandonné, aucun effet d’un refus tardif', async () => {
      await openDetail();
      vi.advanceTimersByTime(TICK);
      await settle();
      const pending = expectCheck();
      await closeDrawer();
      expect(pending.cancelled).toBe(true);
      expect(root.querySelector('[data-testid="unpaid-error"]')).toBeNull();
      expect(root.querySelectorAll('tbody tr')).toHaveLength(2);
      vi.advanceTimersByTime(TICK * 3);
      await settle();
      http.expectNone((r) => r.url === RIDE_URL);
      // Volet fermé, la liste est relue en repli (une lecture à la fois, sans réponse entre-temps).
      expectUnpaid().flush({ items: [WAVE_OVERDUE, CASH_NO_DRIVER], nextCursor: null });
    });

    it('destruction de la page : minuteur arrêté et contrôle abandonné', async () => {
      await openDetail();
      vi.advanceTimersByTime(TICK);
      await settle();
      const pending = expectCheck();
      fixture.destroy();
      expect(pending.cancelled).toBe(true);
      vi.advanceTimersByTime(TICK * 3);
      http.expectNone((r) => r.url === RIDE_URL);
    });
  });

  describe('détail et rôles', () => {
    it('ouvre le détail existant de la course par sa date (getRide)', async () => {
      await load();
      const link = root.querySelector<HTMLButtonElement>('[data-unpaid-detail="r-1"]');
      expect(link?.getAttribute('aria-label')).toBe(
        'Voir le détail de la course terminée le 08/11/2026 · 09:00',
      );
      link?.click();
      await settle();
      http.expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/r-1`);
      expect(root.querySelector('fj-ride-detail')).not.toBeNull();
    });

    it('reprend les rôles du contrat de listUnpaidRides', () => {
      expect(UNPAID_RIDE_ROLES).toEqual(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN']);
    });

    it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'])(
      'montre l’onglet « Non payées », actif, et lit la liste pour le rôle %s',
      async (role) => {
        await load([WAVE_OVERDUE], null, [role]);
        const tab = root.querySelector('[data-testid="rides-tab-unpaid"]');
        expect(text(tab)).toBe('Non payées');
        expect(tab?.getAttribute('aria-current')).toBe('page');
        expect(tab?.getAttribute('href')).toBe('/courses?vue=non-payees');
        const all = root.querySelector('[data-testid="rides-tab-all"]');
        expect(all?.getAttribute('aria-current')).toBeNull();
        expect(all?.getAttribute('href')).toBe('/courses');
      },
    );

    it('sans rôle de listUnpaidRides : aucune lecture, ni onglet ni liste', async () => {
      await render([]);
      http.expectNone(UNPAID_URL);
      expect(root.querySelector('table')).toBeNull();
      expect(root.querySelector('[data-testid="rides-tab-unpaid"]')).toBeNull();
    });
  });
});

describe('Courses : vues de la page', () => {
  async function renderPage(vue: string | null) {
    const params = convertToParamMap(vue ? { vue } : {});
    TestBed.configureTestingModule({
      imports: [RidesPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(['OPERATOR'])),
        provideFakeRealtime(new FakeRealtimeService()),
        {
          provide: ActivatedRoute,
          useValue: { queryParamMap: of(params), snapshot: { queryParamMap: params } },
        },
      ],
    });
    const fixture = TestBed.createComponent(RidesPage);
    fixture.detectChanges();
    await fixture.whenStable();
    return { root: fixture.nativeElement as HTMLElement, fixture };
  }

  it('ouvre « Toutes les courses » par défaut', async () => {
    const { root, fixture } = await renderPage(null);
    expect(root.querySelector('fj-rides')).not.toBeNull();
    expect(root.querySelector('fj-unpaid-rides')).toBeNull();
    fixture.destroy();
  });

  it('ouvre « Non payées » avec ?vue=non-payees', async () => {
    const { root, fixture } = await renderPage('non-payees');
    expect(root.querySelector('fj-unpaid-rides')).not.toBeNull();
    expect(root.querySelector('fj-rides')).toBeNull();
    TestBed.inject(HttpTestingController).expectOne((r) => r.url === UNPAID_URL);
    fixture.destroy();
  });
});
