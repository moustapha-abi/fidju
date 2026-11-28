import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../testing/fake-realtime';
import { maintenancePlan, problem, tablet, vehicle } from '../../../testing/fleet-fixtures';
import { maintenanceDueAlert } from '../../../testing/tracking-fixtures';
import { Tablet, Vehicle } from '../../api/fleet.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { FleetAssets } from './fleet-assets';
import { expectBackHome, expectNoBackHome } from '../../../testing/back-home';

const V1 = vehicle({ id: 'v1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01', tabletId: 't1' });
const V2 = vehicle({
  id: 'v2',
  plateNumber: 'DEMO-ZG-02',
  fleetNumber: null,
  status: 'MAINTENANCE',
  odometerKm: 9870,
});
const T1 = tablet({
  id: 't1',
  imei: '000000000000011',
  vehicleId: 'v1',
  associatedAt: '2026-10-21T10:02:00Z',
});
const T2 = tablet({ id: 't2', imei: '000000000000022', appVersion: null });

describe('Véhicules et tablettes', () => {
  let fixture: ComponentFixture<FleetAssets>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function render(roles: readonly BackofficeRole[]) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [FleetAssets],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
        // « Entretiens dus » s'abonne à /topic/alerts : aucun WebSocket dans les tests.
        provideFakeRealtime(new FakeRealtimeService()),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(FleetAssets);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectVehicles(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === '/api/v1/vehicles');
  }

  function expectTablets(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === '/api/v1/tablets');
  }

  async function loadLists(vehicles: Vehicle[] = [V1, V2], tablets: Tablet[] = [T1, T2]) {
    expectVehicles().flush({ items: vehicles, nextCursor: null });
    expectTablets().flush({ items: tablets, nextCursor: null });
    await settle();
  }

  /** Sections de la page, sans « Entretiens dus » (vérifiée dans maintenance-due-alerts.spec.ts). */
  function sections() {
    return Array.from(root.querySelectorAll('section:not([data-testid="maintenance-due"])'));
  }

  function rows(section: Element) {
    return Array.from(section.querySelectorAll('tbody tr'));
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

  /** Après la réponse, le volet se ferme de nouveau avec « Annuler ». */
  async function expectDrawerUnlocked() {
    expect(drawer().querySelector('.drawer-body')?.hasAttribute('aria-busy')).toBe(false);
    expect(button('Fermer', drawer()).disabled).toBe(false);
    const cancel = button('Annuler', drawer());
    expect(cancel.disabled).toBe(false);
    cancel.click();
    await settle();
    expect(root.querySelector('dialog')).toBeNull();
  }

  afterEach(() => {
    // Sections « Entretiens dus », « Plans d'entretien », « Entretiens réalisés » et « Relevés de
    // kilométrage » : leurs requêtes sont vérifiées dans maintenance-due-alerts.spec.ts,
    // maintenance-plans.spec.ts, maintenance-records.spec.ts et odometer-readings.spec.ts.
    http.match((r) => r.url === '/api/v1/alerts');
    http.match((r) => r.url === '/api/v1/maintenance-plans');
    http.match((r) => r.url === '/api/v1/maintenance-records');
    http.match((r) => r.url.endsWith('/odometer-readings'));
    http.verify();
  });

  it('annonce le chargement, puis liste véhicules et tablettes', async () => {
    await render(['FLEET_MANAGER']);

    expect(root.textContent).toContain('Chargement des véhicules…');
    expect(root.textContent).toContain('Chargement des tablettes…');

    await loadLists();
    const [vehicles, tablets] = sections();

    expect(rows(vehicles)).toHaveLength(2);
    const first = rows(vehicles)[0].textContent ?? '';
    expect(first).toContain('DEMO-ZG-01');
    expect(first).toContain('Tricycle de démonstration');
    expect(first).toContain('Actif');
    expect(first).toContain('000000000000011');
    const second = rows(vehicles)[1].textContent ?? '';
    expect(second).toContain('sans numéro');
    expect(second).toContain('En entretien');
    expect(second).toContain('Aucune');
    expect(second.replace(/\s/g, ' ')).toContain('9 870 km');

    expect(rows(tablets)).toHaveLength(2);
    const associated = rows(tablets)[0].textContent ?? '';
    expect(associated).toContain('+221 70 000 00 01');
    expect(associated).toContain('DEMO-ZG-01');
    expect(associated).toContain('depuis le 21/10/2026 · 10:02');
    expect(associated).toContain('21/10/2026 · 09:12');
    expect(rows(tablets)[1].textContent).toContain('Inconnue');
  });

  it('n’affiche aucune clé de traduction brute', async () => {
    await render(['ADMIN']);
    await loadLists();

    expect(root.textContent).not.toMatch(
      /\b(fleet|maintenance|odometer|errors|form|common|nav)\.[a-zA-Z]/,
    );
  });

  it('affiche les listes vides', async () => {
    await render(['ADMIN']);
    await loadLists([], []);

    expect(root.textContent).toContain("Aucun véhicule enregistré pour l'instant.");
    expect(root.textContent).toContain("Aucune tablette enregistrée pour l'instant.");
    expect(root.querySelector('table')).toBeNull();
  });

  it('signale une erreur réseau et recharge à la demande', async () => {
    await render(['FLEET_MANAGER']);
    expectVehicles().error(new ProgressEvent('error'), { status: 0, statusText: '' });
    expectTablets().flush({ items: [], nextCursor: null });
    await settle();

    const error = root.querySelector('.state-error') as HTMLElement;
    expect(error.getAttribute('role')).toBe('alert');
    expect(error.textContent).toContain('Le serveur ne répond pas');

    button('Réessayer', error).click();
    await settle();
    expectVehicles().flush({ items: [V1], nextCursor: null });
    await settle();
    expect(rows(sections()[0])).toHaveLength(1);
  });

  it('signale un refus 403 de l’API sans proposer de réessayer', async () => {
    await render(['SUPPORT']);
    expectVehicles().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
    expectTablets().flush({ items: [], nextCursor: null });
    await settle();

    const error = root.querySelector('.state-error') as HTMLElement;
    expect(error.textContent).toContain("n'a pas le droit");
    expect(error.querySelector('button')).toBeNull();
    expectBackHome(root);
  });

  it('propose de se reconnecter sur un 401', async () => {
    await render(['ADMIN']);
    expectVehicles().flush(problem(401, 'UNAUTHENTICATED'), {
      status: 401,
      statusText: 'Unauthorized',
    });
    expectTablets().flush({ items: [], nextCursor: null });
    await settle();

    button('Se reconnecter').click();
    expect(auth.login).toHaveBeenCalledOnce();
    expectNoBackHome(root);
  });

  it('montre les véhicules à l’opérateur, sans tablettes ni écriture', async () => {
    await render(['OPERATOR']);
    expectVehicles().flush({ items: [V1, V2], nextCursor: null });
    http.expectNone((r) => r.url === '/api/v1/tablets');
    http.expectNone((r) => r.url === '/api/v1/maintenance-plans');
    await settle();

    expect(root.textContent).toContain('Lecture seule');
    expect(root.textContent).toContain('La liste des tablettes est réservée');
    expect(root.textContent).toContain("Les plans d'entretien sont réservés");
    expect(rows(sections()[0])[0].textContent).toContain('Associée');
    expect(root.querySelectorAll('button')).toHaveLength(0);
  });

  it('montre les deux listes au support, sans écriture', async () => {
    await render(['SUPPORT']);
    await loadLists();
    http.expectNone((r) => r.url === '/api/v1/maintenance-plans');

    expect(root.textContent).toContain('Lecture seule');
    expect(root.textContent).toContain("Les plans d'entretien sont réservés");
    expect(rows(sections()[1])).toHaveLength(2);
    expect(root.querySelectorAll('button')).toHaveLength(0);
  });

  describe('Association sans véhicule libre', () => {
    beforeEach(async () => {
      await render(['FLEET_MANAGER']);
      await loadLists([V1], [T1, T2]);
    });

    it('relie le bouton « Associer » désactivé au message qui dit pourquoi (charte §5)', async () => {
      button('Associer la tablette 000000000000022 à un véhicule').click();
      await settle();
      const submitButton = drawer().querySelector<HTMLButtonElement>('button[type="submit"]');

      expect(submitButton?.disabled).toBe(true);
      expect(submitButton?.getAttribute('aria-describedby')).toBe('association-help');
      expect(drawer().querySelector('#association-help')?.textContent?.trim()).toBeTruthy();
    });
  });

  describe('Gestionnaire de flotte', () => {
    beforeEach(async () => {
      await render(['FLEET_MANAGER']);
      await loadLists();
    });

    it('refuse un véhicule incomplet sans appeler l’API', async () => {
      button('Ajouter un véhicule').click();
      await settle();
      type('#vehicle-seats', '');
      await submit();

      const errors = Array.from(drawer().querySelectorAll('.field-error')).map((item) =>
        item.textContent?.trim(),
      );
      expect(errors).toEqual([
        'Ce champ est obligatoire.',
        'Ce champ est obligatoire.',
        'Ce champ est obligatoire.',
      ]);
      expect(drawer().querySelector('#vehicle-plate')?.getAttribute('aria-invalid')).toBe('true');
    });

    it('enregistre un véhicule, puis recharge la liste et l’annonce', async () => {
      button('Ajouter un véhicule').click();
      await settle();
      type('#vehicle-plate', ' DEMO-ZG-04 ');
      type('#vehicle-fleet-number', '04');
      type('#vehicle-model', 'Tricycle');
      type('#vehicle-seats', '3');
      type('#vehicle-odometer', '120');
      await submit();

      const request = http.expectOne({ method: 'POST', url: '/api/v1/vehicles' });
      expect(request.request.body).toEqual({
        plateNumber: 'DEMO-ZG-04',
        fleetNumber: '04',
        model: 'Tricycle',
        seatCapacity: 3,
        odometerKm: 120,
        status: 'ACTIVE',
      });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
      request.flush(vehicle({ id: 'v4', plateNumber: 'DEMO-ZG-04' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(root.querySelector('.notice-zone')?.textContent).toContain(
        'Véhicule DEMO-ZG-04 enregistré.',
      );
      // Seule la liste des véhicules change.
      expectVehicles().flush({ items: [V1, V2], nextCursor: null });
    });

    it('affiche sous le champ le refus d’une immatriculation déjà enregistrée', async () => {
      button('Ajouter un véhicule').click();
      await settle();
      type('#vehicle-plate', 'DEMO-ZG-01');
      type('#vehicle-model', 'Tricycle');
      await submit();
      const first = http.expectOne({ method: 'POST', url: '/api/v1/vehicles' });
      first.flush(problem(409, 'VEHICLE_PLATE_ALREADY_EXISTS'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      expect(drawer().querySelector('#vehicle-plate-error')?.textContent?.trim()).toBe(
        'Cette immatriculation est déjà enregistrée.',
      );

      // Refus mémorisé par le serveur : un renvoi part avec une nouvelle clé.
      await submit();
      const second = http.expectOne({ method: 'POST', url: '/api/v1/vehicles' });
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(
        first.request.headers.get('Idempotency-Key'),
      );
      second.flush(problem(409, 'VEHICLE_PLATE_ALREADY_EXISTS'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();
    });

    it('renvoie avec la même clé après une coupure du réseau', async () => {
      button('Ajouter un véhicule').click();
      await settle();
      type('#vehicle-plate', 'DEMO-ZG-05');
      type('#vehicle-model', 'Tricycle');
      await submit();
      const first = http.expectOne({ method: 'POST', url: '/api/v1/vehicles' });
      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();
      expect(drawer().querySelector('[data-fj-error-alert]')?.textContent).toContain(
        'Le serveur ne répond pas',
      );

      await submit();
      const second = http.expectOne({ method: 'POST', url: '/api/v1/vehicles' });
      expect(second.request.headers.get('Idempotency-Key')).toBe(
        first.request.headers.get('Idempotency-Key'),
      );
      second.flush(vehicle({ plateNumber: 'DEMO-ZG-05' }), { status: 201, statusText: 'Created' });
      await settle();
      expectVehicles().flush({ items: [V1, V2], nextCursor: null });
    });

    it('n’envoie que les champs modifiés, numéro vidé à null', async () => {
      button('Modifier le véhicule DEMO-ZG-01').click();
      await settle();
      expect(drawer().querySelector('#vehicle-odometer')).toBeNull();
      type('#vehicle-fleet-number', '');
      type('#vehicle-status', 'MAINTENANCE');
      await submit();

      const request = http.expectOne({ method: 'PATCH', url: '/api/v1/vehicles/v1' });
      expect(request.request.body).toEqual({ fleetNumber: null, status: 'MAINTENANCE' });
      request.flush(problem(409, 'VEHICLE_IN_SHIFT', { traceId: 'trace-42' }), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      const alert = drawer().querySelector('[data-fj-error-alert]')?.textContent ?? '';
      expect(alert).toContain('Ce véhicule est en service');
      expect(alert).toContain('Référence pour le support\u00a0: trace-42');
    });

    it('ne fait aucune requête sans modification', async () => {
      button('Modifier le véhicule DEMO-ZG-02').click();
      await settle();
      await submit();

      expect(drawer().textContent).toContain('Aucune modification à enregistrer.');
    });

    it('enregistre une tablette et contrôle l’IMEI', async () => {
      button('Ajouter une tablette').click();
      await settle();
      type('#tablet-imei', '12345');
      type('#tablet-model', 'Tablette');
      type('#tablet-sim', '+221 70 000 00 09');
      await submit();
      expect(drawer().querySelector('#tablet-imei-error')?.textContent?.trim()).toBe(
        "L'IMEI compte exactement 15 chiffres.",
      );

      type('#tablet-imei', '000000000000099');
      await submit();
      const request = http.expectOne({ method: 'POST', url: '/api/v1/tablets' });
      expect(request.request.body).toEqual({
        imei: '000000000000099',
        model: 'Tablette',
        simNumber: '+221 70 000 00 09',
      });
      request.flush(tablet({ id: 't9', imei: '000000000000099' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();
      expect(root.querySelector('.notice-zone')?.textContent).toContain(
        'Tablette 000000000000099 enregistrée.',
      );
      expectTablets().flush({ items: [T1, T2], nextCursor: null });
    });

    it('modifie une tablette sans toucher à l’IMEI', async () => {
      button('Modifier la tablette 000000000000011').click();
      await settle();
      expect(drawer().querySelector('#tablet-imei')).toBeNull();
      expect(drawer().textContent).toContain('IMEI 000000000000011');
      type('#tablet-sim', '+221 70 000 00 77');
      await submit();

      const request = http.expectOne({ method: 'PATCH', url: '/api/v1/tablets/t1' });
      expect(request.request.body).toEqual({ simNumber: '+221 70 000 00 77' });
      request.flush(T1);
      await settle();
      expectTablets().flush({ items: [T1, T2], nextCursor: null });
    });

    it('associe une tablette libre à un véhicule sans tablette', async () => {
      button('Associer la tablette 000000000000022 à un véhicule').click();
      await settle();
      const options = Array.from(drawer().querySelectorAll('option'));
      expect(options.find((option) => option.value === 'v1')?.disabled).toBe(true);
      expect(options.find((option) => option.value === 'v2')?.disabled).toBe(false);
      expect(
        drawer().querySelector('button[type="submit"]')?.hasAttribute('aria-describedby'),
      ).toBe(false);

      type('#association-vehicle', 'v2');
      await submit();
      const request = http.expectOne({ method: 'PUT', url: '/api/v1/tablets/t2/vehicle' });
      expect(request.request.body).toEqual({ vehicleId: 'v2' });
      expect(request.request.headers.has('Idempotency-Key')).toBe(true);
      request.flush({ ...T2, vehicleId: 'v2', associatedAt: '2026-10-30T09:00:00Z' });
      await settle();

      expect(root.querySelector('.notice-zone')?.textContent).toContain(
        'Tablette 000000000000022 associée au véhicule DEMO-ZG-02.',
      );
      expectVehicles().flush({ items: [V1, V2], nextCursor: null });
      expectTablets().flush({ items: [T1, T2], nextCursor: null });
    });

    it('affiche le message du contrat quand la tablette est déjà associée, puis recharge', async () => {
      button('Associer la tablette 000000000000022 à un véhicule').click();
      await settle();
      type('#association-vehicle', 'v2');
      await submit();
      http
        .expectOne({ method: 'PUT', url: '/api/v1/tablets/t2/vehicle' })
        .flush(problem(409, 'TABLET_ALREADY_ASSOCIATED'), { status: 409, statusText: 'Conflict' });
      await settle();

      expect(drawer().querySelector('[data-fj-error-alert]')?.textContent?.trim()).toBe(
        "Cette tablette est déjà associée à un autre véhicule\u00a0: dissociez-la d'abord.",
      );
      expectVehicles().flush({ items: [V1, V2], nextCursor: null });
      expectTablets().flush({ items: [T1, { ...T2, vehicleId: 'v1' }], nextCursor: null });
      await settle();
      expect(drawer().querySelector('h2')?.textContent).toContain('Dissocier la tablette');
    });

    it('demande de choisir un véhicule', async () => {
      button('Associer la tablette 000000000000022 à un véhicule').click();
      await settle();
      await submit();

      expect(drawer().querySelector('#association-error')?.textContent?.trim()).toBe(
        'Choisissez un véhicule.',
      );
    });

    it('dissocie une tablette après confirmation', async () => {
      button('Dissocier la tablette 000000000000011 de son véhicule').click();
      await settle();
      expect(drawer().textContent).toContain(
        'Dissocier la tablette 000000000000011 du véhicule DEMO-ZG-01\u00a0?',
      );

      button('Dissocier', drawer()).click();
      await settle();
      const request = http.expectOne({ method: 'DELETE', url: '/api/v1/tablets/t1/vehicle' });
      request.flush({ ...T1, vehicleId: null, associatedAt: null });
      await settle();

      expect(root.querySelector('.notice-zone')?.textContent).toContain(
        'Tablette 000000000000011 dissociée de son véhicule.',
      );
      expectVehicles().flush({ items: [V1, V2], nextCursor: null });
      expectTablets().flush({ items: [T1, T2], nextCursor: null });
    });

    describe('Volets pendant l’enregistrement', () => {
      function announced(): string {
        return drawer().querySelector('[data-fj-drawer-status]')?.textContent?.trim() ?? '';
      }

      /** « Enregistrer » activé au clavier : le focus est sur le bouton quand la requête part. */
      async function saveFromButton(label = 'Enregistrer') {
        const save = button(label, drawer());
        save.focus();
        save.click();
        await settle();
      }

      it('annonce l’enregistrement, puis place le focus sur le message, seule annonce de l’échec', async () => {
        button('Ajouter un véhicule').click();
        await settle();
        type('#vehicle-plate', 'DEMO-ZG-08');
        type('#vehicle-model', 'Tricycle');
        await saveFromButton();
        const request = http.expectOne({ method: 'POST', url: '/api/v1/vehicles' });

        expect(announced()).toBe('Enregistrement en cours…');
        const busyButton = button('Enregistrement en cours…', drawer());
        // Même libellé sur le bouton et dans l'annonce (anomalie #128).
        expect(busyButton.textContent?.trim()).toBe(announced());
        expect(document.activeElement).toBe(busyButton);
        // Un second clic pendant la requête n'envoie rien.
        busyButton.click();
        await settle();
        http.expectNone({ method: 'POST', url: '/api/v1/vehicles' });

        request.error(new ProgressEvent('error'), { status: 0, statusText: '' });
        await settle();

        const alert = drawer().querySelector('[data-fj-error-alert]');
        expect(alert?.getAttribute('tabindex')).toBe('-1');
        expect(document.activeElement).toBe(alert);
        // Une seule annonce de l'échec : le message qui prend le focus (anomalie #128).
        expect(announced()).toBe('');
      });

      it('place le focus sur l’immatriculation refusée par le serveur', async () => {
        button('Ajouter un véhicule').click();
        await settle();
        type('#vehicle-plate', 'DEMO-ZG-01');
        type('#vehicle-model', 'Tricycle');
        await saveFromButton();
        http
          .expectOne({ method: 'POST', url: '/api/v1/vehicles' })
          .flush(problem(409, 'VEHICLE_PLATE_ALREADY_EXISTS'), {
            status: 409,
            statusText: 'Conflict',
          });
        await settle();

        expect(document.activeElement).toBe(drawer().querySelector('#vehicle-plate'));
        // Le champ refusé, qui prend le focus, porte seul l'annonce du refus.
        expect(announced()).toBe('');
      });

      it('après un succès, ferme le volet et rend le focus au bouton qui l’a ouvert', async () => {
        const opener = button('Modifier le véhicule DEMO-ZG-02');
        opener.focus();
        opener.click();
        await settle();
        type('#vehicle-model', 'Tricycle révisé');
        await saveFromButton();
        http
          .expectOne({ method: 'PATCH', url: '/api/v1/vehicles/v2' })
          .flush({ ...V2, model: 'Tricycle révisé' });
        await settle();

        expect(root.querySelector('dialog')).toBeNull();
        expect(document.activeElement).toBe(button('Modifier le véhicule DEMO-ZG-02'));
        expect(root.querySelector('.notice-zone')?.textContent).toContain(
          'Véhicule DEMO-ZG-02 modifié.',
        );
        expectVehicles().flush({
          items: [V1, { ...V2, model: 'Tricycle révisé' }],
          nextCursor: null,
        });
      });

      it('après un échec de dissociation, place le focus sur le message', async () => {
        button('Dissocier la tablette 000000000000011 de son véhicule').click();
        await settle();
        await saveFromButton('Dissocier');
        expect(announced()).toBe('Enregistrement en cours…');
        expect(document.activeElement).toBe(button('Enregistrement en cours…', drawer()));
        http
          .expectOne({ method: 'DELETE', url: '/api/v1/tablets/t1/vehicle' })
          .error(new ProgressEvent('error'), { status: 0, statusText: '' });
        await settle();
        expect(document.activeElement).toBe(drawer().querySelector('[data-fj-error-alert]'));
        expect(announced()).toBe('');
      });

      it('garde le volet véhicule ouvert pendant la création, puis recharge la liste', async () => {
        button('Ajouter un véhicule').click();
        await settle();
        type('#vehicle-plate', 'DEMO-ZG-06');
        type('#vehicle-model', 'Tricycle');
        await submit();
        const request = http.expectOne({ method: 'POST', url: '/api/v1/vehicles' });

        await expectDrawerLocked();
        // Bouton inactif sans `disabled` : il garde le focus (anomalie #125).
        const busyButton = button('Enregistrement en cours…', drawer());
        expect(busyButton.getAttribute('aria-disabled')).toBe('true');
        expect(busyButton.disabled).toBe(false);
        http.expectNone((r) => r.method === 'GET' && r.url === '/api/v1/vehicles');

        request.flush(vehicle({ id: 'v6', plateNumber: 'DEMO-ZG-06' }), {
          status: 201,
          statusText: 'Created',
        });
        await settle();

        expect(root.querySelector('dialog')).toBeNull();
        expect(root.querySelector('.notice-zone')?.textContent).toContain(
          'Véhicule DEMO-ZG-06 enregistré.',
        );
        expectVehicles().flush({ items: [V1, V2, vehicle({ id: 'v6' })], nextCursor: null });
        await settle();
        expect(rows(sections()[0])).toHaveLength(3);
      });

      it('garde le volet véhicule ouvert pendant la modification, puis recharge la liste', async () => {
        button('Modifier le véhicule DEMO-ZG-02').click();
        await settle();
        type('#vehicle-model', 'Tricycle modifié');
        await submit();
        const request = http.expectOne({ method: 'PATCH', url: '/api/v1/vehicles/v2' });

        await expectDrawerLocked();

        request.flush({ ...V2, model: 'Tricycle modifié' });
        await settle();
        expect(root.querySelector('dialog')).toBeNull();
        expectVehicles().flush({
          items: [V1, { ...V2, model: 'Tricycle modifié' }],
          nextCursor: null,
        });
        await settle();
        expect(rows(sections()[0])[1].textContent).toContain('Tricycle modifié');
      });

      it('rend le volet véhicule fermable après une coupure, clé gardée pour le renvoi', async () => {
        button('Ajouter un véhicule').click();
        await settle();
        type('#vehicle-plate', 'DEMO-ZG-07');
        type('#vehicle-model', 'Tricycle');
        await submit();
        const first = http.expectOne({ method: 'POST', url: '/api/v1/vehicles' });
        await expectDrawerLocked();
        first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
        await settle();

        // Le renvoi de la même saisie reprend la clé de la requête interrompue.
        await submit();
        const second = http.expectOne({ method: 'POST', url: '/api/v1/vehicles' });
        expect(second.request.headers.get('Idempotency-Key')).toBe(
          first.request.headers.get('Idempotency-Key'),
        );
        await expectDrawerLocked();
        second.error(new ProgressEvent('error'), { status: 0, statusText: '' });
        await settle();

        await expectDrawerUnlocked();
      });

      it('garde le volet tablette ouvert pendant l’enregistrement, puis recharge la liste', async () => {
        button('Ajouter une tablette').click();
        await settle();
        type('#tablet-imei', '000000000000033');
        type('#tablet-model', 'Tablette');
        type('#tablet-sim', '+221 70 000 00 03');
        await submit();
        const request = http.expectOne({ method: 'POST', url: '/api/v1/tablets' });

        await expectDrawerLocked();
        http.expectNone((r) => r.method === 'GET' && r.url === '/api/v1/tablets');

        request.flush(tablet({ id: 't3', imei: '000000000000033' }), {
          status: 201,
          statusText: 'Created',
        });
        await settle();

        expect(root.querySelector('dialog')).toBeNull();
        expectTablets().flush({
          items: [T1, T2, tablet({ id: 't3', imei: '000000000000033' })],
          nextCursor: null,
        });
        await settle();
        expect(rows(sections()[1])).toHaveLength(3);
      });

      it('garde le volet tablette ouvert pendant la modification, fermable après un refus', async () => {
        button('Modifier la tablette 000000000000011').click();
        await settle();
        type('#tablet-sim', '+221 70 000 00 88');
        await submit();
        const request = http.expectOne({ method: 'PATCH', url: '/api/v1/tablets/t1' });

        await expectDrawerLocked();

        request.flush(problem(409, 'CONFLICT'), { status: 409, statusText: 'Conflict' });
        await settle();
        await expectDrawerUnlocked();
      });

      it('garde le volet d’association ouvert pendant l’association, puis recharge les listes', async () => {
        button('Associer la tablette 000000000000022 à un véhicule').click();
        await settle();
        type('#association-vehicle', 'v2');
        await submit();
        const request = http.expectOne({ method: 'PUT', url: '/api/v1/tablets/t2/vehicle' });

        await expectDrawerLocked();

        request.flush({ ...T2, vehicleId: 'v2', associatedAt: '2026-10-30T09:00:00Z' });
        await settle();
        expect(root.querySelector('dialog')).toBeNull();
        expectVehicles().flush({ items: [V1, { ...V2, tabletId: 't2' }], nextCursor: null });
        expectTablets().flush({ items: [T1, { ...T2, vehicleId: 'v2' }], nextCursor: null });
        await settle();
        expect(rows(sections()[1])[1].textContent).toContain('DEMO-ZG-02');
      });

      it('garde le volet de dissociation ouvert pendant la requête, fermable après une erreur', async () => {
        button('Dissocier la tablette 000000000000011 de son véhicule').click();
        await settle();
        button('Dissocier', drawer()).click();
        await settle();
        const request = http.expectOne({ method: 'DELETE', url: '/api/v1/tablets/t1/vehicle' });

        await expectDrawerLocked();

        request.error(new ProgressEvent('error'), { status: 0, statusText: '' });
        await settle();
        await expectDrawerUnlocked();
      });
    });

    it('ferme le volet sans rien envoyer', async () => {
      button('Ajouter un véhicule').click();
      await settle();
      button('Annuler', drawer()).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();

      button('Ajouter une tablette').click();
      await settle();
      drawer().dispatchEvent(new Event('cancel', { cancelable: true }));
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
    });
  });

  describe('Entretiens réalisés', () => {
    it('relit véhicules, plans et relevés après un entretien, puis ouvre la modification du véhicule', async () => {
      await render(['FLEET_MANAGER']);
      await loadLists();
      http
        .expectOne((r) => r.url === '/api/v1/maintenance-records')
        .flush({ items: [], nextCursor: null });
      for (const request of http.match((r) => r.url === '/api/v1/maintenance-plans')) {
        request.flush({ items: [], nextCursor: null });
      }
      await settle();

      const section = sections().find((item) =>
        item.textContent?.includes('Entretiens réalisés'),
      ) as HTMLElement;
      button('Enregistrer un entretien', section).click();
      await settle();
      type('#record-vehicle', 'v2');
      await settle();
      http
        .expectOne((r) => r.url === '/api/v1/maintenance-plans' && r.params.has('vehicleId'))
        .flush({ items: [], nextCursor: null });
      type('#record-performed-at', '2026-10-31T11:00');
      type('#record-odometer', '9900');
      (drawer().querySelector('#record-description') as HTMLTextAreaElement).value =
        'Freins (démo)';
      drawer().querySelector('#record-description')?.dispatchEvent(new Event('input'));
      await submit();
      http.expectOne({ method: 'POST', url: '/api/v1/maintenance-records' }).flush(
        {
          id: 'r1',
          vehicleId: 'v2',
          maintenancePlanId: null,
          performedAt: '2026-10-31T11:00:00Z',
          odometerKm: 9900,
          description: 'Freins (démo)',
          recordedBy: { userId: 'u1', role: 'FLEET_MANAGER', displayName: 'Gestionnaire Démo' },
          createdAt: '2026-10-31T11:05:00Z',
        },
        { status: 201, statusText: 'Created' },
      );
      await settle();

      // Kilométrage du véhicule et échéances des plans relus.
      expectVehicles().flush({
        items: [V1, { ...V2, odometerKm: 9900 }],
        nextCursor: null,
      });
      const plans = http.match((r) => r.url === '/api/v1/maintenance-plans');
      expect(plans.length).toBeGreaterThanOrEqual(2);
      // Relevés du véhicule affiché relus : l'entretien y ajoute un relevé d'origine « entretien ».
      const readings = http.match(
        (r) => r.method === 'GET' && r.url === '/api/v1/vehicles/v1/odometer-readings',
      );
      // La première lecture, encore en attente, est abandonnée au profit de la relecture.
      expect(readings.filter((request) => !request.cancelled)).toHaveLength(1);
      expect(readings.filter((request) => request.cancelled)).toHaveLength(1);
      await settle();

      button('Modifier le véhicule', section).click();
      await settle();
      expect(drawer().querySelector('.drawer-title')?.textContent).toContain(
        'Modifier le véhicule',
      );
      expect(drawer().querySelector('.drawer-subtitle')?.textContent).toContain('DEMO-ZG-02');
    });
  });

  describe('Révocation d’une tablette (L1-TRK-01, ADR 0041)', () => {
    const REVOKED_AT = '2026-11-05T14:30:00Z';
    /** T1 révoquée, encore associée au véhicule v1. */
    const T1_REVOKED = { ...T1, revokedAt: REVOKED_AT };
    /** T2 révoquée, sans véhicule. */
    const T2_REVOKED = { ...T2, revokedAt: REVOKED_AT };

    function announced(): string {
      return drawer().querySelector('[data-fj-drawer-status]')?.textContent?.trim() ?? '';
    }

    function revokeButtons(): HTMLButtonElement[] {
      return Array.from(root.querySelectorAll<HTMLButtonElement>('button[data-revoke-tablet]'));
    }

    function tabletRow(imei: string): HTMLElement {
      const row = rows(sections()[1]).find((item) => item.textContent?.includes(imei));
      if (!row) {
        throw new Error(`Ligne introuvable : ${imei}`);
      }
      return row as HTMLElement;
    }

    async function openRevocation(imei = '000000000000022') {
      const opener = button(`Révoquer la tablette ${imei}`);
      opener.focus();
      opener.click();
      await settle();
    }

    /** « Révoquer définitivement » activé au clavier : le focus est sur le bouton à l'envoi. */
    async function confirmRevocation() {
      const confirm = button('Révoquer définitivement', drawer());
      confirm.focus();
      confirm.click();
      await settle();
    }

    function expectRevoke(id = 't2'): TestRequest {
      return http.expectOne({ method: 'POST', url: `/api/v1/tablets/${id}/revoke` });
    }

    for (const role of ['FLEET_MANAGER', 'ADMIN'] as const) {
      it(`propose « Révoquer » sur chaque tablette non révoquée (${role})`, async () => {
        await render([role]);
        await loadLists();

        expect(revokeButtons().map((item) => item.dataset['revokeTablet'])).toEqual(['t1', 't2']);
        const revoke = button('Révoquer la tablette 000000000000022');
        expect(revoke.textContent?.trim()).toBe('Révoquer');
        expect(revoke.classList).toContain('btn-small');
      });
    }

    for (const role of ['SUPPORT', 'OPERATOR'] as const) {
      it(`ne propose pas « Révoquer » (${role})`, async () => {
        await render([role]);
        if (role === 'SUPPORT') {
          await loadLists([V1, V2], [T1_REVOKED, T2]);
          // Le support voit la révocation, sans aucune action.
          expect(tabletRow('000000000000011').textContent).toContain('Révoquée');
        } else {
          expectVehicles().flush({ items: [V1, V2], nextCursor: null });
          await settle();
        }

        expect(revokeButtons()).toHaveLength(0);
        expect(root.textContent).not.toContain('Révoquer');
      });
    }

    it('affiche une tablette révoquée : badge sur une ligne, heure de Dakar, ni « Révoquer » ni « Associer »', async () => {
      await render(['FLEET_MANAGER']);
      await loadLists([V1, V2], [T1_REVOKED, T2_REVOKED]);

      for (const imei of ['000000000000011', '000000000000022']) {
        const row = tabletRow(imei);
        const badge = row.querySelector('.revoked-badge');
        expect(badge?.textContent?.trim()).toBe('Révoquée');
        expect(badge?.classList).toContain('badge');
        expect(row.textContent).toContain('le 05/11/2026 · 14:30');
        expect(row.querySelector('button[data-revoke-tablet]')).toBeNull();
        expect(
          Array.from(row.querySelectorAll('button')).some((item) =>
            item.getAttribute('aria-label')?.startsWith('Associer'),
          ),
        ).toBe(false);
      }
      // La dissociation reste possible (ADR 0041, point 4), et la modification de la fiche aussi.
      button('Dissocier la tablette 000000000000011 de son véhicule');
      button('Modifier la tablette 000000000000022');
      expect(revokeButtons()).toHaveLength(0);
      // Le véhicule qui porte encore la tablette révoquée le montre aussi.
      const vehicleBadge = rows(sections()[0])[0].querySelector('.revocation .revoked-badge');
      expect(vehicleBadge?.textContent?.trim()).toBe('Révoquée');
    });

    it('affiche l’heure de révocation dans le fuseau Africa/Dakar, quel que soit le format reçu', async () => {
      await render(['ADMIN']);
      await loadLists([V1, V2], [T1, { ...T2, revokedAt: '2026-11-05T23:59:00-01:00' }]);

      // 23:59 à UTC−1 : 00:59 le lendemain à Dakar (UTC+0).
      expect(tabletRow('000000000000022').textContent).toContain('le 06/11/2026 · 00:59');
      // Badge et heure sous l'IMEI, dans l'en-tête de ligne ; rien pour une tablette non révoquée.
      expect(tabletRow('000000000000022').querySelector('th .revoked-badge')).not.toBeNull();
      expect(tabletRow('000000000000011').querySelector('.revoked-badge')).toBeNull();
      expect(tabletRow('000000000000011').textContent).not.toContain('Révoquée');
    });

    describe('Confirmation', () => {
      beforeEach(async () => {
        await render(['FLEET_MANAGER']);
        await loadLists();
      });

      it('demande une confirmation explicite avant tout appel', async () => {
        await openRevocation();

        expect(drawer().querySelector('.drawer-title')?.textContent?.trim()).toBe(
          'Révoquer la tablette',
        );
        expect(drawer().querySelector('.drawer-subtitle')?.textContent?.trim()).toBe(
          'IMEI 000000000000022',
        );
        const recap = drawer().querySelector('[data-testid="tablet-revocation-recap"]');
        expect(recap?.textContent).toContain('000000000000022');
        expect(recap?.textContent).toContain('Tablette de démonstration');
        expect(recap?.textContent).toContain('Aucun');
        const effect = drawer().querySelector('#tablet-revocation-effect');
        expect(effect?.textContent?.trim()).toBe(
          'La révocation est définitive : le serveur FIDJU refuse aussitôt toutes les connexions de cette tablette, et elle ne pourra plus être associée à un véhicule.',
        );
        // Le bouton de confirmation est décrit par cet effet.
        expect(button('Révoquer définitivement', drawer()).getAttribute('aria-describedby')).toBe(
          'tablet-revocation-effect',
        );
        http.expectNone((r) => r.url.endsWith('/revoke'));
      });

      it('rappelle la dissociation pour une tablette encore associée', async () => {
        await openRevocation('000000000000011');

        expect(
          drawer().querySelector('[data-testid="tablet-revocation-recap"]')?.textContent,
        ).toContain('DEMO-ZG-01');
        expect(drawer().textContent).toContain(
          'La tablette reste associée au véhicule DEMO-ZG-01 : dissociez-la ensuite.',
        );
        expect(drawer().textContent).toContain(
          "prévenez dès maintenant le technicien d'ABI pour qu'il désactive son accès, l'efface à distance et enrôle la tablette de rechange.",
        );
      });

      it('rappelle l’effacement à distance pour une tablette sans véhicule', async () => {
        await openRevocation();

        expect(drawer().textContent).toContain(
          "L'appareil et ses données restent accessibles à qui le détient jusqu'à son effacement : prévenez dès maintenant le technicien d'ABI pour qu'il désactive son accès et l'efface à distance.",
        );
        expect(drawer().textContent).not.toContain('dissociez-la');
      });

      it('« Ne pas révoquer » ferme le volet sans appel et rend le focus au bouton', async () => {
        await openRevocation();
        button('Ne pas révoquer', drawer()).click();
        await settle();

        expect(root.querySelector('dialog')).toBeNull();
        http.expectNone((r) => r.url.endsWith('/revoke'));
        expect(document.activeElement).toBe(button('Révoquer la tablette 000000000000022'));
      });

      it('révoque après confirmation : clé d’idempotence, volet verrouillé, ligne mise à jour et annonce', async () => {
        await openRevocation();
        await confirmRevocation();

        const request = expectRevoke();
        expect(request.request.body).toBeNull();
        expect(request.request.headers.get('Idempotency-Key')).toBeTruthy();
        // Enregistrement annoncé une fois, bouton occupé qui garde le focus, volet verrouillé.
        expect(announced()).toBe('Enregistrement en cours…');
        const busyButton = button('Enregistrement en cours…', drawer());
        expect(busyButton.getAttribute('aria-disabled')).toBe('true');
        expect(document.activeElement).toBe(busyButton);
        expect(button('Fermer', drawer()).disabled).toBe(true);
        expect(button('Ne pas révoquer', drawer()).disabled).toBe(true);
        busyButton.click();
        await settle();
        http.expectNone((r) => r.url.endsWith('/revoke'));

        request.flush(T2_REVOKED);
        await settle();

        expect(root.querySelector('dialog')).toBeNull();
        expect(root.querySelector('.notice-zone')?.textContent).toContain(
          "Tablette 000000000000022 révoquée : le serveur refuse ses connexions dès maintenant. Demandez son effacement à distance au technicien d'ABI.",
        );
        // Ligne mise à jour aussitôt d'après la fiche renvoyée.
        const row = tabletRow('000000000000022');
        expect(row.querySelector('.revoked-badge')?.textContent?.trim()).toBe('Révoquée');
        expect(row.textContent).toContain('le 05/11/2026 · 14:30');
        expect(row.querySelector('button[data-revoke-tablet]')).toBeNull();
        // Le bouton qui a ouvert le volet a disparu : le focus va à « Modifier » sur la ligne.
        expect(document.activeElement).toBe(button('Modifier la tablette 000000000000022'));

        expectTablets().flush({ items: [T1, T2_REVOKED], nextCursor: null });
        await settle();
        expect(document.activeElement).toBe(button('Modifier la tablette 000000000000022'));
        expect(revokeButtons().map((item) => item.dataset['revokeTablet'])).toEqual(['t1']);
      });

      it('signale un refus 403 une seule fois, sans nouvel essai', async () => {
        await openRevocation();
        await confirmRevocation();
        expectRevoke().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
        await settle();

        const alert = drawer().querySelector<HTMLElement>('[data-fj-error-alert]');
        expect(alert?.textContent?.trim()).toBe(
          "Votre compte n'a pas le droit de révoquer une tablette : seuls le gestionnaire de flotte et l'administrateur le peuvent.",
        );
        // Une seule annonce : le message qui prend le focus ; la zone d'annonce est vidée.
        expect(alert?.getAttribute('role')).toBe('group');
        expect(document.activeElement).toBe(alert);
        expect(announced()).toBe('');
        expect(drawer().querySelectorAll('[data-fj-error-alert]')).toHaveLength(1);
        expect(() => button('Révoquer définitivement', drawer())).toThrow();
        expect(drawer().querySelector('#tablet-revocation-effect')).toBeNull();

        button('Fermer', drawer().querySelector('form') as HTMLElement).click();
        await settle();
        expect(root.querySelector('dialog')).toBeNull();
        http.expectNone((r) => r.url === '/api/v1/tablets');
      });

      it('signale une tablette disparue (404) et relit la liste', async () => {
        await openRevocation();
        await confirmRevocation();
        expectRevoke().flush(problem(404, 'RESOURCE_NOT_FOUND'), {
          status: 404,
          statusText: 'Not Found',
        });
        await settle();

        expect(drawer().querySelector('[data-fj-error-alert]')?.textContent?.trim()).toBe(
          "Cette tablette n'existe plus dans la flotte : la liste des tablettes est relue.",
        );
        expect(() => button('Révoquer définitivement', drawer())).toThrow();
        expectTablets().flush({ items: [T1], nextCursor: null });
        await settle();
        // Le volet reste ouvert sur le message, même si la tablette a quitté la liste.
        expect(drawer().open).toBe(true);
        expect(announced()).toBe('');

        button('Fermer', drawer().querySelector('form') as HTMLElement).click();
        await settle();
        expect(root.querySelector('dialog')).toBeNull();
        // Le bouton d'ouverture a disparu avec la ligne : le focus va à « Ajouter une tablette ».
        expect(document.activeElement).toBe(button('Ajouter une tablette'));
      });

      it('après une coupure, renvoie avec la même clé, puis relit la liste à la fermeture', async () => {
        await openRevocation();
        await confirmRevocation();
        const first = expectRevoke();
        const key = first.request.headers.get('Idempotency-Key');
        first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
        await settle();

        const alert = drawer().querySelector<HTMLElement>('[data-fj-error-alert]');
        expect(alert?.textContent).toContain(
          "Le serveur ne répond pas : la révocation n'est peut-être pas enregistrée.",
        );
        expect(document.activeElement).toBe(alert);
        expect(announced()).toBe('');

        await confirmRevocation();
        const second = expectRevoke();
        expect(second.request.headers.get('Idempotency-Key')).toBe(key);
        second.flush(problem(503, 'SERVICE_UNAVAILABLE'), {
          status: 503,
          statusText: 'Service Unavailable',
        });
        await settle();
        expect(drawer().querySelector('[data-fj-error-alert]')?.textContent).toContain(
          "La révocation n'est peut-être pas enregistrée. Réessayez ; un nouvel essai ne révoque pas la tablette deux fois.",
        );

        button('Ne pas révoquer', drawer()).click();
        await settle();
        expect(root.querySelector('dialog')).toBeNull();
        // La tablette a pu être révoquée : la liste est relue.
        expectTablets().flush({ items: [T1, T2_REVOKED], nextCursor: null });
        await settle();
        expect(tabletRow('000000000000022').querySelector('.revoked-badge')).not.toBeNull();
        expect(document.activeElement).toBe(button('Modifier la tablette 000000000000022'));
      });

      for (const [status, code] of [
        [500, 'INTERNAL_ERROR'],
        [429, 'RATE_LIMITED'],
      ] as const) {
        it(`signale une issue incertaine après un ${status}, renvoie avec la même clé`, async () => {
          await openRevocation();
          await confirmRevocation();
          const first = expectRevoke();
          const key = first.request.headers.get('Idempotency-Key');
          first.flush(problem(status, code), { status, statusText: 'Erreur' });
          await settle();

          const alert = drawer().querySelector<HTMLElement>('[data-fj-error-alert]');
          expect(alert?.querySelector('.alert-text')?.textContent?.trim()).toBe(
            "La révocation n'est peut-être pas enregistrée. Réessayez ; un nouvel essai ne révoque pas la tablette deux fois.",
          );
          expect(document.activeElement).toBe(alert);
          expect(announced()).toBe('');

          await confirmRevocation();
          const second = expectRevoke();
          expect(second.request.headers.get('Idempotency-Key')).toBe(key);
          second.flush(T2_REVOKED);
          await settle();
          expect(root.querySelector('dialog')).toBeNull();
          expectTablets().flush({ items: [T1, T2_REVOKED], nextCursor: null });
        });
      }

      it('propose de se reconnecter après un 401', async () => {
        await openRevocation();
        await confirmRevocation();
        expectRevoke().flush(problem(401, 'UNAUTHENTICATED'), {
          status: 401,
          statusText: 'Unauthorized',
        });
        await settle();

        button('Se reconnecter', drawer()).click();
        expect(auth.login).toHaveBeenCalledOnce();
      });
    });

    describe('Association refusée par le cœur', () => {
      beforeEach(async () => {
        await render(['FLEET_MANAGER']);
        await loadLists();
      });

      it('explique le refus 409 TABLET_REVOKED_NOT_ASSIGNABLE et retire le choix du véhicule', async () => {
        button('Associer la tablette 000000000000022 à un véhicule').click();
        await settle();
        type('#association-vehicle', 'v2');
        const save = drawer().querySelector<HTMLButtonElement>('button[type="submit"]');
        save?.focus();
        await submit();
        http
          .expectOne({ method: 'PUT', url: '/api/v1/tablets/t2/vehicle' })
          .flush(problem(409, 'TABLET_REVOKED_NOT_ASSIGNABLE'), {
            status: 409,
            statusText: 'Conflict',
          });
        await settle();

        const alert = drawer().querySelector<HTMLElement>('[data-fj-error-alert]');
        expect(alert?.textContent?.trim()).toBe(
          'Cette tablette a été révoquée : elle ne peut plus être associée à aucun véhicule. Fermez ce volet et associez une autre tablette.',
        );
        expect(document.activeElement).toBe(alert);
        expect(drawer().querySelector('#association-vehicle')).toBeNull();
        expect(drawer().querySelectorAll('[data-fj-error-alert]')).toHaveLength(1);

        // Listes relues : la tablette apparaît révoquée, le message reste en place.
        expectVehicles().flush({ items: [V1, V2], nextCursor: null });
        expectTablets().flush({ items: [T1, T2_REVOKED], nextCursor: null });
        await settle();
        expect(drawer().querySelector('[data-fj-error-alert]')).toBe(alert);
        expect(tabletRow('000000000000022').querySelector('.revoked-badge')).not.toBeNull();
        http.expectNone({ method: 'PUT', url: '/api/v1/tablets/t2/vehicle' });
      });

      it('dissocie une tablette révoquée encore associée', async () => {
        button('Révoquer la tablette 000000000000011').click();
        await settle();
        await confirmRevocation();
        expectRevoke('t1').flush(T1_REVOKED);
        await settle();
        expectTablets().flush({ items: [T1_REVOKED, T2], nextCursor: null });
        await settle();

        button('Dissocier la tablette 000000000000011 de son véhicule').click();
        await settle();
        button('Dissocier', drawer()).click();
        await settle();
        http
          .expectOne({ method: 'DELETE', url: '/api/v1/tablets/t1/vehicle' })
          .flush({ ...T1_REVOKED, vehicleId: null, associatedAt: null });
        await settle();

        expect(root.querySelector('.notice-zone')?.textContent).toContain(
          'Tablette 000000000000011 dissociée de son véhicule.',
        );
        expectVehicles().flush({ items: [{ ...V1, tabletId: null }, V2], nextCursor: null });
        expectTablets().flush({
          items: [{ ...T1_REVOKED, vehicleId: null, associatedAt: null }, T2],
          nextCursor: null,
        });
        await settle();
        // Révoquée et sans véhicule : ni « Associer » ni « Révoquer ».
        const row = tabletRow('000000000000011');
        expect(row.querySelectorAll('button')).toHaveLength(1);
        expect(row.querySelector('.revoked-badge')).not.toBeNull();
      });
    });
  });

  describe('Relevés de kilométrage (L1-FLT-02)', () => {
    function readingsOf(vehicleId: string): TestRequest[] {
      return http.match(
        (r) => r.method === 'GET' && r.url === `/api/v1/vehicles/${vehicleId}/odometer-readings`,
      );
    }

    it('affiche les relevés du véhicule choisi par « Relevés » et y place le focus', async () => {
      await render(['FLEET_MANAGER']);
      await loadLists();
      // Premier véhicule de la liste, par défaut.
      expect(readingsOf('v1')).toHaveLength(1);

      button('Relevés de kilométrage de DEMO-ZG-02').click();
      await settle();
      readingsOf('v2')[0].flush({ items: [], nextCursor: null });
      await settle();

      expect((root.querySelector('#odometer-vehicle') as HTMLSelectElement).value).toBe('v2');
      expect(document.activeElement).toBe(root.querySelector('#odometer-readings-title'));
      expect(root.textContent).toContain(
        'Kilométrage actuel du véhicule\u00a0: 9\u202f870\u00a0km',
      );
    });

    it('ne propose « Relevés » qu’au gestionnaire de flotte et à l’administrateur', async () => {
      await render(['ADMIN']);
      await loadLists();
      expect(button('Relevés de kilométrage de DEMO-ZG-01')).toBeTruthy();
    });

    it('place « Relevés » sous le kilométrage, hors de la colonne d’actions', async () => {
      await render(['FLEET_MANAGER']);
      await loadLists();

      const link = button('Relevés de kilométrage de DEMO-ZG-02');
      expect(link.textContent?.trim()).toBe('Relevés');
      expect(link.closest('td')?.textContent).toContain('9\u202f870\u00a0km');
      expect(link.closest('td.actions')).toBeNull();
      // La colonne d'actions des véhicules ne garde que « Modifier ».
      const actions = rows(sections()[0])[0].querySelector('td.actions');
      expect(
        Array.from(actions?.querySelectorAll('button') ?? []).map((b) => b.textContent?.trim()),
      ).toEqual(['Modifier']);
    });

    it('relit véhicules, plans et entretiens après un relevé saisi', async () => {
      await render(['FLEET_MANAGER']);
      await loadLists();
      readingsOf('v1')[0].flush({ items: [], nextCursor: null });
      http.match((r) => r.url === '/api/v1/maintenance-plans');
      http.match((r) => r.url === '/api/v1/maintenance-records');
      await settle();

      button('Saisir un relevé').click();
      await settle();
      type('#odometer-record-km', '12500');
      await submit();
      http.expectOne({ method: 'POST', url: '/api/v1/vehicles/v1/odometer-readings' }).flush(
        {
          id: 'o9',
          vehicleId: 'v1',
          odometerKm: 12500,
          source: 'MANUAL',
          status: 'VALID',
          recordedAt: '2026-11-06T10:00:00Z',
        },
        { status: 201, statusText: 'Created' },
      );
      await settle();

      expectVehicles().flush({ items: [{ ...V1, odometerKm: 12500 }, V2], nextCursor: null });
      expect(http.match((r) => r.url === '/api/v1/maintenance-plans').length).toBeGreaterThan(0);
      expect(http.match((r) => r.url === '/api/v1/maintenance-records')).toHaveLength(1);
      expect(readingsOf('v1')).toHaveLength(1);
    });
  });

  describe('Entretiens dus (L1-FLT-02, partie 6c)', () => {
    const DUE = maintenanceDueAlert({
      vehicle: { id: 'v2', plateNumber: 'DEMO-ZG-02', fleetNumber: null },
      maintenancePlanId: 'p2',
    });
    const P2 = maintenancePlan({ id: 'p2', vehicleId: 'v2', label: 'Vidange (démo)' });

    function expectAlerts(): TestRequest {
      return http.expectOne((r) => r.method === 'GET' && r.url === '/api/v1/alerts');
    }

    /** Lectures de toutes les pages des plans (section des entretiens dus et section des plans). */
    function flushPlans(items = [P2]) {
      for (const request of http.match((r) => r.url === '/api/v1/maintenance-plans')) {
        request.flush({ items, nextCursor: null });
      }
    }

    it('place la section en tête et marque la ligne du véhicule concerné', async () => {
      await render(['FLEET_MANAGER']);
      await loadLists();
      expectAlerts().flush({ items: [DUE], nextCursor: null });
      flushPlans();
      await settle();

      const all = Array.from(root.querySelectorAll('section'));
      expect(all[0].getAttribute('data-testid')).toBe('maintenance-due');
      const [first, second] = rows(sections()[0]);
      expect(first.querySelector('[data-testid="vehicle-maintenance-due"]')).toBeNull();
      expect(
        second.querySelector('[data-testid="vehicle-maintenance-due"]')?.textContent?.trim(),
      ).toBe('Entretien dû');
    });

    it('montre les alertes à l’opérateur, sans accès aux plans', async () => {
      await render(['OPERATOR']);
      expectVehicles().flush({ items: [V1, V2], nextCursor: null });
      expectAlerts().flush({ items: [DUE], nextCursor: null });
      http.expectNone((r) => r.url === '/api/v1/maintenance-plans');
      await settle();

      expect(root.querySelectorAll('[data-testid="maintenance-due-list"] li')).toHaveLength(1);
      // Nature de l'entretien lue dans l'alerte (contrat 3.6.0), sans accès aux plans.
      expect(root.querySelector('[data-testid="due-nature"]')?.textContent).toContain(
        'Vidange (démo)',
      );
      expect(root.querySelector('[data-testid="due-show-plan"]')).toBeNull();
      expect(
        rows(sections()[0])[1].querySelector('[data-testid="vehicle-maintenance-due"]'),
      ).not.toBeNull();
    });

    it('« Voir le plan d’entretien » affiche le plan dans sa section', async () => {
      await render(['FLEET_MANAGER']);
      await loadLists();
      expectAlerts().flush({ items: [DUE], nextCursor: null });
      flushPlans();
      await settle();

      button("Voir le plan d'entretien de DEMO-ZG-02").click();
      await settle();
      const request = http.expectOne(
        (r) => r.url === '/api/v1/maintenance-plans' && r.params.get('vehicleId') === 'v2',
      );
      request.flush({ items: [P2], nextCursor: null });
      await settle();
      await fixture.whenStable();

      const row = root.querySelector('[data-maintenance-plan="p2"]');
      expect(row).not.toBeNull();
      expect(document.activeElement).toBe(row);
    });

    it('relit les entretiens dus après un relevé de kilométrage saisi', async () => {
      await render(['FLEET_MANAGER']);
      await loadLists();
      expectAlerts().flush({ items: [], nextCursor: null });
      flushPlans();
      http.match((r) => r.url === '/api/v1/maintenance-records');
      http.match((r) => r.url.endsWith('/odometer-readings'));
      await settle();

      button('Saisir un relevé').click();
      await settle();
      type('#odometer-record-km', '12500');
      await submit();
      http.expectOne({ method: 'POST', url: '/api/v1/vehicles/v1/odometer-readings' }).flush(
        {
          id: 'o9',
          vehicleId: 'v1',
          odometerKm: 12500,
          source: 'MANUAL',
          status: 'VALID',
          recordedAt: '2026-11-06T10:00:00Z',
        },
        { status: 201, statusText: 'Created' },
      );
      await settle();

      expectVehicles().flush({ items: [V1, V2], nextCursor: null });
      expectAlerts().flush({ items: [DUE], nextCursor: null });
      flushPlans();
      await settle();
      expect(root.querySelectorAll('[data-testid="maintenance-due-list"] li')).toHaveLength(1);
    });
  });
});
