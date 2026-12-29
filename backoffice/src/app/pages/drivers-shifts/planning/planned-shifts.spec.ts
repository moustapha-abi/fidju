import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { driver, plannedShift } from '../../../../testing/driver-fixtures';
import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { expectBackHome, expectNoBackHome } from '../../../../testing/back-home';
import { problem, vehicle } from '../../../../testing/fleet-fixtures';
import { PlannedShift } from '../../../api/driver.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { DriversShifts } from '../drivers-shifts';
import { PLANNED_SHIFT_PAGE_SIZE, PlannedShifts } from './planned-shifts';
import { PLANNED_SHIFT_ROLES, PLANNING_CLOCK } from './planning-format';

const URL = '/api/v1/planned-shifts';
const DRIVERS_URL = '/api/v1/drivers';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Heure du poste dans les tests : 2 novembre 2026, 10 h à Dakar (UTC+0). */
const NOW = Date.parse('2026-11-02T10:00:00Z');
const TODAY_START = '2026-11-02T00:00:00.000Z';

const V1 = vehicle({ id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' });
const V2 = vehicle({
  id: 'v-2',
  plateNumber: 'DEMO-ZG-02',
  fleetNumber: null,
  status: 'MAINTENANCE',
});
const V3 = vehicle({ id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: '03', status: 'RETIRED' });

const D1 = driver({ id: 'd-1', firstName: 'Modou', lastName: 'Démo', employeeNumber: 'CH-01' });
const D2 = driver({ id: 'd-2', firstName: 'Awa', lastName: 'Exemple', employeeNumber: 'CH-02' });
const D3 = driver({
  id: 'd-3',
  firstName: 'Ibou',
  lastName: 'Inactif',
  employeeNumber: 'CH-03',
  enabled: false,
});

const UPCOMING = plannedShift({
  id: 'p-1',
  driverId: 'd-1',
  driverName: 'Modou Démo',
  vehicle: { id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' },
  startsAt: '2026-11-02T14:00:00Z',
  endsAt: '2026-11-02T20:00:00Z',
  note: 'Relève à la gare routière (démo)',
});
/** Créneau sans nom renvoyé : le nom vient de la liste des chauffeurs. */
const NAMELESS = plannedShift({
  id: 'p-2',
  driverId: 'd-2',
  driverName: null,
  vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: null },
  startsAt: '2026-11-03T07:00:00Z',
  endsAt: '2026-11-03T15:00:00Z',
});
/** Chauffeur inconnu de la liste : l'identifiant est montré. */
const UNKNOWN_DRIVER = plannedShift({
  id: 'p-3',
  driverId: 'chauffeur-inconnu',
  driverName: null,
  startsAt: '2026-11-04T07:00:00Z',
  endsAt: '2026-11-04T15:00:00Z',
});
/** Début atteint à l'heure du poste : plus d'annulation proposée. */
const STARTED_LATE = plannedShift({
  id: 'p-4',
  startsAt: '2026-11-02T09:00:00Z',
  endsAt: '2026-11-02T12:00:00Z',
});

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Planning des services', () => {
  let fixture: ComponentFixture<PlannedShifts>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;
  let vehicleReloads: number;

  async function render(
    items: PlannedShift[] = [UPCOMING, NAMELESS],
    nextCursor: string | null = null,
  ) {
    auth = new FakeAuthService(['FLEET_MANAGER']);
    TestBed.configureTestingModule({
      imports: [PlannedShifts],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
        { provide: PLANNING_CLOCK, useValue: () => NOW },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(PlannedShifts);
    fixture.componentRef.setInput('vehicles', [V1, V2, V3]);
    vehicleReloads = 0;
    fixture.componentInstance.reloadVehicles.subscribe(() => vehicleReloads++);
    root = fixture.nativeElement as HTMLElement;
    await settle();
    expectDrivers().flush({ items: [D1, D2, D3], nextCursor: null });
    expectList().flush({ items, nextCursor });
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectList(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === URL);
  }

  function expectDrivers(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === DRIVERS_URL);
  }

  function expectCreate(): TestRequest {
    return http.expectOne((r) => r.method === 'POST' && r.url === URL);
  }

  function rows(): HTMLTableRowElement[] {
    return Array.from(root.querySelectorAll('tbody tr'));
  }

  function cells(index: number): string[] {
    return Array.from(rows()[index].querySelectorAll('th, td')).map((cell) => text(cell));
  }

  function button(label: string, scope: ParentNode = root): HTMLButtonElement {
    const found = Array.from(scope.querySelectorAll('button')).find((item) => text(item) === label);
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

  function field<T extends HTMLElement>(id: string, scope: ParentNode = root): T {
    const found = scope.querySelector<T>(`#${id}`);
    if (!found) {
      throw new Error(`Champ introuvable : ${id}`);
    }
    return found;
  }

  async function choose(id: string, value: string, scope: ParentNode = root) {
    const select = field<HTMLSelectElement>(id, scope);
    select.value = value;
    select.dispatchEvent(new Event('change'));
    await settle();
  }

  async function type(id: string, value: string, scope: ParentNode = root) {
    const input = field<HTMLInputElement>(id, scope);
    input.value = value;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('blur'));
    await settle();
  }

  async function openCreate() {
    const opener = root.querySelector<HTMLButtonElement>('[data-testid="planning-create"]');
    opener?.focus();
    opener?.click();
    await settle();
  }

  async function fill({
    driverId = 'd-1',
    vehicleId = 'v-1',
    startsAt = '2026-11-03T08:00',
    endsAt = '2026-11-03T16:00',
    note = '',
  } = {}) {
    const scope = drawer();
    await choose('planned-shift-driverId', driverId, scope);
    await choose('planned-shift-vehicleId', vehicleId, scope);
    await type('planned-shift-startsAt', startsAt, scope);
    await type('planned-shift-endsAt', endsAt, scope);
    if (note) {
      const area = field<HTMLTextAreaElement>('planned-shift-note', scope);
      area.value = note;
      area.dispatchEvent(new Event('input'));
      await settle();
    }
  }

  async function submit() {
    const send = drawer().querySelector<HTMLButtonElement>('button[type="submit"]');
    send?.focus();
    send?.click();
    await settle();
  }

  function fieldError(id: string): string {
    return text(drawer().querySelector(`#${id}-error`));
  }

  afterEach(() => http.verify());

  describe('consultation', () => {
    it('lit les créneaux à partir d’aujourd’hui (heure de Dakar), page de 20', async () => {
      auth = new FakeAuthService(['FLEET_MANAGER']);
      TestBed.configureTestingModule({
        imports: [PlannedShifts],
        providers: [
          provideHttpClient(),
          provideHttpClientTesting(),
          provideRouter([]),
          provideI18n(),
          provideFakeAuth(auth),
          { provide: PLANNING_CLOCK, useValue: () => NOW },
        ],
      });
      http = TestBed.inject(HttpTestingController);
      fixture = TestBed.createComponent(PlannedShifts);
      root = fixture.nativeElement as HTMLElement;
      await settle();
      expectDrivers().flush({ items: [], nextCursor: null });
      const request = expectList();
      expect(request.request.params.keys().sort()).toEqual(['from', 'limit']);
      expect(request.request.params.get('from')).toBe(TODAY_START);
      expect(request.request.params.get('limit')).toBe(String(PLANNED_SHIFT_PAGE_SIZE));
      request.flush({ items: [], nextCursor: null });
      await settle();

      expect(field<HTMLInputElement>('planning-from').value).toBe('2026-11-02');
      expect(text(root.querySelector('.state-empty'))).toBe(
        "Aucun créneau planifié à partir d'aujourd'hui.",
      );
    });

    it('affiche début, fin, chauffeur, véhicule, statut et note de chaque créneau', async () => {
      await render([UPCOMING, NAMELESS, UNKNOWN_DRIVER]);

      expect(Array.from(root.querySelectorAll('thead th')).map((cell) => text(cell))).toEqual([
        'Créneau',
        'Chauffeur',
        'Véhicule',
        'Statut',
        'Note',
        'Actions',
      ]);
      expect(cells(0)).toEqual([
        "02/11/2026 · 14:00jusqu'au 02/11/2026 · 20:00",
        'Modou Démo',
        'DEMO-ZG-01N° 01',
        'Prévu',
        'Relève à la gare routière (démo)',
        'Modifier Annuler le créneau',
      ]);
      // Nom absent du créneau : repris de la liste des chauffeurs.
      expect(cells(1)[1]).toBe('Awa Exemple');
      expect(cells(1)[2]).toBe('DEMO-ZG-02');
      expect(cells(1)[4]).toBe('—');
      // Chauffeur inconnu : son identifiant.
      expect(cells(2)[1]).toBe('chauffeur-inconnu');
    });

    it('montre chaque statut du contrat par son libellé', async () => {
      await render([
        plannedShift({ id: 'a', status: 'STARTED', startsAt: '2026-11-02T08:00:00Z' }),
        plannedShift({ id: 'b', status: 'CANCELLED' }),
        plannedShift({ id: 'c', status: 'MISSED', startsAt: '2026-11-01T08:00:00Z' }),
      ]);

      expect(rows().map((row) => text(row.querySelector('.badge')))).toEqual([
        'Service ouvert',
        'Annulé',
        'Manqué',
      ]);
    });

    it('filtre par chauffeur, véhicule, statut et période', async () => {
      await render();

      await choose('planning-driver', 'd-2');
      await choose('planning-vehicle', 'v-2');
      await choose('planning-status', 'CANCELLED');
      await type('planning-from', '2026-11-05');
      await type('planning-to', '2026-11-07');
      button('Filtrer').click();
      await settle();

      const request = expectList();
      const params = request.request.params;
      expect(params.get('driverId')).toBe('d-2');
      expect(params.get('vehicleId')).toBe('v-2');
      expect(params.get('status')).toBe('CANCELLED');
      expect(params.get('from')).toBe('2026-11-05T00:00:00.000Z');
      // Dernier jour compris : borne exclue au début du lendemain.
      expect(params.get('to')).toBe('2026-11-08T00:00:00.000Z');
      request.flush({ items: [], nextCursor: null });
      await settle();
      expect(text(root.querySelector('.state-empty'))).toBe(
        'Aucun créneau ne correspond à ces filtres.',
      );

      button("Revenir à aujourd'hui").click();
      await settle();
      const reset = expectList();
      expect(reset.request.params.keys().sort()).toEqual(['from', 'limit']);
      expect(reset.request.params.get('from')).toBe(TODAY_START);
      reset.flush({ items: [UPCOMING], nextCursor: null });
      await settle();
      expect(field<HTMLSelectElement>('planning-driver').value).toBe('');
    });

    it('propose tous les chauffeurs au filtre, et refuse une période à l’envers', async () => {
      await render();

      const options = Array.from(field<HTMLSelectElement>('planning-driver').options).map(
        (option) => text(option),
      );
      expect(options).toEqual([
        'Tous les chauffeurs',
        'Modou Démo · CH-01',
        'Awa Exemple · CH-02',
        'Ibou Inactif · CH-03',
      ]);

      await type('planning-from', '2026-11-10');
      await type('planning-to', '2026-11-05');
      button('Filtrer').click();
      await settle();

      expect(text(root.querySelector('#planning-period-error'))).toBe(
        'La date de fin doit être le même jour que la date de début ou après.',
      );
      expect(field<HTMLInputElement>('planning-to').getAttribute('aria-invalid')).toBe('true');
    });

    it('charge la page suivante avec le curseur et les mêmes filtres', async () => {
      await render([UPCOMING], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      const next = expectList();
      expect(next.request.params.get('cursor')).toBe('curseur-2');
      expect(next.request.params.get('from')).toBe(TODAY_START);
      next.flush({ items: [NAMELESS], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(2);
      expect(root.querySelector('.more')).toBeNull();
    });

    it.each([
      [403, false, true],
      [401, true, false],
      [500, true, false],
    ])(
      'un refus de la page suivante du planning (%i) : « Afficher plus » visible = %s, « Retour à l’accueil » = %s',
      async (status, moreVisible, backHome) => {
        await render([UPCOMING], 'curseur-2');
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

    it('signale un échec de lecture et permet de réessayer', async () => {
      auth = new FakeAuthService(['ADMIN']);
      TestBed.configureTestingModule({
        imports: [PlannedShifts],
        providers: [
          provideHttpClient(),
          provideHttpClientTesting(),
          provideRouter([]),
          provideI18n(),
          provideFakeAuth(auth),
          { provide: PLANNING_CLOCK, useValue: () => NOW },
        ],
      });
      http = TestBed.inject(HttpTestingController);
      fixture = TestBed.createComponent(PlannedShifts);
      root = fixture.nativeElement as HTMLElement;
      await settle();
      expectDrivers().error(new ProgressEvent('error'));
      expectList().flush(problem(500, 'INTERNAL'), { status: 500, statusText: 'Error' });
      await settle();

      expect(text(root.querySelector('.state-error p'))).toContain('Le serveur a rencontré');
      expect(text(root.querySelector('#planning-driver-error'))).toBe(
        "La liste des chauffeurs n'a pas pu être chargée.",
      );
      button('Réessayer', root.querySelector('.state-error') as HTMLElement).click();
      await settle();
      expectList().flush({ items: [UPCOMING], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(1);
    });
  });

  describe('création d’un créneau', () => {
    it('ne propose que les chauffeurs actifs et les véhicules encore dans la flotte', async () => {
      await render();
      await openCreate();

      expect(text(drawer().querySelector('.drawer-title'))).toBe('Planifier un créneau');
      expect(text(drawer().querySelector('label[for="planned-shift-note"]'))).toBe(
        'Note (facultative)',
      );
      expect(text(drawer().querySelector('#planned-shift-note-help'))).toContain(
        'notez seulement une consigne pratique',
      );
      const drivers = Array.from(
        field<HTMLSelectElement>('planned-shift-driverId', drawer()).options,
      ).map((option) => text(option));
      expect(drivers).toEqual([
        'Choisissez un chauffeur',
        'Modou Démo · CH-01',
        'Awa Exemple · CH-02',
      ]);
      const vehicles = Array.from(
        field<HTMLSelectElement>('planned-shift-vehicleId', drawer()).options,
      ).map((option) => text(option));
      expect(vehicles).toEqual([
        'Choisissez un véhicule',
        'DEMO-ZG-01 · n° 01',
        'DEMO-ZG-02 (en entretien)',
      ]);
    });

    it('envoie le créneau à l’heure de Dakar avec une clé d’idempotence, puis relit le planning', async () => {
      await render();
      await openCreate();
      await fill({ note: '  Relève à la gare routière (démo)  ' });
      await submit();

      const request = expectCreate();
      expect(request.request.body).toEqual({
        driverId: 'd-1',
        vehicleId: 'v-1',
        startsAt: '2026-11-03T08:00:00.000Z',
        endsAt: '2026-11-03T16:00:00.000Z',
        note: 'Relève à la gare routière (démo)',
      });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      expect(text(drawer().querySelector('button[type="submit"]'))).toBe(
        'Enregistrement en cours…',
      );
      request.flush(plannedShift({ id: 'p-9' }), { status: 201, statusText: 'Created' });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(text(root.querySelector('.notice-zone'))).toBe(
        "Créneau planifié. Le planning est mis à jour à partir d'aujourd'hui.",
      );
      const reload = expectList();
      expect(reload.request.params.get('from')).toBe(TODAY_START);
      reload.flush({ items: [UPCOMING], nextCursor: null });
      await settle();
    });

    it('n’envoie pas de note vide', async () => {
      await render();
      await openCreate();
      await fill();
      await submit();

      const request = expectCreate();
      expect('note' in request.request.body).toBe(false);
      request.flush(plannedShift());
      await settle();
      expectList().flush({ items: [], nextCursor: null });
    });

    it('exige les champs, et une fin après le début, avant tout envoi', async () => {
      await render();
      await openCreate();
      await submit();

      expect(fieldError('planned-shift-driverId')).toBe('Ce champ est obligatoire.');
      expect(fieldError('planned-shift-vehicleId')).toBe('Ce champ est obligatoire.');
      expect(fieldError('planned-shift-startsAt')).toBe('Ce champ est obligatoire.');
      expect(fieldError('planned-shift-endsAt')).toBe('Ce champ est obligatoire.');
      expect(document.activeElement).toBe(field('planned-shift-driverId', drawer()));

      await fill({ startsAt: '2026-11-03T16:00', endsAt: '2026-11-03T08:00' });
      await submit();
      expect(fieldError('planned-shift-endsAt')).toBe('La fin doit être après le début.');
      expect(field('planned-shift-endsAt', drawer()).getAttribute('aria-invalid')).toBe('true');

      // Le début corrigé suffit à lever l'erreur de la fin.
      await type('planned-shift-startsAt', '2026-11-03T06:00', drawer());
      expect(fieldError('planned-shift-endsAt')).toBe('');
    });

    it('affiche le début dans le passé (422) sous le champ début, sans message général', async () => {
      await render();
      await openCreate();
      await fill();
      await submit();

      expectCreate().flush(problem(422, 'PLANNED_SHIFT_START_IN_PAST'), {
        status: 422,
        statusText: 'Unprocessable',
      });
      await settle();

      expect(fieldError('planned-shift-startsAt')).toBe(
        "Ce début est déjà passé à l'heure du serveur. Choisissez un début à venir.",
      );
      const start = field<HTMLInputElement>('planned-shift-startsAt', drawer());
      expect(start.getAttribute('aria-invalid')).toBe('true');
      expect(drawer().querySelector('[data-fj-error-alert]')).toBeNull();
      expect(document.activeElement).toBe(start);

      // Corriger le début lève le refus.
      await type('planned-shift-startsAt', '2026-11-03T09:00', drawer());
      expect(fieldError('planned-shift-startsAt')).toBe('');
    });

    it('explique un chevauchement (409) et change de clé au renvoi', async () => {
      await render();
      await openCreate();
      await fill();
      await submit();
      const first = expectCreate();
      const firstKey = first.request.headers.get('Idempotency-Key');
      first.flush(problem(409, 'PLANNED_SHIFT_CONFLICT', { detail: 'Overlap with p-1' }), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      const alert = drawer().querySelector('[data-fj-error-alert]');
      expect(text(alert)).toBe(
        "Ce créneau chevauche un autre créneau du même chauffeur ou du même véhicule. Fermez le volet pour consulter le planning, puis changez l'horaire, le chauffeur ou le véhicule.",
      );
      expect(drawer().textContent).not.toContain('Overlap');
      expect(document.activeElement).toBe(alert);
      expect(root.querySelector('dialog')).not.toBeNull();

      await submit();
      const second = expectCreate();
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
      second.flush(plannedShift());
      await settle();
      expectList().flush({ items: [], nextCursor: null });
    });

    it('garde la clé après une coupure, puis relit le planning à la fermeture', async () => {
      await render();
      await openCreate();
      await fill();
      await submit();
      const first = expectCreate();
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'));
      await settle();

      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toContain(
        'Le serveur ne répond pas',
      );
      await submit();
      const second = expectCreate();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      second.flush(problem(503, 'UNAVAILABLE'), { status: 503, statusText: 'Unavailable' });
      await settle();

      button('Annuler', drawer()).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      expectList().flush({ items: [UPCOMING], nextCursor: null });
    });

    it('signale un chauffeur désactivé sous le champ chauffeur et relit les chauffeurs', async () => {
      await render();
      await openCreate();
      await fill();
      await submit();
      expectCreate().flush(problem(409, 'DRIVER_NOT_AVAILABLE'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      expect(fieldError('planned-shift-driverId')).toBe(
        'Ce chauffeur ne peut pas être planifié : son compte est désactivé. La liste des chauffeurs est relue.',
      );
      expect(drawer().querySelector('[data-fj-error-alert]')).toBeNull();
      expectDrivers().flush({ items: [D1, D2], nextCursor: null });
      await settle();
    });

    it('signale un véhicule sorti de la flotte sous le champ véhicule et demande les véhicules', async () => {
      await render();
      await openCreate();
      await fill();
      await submit();
      expectCreate().flush(problem(409, 'VEHICLE_NOT_AVAILABLE'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      expect(fieldError('planned-shift-vehicleId')).toBe(
        'Ce véhicule ne peut pas être planifié : il est sorti de la flotte. La liste des véhicules est relue.',
      );
      expect(vehicleReloads).toBe(1);
    });

    it('rattache un refus 400 de la fin à son champ, sans recopier le message du serveur', async () => {
      await render();
      await openCreate();
      await fill();
      await submit();
      expectCreate().flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'endsAt', message: 'must be after startsAt' }],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      expect(fieldError('planned-shift-endsAt')).toBe(
        'Le serveur a refusé cette fin : elle doit être après le début.',
      );
      expect(drawer().textContent).not.toContain('must be after');
    });

    it('affiche un refus d’accès (403) en message général', async () => {
      await render();
      await openCreate();
      await fill();
      await submit();
      expectCreate().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toBe(
        "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
      );
    });
  });

  describe('annulation d’un créneau', () => {
    function cancelAction(id: string): HTMLButtonElement | null {
      return root.querySelector(`[data-cancel-planned-shift="${id}"]`);
    }

    async function openCancel(id = UPCOMING.id) {
      const opener = cancelAction(id);
      opener?.focus();
      opener?.click();
      await settle();
    }

    function expectCancel(id = UPCOMING.id): TestRequest {
      return http.expectOne((r) => r.method === 'POST' && r.url === `${URL}/${id}/cancel`);
    }

    it('n’est proposée que pour un créneau prévu dont le début n’est pas atteint', async () => {
      await render([
        UPCOMING,
        STARTED_LATE,
        plannedShift({ id: 'p-s', status: 'STARTED', startsAt: '2026-11-03T07:00:00Z' }),
        plannedShift({ id: 'p-c', status: 'CANCELLED', startsAt: '2026-11-03T07:00:00Z' }),
        plannedShift({ id: 'p-m', status: 'MISSED', startsAt: '2026-11-01T07:00:00Z' }),
      ]);

      expect(cancelAction('p-1')).not.toBeNull();
      for (const id of ['p-4', 'p-s', 'p-c', 'p-m']) {
        expect(cancelAction(id)).toBeNull();
      }
      expect(cancelAction('p-1')?.getAttribute('aria-label')).toBe(
        'Annuler le créneau du 02/11/2026 · 14:00 (Modou Démo)',
      );
    });

    it('confirme puis annule, avec une clé d’idempotence, et met la ligne à jour', async () => {
      await render();
      await openCancel();

      expect(text(drawer().querySelector('.drawer-title'))).toBe('Annuler le créneau');
      const recap = text(drawer().querySelector('[data-testid="cancel-planned-shift-recap"]'));
      expect(recap).toContain('Modou Démo');
      expect(recap).toContain('DEMO-ZG-01 · n° 01');
      expect(recap).toContain('02/11/2026 · 14:00');
      expect(recap).toContain('02/11/2026 · 20:00');
      expect(recap).toContain('Relève à la gare routière (démo)');
      expect(text(drawer().querySelector('.alert-info'))).toContain(
        "Le chauffeur n'est pas prévenu automatiquement",
      );

      button('Annuler le créneau', drawer()).click();
      await settle();
      const request = expectCancel();
      expect(request.request.body).toBeNull();
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      request.flush({ ...UPCOMING, status: 'CANCELLED' });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(text(rows()[0].querySelector('.badge'))).toBe('Annulé');
      expect(cancelAction('p-1')).toBeNull();
      expect(text(root.querySelector('.notice-zone'))).toContain('Créneau annulé.');
      expect(document.activeElement).toBe(rows()[0].querySelector('th'));
    });

    it('« Garder le créneau » ferme le volet sans rien envoyer', async () => {
      await render();
      await openCancel();
      button('Garder le créneau', drawer()).click();
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(document.activeElement).toBe(cancelAction('p-1'));
    });

    it('explique un refus 409 PLANNED_SHIFT_NOT_EDITABLE avec le statut relu', async () => {
      await render();
      await openCancel();
      button('Annuler le créneau', drawer()).click();
      await settle();
      expectCancel().flush(problem(409, 'PLANNED_SHIFT_NOT_EDITABLE'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${URL}/${UPCOMING.id}`)
        .flush({ ...UPCOMING, status: 'STARTED', shiftId: 's-1' });
      await settle();

      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toBe(
        'Ce créneau ne peut plus être annulé ni modifié : il a commencé, un service y est rattaché ou il est déjà annulé. Son statut à jour est affiché ci-dessus.',
      );
      expect(text(drawer().querySelector('[data-testid="cancel-planned-shift-recap"]'))).toContain(
        'Service ouvert',
      );
      expect(text(rows()[0].querySelector('.badge'))).toBe('Service ouvert');
      // Plus de confirmation possible : il ne reste qu'à fermer.
      expect(drawer().querySelector('button[type="submit"]')).toBeNull();
      button('Fermer', drawer().querySelector('form') as HTMLElement).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
    });

    it('le dit sans affirmer le statut si la relecture échoue', async () => {
      await render();
      await openCancel();
      button('Annuler le créneau', drawer()).click();
      await settle();
      expectCancel().flush(problem(409, 'PLANNED_SHIFT_NOT_EDITABLE'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${URL}/${UPCOMING.id}`)
        .error(new ProgressEvent('error'));
      await settle();

      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toBe(
        'Ce créneau ne peut plus être annulé : il a commencé, un service y est rattaché ou il est déjà annulé. Actualisez la liste pour voir son statut.',
      );
    });
  });
});

describe('Planning des services : rôles du contrat', () => {
  it('reprend les x-roles des créneaux planifiés : gestionnaire de flotte et administrateur', () => {
    expect(PLANNED_SHIFT_ROLES).toEqual(['FLEET_MANAGER', 'ADMIN']);
  });
});

describe('Planning des services : rôles', () => {
  let http: HttpTestingController;

  async function renderPage(roles: readonly BackofficeRole[]) {
    TestBed.configureTestingModule({
      imports: [DriversShifts],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(roles)),
        { provide: PLANNING_CLOCK, useValue: () => NOW },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(DriversShifts);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  afterEach(() => http.verify());

  it('ne montre pas le planning à l’opérateur et ne le lit pas', async () => {
    const root = await renderPage(['OPERATOR']);

    expect(root.querySelector('[data-testid="planning"]')).toBeNull();
    expect(root.textContent).not.toContain('Planifier un créneau');
    http.expectOne((r) => r.url === '/api/v1/vehicles').flush({ items: [], nextCursor: null });
    http.expectOne((r) => r.url === '/api/v1/shifts').flush({ items: [], nextCursor: null });
    http.expectNone((r) => r.url === URL);
    // Lectures des chauffeurs : la liste « Chauffeurs » de la page (20 par page) et les noms de la
    // liste des services (toutes les pages, 100 par page), mais pas le formulaire du planning :
    // une seule lecture à 100 par page, celle des services.
    http
      .expectOne((r) => r.url === DRIVERS_URL && r.params.get('limit') === '20')
      .flush({ items: [], nextCursor: null });
    http
      .expectOne((r) => r.url === DRIVERS_URL && r.params.get('limit') === '100')
      .flush({ items: [], nextCursor: null });
    http.expectNone((r) => r.url === DRIVERS_URL);
  });

  it.each<BackofficeRole>(['FLEET_MANAGER', 'ADMIN'])(
    'montre le planning au rôle %s, avant les services',
    async (role) => {
      const root = await renderPage([role]);

      const planning = root.querySelector('[data-testid="planning"]');
      expect(planning).not.toBeNull();
      expect(text(planning?.querySelector('h2'))).toBe('Planning des services');
      const titles = Array.from(root.querySelectorAll('h2')).map((title) => text(title));
      expect(titles.indexOf('Planning des services')).toBeLessThan(titles.indexOf('Services'));
      // Alertes chauffeurs en tête de page (L1-DRV-03, L1-DRV-04), couvertes par leur spec.
      http
        .match((r) => r.url === '/api/v1/alerts')
        .forEach((r) => r.flush({ items: [], nextCursor: null }));
      http.expectOne((r) => r.url === '/api/v1/vehicles').flush({ items: [], nextCursor: null });
      http.expectOne((r) => r.url === '/api/v1/shifts').flush({ items: [], nextCursor: null });
      // Chauffeurs du formulaire du planning et noms des services (100 par page chacun), puis
      // liste « Chauffeurs » (20 par page).
      http
        .match((r) => r.url === DRIVERS_URL && r.params.get('limit') === '100')
        .forEach((r) => r.flush({ items: [], nextCursor: null }));
      http
        .expectOne((r) => r.url === DRIVERS_URL && r.params.get('limit') === '20')
        .flush({ items: [], nextCursor: null });
      http.expectOne((r) => r.url === URL).flush({ items: [], nextCursor: null });
    },
  );
});
