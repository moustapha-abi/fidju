import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import {
  maintenancePlan,
  maintenanceRecord,
  problem,
  vehicle,
} from '../../../testing/fleet-fixtures';
import { MaintenancePlan, MaintenanceRecord, Vehicle } from '../../api/fleet.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { MaintenanceRecords } from './maintenance-records';
import { expectBackHome, expectNoBackHome } from '../../../testing/back-home';

const V1 = vehicle({ id: 'v1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01', odometerKm: 12450 });
const V2 = vehicle({
  id: 'v2',
  plateNumber: 'DEMO-ZG-02',
  fleetNumber: null,
  odometerKm: 9870,
  status: 'MAINTENANCE',
});

/** Plans de démonstration : seuls P1 et P2 peuvent être liés à un entretien de V1. */
const P1 = maintenancePlan({ id: 'p1', vehicleId: 'v1', label: 'Entretien A (démo)' });
const P2 = maintenancePlan({
  id: 'p2',
  vehicleId: 'v1',
  label: 'Entretien B (démo)',
  dueStatus: 'OVERDUE',
});
const P_DONE = maintenancePlan({
  id: 'p3',
  vehicleId: 'v1',
  label: 'Entretien terminé (démo)',
  dueStatus: 'COMPLETED',
});
const P_OTHER = maintenancePlan({ id: 'p4', vehicleId: 'v2', label: 'Autre véhicule (démo)' });

/** Historique servi par le contrat : date de réalisation décroissante. */
const R1 = maintenanceRecord({
  id: 'r1',
  vehicleId: 'v1',
  maintenancePlanId: 'p1',
  performedAt: '2026-10-30T09:45:00Z',
  odometerKm: 12450,
  description: 'Vidange et graissage (démo)\nChaîne retendue.',
  createdAt: '2026-10-30T10:02:00Z',
});
const R2 = maintenanceRecord({
  id: 'r2',
  vehicleId: 'v2',
  maintenancePlanId: null,
  performedAt: '2026-10-12T15:10:00Z',
  odometerKm: 9800,
  description: 'Crevaison réparée (démo)',
  recordedBy: { userId: '0193f0c2-0000-7000-8000-0000000000f2', role: 'ADMIN', displayName: null },
  createdAt: '2026-10-12T16:00:00Z',
});
const R3 = maintenanceRecord({
  id: 'r3',
  vehicleId: 'inconnu',
  maintenancePlanId: 'plan-disparu',
  performedAt: '2026-09-01T08:00:00Z',
  odometerKm: 8000,
  description: 'Révision (démo)',
  recordedBy: { userId: null, role: 'SYSTEM', displayName: null },
  createdAt: '2026-09-01T08:05:00Z',
});

describe('Entretiens réalisés', () => {
  let fixture: ComponentFixture<MaintenanceRecords>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;
  let staleVehicles: number;
  let recorded: MaintenanceRecord[];
  let editedVehicles: Vehicle[];

  async function render(roles: readonly BackofficeRole[], vehicles: Vehicle[] = [V1, V2]) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [MaintenanceRecords],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(MaintenanceRecords);
    fixture.componentRef.setInput('vehicles', vehicles);
    staleVehicles = 0;
    recorded = [];
    editedVehicles = [];
    fixture.componentInstance.vehiclesStale.subscribe(() => staleVehicles++);
    fixture.componentInstance.recorded.subscribe((record) => recorded.push(record));
    fixture.componentInstance.editVehicle.subscribe((item) => editedVehicles.push(item));
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectRecords(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === '/api/v1/maintenance-records');
  }

  /** Plans de toute la flotte, lus par la section pour nommer le plan lié. */
  function expectFleetPlans(): TestRequest {
    return http.expectOne(
      (r) =>
        r.method === 'GET' && r.url === '/api/v1/maintenance-plans' && !r.params.has('vehicleId'),
    );
  }

  /** Plans actifs d'un véhicule, lus par le volet. */
  function expectVehiclePlans(vehicleId: string): TestRequest {
    return http.expectOne(
      (r) =>
        r.method === 'GET' &&
        r.url === '/api/v1/maintenance-plans' &&
        r.params.get('vehicleId') === vehicleId,
    );
  }

  async function load(
    items: MaintenanceRecord[] = [R1, R2, R3],
    nextCursor: string | null = null,
    plans: MaintenancePlan[] = [P1, P2, P_DONE, P_OTHER],
  ) {
    expectRecords().flush({ items, nextCursor });
    expectFleetPlans().flush({ items: plans, nextCursor: null });
    await settle();
  }

  function rows() {
    return Array.from(root.querySelectorAll('tbody tr'));
  }

  function text(element: Element | null | undefined): string {
    return (element?.textContent ?? '').replace(/\s+/g, ' ');
  }

  function button(label: string, scope: ParentNode = root): HTMLButtonElement {
    const found = Array.from(scope.querySelectorAll('button')).find(
      (item) => item.textContent?.trim() === label || item.getAttribute('aria-label') === label,
    );
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  function drawer(): HTMLDialogElement {
    const dialog = root.querySelector('dialog');
    if (!dialog) {
      throw new Error('Volet fermé');
    }
    return dialog;
  }

  function type(selector: string, value: string) {
    const input = drawer().querySelector(selector) as
      HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement;
    input.value = value;
    input.dispatchEvent(new Event(input instanceof HTMLSelectElement ? 'change' : 'input'));
    input.dispatchEvent(new Event('blur'));
  }

  async function submit() {
    drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  async function openForm() {
    button('Enregistrer un entretien').click();
    await settle();
  }

  /** Volet rempli pour V1, avec les plans du véhicule servis. */
  async function fillForV1(plans: MaintenancePlan[] = [P1, P2, P_DONE, P_OTHER]) {
    await openForm();
    type('#record-vehicle', 'v1');
    await settle();
    expectVehiclePlans('v1').flush({ items: plans, nextCursor: null });
    await settle();
    type('#record-performed-at', '2026-10-31T16:20');
    type('#record-odometer', '12600');
    type('#record-description', '  Vidange (démo)  ');
  }

  function expectCreate(): TestRequest {
    return http.expectOne({ method: 'POST', url: '/api/v1/maintenance-records' });
  }

  function created(overrides: Partial<MaintenanceRecord> = {}) {
    return maintenanceRecord({
      id: 'r9',
      vehicleId: 'v1',
      performedAt: '2026-10-31T16:20:00Z',
      odometerKm: 12600,
      description: 'Vidange (démo)',
      ...overrides,
    });
  }

  afterEach(() => http.verify());

  describe('Historique', () => {
    it('annonce le chargement, puis liste les entretiens dans l’ordre du serveur', async () => {
      await render(['FLEET_MANAGER']);
      expect(root.textContent).toContain('Chargement des entretiens réalisés…');

      const request = expectRecords();
      expect(request.request.params.get('limit')).toBe('20');
      expect(request.request.params.has('vehicleId')).toBe(false);
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({ items: [R1, R2, R3], nextCursor: null });
      const plans = expectFleetPlans();
      expect(plans.request.params.get('limit')).toBe('100');
      plans.flush({ items: [P1, P2], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(3);
      const [recent, middle, oldest] = rows().map(text);
      // Du plus récent au plus ancien, heure de Dakar.
      expect(recent).toContain('30/10/2026 · 09:45');
      expect(middle).toContain('12/10/2026 · 15:10');
      expect(oldest).toContain('01/09/2026 · 08:00');

      expect(recent).toContain('DEMO-ZG-01');
      expect(recent).toContain('n° 01');
      expect(recent).toContain('12 450 km');
      expect(recent).toContain('Vidange et graissage (démo) Chaîne retendue.');
      expect(recent).toContain('Entretien A (démo)');
      expect(recent).toContain('Gestionnaire Démo');
      expect(recent).toContain('Gestionnaire de flotte');
      expect(recent).toContain('le 30/10/2026 · 10:02');

      expect(middle).toContain('DEMO-ZG-02');
      expect(middle).toContain('9 800 km');
      expect(middle).toContain('Non planifié');
      expect(middle).toContain('Administrateur');

      expect(oldest).toContain('Véhicule non trouvé dans la liste');
      expect(oldest).toContain("Plan d'entretien");
      expect(oldest).toContain('Système');
    });

    it('n’affiche aucune clé de traduction brute', async () => {
      await render(['ADMIN']);
      await load();

      expect(root.textContent).not.toMatch(
        /\b(maintenanceRecords|maintenance|errors|form|common|roles)\.[a-zA-Z]/,
      );
    });

    it('n’expose jamais l’identifiant de l’auteur dans la page', async () => {
      await render(['ADMIN']);
      const withoutName = maintenanceRecord({
        id: 'r4',
        vehicleId: 'v1',
        recordedBy: {
          userId: '0193f0c2-0000-7000-8000-0000000000f3',
          role: 'FLEET_MANAGER',
          displayName: null,
        },
      });
      await load([R1, R2, R3, withoutName]);

      const userIds = [R1, R2, R3, withoutName]
        .map((record) => record.recordedBy.userId)
        .filter((id): id is string => !!id);
      expect(userIds).toHaveLength(3);
      // Texte, attributs et identifiants d'éléments compris.
      for (const id of userIds) {
        expect(root.outerHTML).not.toContain(id);
      }
    });

    it('affiche le rôle seul, mis en avant, quand le cœur ne renvoie pas de nom', async () => {
      await render(['FLEET_MANAGER']);
      const withoutName = maintenanceRecord({
        id: 'r4',
        vehicleId: 'v1',
        recordedBy: {
          userId: '0193f0c2-0000-7000-8000-0000000000f3',
          role: 'FLEET_MANAGER',
          displayName: null,
        },
        createdAt: '2026-10-31T17:05:00Z',
      });
      await load([withoutName]);

      const author = rows()[0].querySelector('td:last-child') as HTMLElement;
      const strong = Array.from(author.querySelectorAll('.strong')).map((e) => text(e).trim());
      expect(strong).toEqual(['Gestionnaire de flotte']);
      const sub = Array.from(author.querySelectorAll('.sub')).map((e) => text(e).trim());
      expect(sub).toEqual(['le 31/10/2026 · 17:05']);
      // Rien d'autre que le rôle et l'heure : ni nom, ni texte hors des deux lignes.
      expect(author.children).toHaveLength(2);
      expect(text(author).replace(/\s/g, '')).toBe((strong[0] + sub[0]).replace(/\s/g, ''));
      expect(text(author)).not.toContain('Gestionnaire Démo');
    });

    it('affiche un historique vide', async () => {
      await render(['ADMIN']);
      await load([]);

      expect(root.textContent).toContain("Aucun entretien enregistré pour l'instant.");
      expect(root.querySelector('table')).toBeNull();
    });

    it('filtre par véhicule et l’annonce dans la liste vide', async () => {
      await render(['FLEET_MANAGER']);
      await load();

      const select = root.querySelector('#maintenance-records-vehicle-filter') as HTMLSelectElement;
      expect(Array.from(select.options).map((option) => option.textContent?.trim())).toEqual([
        'Tous les véhicules',
        'DEMO-ZG-01 · n° 01',
        'DEMO-ZG-02',
      ]);
      select.value = 'v2';
      select.dispatchEvent(new Event('change'));
      await settle();

      const request = expectRecords();
      expect(request.request.params.get('vehicleId')).toBe('v2');
      request.flush({ items: [], nextCursor: null });
      await settle();
      expect(root.textContent).toContain('Aucun entretien enregistré pour ce véhicule.');
    });

    it('affiche la page suivante avec le curseur et le même filtre', async () => {
      await render(['FLEET_MANAGER']);
      await load([R1], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      const next = expectRecords();
      expect(next.request.params.get('cursor')).toBe('curseur-2');
      expect(next.request.params.get('limit')).toBe('20');
      next.flush({ items: [R2], nextCursor: null });
      await settle();

      expect(rows().map(text)[1]).toContain('12/10/2026 · 15:10');
      expect(root.textContent).not.toContain('Afficher plus');
    });

    it.each([
      [403, false, true],
      [401, true, false],
      [500, true, false],
    ])(
      'un refus de la page suivante des entretiens (%i) : « Afficher plus » visible = %s, « Retour à l’accueil » = %s',
      async (status, moreVisible, backHome) => {
        await render(['FLEET_MANAGER']);
        await load([R1], 'curseur-2');
        button('Afficher plus').click();
        await settle();
        expectRecords().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'X'), {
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

    it('signale une erreur réseau et recharge à la demande', async () => {
      await render(['FLEET_MANAGER']);
      expectRecords().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      expectFleetPlans().flush({ items: [], nextCursor: null });
      await settle();

      const error = root.querySelector('.state-error') as HTMLElement;
      expect(error.getAttribute('role')).toBe('alert');
      expect(error.textContent).toContain('Le serveur ne répond pas');
      button('Réessayer', error).click();
      await settle();
      expectRecords().flush({ items: [R1], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(1);
    });

    it('garde le libellé générique du plan si les plans ne se lisent pas', async () => {
      await render(['FLEET_MANAGER']);
      expectRecords().flush({ items: [R1], nextCursor: null });
      expectFleetPlans().flush(problem(500, 'INTERNAL'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();

      expect(text(rows()[0])).toContain("Plan d'entretien");
      expect(text(rows()[0])).not.toContain('Entretien A (démo)');
    });

    it('signale un refus 403 sans proposer de réessayer', async () => {
      await render(['ADMIN']);
      expectRecords().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      expectFleetPlans().flush(problem(403, 'FORBIDDEN'), {
        status: 403,
        statusText: 'Forbidden',
      });
      await settle();

      const error = root.querySelector('.state-error') as HTMLElement;
      expect(error.textContent).toContain("n'a pas le droit");
      expect(error.querySelector('button')).toBeNull();
      expectBackHome(root);
    });
  });

  describe('Rôles', () => {
    it.each<[BackofficeRole]>([['OPERATOR'], ['SUPPORT']])(
      'masque l’historique et l’enregistrement (%s)',
      async (role) => {
        await render([role]);
        http.expectNone((r) => r.url === '/api/v1/maintenance-records');
        http.expectNone((r) => r.url === '/api/v1/maintenance-plans');

        expect(root.textContent).toContain(
          "Les entretiens réalisés sont réservés au gestionnaire de flotte et à l'administrateur.",
        );
        expect(root.querySelectorAll('button')).toHaveLength(0);
        expect(root.querySelector('table')).toBeNull();
      },
    );

    it.each<[BackofficeRole]>([['FLEET_MANAGER'], ['ADMIN']])(
      'propose l’enregistrement (%s)',
      async (role) => {
        await render([role]);
        await load();

        expect(button('Enregistrer un entretien').classList).toContain('btn-primary');
      },
    );
  });

  describe('Enregistrement', () => {
    beforeEach(async () => {
      await render(['FLEET_MANAGER']);
      await load();
    });

    it('ouvre un volet vide, sans valeur inventée', async () => {
      await openForm();

      expect(drawer().querySelector('.drawer-title')?.textContent).toContain(
        'Enregistrer un entretien réalisé',
      );
      for (const id of [
        '#record-vehicle',
        '#record-performed-at',
        '#record-odometer',
        '#record-description',
        '#record-plan',
      ]) {
        expect((drawer().querySelector(id) as HTMLInputElement).value).toBe('');
      }
      expect(text(drawer())).toContain(
        "Choisissez d'abord le véhicule pour voir ses plans d'entretien.",
      );
      expect(text(drawer())).toContain("L'enregistrement ne change pas le statut du véhicule.");
      http.expectNone((r) => r.params.has('vehicleId'));
    });

    it('refuse une saisie incomplète sans appeler l’API', async () => {
      await openForm();
      await submit();

      expect(text(drawer())).toContain('Ce champ est obligatoire.');
      for (const id of [
        '#record-vehicle',
        '#record-performed-at',
        '#record-odometer',
        '#record-description',
      ]) {
        expect(drawer().querySelector(id)?.getAttribute('aria-invalid')).toBe('true');
      }
      http.expectNone({ method: 'POST', url: '/api/v1/maintenance-records' });
    });

    it('contrôle les bornes du contrat', async () => {
      await fillForV1();
      type('#record-odometer', '-1');
      type('#record-description', 'x'.repeat(2001));
      await submit();
      expect(text(drawer())).toContain('La valeur doit être au moins 0.');
      expect(text(drawer())).toContain('2000 caractères au plus.');

      type('#record-odometer', '12600.5');
      type('#record-description', '   ');
      await submit();
      expect(text(drawer())).toContain('Saisissez un nombre entier.');
      expect(text(drawer())).toContain('Ce champ est obligatoire.');
      http.expectNone({ method: 'POST', url: '/api/v1/maintenance-records' });
    });

    it('ne propose que les plans actifs et non terminés du véhicule', async () => {
      await fillForV1();

      const options = Array.from(
        (drawer().querySelector('#record-plan') as HTMLSelectElement).options,
      ).map((option) => option.textContent?.trim());
      expect(options).toEqual([
        'Aucun plan (entretien non planifié)',
        'Entretien A (démo)',
        'Entretien B (démo)',
      ]);
      expect(text(drawer())).toContain('Dernier kilométrage connu : 12 450 km.');
      expect(text(drawer())).toContain('Statut actuel du véhicule : Actif.');
    });

    it('lit les plans actifs du véhicule choisi', async () => {
      await openForm();
      type('#record-vehicle', 'v2');
      await settle();

      const request = expectVehiclePlans('v2');
      expect(request.request.params.get('active')).toBe('true');
      expect(request.request.params.get('limit')).toBe('100');
      request.flush({ items: [P_OTHER], nextCursor: null });
      await settle();
      expect(text(drawer())).toContain('Statut actuel du véhicule : En entretien.');
    });

    it('enregistre l’entretien lié à un plan, puis recharge l’historique et l’annonce', async () => {
      await fillForV1();
      type('#record-plan', 'p2');
      await submit();

      const request = expectCreate();
      expect(request.request.body).toEqual({
        vehicleId: 'v1',
        maintenancePlanId: 'p2',
        performedAt: '2026-10-31T16:20:00.000Z',
        odometerKm: 12600,
        description: 'Vidange (démo)',
      });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
      request.flush(created({ maintenancePlanId: 'p2' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(text(root.querySelector('.notice-zone'))).toContain(
        'Entretien du 31/10/2026 · 16:20 enregistré pour DEMO-ZG-01.',
      );
      expect(recorded.map((record) => record.id)).toEqual(['r9']);
      // Véhicule actif : rien à proposer pour son statut.
      expect(root.textContent).not.toContain('toujours au statut');
      await load([created({ maintenancePlanId: 'p2' }), R1, R2, R3]);
      expect(text(rows()[0])).toContain('31/10/2026 · 16:20');
      expect(text(rows()[0])).toContain('Entretien B (démo)');
    });

    it('enregistre un entretien non planifié sans champ de plan', async () => {
      await fillForV1();
      await submit();

      const request = expectCreate();
      expect(request.request.body).not.toHaveProperty('maintenancePlanId');
      request.flush(created(), { status: 201, statusText: 'Created' });
      await settle();
      await load();
    });

    it('propose de modifier un véhicule resté en entretien', async () => {
      await openForm();
      type('#record-vehicle', 'v2');
      await settle();
      expectVehiclePlans('v2').flush({ items: [], nextCursor: null });
      type('#record-performed-at', '2026-10-31T11:00');
      type('#record-odometer', '9900');
      type('#record-description', 'Freins (démo)');
      await submit();
      expectCreate().flush(created({ vehicleId: 'v2', performedAt: '2026-10-31T11:00:00Z' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();
      await load();

      expect(text(root.querySelector('.notice-zone'))).toContain(
        'DEMO-ZG-02 est toujours au statut « En entretien » : passez-le à « Actif » quand il peut rouler.',
      );
      button('Modifier le véhicule DEMO-ZG-02').click();
      expect(editedVehicles.map((item) => item.id)).toEqual(['v2']);
    });

    it('garde le volet fermé à toute fermeture pendant l’enregistrement', async () => {
      await fillForV1();
      await submit();
      const request = expectCreate();

      const cancel = button('Annuler', drawer());
      const close = button('Fermer', drawer());
      expect(cancel.disabled).toBe(true);
      expect(close.disabled).toBe(true);
      expect(drawer().querySelector('.drawer-body')?.getAttribute('aria-busy')).toBe('true');
      const escape = new Event('cancel', { cancelable: true });
      drawer().dispatchEvent(escape);
      await settle();
      expect(escape.defaultPrevented).toBe(true);
      fixture.componentInstance['close']();
      await settle();
      expect(drawer().open).toBe(true);
      // Un second envoi pendant la requête est ignoré.
      await submit();
      http.expectNone({ method: 'POST', url: '/api/v1/maintenance-records' });

      request.flush(created(), { status: 201, statusText: 'Created' });
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      await load();
    });

    it('renvoie avec la même clé d’idempotence après une coupure', async () => {
      await fillForV1();
      await submit();
      const first = expectCreate();
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();
      expect(text(drawer())).toContain('Le serveur ne répond pas');

      await submit();
      const retry = expectCreate();
      expect(retry.request.headers.get('Idempotency-Key')).toBe(key);
      expect(retry.request.body).toEqual(first.request.body);
      retry.flush(created(), { status: 201, statusText: 'Created' });
      await settle();
      await load();
    });

    it('change de clé après un refus mémorisé, puis quand la saisie change', async () => {
      await fillForV1();
      await submit();
      const first = expectCreate();
      first.flush(problem(422, 'IDEMPOTENCY_KEY_REUSED'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      await submit();
      const second = expectCreate();
      const secondKey = second.request.headers.get('Idempotency-Key');
      expect(secondKey).not.toBe(first.request.headers.get('Idempotency-Key'));
      second.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      type('#record-odometer', '12601');
      await submit();
      const third = expectCreate();
      expect(third.request.headers.get('Idempotency-Key')).not.toBe(secondKey);
      third.flush(created(), { status: 201, statusText: 'Created' });
      await settle();
      await load();
    });

    it('signale sous le champ un kilométrage inférieur au dernier relevé (422)', async () => {
      await fillForV1();
      await submit();
      expectCreate().flush(problem(422, 'ODOMETER_INVALID'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      const odometer = drawer().querySelector('#record-odometer') as HTMLInputElement;
      expect(odometer.getAttribute('aria-invalid')).toBe('true');
      expect(text(drawer().querySelector('#record-odometer-error'))).toContain(
        'Ce kilométrage est inférieur au dernier relevé du véhicule.',
      );
      expect(drawer().querySelector('[data-fj-error-alert]')).toBeNull();
      expect(staleVehicles).toBe(1);
      expectFleetPlans().flush({ items: [P1, P2], nextCursor: null });
    });

    it('signale sous la date une date antérieure à la création du véhicule (422), pas sous le kilométrage', async () => {
      await fillForV1();
      await submit();
      expectCreate().flush(problem(422, 'ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      const performedAt = drawer().querySelector('#record-performed-at') as HTMLInputElement;
      expect(performedAt.getAttribute('aria-invalid')).toBe('true');
      expect(text(drawer().querySelector('#record-performed-at-error'))).toBe(
        'Cette date est antérieure à l’enregistrement du véhicule dans FIDJU. Choisissez une date à partir du 20/10/2026 · 08:00.'.replace(
          '’',
          "'",
        ),
      );
      const odometer = drawer().querySelector('#record-odometer') as HTMLInputElement;
      expect(odometer.getAttribute('aria-invalid')).not.toBe('true');
      expect(drawer().querySelector('#record-odometer-error')).toBeNull();
      expect(drawer().querySelector('[data-fj-error-alert]')).toBeNull();
      expect(staleVehicles).toBe(0);
    });

    it('signale sous le champ un plan qui ne s’applique plus (409) et relit les plans', async () => {
      await fillForV1();
      type('#record-plan', 'p1');
      await submit();
      expectCreate().flush(problem(409, 'MAINTENANCE_PLAN_NOT_APPLICABLE'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      expect(drawer().querySelector('#record-plan')?.getAttribute('aria-invalid')).toBe('true');
      expect(text(drawer().querySelector('#record-plan-error'))).toContain(
        "Ce plan ne s'applique plus",
      );
      expect(staleVehicles).toBe(1);
      expectFleetPlans().flush({ items: [P2], nextCursor: null });
      expectVehiclePlans('v1').flush({ items: [P2], nextCursor: null });
      await settle();
      const options = Array.from(
        (drawer().querySelector('#record-plan') as HTMLSelectElement).options,
      ).map((option) => option.value);
      expect(options).toEqual(['', 'p2']);
    });

    it('signale un véhicule inconnu (404) et recharge les listes', async () => {
      await fillForV1();
      await submit();
      expectCreate().flush(problem(404, 'RESOURCE_NOT_FOUND'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();

      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toContain(
        "Cet élément n'existe plus.",
      );
      expect(staleVehicles).toBe(1);
      expectFleetPlans().flush({ items: [], nextCursor: null });
    });

    it('affiche les erreurs de champ renvoyées par le serveur (400) et un refus 403', async () => {
      await fillForV1();
      await submit();
      expectCreate().flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'performedAt', message: 'Date refusée.' }],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();
      const alert = text(drawer().querySelector('[data-fj-error-alert]'));
      expect(alert).toContain('Le serveur a refusé un ou plusieurs champs.');
      expect(alert).toContain('Date de réalisation : Date refusée.');

      await submit();
      expectCreate().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();
      expect(text(drawer())).toContain("Votre compte n'a pas le droit");
      expect(staleVehicles).toBe(0);
    });

    it('permet d’enregistrer sans plan quand les plans du véhicule ne se lisent pas', async () => {
      await openForm();
      type('#record-vehicle', 'v1');
      await settle();
      expectVehiclePlans('v1').error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      expect(text(drawer())).toContain("Les plans du véhicule n'ont pas pu être chargés.");
      button('Recharger les plans', drawer()).click();
      await settle();
      expectVehiclePlans('v1').flush({ items: [P1], nextCursor: null });
      await settle();
      expect(text(drawer())).not.toContain("Les plans du véhicule n'ont pas pu être chargés.");
    });

    it('choisit d’avance le véhicule du filtre', async () => {
      const select = root.querySelector('#maintenance-records-vehicle-filter') as HTMLSelectElement;
      select.value = 'v2';
      select.dispatchEvent(new Event('change'));
      await settle();
      expectRecords().flush({ items: [R2], nextCursor: null });
      await settle();

      await openForm();
      expect((drawer().querySelector('#record-vehicle') as HTMLSelectElement).value).toBe('v2');
      expectVehiclePlans('v2').flush({ items: [], nextCursor: null });
    });

    it('ferme le volet sans rien envoyer', async () => {
      await openForm();
      button('Annuler', drawer()).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
    });
  });
});
