import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { maintenancePlan, problem, vehicle } from '../../../testing/fleet-fixtures';
import { MaintenancePlan } from '../../api/fleet.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { MaintenancePlans } from './maintenance-plans';
import { expectBackHome, expectNoBackHome } from '../../../testing/back-home';

const V1 = vehicle({ id: 'v1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01', odometerKm: 12450 });
const V2 = vehicle({ id: 'v2', plateNumber: 'DEMO-ZG-02', fleetNumber: null, odometerKm: 9870 });
const V3 = vehicle({ id: 'v3', plateNumber: 'DEMO-ZG-03', fleetNumber: '03', status: 'RETIRED' });

/** Plan par kilométrage, dépassé, périodique, avec préavis. */
const P1 = maintenancePlan({
  id: 'p1',
  vehicleId: 'v1',
  label: 'Entretien A',
  dueOdometerKm: 12000,
  remainingKm: -450,
  intervalKm: 3000,
  noticeKm: 200,
  dueStatus: 'OVERDUE',
});
/** Plan par date seule, ponctuel, sans préavis. */
const P2 = maintenancePlan({
  id: 'p2',
  vehicleId: 'v2',
  label: 'Entretien B',
  dueOdometerKm: null,
  remainingKm: null,
  dueDate: '2026-12-01',
  intervalDays: 90,
  noticeDays: 7,
  dueStatus: 'DUE_SOON',
});
/** Plan désactivé d'un véhicule absent de la liste. */
const P3 = maintenancePlan({
  id: 'p3',
  vehicleId: 'inconnu',
  label: 'Entretien C',
  active: false,
  dueStatus: 'INACTIVE',
});

describe('Plans d’entretien', () => {
  let fixture: ComponentFixture<MaintenancePlans>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;
  let staleVehicles: number;

  async function render(roles: readonly BackofficeRole[]) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [MaintenancePlans],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(MaintenancePlans);
    fixture.componentRef.setInput('vehicles', [V1, V2, V3]);
    staleVehicles = 0;
    fixture.componentInstance.vehiclesStale.subscribe(() => staleVehicles++);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectList(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === '/api/v1/maintenance-plans');
  }

  async function load(items: MaintenancePlan[] = [P1, P2, P3], nextCursor: string | null = null) {
    expectList().flush({ items, nextCursor });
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
    const input = drawer().querySelector(selector) as HTMLInputElement | HTMLSelectElement;
    input.value = value;
    input.dispatchEvent(new Event(input instanceof HTMLSelectElement ? 'change' : 'input'));
    input.dispatchEvent(new Event('blur'));
  }

  async function submit() {
    drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  async function openCreate() {
    button('Planifier un entretien').click();
    await settle();
  }

  async function openEdit(label: string) {
    button(`Modifier le plan d'entretien ${label}`).click();
    await settle();
  }

  function expectCreate(): TestRequest {
    return http.expectOne({ method: 'POST', url: '/api/v1/maintenance-plans' });
  }

  /** « Annuler », « Fermer » et Échap restent sans effet tant que la requête est en cours. */
  async function expectDrawerLocked() {
    const cancel = button('Annuler', drawer());
    const close = button('Fermer', drawer());
    expect(cancel.disabled).toBe(true);
    expect(close.disabled).toBe(true);
    expect(drawer().querySelector('.drawer-body')?.getAttribute('aria-busy')).toBe('true');
    cancel.click();
    close.click();
    await settle();
    const escape = new Event('cancel', { cancelable: true });
    drawer().dispatchEvent(escape);
    await settle();
    expect(escape.defaultPrevented).toBe(true);
    // Le parent refuse aussi la fermeture si l'événement lui parvient malgré tout.
    fixture.componentInstance['close']();
    await settle();
    expect(drawer().open).toBe(true);
  }

  afterEach(() => http.verify());

  describe('Liste', () => {
    it('annonce le chargement, puis liste les plans par échéance', async () => {
      await render(['FLEET_MANAGER']);
      expect(root.textContent).toContain("Chargement des plans d'entretien…");

      const request = expectList();
      expect(request.request.params.get('limit')).toBe('20');
      expect(request.request.params.has('vehicleId')).toBe(false);
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({ items: [P1, P2, P3], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(3);
      const [overdue, dueSoon, inactive] = rows().map(text);
      expect(overdue).toContain('Échéance atteinte');
      expect(overdue).toContain('Entretien A');
      expect(overdue).toContain('DEMO-ZG-01');
      expect(overdue).toContain('n° 01');
      expect(overdue).toContain('12 000 km');
      expect(overdue).toContain('dépassée de 450 km');
      expect(overdue).toContain('tous les 3 000 km');
      expect(overdue).toContain('200 km');

      expect(dueSoon).toContain('Bientôt dû');
      expect(dueSoon).toContain('DEMO-ZG-02');
      expect(dueSoon).toContain('01/12/2026');
      expect(dueSoon).toContain('tous les 90 jours');
      expect(dueSoon).toContain('7 jours');

      expect(inactive).toContain('Désactivé');
      expect(inactive).toContain('Véhicule non trouvé dans la liste');
      expect(inactive).toContain('encore 2 550 km');
      expect(inactive).toContain('Ponctuel');
      expect(inactive).toContain('Aucun');

      const badge = rows()[0].querySelector('.badge') as HTMLElement;
      expect(badge.classList).toContain('due-OVERDUE');
    });

    it('n’affiche aucune clé de traduction brute', async () => {
      await render(['ADMIN']);
      await load();

      expect(root.textContent).not.toMatch(/\b(maintenance|errors|form|common)\.[a-zA-Z]/);
    });

    it('affiche une liste vide', async () => {
      await render(['ADMIN']);
      await load([]);

      expect(root.textContent).toContain("Aucun entretien planifié pour l'instant.");
      expect(root.querySelector('table')).toBeNull();
    });

    it('filtre par véhicule et l’annonce dans la liste vide', async () => {
      await render(['FLEET_MANAGER']);
      await load();

      const select = root.querySelector('#maintenance-vehicle-filter') as HTMLSelectElement;
      expect(Array.from(select.options).map((option) => option.textContent?.trim())).toEqual([
        'Tous les véhicules',
        'DEMO-ZG-01 · n° 01',
        'DEMO-ZG-02',
        'DEMO-ZG-03 · n° 03',
      ]);
      select.value = 'v2';
      select.dispatchEvent(new Event('change'));
      await settle();

      const request = expectList();
      expect(request.request.params.get('vehicleId')).toBe('v2');
      request.flush({ items: [], nextCursor: null });
      await settle();
      expect(root.textContent).toContain('Aucun entretien planifié pour ce véhicule.');
    });

    it('affiche la page suivante avec le curseur et le même filtre', async () => {
      await render(['FLEET_MANAGER']);
      await load([P1], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      const next = expectList();
      expect(next.request.params.get('cursor')).toBe('curseur-2');
      expect(next.request.params.get('limit')).toBe('20');
      next.flush({ items: [P2], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(2);
      expect(root.textContent).not.toContain('Afficher plus');
    });

    it.each([
      [403, false, true],
      [401, true, false],
      [500, true, false],
    ])(
      'un refus de la page suivante des plans (%i) : « Afficher plus » visible = %s, « Retour à l’accueil » = %s',
      async (status, moreVisible, backHome) => {
        await render(['FLEET_MANAGER']);
        await load([P1], 'curseur-2');
        button('Afficher plus').click();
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

    it('garde la liste quand la page suivante échoue, et la redemande', async () => {
      await render(['FLEET_MANAGER']);
      await load([P1], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      expectList().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      expect(rows()).toHaveLength(1);
      expect(root.textContent).toContain('Le serveur ne répond pas');
      button('Réessayer').click();
      await settle();
      const retry = expectList();
      expect(retry.request.params.get('cursor')).toBe('curseur-2');
      retry.flush({ items: [P2], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(2);
    });

    it('signale une erreur réseau et recharge à la demande', async () => {
      await render(['FLEET_MANAGER']);
      expectList().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      const error = root.querySelector('.state-error') as HTMLElement;
      expect(error.getAttribute('role')).toBe('alert');
      expect(error.textContent).toContain('Le serveur ne répond pas');
      button('Réessayer', error).click();
      await settle();
      await load([P1]);
      expect(rows()).toHaveLength(1);
    });

    it('signale un refus 403 sans proposer de réessayer', async () => {
      await render(['ADMIN']);
      expectList().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      const error = root.querySelector('.state-error') as HTMLElement;
      expect(error.textContent).toContain("n'a pas le droit");
      expect(error.querySelector('button')).toBeNull();
      expectBackHome(root);
    });

    it('propose de se reconnecter sur un 401', async () => {
      await render(['ADMIN']);
      expectList().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalledOnce();
      expectNoBackHome(root);
    });
  });

  describe('Rôles', () => {
    it.each<[BackofficeRole]>([['OPERATOR'], ['SUPPORT']])(
      'réserve la section au gestionnaire et à l’administrateur (%s)',
      async (role) => {
        await render([role]);
        http.expectNone((r) => r.url === '/api/v1/maintenance-plans');

        expect(root.textContent).toContain(
          "Les plans d'entretien sont réservés au gestionnaire de flotte et à l'administrateur.",
        );
        expect(root.querySelectorAll('button')).toHaveLength(0);
        expect(root.querySelector('table')).toBeNull();
      },
    );

    it.each<[BackofficeRole]>([['FLEET_MANAGER'], ['ADMIN']])(
      'propose la planification et la modification (%s)',
      async (role) => {
        await render([role]);
        await load();

        expect(button('Planifier un entretien')).toBeTruthy();
        expect(button("Modifier le plan d'entretien Entretien A")).toBeTruthy();
      },
    );
  });

  describe('Planification', () => {
    beforeEach(async () => {
      await render(['FLEET_MANAGER']);
      await load();
    });

    it('ne propose pas les véhicules sortis de la flotte et n’invente aucune valeur', async () => {
      await openCreate();

      const options = Array.from(
        (drawer().querySelector('#plan-vehicle') as HTMLSelectElement).options,
      ).map((option) => option.textContent?.trim());
      expect(options).toEqual(['Choisir un véhicule', 'DEMO-ZG-01 · n° 01', 'DEMO-ZG-02']);
      for (const id of [
        '#plan-label',
        '#plan-due-km',
        '#plan-due-date',
        '#plan-interval-km',
        '#plan-interval-days',
        '#plan-notice-km',
        '#plan-notice-days',
      ]) {
        expect((drawer().querySelector(id) as HTMLInputElement).value).toBe('');
      }
      expect(drawer().querySelector('#plan-active')).toBeNull();
    });

    it('refuse un plan incomplet sans appeler l’API', async () => {
      await openCreate();
      await submit();

      const message = text(drawer());
      expect(message).toContain('Ce champ est obligatoire.');
      expect(message).toContain('Saisissez au moins une échéance : un kilométrage ou une date.');
      expect(drawer().querySelector('#plan-due-km')?.getAttribute('aria-invalid')).toBe('true');
      http.expectNone({ method: 'POST', url: '/api/v1/maintenance-plans' });
    });

    it('contrôle les bornes du contrat', async () => {
      await openCreate();
      type('#plan-vehicle', 'v1');
      type('#plan-label', 'Entretien D');
      type('#plan-due-km', '-1');
      type('#plan-interval-km', '0');
      type('#plan-interval-days', '2.5');
      type('#plan-notice-days', '3000000000');
      await submit();

      const message = text(drawer());
      expect(message).toContain('La valeur doit être au moins 0.');
      expect(message).toContain('La valeur doit être au moins 1.');
      expect(message).toContain('Saisissez un nombre entier.');
      expect(message).toContain('Ce nombre est trop grand.');
      http.expectNone({ method: 'POST', url: '/api/v1/maintenance-plans' });
    });

    it('planifie un entretien par kilométrage, puis recharge la liste et l’annonce', async () => {
      await openCreate();
      type('#plan-vehicle', 'v1');
      await settle();
      expect(text(drawer())).toContain('Kilométrage actuel du véhicule : 12 450 km.');
      type('#plan-label', '  Entretien D  ');
      type('#plan-due-km', '15000');
      type('#plan-notice-km', '0');
      await submit();

      const request = expectCreate();
      expect(request.request.body).toEqual({
        vehicleId: 'v1',
        label: 'Entretien D',
        dueOdometerKm: 15000,
        noticeKm: 0,
      });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
      request.flush(maintenancePlan({ id: 'p4', label: 'Entretien D' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(text(root.querySelector('[role="status"]'))).toContain(
        'Entretien « Entretien D » planifié.',
      );
      await load([P1]);
    });

    it('planifie un entretien par date, avec le véhicule du filtre choisi d’avance', async () => {
      const select = root.querySelector('#maintenance-vehicle-filter') as HTMLSelectElement;
      select.value = 'v2';
      select.dispatchEvent(new Event('change'));
      await settle();
      await load([P2]);

      await openCreate();
      expect((drawer().querySelector('#plan-vehicle') as HTMLSelectElement).value).toBe('v2');
      type('#plan-label', 'Entretien E');
      type('#plan-due-date', '2027-01-15');
      type('#plan-interval-days', '180');
      type('#plan-notice-days', '10');
      await submit();

      const request = expectCreate();
      expect(request.request.body).toEqual({
        vehicleId: 'v2',
        label: 'Entretien E',
        dueDate: '2027-01-15',
        intervalDays: 180,
        noticeDays: 10,
      });
      request.flush(maintenancePlan({ vehicleId: 'v2', label: 'Entretien E' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();
      expect(expectList().request.params.get('vehicleId')).toBe('v2');
    });

    it('signale sous le champ un véhicule sorti de la flotte (409), puis recharge', async () => {
      await openCreate();
      type('#plan-vehicle', 'v1');
      type('#plan-label', 'Entretien F');
      type('#plan-due-km', '20000');
      await submit();

      expectCreate().flush(problem(409, 'VEHICLE_NOT_AVAILABLE'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      expect(text(drawer())).toContain(
        'Ce véhicule est sorti de la flotte : aucun entretien ne peut y être planifié.',
      );
      expect(drawer().querySelector('#plan-vehicle')?.getAttribute('aria-invalid')).toBe('true');
      expect(staleVehicles).toBe(1);
      await load();
    });

    it('affiche les erreurs de champ renvoyées par le serveur (400)', async () => {
      await openCreate();
      type('#plan-vehicle', 'v1');
      type('#plan-label', 'Entretien G');
      type('#plan-due-km', '20000');
      await submit();

      expectCreate().flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'label', message: 'Texte refusé.' }],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      const alert = text(drawer().querySelector('[data-fj-error-alert]'));
      expect(alert).toContain('Le serveur a refusé un ou plusieurs champs.');
      expect(alert).toContain("Nature de l'entretien : Texte refusé.");
    });

    it('signale un refus 422 et un refus 403', async () => {
      await openCreate();
      type('#plan-vehicle', 'v1');
      type('#plan-label', 'Entretien H');
      type('#plan-due-km', '20000');
      await submit();
      expectCreate().flush(problem(422, 'IDEMPOTENCY_KEY_REUSED'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();
      expect(text(drawer())).toContain('Le serveur a refusé un ou plusieurs champs.');

      await submit();
      expectCreate().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();
      expect(text(drawer())).toContain("Votre compte n'a pas le droit");
    });

    it('signale un véhicule inconnu (404) et recharge les listes', async () => {
      await openCreate();
      type('#plan-vehicle', 'v2');
      type('#plan-label', 'Entretien I');
      type('#plan-due-date', '2027-02-01');
      await submit();
      expectCreate().flush(problem(404, 'RESOURCE_NOT_FOUND'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();

      expect(text(drawer())).toContain("Cet élément n'existe plus.");
      expect(staleVehicles).toBe(1);
      await load();
    });

    it('ferme le volet sans rien envoyer', async () => {
      await openCreate();
      button('Annuler', drawer()).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
    });

    it('garde le volet ouvert pendant l’enregistrement, puis recharge la liste', async () => {
      await openCreate();
      type('#plan-vehicle', 'v1');
      type('#plan-label', 'Entretien J');
      type('#plan-due-km', '18000');
      await submit();
      const request = expectCreate();

      await expectDrawerLocked();
      http.expectNone({ method: 'GET', url: '/api/v1/maintenance-plans' });

      request.flush(maintenancePlan({ id: 'p5', label: 'Entretien J' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(text(root.querySelector('[role="status"]'))).toContain(
        'Entretien « Entretien J » planifié.',
      );
      await load([P1]);
      expect(rows()).toHaveLength(1);
    });

    it('rend la fermeture possible après un échec', async () => {
      await openCreate();
      type('#plan-vehicle', 'v1');
      type('#plan-label', 'Entretien K');
      type('#plan-due-km', '18000');
      await submit();
      expect(drawer().querySelector('[data-fj-drawer-status]')?.textContent?.trim()).toBe(
        'Enregistrement en cours…',
      );
      // Même libellé sur le bouton et dans l'annonce (anomalie #128).
      expect(drawer().querySelector('button[aria-disabled="true"]')?.textContent?.trim()).toBe(
        'Enregistrement en cours…',
      );
      expectCreate().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      // Focus sur le message d'erreur (anomalie #125), seule annonce de l'échec (anomalie #128).
      expect(document.activeElement).toBe(drawer().querySelector('[data-fj-error-alert]'));
      expect(drawer().querySelector('[data-fj-drawer-status]')?.textContent?.trim()).toBe('');
      expect(drawer().querySelector('.drawer-body')?.hasAttribute('aria-busy')).toBe(false);
      const cancel = button('Annuler', drawer());
      expect(cancel.disabled).toBe(false);
      cancel.click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
    });
  });

  describe('Modification', () => {
    beforeEach(async () => {
      await render(['ADMIN']);
      await load();
    });

    function expectUpdate(id: string): TestRequest {
      return http.expectOne({ method: 'PATCH', url: `/api/v1/maintenance-plans/${id}` });
    }

    it('reprend le plan sans permettre de changer de véhicule', async () => {
      await openEdit('Entretien A');

      expect(drawer().querySelector('#plan-vehicle')).toBeNull();
      expect(text(drawer())).toContain('DEMO-ZG-01 · n° 01');
      expect((drawer().querySelector('#plan-label') as HTMLInputElement).value).toBe('Entretien A');
      expect((drawer().querySelector('#plan-due-km') as HTMLInputElement).value).toBe('12000');
      expect((drawer().querySelector('#plan-interval-km') as HTMLInputElement).value).toBe('3000');
      expect((drawer().querySelector('#plan-active') as HTMLInputElement).checked).toBe(true);
    });

    it('n’envoie que les champs modifiés, champ vidé à null', async () => {
      await openEdit('Entretien A');
      type('#plan-due-km', '15000');
      type('#plan-notice-km', '');
      type('#plan-due-date', '2027-03-01');
      await submit();

      const request = expectUpdate('p1');
      expect(request.request.body).toEqual({
        dueOdometerKm: 15000,
        dueDate: '2027-03-01',
        noticeKm: null,
      });
      expect(request.request.headers.get('Idempotency-Key')).toBeTruthy();
      request.flush({ ...P1, dueOdometerKm: 15000, noticeKm: null, dueDate: '2027-03-01' });
      await settle();

      expect(text(root.querySelector('[role="status"]'))).toContain(
        "Plan d'entretien « Entretien A » modifié.",
      );
      await load();
    });

    it('désactive un plan', async () => {
      await openEdit('Entretien B');
      (drawer().querySelector('#plan-active') as HTMLInputElement).click();
      await submit();

      const request = expectUpdate('p2');
      expect(request.request.body).toEqual({ active: false });
      request.flush({ ...P2, active: false, dueStatus: 'INACTIVE' });
      await settle();
      await load();
    });

    it('réactive un plan désactivé', async () => {
      await openEdit('Entretien C');
      expect(text(drawer())).toContain('Véhicule non trouvé dans la liste');
      (drawer().querySelector('#plan-active') as HTMLInputElement).click();
      await submit();

      expect(expectUpdate('p3').request.body).toEqual({ active: true });
    });

    it('refuse de retirer toutes les échéances', async () => {
      await openEdit('Entretien A');
      type('#plan-due-km', '');
      await submit();

      expect(text(drawer())).toContain(
        'Saisissez au moins une échéance : un kilométrage ou une date.',
      );
      http.expectNone({ method: 'PATCH' });
    });

    it('ne fait aucune requête sans modification', async () => {
      await openEdit('Entretien A');
      await submit();

      expect(text(drawer())).toContain('Aucune modification à enregistrer.');
      http.expectNone({ method: 'PATCH' });
    });

    it('signale un plan disparu (404) et recharge la liste', async () => {
      await openEdit('Entretien A');
      type('#plan-label', 'Entretien A2');
      await submit();
      expectUpdate('p1').flush(problem(404, 'RESOURCE_NOT_FOUND'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();

      expect(text(drawer())).toContain("Cet élément n'existe plus.");
      await load();
    });

    it('garde le volet ouvert pendant la modification, puis recharge la liste', async () => {
      await openEdit('Entretien A');
      type('#plan-label', 'Entretien A4');
      await submit();
      const request = expectUpdate('p1');

      await expectDrawerLocked();

      request.flush({ ...P1, label: 'Entretien A4' });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      await load([{ ...P1, label: 'Entretien A4' }]);
      expect(text(rows()[0])).toContain('Entretien A4');
    });

    it('signale un conflit (409) avec le message générique', async () => {
      await openEdit('Entretien A');
      type('#plan-label', 'Entretien A3');
      await submit();
      expectUpdate('p1').flush(problem(409, 'CODE_INCONNU'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      expect(text(drawer())).toContain('Cette action est en conflit avec l');
    });
  });

  describe('Accès depuis une alerte « entretien dû » (partie 6c)', () => {
    function filter(): HTMLSelectElement {
      return root.querySelector('#maintenance-vehicle-filter') as HTMLSelectElement;
    }

    it('filtre sur le véhicule, relit la liste et place le focus sur la ligne du plan', async () => {
      await render(['FLEET_MANAGER']);
      await load();

      fixture.componentInstance.showPlan('v2', 'p2');
      await settle();
      const request = expectList();
      expect(request.request.params.get('vehicleId')).toBe('v2');
      request.flush({ items: [P2], nextCursor: null });
      await settle();
      await fixture.whenStable();

      expect(filter().value).toBe('v2');
      const row = rows()[0] as HTMLElement;
      expect(row.dataset['maintenancePlan']).toBe('p2');
      expect(row.getAttribute('tabindex')).toBe('-1');
      expect(document.activeElement).toBe(row);
    });

    it('place le focus sur le titre si le plan n’est pas sur la première page', async () => {
      await render(['ADMIN']);
      await load();

      fixture.componentInstance.showPlan('v1', 'absent');
      await settle();
      expectList().flush({ items: [P1], nextCursor: 'c2' });
      await settle();
      await fixture.whenStable();

      expect(document.activeElement?.id).toBe('maintenance-title');
    });

    it('place le focus sur le titre si la lecture échoue', async () => {
      await render(['FLEET_MANAGER']);
      await load();

      fixture.componentInstance.showPlan('v1', 'p1');
      await settle();
      expectList().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();
      await fixture.whenStable();

      expect(document.activeElement?.id).toBe('maintenance-title');
    });

    it.each<[BackofficeRole]>([['OPERATOR'], ['SUPPORT']])(
      'ne fait rien pour un rôle sans accès aux plans (%s)',
      async (role) => {
        await render([role]);
        fixture.componentInstance.showPlan('v1', 'p1');
        await settle();
        http.expectNone((r) => r.url === '/api/v1/maintenance-plans');
      },
    );

    it('signale à la page un plan créé ou modifié', async () => {
      await render(['FLEET_MANAGER']);
      await load();
      let changed = 0;
      fixture.componentInstance.changed.subscribe(() => changed++);

      await openEdit('Entretien A');
      type('#plan-label', 'Entretien A2');
      await submit();
      http
        .expectOne({ method: 'PATCH', url: '/api/v1/maintenance-plans/p1' })
        .flush({ ...P1, label: 'Entretien A2' });
      await settle();
      await load([{ ...P1, label: 'Entretien A2' }]);

      expect(changed).toBe(1);
    });
  });
});
