import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import {
  ActivatedRouteSnapshot,
  provideRouter,
  RouterStateSnapshot,
  UrlTree,
} from '@angular/router';

import { driver, shift } from '../../../testing/driver-fixtures';
import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem, vehicle } from '../../../testing/fleet-fixtures';
import { routes } from '../../app.routes';
import { roleGuard } from '../../auth/auth.guards';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import { DriversShifts, SHIFT_PAGE_SIZE, SHIFT_READ_ROLES } from './drivers-shifts';
import { expectBackHome, expectNoBackHome } from '../../../testing/back-home';

const SHIFTS_URL = '/api/v1/shifts';
const VEHICLES_URL = '/api/v1/vehicles';
/** Liste des chauffeurs, sous les services : couverte par `drivers/drivers-list.spec.ts`. */
const DRIVERS_URL = '/api/v1/drivers';

const V1 = vehicle({ id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' });
const V2 = vehicle({ id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: null });

const OPEN = shift({
  id: 's-3',
  driverId: 'chauffeur-demo-3',
  vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: null },
  status: 'OPEN',
  startedAt: '2026-10-29T23:30:00Z',
  endedAt: null,
  startOdometerKm: 20010,
  endOdometerKm: null,
});
const CLOSED = shift({
  id: 's-2',
  driverId: 'chauffeur-demo-1',
  status: 'CLOSED',
  startedAt: '2026-10-29T07:00:00Z',
  endedAt: '2026-10-29T15:05:00Z',
  startOdometerKm: 12450,
  endOdometerKm: 12538,
});
const OLDER = shift({
  id: 's-1',
  driverId: 'chauffeur-demo-2',
  startedAt: '2026-10-28T06:10:00Z',
  endedAt: '2026-10-28T14:00:00Z',
});

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Chauffeurs et services : services', () => {
  let fixture: ComponentFixture<DriversShifts>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function render(roles: readonly BackofficeRole[] = ['OPERATOR']) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [DriversShifts],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(DriversShifts);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectShifts(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === SHIFTS_URL);
  }

  function expectVehicles(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === VEHICLES_URL);
  }

  async function load(items = [OPEN, CLOSED], nextCursor: string | null = null) {
    await render();
    expectVehicles().flush({ items: [V1, V2], nextCursor: null });
    expectShifts().flush({ items, nextCursor });
    await settle();
  }

  function rows(): string[] {
    return Array.from(root.querySelectorAll('tbody tr')).map((row) => text(row));
  }

  function cells(index: number): string[] {
    const row = root.querySelectorAll('tbody tr')[index];
    return Array.from(row.querySelectorAll('th, td')).map((cell) => text(cell));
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

  async function choose(id: string, value: string) {
    const field = root.querySelector(`#${id}`) as HTMLInputElement | HTMLSelectElement;
    field.value = value;
    field.dispatchEvent(new Event(field instanceof HTMLSelectElement ? 'change' : 'input'));
    await settle();
  }

  async function submitFilters() {
    root.querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  afterEach(() => {
    http
      .match((r) => r.url === DRIVERS_URL)
      .forEach((r) => r.flush({ items: [], nextCursor: null }));
    http.verify();
  });

  it('remplace le message provisoire par la liste des chauffeurs', async () => {
    await load();

    const drivers = root.querySelector('[data-testid="drivers-list"]');
    expect(drivers).not.toBeNull();
    expect(text(drivers?.querySelector('h2'))).toBe('Chauffeurs');
    expect(root.textContent).not.toContain('prochaine version');
    expect(root.textContent).not.toContain('À venir');
    // La liste des chauffeurs vient après les services.
    const services = root.querySelector('#shifts-title')?.closest('section');
    expect(
      services &&
        drivers &&
        services.compareDocumentPosition(drivers) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
    http
      .expectOne((r) => r.url === DRIVERS_URL && r.params.get('limit') === '20')
      .flush({ items: [], nextCursor: null });
  });

  describe('liste', () => {
    it('annonce le chargement, puis demande la première page avec la taille prévue', async () => {
      await render();
      expect(root.textContent).toContain('Chargement des services…');

      expectVehicles().flush({ items: [V1, V2], nextCursor: null });
      const request = expectShifts();
      expect(request.request.params.keys()).toEqual(['limit']);
      expect(request.request.params.get('limit')).toBe(String(SHIFT_PAGE_SIZE));
      request.flush({ items: [OPEN, CLOSED], nextCursor: null });
      await settle();

      expect(root.textContent).not.toContain('Chargement des services…');
      expect(rows()).toHaveLength(2);
    });

    it('affiche chauffeur, véhicule, statut, heures, kilométrages et durée d’un service fermé', async () => {
      await load();

      expect(cells(1)).toEqual([
        '29/10/2026 · 07:00',
        'chauffeur-demo-1',
        expect.stringContaining('DEMO-ZG-01'),
        'Fermé',
        '29/10/2026 · 15:05',
        '8 h 05',
        '12 450 km',
        '12 538 km',
      ]);
      const vehicleCell = root.querySelectorAll('tbody tr')[1].querySelectorAll('td')[1];
      expect(text(vehicleCell.querySelector('.strong'))).toBe('DEMO-ZG-01');
      expect(text(vehicleCell.querySelector('.sub'))).toBe('N° 01');
    });

    it('affiche un service ouvert sans fin, sans durée ni kilométrage de fin', async () => {
      await load();

      expect(cells(0)).toEqual([
        '29/10/2026 · 23:30',
        'chauffeur-demo-3',
        'DEMO-ZG-02',
        'Ouvert',
        'En cours',
        '—',
        '20 010 km',
        '—',
      ]);
    });

    it('affiche les heures dans le fuseau Africa/Dakar, pas dans celui du poste', async () => {
      await load([
        shift({
          id: 's-9',
          startedAt: '2026-10-29T22:45:00-02:00',
          endedAt: '2026-10-30T09:15:00+01:00',
        }),
      ]);

      // 22:45 à UTC−2 et 09:15 à UTC+1 : 00:45 et 08:15 à Dakar (UTC+0).
      expect(cells(0)[0]).toBe('30/10/2026 · 00:45');
      expect(cells(0)[4]).toBe('30/10/2026 · 08:15');
      expect(cells(0)[5]).toBe('7 h 30');
    });

    it('garde l’ordre du serveur : heure d’ouverture décroissante', async () => {
      await load([OPEN, CLOSED, OLDER]);

      expect(rows().map((row) => row.slice(0, 18))).toEqual([
        '29/10/2026 · 23:30',
        '29/10/2026 · 07:00',
        '28/10/2026 · 06:10',
      ]);
    });

    it('n’affiche aucune clé de traduction brute', async () => {
      await load();
      expect(root.textContent).not.toMatch(/shifts\.|nav\.|common\./);
    });

    it('affiche la liste vide', async () => {
      await load([]);

      expect(root.querySelector('table')).toBeNull();
      expect(root.textContent).toContain('Aucun service enregistré pour le moment.');
    });
  });

  describe('pagination', () => {
    it('ajoute la page suivante avec le curseur, puis retire « Afficher plus »', async () => {
      await load([OPEN, CLOSED], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      const request = expectShifts();
      expect(request.request.params.get('cursor')).toBe('curseur-2');
      expect(request.request.params.get('limit')).toBe(String(SHIFT_PAGE_SIZE));
      request.flush({ items: [OLDER], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(3);
      expect(hasButton('Afficher plus')).toBe(false);
    });

    it('garde les filtres sur la page suivante', async () => {
      await load([OPEN, CLOSED]);
      await choose('shift-status', 'CLOSED');
      await submitFilters();
      expectShifts().flush({ items: [CLOSED], nextCursor: 'curseur-f' });
      await settle();

      button('Afficher plus').click();
      await settle();
      const request = expectShifts();
      expect(request.request.params.get('status')).toBe('CLOSED');
      expect(request.request.params.get('cursor')).toBe('curseur-f');
      request.flush({ items: [OLDER], nextCursor: null });
    });

    it('garde la liste après l’échec de la page suivante et réessaie la même page', async () => {
      await load([OPEN, CLOSED], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      expectShifts().error(new ProgressEvent('error'));
      await settle();

      expect(rows()).toHaveLength(2);
      expect(root.textContent).toContain('Le serveur ne répond pas');

      button('Réessayer').click();
      await settle();
      const retry = expectShifts();
      expect(retry.request.params.get('cursor')).toBe('curseur-2');
      retry.flush({ items: [OLDER], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(3);
      expect(root.textContent).not.toContain('Le serveur ne répond pas');
    });
    it.each([
      [403, false, true],
      [401, true, false],
      [500, true, false],
    ])(
      'un refus de la page suivante des services (%i) : « Afficher plus » visible = %s, « Retour à l’accueil » = %s',
      async (status, moreVisible, backHome) => {
        await load([OPEN, CLOSED], 'curseur-2');
        button('Afficher plus').click();
        await settle();
        expectShifts().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'X'), {
          status,
          statusText: 'Refus',
        });
        await settle();

        expect(rows()).toHaveLength(2);
        expect(root.textContent?.includes('Afficher plus')).toBe(moreVisible);
        if (backHome) {
          expectBackHome(root);
          expect(root.textContent).not.toContain('Réessayer');
        } else {
          expectNoBackHome(root);
        }
      },
    );

    it('propose de se reconnecter sur un 401 de la page suivante et garde la liste', async () => {
      await load([OPEN, CLOSED], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      expectShifts().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(rows()).toHaveLength(2);
      expect(rows()[0]).toContain('chauffeur-demo-3');
      expect(hasButton('Réessayer')).toBe(false);

      const reconnect = button('Se reconnecter');
      expect(reconnect.classList).toContain('btn');
      reconnect.click();
      expect(auth.login).toHaveBeenCalledOnce();
      http.expectNone((r) => r.url === SHIFTS_URL);
      await settle();
      expect(rows()).toHaveLength(2);
      expectNoBackHome(root);
    });

    it('propose de réessayer, sans reconnexion, sur une autre erreur de la page suivante', async () => {
      await load([OPEN, CLOSED], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      expectShifts().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Internal Server Error',
      });
      await settle();

      expect(rows()).toHaveLength(2);
      expect(hasButton('Se reconnecter')).toBe(false);
      expect(button('Réessayer').classList).toContain('btn');
      expect(auth.login).not.toHaveBeenCalled();
    });
  });

  describe('filtres', () => {
    it('propose les véhicules de la flotte, immatriculation et numéro', async () => {
      await load();

      const options = Array.from(root.querySelectorAll('#shift-vehicle option')).map((o) =>
        text(o),
      );
      expect(options).toEqual(['Tous les véhicules', 'DEMO-ZG-01 · n° 01', 'DEMO-ZG-02']);
      const statuses = Array.from(root.querySelectorAll('#shift-status option')).map((o) =>
        text(o),
      );
      expect(statuses).toEqual(['Tous les statuts', 'Ouvert', 'Fermé']);
    });

    it('envoie statut, véhicule et période en jours de Dakar, dernier jour compris', async () => {
      await load();
      await choose('shift-status', 'OPEN');
      await choose('shift-vehicle', 'v-2');
      await choose('shift-from', '2026-10-01');
      await choose('shift-to', '2026-10-30');
      await submitFilters();

      const request = expectShifts();
      const params = request.request.params;
      expect(params.get('status')).toBe('OPEN');
      expect(params.get('vehicleId')).toBe('v-2');
      expect(params.get('from')).toBe('2026-10-01T00:00:00.000Z');
      expect(params.get('to')).toBe('2026-10-31T00:00:00.000Z');
      expect(params.has('cursor')).toBe(false);
      request.flush({ items: [], nextCursor: null });
      await settle();

      expect(root.textContent).toContain('Aucun service ne correspond à ces filtres.');
    });

    it('accepte une période d’un seul jour et une borne seule', async () => {
      await load();
      await choose('shift-from', '2026-10-29');
      await choose('shift-to', '2026-10-29');
      await submitFilters();
      let params = expectShifts().request.params;
      expect(params.get('from')).toBe('2026-10-29T00:00:00.000Z');
      expect(params.get('to')).toBe('2026-10-30T00:00:00.000Z');
      http.match(() => true).forEach((r) => r.flush({ items: [], nextCursor: null }));

      await choose('shift-from', '');
      await submitFilters();
      const request = expectShifts();
      params = request.request.params;
      expect(params.has('from')).toBe(false);
      expect(params.get('to')).toBe('2026-10-30T00:00:00.000Z');
      request.flush({ items: [], nextCursor: null });
    });

    it('refuse une fin avant le début sans appeler l’API', async () => {
      await load();
      await choose('shift-from', '2026-10-30');
      await choose('shift-to', '2026-10-29');
      await submitFilters();

      http.expectNone((r) => r.url === SHIFTS_URL);
      expect(root.querySelector('[role="alert"]')?.textContent).toContain(
        'La date de fin doit être le même jour que la date de début ou après.',
      );
      expect(root.querySelector('#shift-to')?.getAttribute('aria-invalid')).toBe('true');
      expect(rows()).toHaveLength(2);
    });

    it('efface les filtres et relit la liste complète', async () => {
      await load();
      await choose('shift-status', 'CLOSED');
      await submitFilters();
      expectShifts().flush({ items: [CLOSED], nextCursor: null });
      await settle();

      button('Effacer les filtres').click();
      await settle();
      const request = expectShifts();
      expect(request.request.params.keys()).toEqual(['limit']);
      request.flush({ items: [], nextCursor: null });
      await settle();

      expect((root.querySelector('#shift-status') as HTMLSelectElement).value).toBe('');
      expect(root.textContent).toContain('Aucun service enregistré pour le moment.');
    });

    it('laisse la liste utilisable si les véhicules ne se chargent pas, et les relit', async () => {
      await render();
      expectVehicles().error(new ProgressEvent('error'));
      expectShifts().flush({ items: [CLOSED], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(1);
      expect(root.textContent).toContain("La liste des véhicules n'a pas pu être chargée.");
      // Bouton commun : la classe .btn garantit une zone cliquable d'au moins 48 × 48 px.
      expect(button('Réessayer').classList).toContain('btn');

      button('Réessayer').click();
      await settle();
      expectVehicles().flush({ items: [V1], nextCursor: null });
      await settle();

      expect(root.querySelectorAll('#shift-vehicle option')).toHaveLength(2);
    });
  });

  describe('nom du chauffeur', () => {
    const MODOU = driver({ id: 'chauffeur-demo-1', firstName: 'Modou', lastName: 'Démo' });
    const AISSATOU = driver({ id: 'chauffeur-demo-3', firstName: 'Aïssatou', lastName: 'Test' });

    /** Lecture des noms (pages de 100), distincte de la liste des chauffeurs (pages de 20). */
    function nameRequests(): TestRequest[] {
      return http.match((r) => r.url === DRIVERS_URL && r.params.get('limit') === '100');
    }

    async function renderWithShifts() {
      await render();
      expectVehicles().flush({ items: [V1, V2], nextCursor: null });
      expectShifts().flush({ items: [OPEN, CLOSED], nextCursor: null });
      await settle();
    }

    it('affiche le nom du chauffeur à la place de l’identifiant', async () => {
      await renderWithShifts();
      const [request] = nameRequests();
      expect(request.request.params.keys()).toEqual(['limit']);
      request.flush({ items: [MODOU, AISSATOU], nextCursor: null });
      await settle();

      expect(cells(0)[1]).toBe('Aïssatou Test');
      expect(cells(1)[1]).toBe('Modou Démo');
      expect(root.textContent).not.toContain('chauffeur-demo-1');
      expect(root.textContent).not.toContain('chauffeur-demo-3');
      expect(root.querySelector('#shift-drivers-error')).toBeNull();
    });

    it('garde l’identifiant d’un chauffeur absent de la liste', async () => {
      await renderWithShifts();
      nameRequests()[0].flush({ items: [MODOU], nextCursor: null });
      await settle();

      expect(cells(0)[1]).toBe('chauffeur-demo-3');
      expect(cells(1)[1]).toBe('Modou Démo');
      expect(root.querySelector('#shift-drivers-error')).toBeNull();
    });

    it('lit les chauffeurs page par page jusqu’au bout', async () => {
      await renderWithShifts();
      nameRequests()[0].flush({ items: [MODOU], nextCursor: 'curseur-chauffeurs-2' });
      await settle();
      expect(cells(0)[1]).toBe('chauffeur-demo-3');

      const [second] = nameRequests();
      expect(second.request.params.get('cursor')).toBe('curseur-chauffeurs-2');
      second.flush({ items: [AISSATOU], nextCursor: null });
      await settle();

      expect(cells(0)[1]).toBe('Aïssatou Test');
      expect(cells(1)[1]).toBe('Modou Démo');
      expect(nameRequests()).toHaveLength(0);
    });

    it('ne lit ni n’affiche aucune note moyenne', async () => {
      await renderWithShifts();
      nameRequests()[0].flush({
        items: [{ ...MODOU, averageRating: 4.7 }],
        nextCursor: null,
      });
      await settle();

      expect(cells(1)[1]).toBe('Modou Démo');
      expect(root.querySelector('tbody')?.textContent).not.toContain('4,7');
      expect(root.querySelector('tbody')?.textContent).not.toContain('4.7');
    });

    for (const [status, statusText] of [
      [401, 'Unauthorized'],
      [403, 'Forbidden'],
      [500, 'Server Error'],
    ] as const) {
      it(`garde la liste des services et les identifiants si les chauffeurs répondent ${status}`, async () => {
        await renderWithShifts();
        nameRequests()[0].flush(problem(status, 'ERREUR'), { status, statusText });
        await settle();

        expect(rows()).toHaveLength(2);
        expect(cells(0)[1]).toBe('chauffeur-demo-3');
        expect(cells(1)[1]).toBe('chauffeur-demo-1');
        expect(root.querySelector('.state-error')).toBeNull();
        const banner = root.querySelector('#shift-drivers-error');
        expect(banner?.getAttribute('role')).toBe('status');
        expect(text(banner)).toContain("Les noms des chauffeurs n'ont pas pu être lus");
      });
    }

    it('propose de se reconnecter, et non de réessayer, si les chauffeurs répondent 401', async () => {
      await renderWithShifts();
      nameRequests()[0].flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(hasButton('Réessayer')).toBe(false);
      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalledOnce();
      expect(nameRequests()).toHaveLength(0);
      expect(rows()).toHaveLength(2);
    });

    it('ne propose aucun nouvel essai si les chauffeurs répondent 403', async () => {
      await renderWithShifts();
      nameRequests()[0].flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(hasButton('Réessayer')).toBe(false);
      expect(hasButton('Se reconnecter')).toBe(false);
      expect(rows()).toHaveLength(2);
    });

    it('propose de réessayer, sans reconnexion, si les chauffeurs répondent 500', async () => {
      await renderWithShifts();
      nameRequests()[0].flush(problem(500, 'ERREUR'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();

      expect(hasButton('Se reconnecter')).toBe(false);
      button('Réessayer').click();
      await settle();
      expect(nameRequests()).toHaveLength(1);
    });

    it('garde les identifiants sur une erreur réseau et propose de réessayer', async () => {
      await renderWithShifts();
      nameRequests()[0].error(new ProgressEvent('error'));
      await settle();

      expect(rows()).toHaveLength(2);
      expect(cells(1)[1]).toBe('chauffeur-demo-1');
      expect(root.querySelector('.state-error')).toBeNull();

      button('Réessayer').click();
      await settle();
      nameRequests()[0].flush({ items: [MODOU, AISSATOU], nextCursor: null });
      await settle();

      expect(cells(1)[1]).toBe('Modou Démo');
      expect(root.querySelector('#shift-drivers-error')).toBeNull();
    });

    it('garde le nom des chauffeurs en ajoutant la page suivante de services', async () => {
      await render();
      expectVehicles().flush({ items: [V1, V2], nextCursor: null });
      expectShifts().flush({ items: [OPEN], nextCursor: 'curseur-2' });
      nameRequests()[0].flush({ items: [MODOU, AISSATOU], nextCursor: null });
      await settle();

      button('Afficher plus').click();
      await settle();
      expectShifts().flush({ items: [CLOSED], nextCursor: null });
      await settle();

      expect([cells(0)[1], cells(1)[1]]).toEqual(['Aïssatou Test', 'Modou Démo']);
    });
  });

  describe('erreurs', () => {
    it('signale une erreur réseau et recharge à la demande', async () => {
      await render();
      expectVehicles().flush({ items: [], nextCursor: null });
      expectShifts().error(new ProgressEvent('error'));
      await settle();

      expect(text(root.querySelector('.state-error p'))).toBe(
        'Le serveur ne répond pas. Vérifiez la connexion, puis réessayez.',
      );
      button('Réessayer').click();
      await settle();
      expectShifts().flush({ items: [CLOSED], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(1);
    });

    it('signale un refus 403 de l’API sans proposer de réessayer', async () => {
      await render();
      expectVehicles().flush({ items: [], nextCursor: null });
      expectShifts().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(root.querySelector('.state-error p'))).toContain("n'a pas le droit");
      expect(root.querySelector('.state-error button')).toBeNull();
      expectBackHome(root);
    });

    it('propose de se reconnecter sur un 401', async () => {
      await render();
      expectVehicles().flush({ items: [], nextCursor: null });
      expectShifts().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalledOnce();
    });
  });
});

describe('Chauffeurs et services : rôles', () => {
  function guard(roles: readonly BackofficeRole[]): boolean | UrlTree {
    const fake = new FakeAuthService(roles);
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideFakeAuth(fake)] });
    const route = (routes[0].children ?? []).find((child) => child.path === 'chauffeurs-services');
    const snapshot = { data: route?.data ?? {} } as unknown as ActivatedRouteSnapshot;
    return TestBed.runInInjectionContext(
      () => roleGuard(snapshot, {} as RouterStateSnapshot) as boolean | UrlTree,
    );
  }

  it('reprend les rôles de listShifts dans le contrat', () => {
    expect(SHIFT_READ_ROLES).toEqual(['OPERATOR', 'FLEET_MANAGER', 'ADMIN']);
    const item = NAVIGATION.find((entry) => entry.path === 'chauffeurs-services');
    expect(item?.roles).toEqual(SHIFT_READ_ROLES);
  });

  it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'ADMIN'])(
    'ouvre l’écran au rôle %s',
    (role) => {
      expect(guard([role])).toBe(true);
    },
  );

  it('conduit le support à « Accès refusé »', () => {
    const result = guard(['SUPPORT']);
    expect(result instanceof UrlTree).toBe(true);
    expect(String(result)).toBe('/acces-refuse');
  });
});
