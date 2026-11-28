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
import { problem, vehicle } from '../../../../testing/fleet-fixtures';
import { PlannedShift } from '../../../api/driver.models';
import { provideI18n } from '../../../i18n/i18n';
import { PlannedShifts } from './planned-shifts';
import { PLANNING_CLOCK } from './planning-format';

const URL = '/api/v1/planned-shifts';
const DRIVERS_URL = '/api/v1/drivers';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Heure du poste dans les tests : 2 novembre 2026, 10 h à Dakar (UTC+0). */
const NOW = Date.parse('2026-11-02T10:00:00Z');
const TODAY_START = '2026-11-02T00:00:00.000Z';

const V1 = vehicle({ id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' });
const V2 = vehicle({ id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' });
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

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Planning des services : modification d’un créneau', () => {
  let fixture: ComponentFixture<PlannedShifts>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let vehicleReloads: number;

  async function render(items: PlannedShift[] = [UPCOMING]) {
    TestBed.configureTestingModule({
      imports: [PlannedShifts],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(['FLEET_MANAGER'])),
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
    expectList().flush({ items, nextCursor: null });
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

  function expectUpdate(id = UPCOMING.id): TestRequest {
    return http.expectOne((r) => r.method === 'PATCH' && r.url === `${URL}/${id}`);
  }

  function editAction(id: string): HTMLButtonElement | null {
    return root.querySelector(`[data-edit-planned-shift="${id}"]`);
  }

  async function openEdit(id = UPCOMING.id) {
    const opener = editAction(id);
    opener?.focus();
    opener?.click();
    await settle();
  }

  function drawer(): HTMLDialogElement {
    const dialog = root.querySelector('dialog');
    if (!dialog) {
      throw new Error('Volet fermé');
    }
    return dialog;
  }

  function field<T extends HTMLElement>(id: string): T {
    const found = drawer().querySelector<T>(`#${id}`);
    if (!found) {
      throw new Error(`Champ introuvable : ${id}`);
    }
    return found;
  }

  function button(label: string, scope: ParentNode): HTMLButtonElement {
    const found = Array.from(scope.querySelectorAll('button')).find((item) => text(item) === label);
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  async function choose(id: string, value: string) {
    const select = field<HTMLSelectElement>(id);
    select.value = value;
    select.dispatchEvent(new Event('change'));
    await settle();
  }

  async function type(id: string, value: string) {
    const input = field<HTMLInputElement | HTMLTextAreaElement>(id);
    input.value = value;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('blur'));
    await settle();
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

  function alert(): Element | null {
    return drawer().querySelector('[data-fj-error-alert]');
  }

  afterEach(() => http.verify());

  it('n’est proposée que pour un créneau prévu dont le début n’est pas atteint', async () => {
    await render([
      UPCOMING,
      plannedShift({ id: 'p-late', startsAt: '2026-11-02T09:00:00Z' }),
      plannedShift({ id: 'p-s', status: 'STARTED', startsAt: '2026-11-03T07:00:00Z' }),
      plannedShift({ id: 'p-c', status: 'CANCELLED', startsAt: '2026-11-03T07:00:00Z' }),
      plannedShift({ id: 'p-m', status: 'MISSED', startsAt: '2026-11-01T07:00:00Z' }),
    ]);

    expect(text(editAction('p-1'))).toBe('Modifier');
    expect(editAction('p-1')?.getAttribute('aria-label')).toBe(
      'Modifier le créneau du 02/11/2026 · 14:00 (Modou Démo)',
    );
    for (const id of ['p-late', 'p-s', 'p-c', 'p-m']) {
      expect(editAction(id)).toBeNull();
    }
  });

  it('pré-remplit le volet avec le créneau, à l’heure de Dakar', async () => {
    await render();
    await openEdit();

    expect(text(drawer().querySelector('.drawer-title'))).toBe('Modifier le créneau');
    expect(field<HTMLSelectElement>('planned-shift-driverId').value).toBe('d-1');
    expect(field<HTMLSelectElement>('planned-shift-vehicleId').value).toBe('v-1');
    expect(field<HTMLInputElement>('planned-shift-startsAt').value).toBe('2026-11-02T14:00');
    expect(field<HTMLInputElement>('planned-shift-endsAt').value).toBe('2026-11-02T20:00');
    expect(field<HTMLTextAreaElement>('planned-shift-note').value).toBe(
      'Relève à la gare routière (démo)',
    );
    expect(text(drawer().querySelector('[data-testid="edit-planned-shift-status-value"] dd'))).toBe(
      'Prévu',
    );
    expect(text(drawer().querySelector('button[type="submit"]'))).toBe(
      'Enregistrer les modifications',
    );
    expect(
      button('Fermer sans enregistrer', drawer().querySelector('form') as HTMLElement),
    ).toBeTruthy();
  });

  it('garde au choix le chauffeur désactivé et le véhicule sorti de la flotte du créneau', async () => {
    const kept = plannedShift({
      id: 'p-k',
      driverId: 'd-3',
      driverName: null,
      vehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: '03' },
      startsAt: '2026-11-03T07:00:00Z',
      endsAt: '2026-11-03T15:00:00Z',
    });
    await render([kept]);
    await openEdit('p-k');

    const driverSelect = field<HTMLSelectElement>('planned-shift-driverId');
    expect(driverSelect.value).toBe('d-3');
    expect(text(driverSelect.selectedOptions[0])).toBe('Ibou Inactif (compte désactivé)');
    const vehicleSelect = field<HTMLSelectElement>('planned-shift-vehicleId');
    expect(vehicleSelect.value).toBe('v-3');
    expect(text(vehicleSelect.selectedOptions[0])).toBe('DEMO-ZG-03 · n° 03 (sorti de la flotte)');
  });

  it('n’envoie que le début changé, avec une clé d’idempotence, puis relit le planning', async () => {
    await render();
    await openEdit();
    await type('planned-shift-startsAt', '2026-11-02T15:00');
    await submit();

    const request = expectUpdate();
    expect(request.request.body).toEqual({ startsAt: '2026-11-02T15:00:00.000Z' });
    expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(text(drawer().querySelector('button[type="submit"]'))).toBe('Enregistrement en cours…');
    const updated = { ...UPCOMING, startsAt: '2026-11-02T15:00:00Z' };
    request.flush(updated);
    await settle();

    expect(root.querySelector('dialog')).toBeNull();
    expect(text(root.querySelector('.notice-zone'))).toBe(
      'Créneau modifié. Le planning est à jour. Pensez à prévenir le chauffeur.',
    );
    const reload = expectList();
    expect(reload.request.params.get('from')).toBe(TODAY_START);
    reload.flush({ items: [updated], nextCursor: null });
    await settle();
    expect(text(rows()[0].querySelector('th'))).toContain('02/11/2026 · 15:00');
    expect(document.activeElement).toBe(editAction('p-1'));
  });

  it('envoie le chauffeur, le véhicule et la fin changés, et une note vidée à null', async () => {
    await render();
    await openEdit();
    await choose('planned-shift-driverId', 'd-2');
    await choose('planned-shift-vehicleId', 'v-2');
    await type('planned-shift-endsAt', '2026-11-02T21:30');
    await type('planned-shift-note', '   ');
    await submit();

    const request = expectUpdate();
    expect(request.request.body).toEqual({
      driverId: 'd-2',
      vehicleId: 'v-2',
      endsAt: '2026-11-02T21:30:00.000Z',
      note: null,
    });
    request.flush(UPCOMING);
    await settle();
    expectList().flush({ items: [UPCOMING], nextCursor: null });
    await settle();
  });

  it('n’envoie rien sans changement, et le dit', async () => {
    await render();
    await openEdit();
    // Espaces autour de la note : pas un changement.
    await type('planned-shift-note', ' Relève à la gare routière (démo) ');
    await submit();

    http.expectNone((r) => r.method === 'PATCH');
    expect(text(drawer().querySelector('.unchanged-zone'))).toBe(
      'Aucune modification à enregistrer. Changez au moins un champ, ou fermez le volet.',
    );
    expect(drawer().querySelector('.unchanged-zone')?.getAttribute('role')).toBe('status');

    // Un champ changé efface le message.
    await type('planned-shift-endsAt', '2026-11-02T21:00');
    expect(text(drawer().querySelector('.unchanged-zone'))).toBe('');
  });

  it('refuse une fin avant le début avant tout envoi', async () => {
    await render();
    await openEdit();
    await type('planned-shift-startsAt', '2026-11-02T21:00');
    await submit();

    http.expectNone((r) => r.method === 'PATCH');
    expect(fieldError('planned-shift-endsAt')).toBe('La fin doit être après le début.');
    expect(field('planned-shift-endsAt').getAttribute('aria-invalid')).toBe('true');
    expect(document.activeElement).toBe(field('planned-shift-endsAt'));
  });

  it('affiche le début dans le passé (422) sous le champ début, sans message général', async () => {
    await render();
    await openEdit();
    await type('planned-shift-startsAt', '2026-11-02T10:30');
    await submit();
    expectUpdate().flush(problem(422, 'PLANNED_SHIFT_START_IN_PAST'), {
      status: 422,
      statusText: 'Unprocessable',
    });
    await settle();

    expect(fieldError('planned-shift-startsAt')).toBe(
      "Ce début est déjà passé à l'heure du serveur. Choisissez un début à venir.",
    );
    expect(alert()).toBeNull();
    expect(document.activeElement).toBe(field('planned-shift-startsAt'));
  });

  it('explique un chevauchement (409) en message général, sans le texte du serveur', async () => {
    await render();
    await openEdit();
    await type('planned-shift-endsAt', '2026-11-02T22:00');
    await submit();
    const first = expectUpdate();
    const firstKey = first.request.headers.get('Idempotency-Key');
    first.flush(problem(409, 'PLANNED_SHIFT_CONFLICT', { detail: 'Overlap with p-7' }), {
      status: 409,
      statusText: 'Conflict',
    });
    await settle();

    expect(text(alert())).toBe(
      "Ce créneau chevauche un autre créneau du même chauffeur ou du même véhicule. Fermez le volet pour consulter le planning, puis changez l'horaire, le chauffeur ou le véhicule.",
    );
    expect(drawer().textContent).not.toContain('Overlap');
    expect(document.activeElement).toBe(alert());

    // Refus mémorisé : une nouvelle clé au renvoi.
    await submit();
    const second = expectUpdate();
    expect(second.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
    second.flush(UPCOMING);
    await settle();
    expectList().flush({ items: [UPCOMING], nextCursor: null });
  });

  it('relit le créneau devenu non modifiable (409) et montre son vrai statut', async () => {
    await render();
    await openEdit();
    await type('planned-shift-endsAt', '2026-11-02T22:00');
    await submit();
    expectUpdate().flush(problem(409, 'PLANNED_SHIFT_NOT_EDITABLE'), {
      status: 409,
      statusText: 'Conflict',
    });
    await settle();
    // Pas d'annonce avant la fin de la relecture : le bouton reste occupé.
    expect(alert()).toBeNull();
    http
      .expectOne((r) => r.method === 'GET' && r.url === `${URL}/${UPCOMING.id}`)
      .flush({ ...UPCOMING, status: 'CANCELLED' });
    await settle();

    expect(text(alert())).toBe(
      'Ce créneau ne peut plus être annulé ni modifié : il a commencé, un service y est rattaché ou il est déjà annulé. Son statut à jour est affiché ci-dessus.',
    );
    expect(document.activeElement).toBe(alert());
    expect(text(drawer().querySelector('[data-testid="edit-planned-shift-status-value"] dd'))).toBe(
      'Annulé',
    );
    const recap = text(drawer().querySelector('[data-testid="edit-planned-shift-status"]'));
    expect(
      Array.from(drawer().querySelectorAll('[data-testid="edit-planned-shift-status"] dt')).map(
        (term) => text(term),
      ),
    ).toEqual(['Chauffeur', 'Véhicule', 'Début', 'Fin', 'Statut']);
    expect(recap).toContain('Modou Démo');
    expect(recap).toContain('DEMO-ZG-01 · n° 01');
    expect(recap).toContain('02/11/2026 · 14:00');
    expect(recap).toContain('02/11/2026 · 20:00');
    expect(text(rows()[0].querySelector('.badge'))).toBe('Annulé');
    expect(editAction('p-1')).toBeNull();
    // Champs retirés : il ne reste qu'à fermer.
    expect(drawer().querySelector('#planned-shift-endsAt')).toBeNull();
    expect(drawer().querySelector('button[type="submit"]')).toBeNull();
    button('Fermer', drawer().querySelector('form') as HTMLElement).click();
    await settle();
    expect(root.querySelector('dialog')).toBeNull();
  });

  it('le dit sans affirmer le statut si la relecture échoue', async () => {
    await render();
    await openEdit();
    await type('planned-shift-endsAt', '2026-11-02T22:00');
    await submit();
    expectUpdate().flush(problem(409, 'PLANNED_SHIFT_NOT_EDITABLE'), {
      status: 409,
      statusText: 'Conflict',
    });
    await settle();
    http
      .expectOne((r) => r.method === 'GET' && r.url === `${URL}/${UPCOMING.id}`)
      .error(new ProgressEvent('error'));
    await settle();

    expect(text(alert())).toBe(
      'Ce créneau ne peut plus être modifié : il a commencé, un service y est rattaché ou il est annulé. Actualisez la liste pour voir son statut.',
    );
    expect(drawer().querySelector('button[type="submit"]')).toBeNull();
  });

  it('signale un chauffeur désactivé sous le champ chauffeur et relit les chauffeurs', async () => {
    await render();
    await openEdit();
    await choose('planned-shift-driverId', 'd-2');
    await submit();
    expectUpdate().flush(problem(409, 'DRIVER_NOT_AVAILABLE'), {
      status: 409,
      statusText: 'Conflict',
    });
    await settle();

    expect(fieldError('planned-shift-driverId')).toBe(
      'Ce chauffeur ne peut pas être planifié : son compte est désactivé. La liste des chauffeurs est relue.',
    );
    expect(alert()).toBeNull();
    expectDrivers().flush({ items: [D1, D2], nextCursor: null });
    await settle();
  });

  it('signale un véhicule sorti de la flotte sous le champ véhicule et demande les véhicules', async () => {
    await render();
    await openEdit();
    await choose('planned-shift-vehicleId', 'v-2');
    await submit();
    expectUpdate().flush(problem(409, 'VEHICLE_NOT_AVAILABLE'), {
      status: 409,
      statusText: 'Conflict',
    });
    await settle();

    expect(fieldError('planned-shift-vehicleId')).toBe(
      'Ce véhicule ne peut pas être planifié : il est sorti de la flotte. La liste des véhicules est relue.',
    );
    expect(alert()).toBeNull();
    expect(vehicleReloads).toBe(1);
  });

  it('garde la clé après une coupure, puis relit le planning à la fermeture', async () => {
    await render();
    await openEdit();
    await type('planned-shift-endsAt', '2026-11-02T22:00');
    await submit();
    const first = expectUpdate();
    const key = first.request.headers.get('Idempotency-Key');
    first.error(new ProgressEvent('error'));
    await settle();

    expect(text(alert())).toContain('Le serveur ne répond pas');
    await submit();
    const second = expectUpdate();
    expect(second.request.headers.get('Idempotency-Key')).toBe(key);
    second.flush(problem(503, 'UNAVAILABLE'), { status: 503, statusText: 'Unavailable' });
    await settle();

    button('Fermer sans enregistrer', drawer()).click();
    await settle();
    expect(root.querySelector('dialog')).toBeNull();
    expectList().flush({ items: [UPCOMING], nextCursor: null });
    await settle();
    expect(document.activeElement).toBe(editAction('p-1'));
  });

  function expectReread(id = UPCOMING.id): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === `${URL}/${id}`);
  }

  it('renvoie le même corps après une coupure avec la même clé, sans relire le créneau', async () => {
    await render();
    await openEdit();
    await type('planned-shift-startsAt', '2026-11-02T15:00');
    await submit();
    const first = expectUpdate();
    const key = first.request.headers.get('Idempotency-Key');
    first.error(new ProgressEvent('error'));
    await settle();

    await submit();
    http.expectNone((r) => r.method === 'GET' && r.url === `${URL}/${UPCOMING.id}`);
    const second = expectUpdate();
    expect(second.request.body).toEqual({ startsAt: '2026-11-02T15:00:00.000Z' });
    expect(second.request.headers.get('Idempotency-Key')).toBe(key);
    second.flush({ ...UPCOMING, startsAt: '2026-11-02T15:00:00Z' });
    await settle();
    expectList().flush({ items: [UPCOMING], nextCursor: null });
    await settle();
  });

  const PENDING =
    "Votre enregistrement précédent n'a pas encore été confirmé par le serveur : vos nouvelles modifications n'ont pas été envoyées et restent dans le formulaire. Vérifiez la connexion, puis cliquez de nouveau sur « Enregistrer les modifications » dans un instant.";
  const REASSIGNED = { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' };
  const NEW_NOTE = 'Relève au marché Saint-Maur (démo)';

  it('rejoue d’abord le corps resté sans réponse avec sa clé, n’envoie rien d’autre tant qu’il est en cours, puis calcule les changements contre le créneau renvoyé', async () => {
    await render();
    await openEdit();
    await type('planned-shift-startsAt', '2026-11-02T15:00');
    await submit();
    const first = expectUpdate();
    const firstKey = first.request.headers.get('Idempotency-Key');
    // Coupure : le serveur traite pourtant encore le début à 15 h.
    first.error(new ProgressEvent('error'));
    await settle();

    // L'opérateur remet 14 h (valeur d'ouverture) et change la note.
    await type('planned-shift-startsAt', '2026-11-02T14:00');
    await type('planned-shift-note', NEW_NOTE);
    await submit();

    // Rejeu du corps incertain, tel quel et avec sa clé ; aucune relecture seule.
    http.expectNone((r) => r.method === 'GET' && r.url === `${URL}/${UPCOMING.id}`);
    expect(text(drawer().querySelector('button[type="submit"]'))).toBe('Enregistrement en cours…');
    const replay = expectUpdate();
    expect(replay.request.body).toEqual({ startsAt: '2026-11-02T15:00:00.000Z' });
    expect(replay.request.headers.get('Idempotency-Key')).toBe(firstKey);
    replay.flush(problem(409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS'), {
      status: 409,
      statusText: 'Conflict',
    });
    await settle();

    // Toujours en cours : rien d'autre n'est envoyé, la saisie est gardée.
    http.expectNone((r) => r.method === 'PATCH');
    expect(text(alert())).toBe(PENDING);
    expect(document.activeElement).toBe(alert());
    expect(field<HTMLInputElement>('planned-shift-startsAt').value).toBe('2026-11-02T14:00');
    expect(field<HTMLTextAreaElement>('planned-shift-note').value).toBe(NEW_NOTE);

    // Plus tard : nouveau rejeu, toujours avec la clé d'origine ; le début à 15 h est appliqué.
    await submit();
    const again = expectUpdate();
    expect(again.request.body).toEqual({ startsAt: '2026-11-02T15:00:00.000Z' });
    expect(again.request.headers.get('Idempotency-Key')).toBe(firstKey);
    again.flush({ ...UPCOMING, startsAt: '2026-11-02T15:00:00Z' });
    await settle();

    // Contre le créneau renvoyé (15 h) : le retour à 14 h et la note, avec une nouvelle clé.
    const next = expectUpdate();
    expect(next.request.body).toEqual({ startsAt: '2026-11-02T14:00:00.000Z', note: NEW_NOTE });
    expect(next.request.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(next.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
    next.flush({ ...UPCOMING, note: NEW_NOTE });
    await settle();

    expect(root.querySelector('dialog')).toBeNull();
    expect(text(root.querySelector('.notice-zone'))).toBe(
      'Créneau modifié. Le planning est à jour. Pensez à prévenir le chauffeur.',
    );
    expectList().flush({ items: [UPCOMING], nextCursor: null });
    await settle();
  });

  it('relit le créneau si le rejeu est refusé, et ne renvoie pas un champ non touché : la réaffectation faite ailleurs est gardée', async () => {
    await render();
    await openEdit();
    await type('planned-shift-endsAt', '2026-11-02T22:00');
    await submit();
    const first = expectUpdate();
    const firstKey = first.request.headers.get('Idempotency-Key');
    first.error(new ProgressEvent('error'));
    await settle();

    // Entre-temps, un autre opérateur réaffecte le véhicule V1 → V2. L'opérateur ajoute une note.
    await type('planned-shift-note', NEW_NOTE);
    await submit();
    // Rejeu : le serveur avait refusé la fin à 22 h (chevauchement), refus mémorisé.
    const replay = expectUpdate();
    expect(replay.request.body).toEqual({ endsAt: '2026-11-02T22:00:00.000Z' });
    expect(replay.request.headers.get('Idempotency-Key')).toBe(firstKey);
    replay.flush(problem(409, 'PLANNED_SHIFT_CONFLICT'), { status: 409, statusText: 'Conflict' });
    await settle();
    http.expectNone((r) => r.method === 'PATCH');
    expectReread().flush({ ...UPCOMING, vehicle: REASSIGNED });
    await settle();

    const second = expectUpdate();
    expect(second.request.body).toEqual({ endsAt: '2026-11-02T22:00:00.000Z', note: NEW_NOTE });
    expect(second.request.body).not.toHaveProperty('vehicleId');
    expect(second.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
    // Le champ non touché montre la valeur relue, la saisie est gardée.
    expect(field<HTMLSelectElement>('planned-shift-vehicleId').value).toBe('v-2');
    expect(field<HTMLInputElement>('planned-shift-endsAt').value).toBe('2026-11-02T22:00');
    expect(field<HTMLTextAreaElement>('planned-shift-note').value).toBe(NEW_NOTE);
    second.flush(problem(409, 'PLANNED_SHIFT_CONFLICT'), { status: 409, statusText: 'Conflict' });
    await settle();

    // Refus mémorisé, puis nouvel essai : ni rejeu ni relecture, toujours sans le véhicule.
    await submit();
    http.expectNone((r) => r.method === 'GET' && r.url === `${URL}/${UPCOMING.id}`);
    const third = expectUpdate();
    expect(third.request.body).toEqual({ endsAt: '2026-11-02T22:00:00.000Z', note: NEW_NOTE });
    third.flush({
      ...UPCOMING,
      vehicle: REASSIGNED,
      endsAt: '2026-11-02T22:00:00Z',
      note: NEW_NOTE,
    });
    await settle();
    expectList().flush({ items: [UPCOMING], nextCursor: null });
    await settle();
  });

  it('n’envoie que la note si le rejeu montre la fin appliquée et le véhicule réaffecté ailleurs', async () => {
    await render();
    await openEdit();
    await type('planned-shift-endsAt', '2026-11-02T22:00');
    await submit();
    // Erreur serveur : la fin à 22 h a pourtant été appliquée.
    expectUpdate().flush(problem(503, 'UNAVAILABLE'), { status: 503, statusText: 'Unavailable' });
    await settle();

    await type('planned-shift-note', NEW_NOTE);
    await submit();
    const replay = expectUpdate();
    expect(replay.request.body).toEqual({ endsAt: '2026-11-02T22:00:00.000Z' });
    replay.flush({ ...UPCOMING, vehicle: REASSIGNED, endsAt: '2026-11-02T22:00:00Z' });
    await settle();

    const request = expectUpdate();
    expect(request.request.body).toEqual({ note: NEW_NOTE });
    expect(field<HTMLSelectElement>('planned-shift-vehicleId').value).toBe('v-2');
    request.flush({
      ...UPCOMING,
      vehicle: REASSIGNED,
      endsAt: '2026-11-02T22:00:00Z',
      note: NEW_NOTE,
    });
    await settle();
    expectList().flush({ items: [UPCOMING], nextCursor: null });
    await settle();
  });

  it('garde le corps et la clé si le rejeu reste sans réponse, et permet de réessayer', async () => {
    await render();
    await openEdit();
    await type('planned-shift-startsAt', '2026-11-02T15:00');
    await submit();
    const first = expectUpdate();
    const firstKey = first.request.headers.get('Idempotency-Key');
    first.flush(problem(503, 'UNAVAILABLE'), { status: 503, statusText: 'Unavailable' });
    await settle();

    await type('planned-shift-note', NEW_NOTE);
    await submit();
    const replay = expectUpdate();
    expect(replay.request.headers.get('Idempotency-Key')).toBe(firstKey);
    replay.error(new ProgressEvent('error'));
    await settle();

    http.expectNone((r) => r.method === 'PATCH');
    expect(text(alert())).toBe(PENDING);
    expect(document.activeElement).toBe(alert());
    expect(drawer().querySelector('button[type="submit"]')).not.toBeNull();

    // Nouvel essai : nouveau rejeu avec la même clé ; le début à 15 h n'avait pas été appliqué.
    await submit();
    const again = expectUpdate();
    expect(again.request.body).toEqual({ startsAt: '2026-11-02T15:00:00.000Z' });
    expect(again.request.headers.get('Idempotency-Key')).toBe(firstKey);
    again.flush({ ...UPCOMING, startsAt: '2026-11-02T15:00:00Z' });
    await settle();
    const request = expectUpdate();
    expect(request.request.body).toEqual({ note: NEW_NOTE });
    request.flush(UPCOMING);
    await settle();
    expectList().flush({ items: [UPCOMING], nextCursor: null });
    await settle();
  });

  it('garde le corps et la clé si le rejeu est refusé faute de session, sans relire le créneau', async () => {
    await render();
    await openEdit();
    await type('planned-shift-startsAt', '2026-11-02T15:00');
    await submit();
    const first = expectUpdate();
    const firstKey = first.request.headers.get('Idempotency-Key');
    first.error(new ProgressEvent('error'));
    await settle();

    await type('planned-shift-note', NEW_NOTE);
    await submit();
    expectUpdate().flush(problem(401, 'UNAUTHENTICATED'), {
      status: 401,
      statusText: 'Unauthorized',
    });
    await settle();

    // Refus d'accès jamais mémorisé : l'issue du premier envoi reste inconnue.
    http.expectNone((r) => r.method === 'PATCH' || r.url === `${URL}/${UPCOMING.id}`);
    expect(text(alert())).toContain("Votre session n'est plus valide.");
    await submit();
    const again = expectUpdate();
    expect(again.request.body).toEqual({ startsAt: '2026-11-02T15:00:00.000Z' });
    expect(again.request.headers.get('Idempotency-Key')).toBe(firstKey);
    again.flush(problem(409, 'PLANNED_SHIFT_CONFLICT'), { status: 409, statusText: 'Conflict' });
    await settle();
    expectReread().flush(UPCOMING);
    await settle();
    const request = expectUpdate();
    expect(request.request.body).toEqual({
      startsAt: '2026-11-02T15:00:00.000Z',
      note: NEW_NOTE,
    });
    request.flush(UPCOMING);
    await settle();
    expectList().flush({ items: [UPCOMING], nextCursor: null });
    await settle();
  });

  it('garde le corps et la clé si le renvoi identique est refusé faute de session', async () => {
    await render();
    await openEdit();
    await type('planned-shift-startsAt', '2026-11-02T15:00');
    await submit();
    const first = expectUpdate();
    const firstKey = first.request.headers.get('Idempotency-Key');
    first.error(new ProgressEvent('error'));
    await settle();

    // Renvoi du même corps, refusé avant la lecture de la clé : rien n'est tranché.
    await submit();
    const same = expectUpdate();
    expect(same.request.headers.get('Idempotency-Key')).toBe(firstKey);
    same.flush(problem(401, 'UNAUTHENTICATED'), { status: 401, statusText: 'Unauthorized' });
    await settle();

    // Le début revient à 14 h et une note est ajoutée : le corps incertain est d'abord rejoué.
    await type('planned-shift-startsAt', '2026-11-02T14:00');
    await type('planned-shift-note', NEW_NOTE);
    await submit();
    const replay = expectUpdate();
    expect(replay.request.body).toEqual({ startsAt: '2026-11-02T15:00:00.000Z' });
    expect(replay.request.headers.get('Idempotency-Key')).toBe(firstKey);
    replay.flush({ ...UPCOMING, startsAt: '2026-11-02T15:00:00Z' });
    await settle();
    const request = expectUpdate();
    expect(request.request.body).toEqual({
      startsAt: '2026-11-02T14:00:00.000Z',
      note: NEW_NOTE,
    });
    expect(request.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
    request.flush(UPCOMING);
    await settle();
    expectList().flush({ items: [UPCOMING], nextCursor: null });
    await settle();
  });

  it('n’envoie rien si la relecture échoue après un rejeu refusé, puis calcule contre la référence précédente', async () => {
    await render();
    await openEdit();
    await type('planned-shift-startsAt', '2026-11-02T15:00');
    await submit();
    const first = expectUpdate();
    const firstKey = first.request.headers.get('Idempotency-Key');
    first.error(new ProgressEvent('error'));
    await settle();

    await type('planned-shift-note', NEW_NOTE);
    await submit();
    expectUpdate().flush(problem(409, 'PLANNED_SHIFT_CONFLICT'), {
      status: 409,
      statusText: 'Conflict',
    });
    await settle();
    expectReread().error(new ProgressEvent('error'));
    await settle();

    http.expectNone((r) => r.method === 'PATCH');
    expect(text(alert())).toContain('Le serveur ne répond pas');
    expect(document.activeElement).toBe(alert());

    // Le premier envoi est refusé, donc non appliqué : envoi direct, avec une nouvelle clé.
    await submit();
    http.expectNone((r) => r.method === 'GET' && r.url === `${URL}/${UPCOMING.id}`);
    const request = expectUpdate();
    expect(request.request.body).toEqual({
      startsAt: '2026-11-02T15:00:00.000Z',
      note: NEW_NOTE,
    });
    expect(request.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
    request.flush(UPCOMING);
    await settle();
    expectList().flush({ items: [UPCOMING], nextCursor: null });
    await settle();
  });

  it('suit le chemin « non modifiable » si le rejeu après une coupure est refusé ainsi', async () => {
    await render();
    await openEdit();
    await type('planned-shift-startsAt', '2026-11-02T15:00');
    await submit();
    expectUpdate().error(new ProgressEvent('error'));
    await settle();

    await type('planned-shift-note', NEW_NOTE);
    await submit();
    expectUpdate().flush(problem(409, 'PLANNED_SHIFT_NOT_EDITABLE'), {
      status: 409,
      statusText: 'Conflict',
    });
    await settle();
    expectReread().flush({ ...UPCOMING, status: 'CANCELLED' });
    await settle();

    http.expectNone((r) => r.method === 'PATCH');
    expect(text(alert())).toBe(
      'Ce créneau ne peut plus être annulé ni modifié : il a commencé, un service y est rattaché ou il est déjà annulé. Son statut à jour est affiché ci-dessus.',
    );
    expect(text(drawer().querySelector('[data-testid="edit-planned-shift-status-value"] dd'))).toBe(
      'Annulé',
    );
    expect(drawer().querySelector('button[type="submit"]')).toBeNull();
    expect(text(rows()[0].querySelector('.badge'))).toBe('Annulé');
  });

  it('dit « Aucune modification » si la saisie correspond déjà au créneau renvoyé par le rejeu', async () => {
    await render();
    await openEdit();
    await type('planned-shift-startsAt', '2026-11-02T15:00');
    await submit();
    expectUpdate().error(new ProgressEvent('error'));
    await settle();

    await type('planned-shift-note', NEW_NOTE);
    await submit();
    expectUpdate().flush({
      ...UPCOMING,
      startsAt: '2026-11-02T15:00:00Z',
      note: NEW_NOTE,
    });
    await settle();

    http.expectNone((r) => r.method === 'PATCH');
    expect(alert()).toBeNull();
    expect(text(drawer().querySelector('.unchanged-zone'))).toBe(
      'Aucune modification à enregistrer. Changez au moins un champ, ou fermez le volet.',
    );
  });

  it('« Fermer sans enregistrer » ferme le volet sans rien envoyer et rend le focus à « Modifier »', async () => {
    await render();
    await openEdit();
    await type('planned-shift-endsAt', '2026-11-02T22:00');
    button('Fermer sans enregistrer', drawer()).click();
    await settle();

    http.expectNone((r) => r.method === 'PATCH');
    expect(root.querySelector('dialog')).toBeNull();
    expect(document.activeElement).toBe(editAction('p-1'));
  });

  function rows(): HTMLTableRowElement[] {
    return Array.from(root.querySelectorAll('tbody tr'));
  }
});
