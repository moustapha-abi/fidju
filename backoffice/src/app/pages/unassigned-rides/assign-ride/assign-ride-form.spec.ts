import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { driver } from '../../../../testing/driver-fixtures';
import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../../testing/fake-realtime';
import { problem } from '../../../../testing/fleet-fixtures';
import { anonymizedRide, ride } from '../../../../testing/ride-fixtures';
import { Driver } from '../../../api/driver.models';
import { Ride, RideStatus } from '../../../api/ride.models';
import { provideI18n } from '../../../i18n/i18n';
import { UnassignedRides } from '../unassigned-rides';
import { AVAILABLE_DRIVERS_PAGE_SIZE } from './assign-ride-form';

const QUEUE_URL = '/api/v1/dispatch/unassigned-rides';
const DRIVERS_URL = '/api/v1/drivers';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

const WAITING = ride({
  id: 'r-1',
  origin: 'OPERATEUR',
  status: 'DISPATCH_OPERATEUR',
  passenger: { id: null, displayName: 'Client DÉMO', phoneNumber: '+221770000001' },
  driver: null,
  vehicle: null,
  createdAt: '2026-11-02T10:18:00Z',
});

const OTHER = ride({
  id: 'r-2',
  status: 'DISPATCH_OPERATEUR',
  driver: null,
  vehicle: null,
  createdAt: '2026-11-02T10:25:00Z',
});

/**
 * Chauffeurs dans l'ordre du serveur (par nom). Leurs notes, qui ne devraient jamais arriver chez
 * l'opérateur, sont mélangées (4,9 ; 3,1 ; 4,2) : l'ordre du serveur ne coïncide avec aucun ordre
 * par note, croissant ou décroissant.
 */
const ALIOU = {
  ...driver({
    id: 'd-1',
    firstName: 'Aliou',
    lastName: 'Démo',
    employeeNumber: 'CH-DEMO-01',
    currentVehicle: { id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' },
  }),
  averageRating: 4.9,
} as Driver;
const BINTA = {
  ...driver({
    id: 'd-2',
    firstName: 'Binta',
    lastName: 'Démo',
    employeeNumber: 'CH-DEMO-02',
    currentVehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: null },
  }),
  averageRating: 3.1,
} as Driver;
const COUMBA = {
  ...driver({
    id: 'd-3',
    firstName: 'Coumba',
    lastName: 'Démo',
    employeeNumber: 'CH-DEMO-03',
    currentVehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: '03' },
  }),
  averageRating: 4.2,
} as Driver;

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Demandes sans chauffeur : attribution manuelle', () => {
  let fixture: ComponentFixture<UnassignedRides>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function load(items: Ride[] = [WAITING, OTHER]) {
    auth = new FakeAuthService(['OPERATOR']);
    TestBed.configureTestingModule({
      imports: [UnassignedRides],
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
    fixture = TestBed.createComponent(UnassignedRides);
    root = fixture.nativeElement as HTMLElement;
    await settle();
    expectQueue().flush({ items, nextCursor: null });
    await settle();
  }

  function expectQueue(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === QUEUE_URL);
  }

  function expectDrivers(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === DRIVERS_URL);
  }

  function expectAssign(rideId = WAITING.id): TestRequest {
    return http.expectOne(
      (r) => r.method === 'PUT' && r.url === `/api/v1/dispatch/rides/${rideId}/assignment`,
    );
  }

  function drawer(): HTMLDialogElement {
    const dialog = root.querySelector('dialog');
    if (!dialog) {
      throw new Error('Volet fermé');
    }
    return dialog;
  }

  function button(label: string, scope: ParentNode = root): HTMLButtonElement {
    const found = Array.from(scope.querySelectorAll('button')).find((item) => text(item) === label);
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  function hasButton(label: string, scope: ParentNode = root): boolean {
    return Array.from(scope.querySelectorAll('button')).some((item) => text(item) === label);
  }

  /** Ouvre le volet d'une course et sert la liste des chauffeurs disponibles. */
  async function open(drivers: Driver[] = [ALIOU, BINTA, COUMBA], rideId = WAITING.id) {
    (root.querySelector(`[data-assign-ride="${rideId}"]`) as HTMLButtonElement).click();
    await settle();
    expectDrivers().flush({ items: drivers, nextCursor: null });
    await settle();
  }

  function options(): string[] {
    return Array.from(drawer().querySelectorAll('.driver-option')).map(text);
  }

  async function choose(driverId: string) {
    (drawer().querySelector(`[data-driver="${driverId}"] input`) as HTMLInputElement).click();
    await settle();
  }

  async function submit() {
    drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  function errorText(): string {
    return text(drawer().querySelector('[data-fj-error-alert]'));
  }

  afterEach(() => http.verify());

  describe('chauffeurs proposés', () => {
    it('demande les seuls chauffeurs disponibles, sur une page de la taille maximale', async () => {
      await load();
      (root.querySelector('[data-assign-ride="r-1"]') as HTMLButtonElement).click();
      await settle();

      expect(text(drawer().querySelector('.drawer-title'))).toBe('Attribuer la course');
      expect(text(drawer().querySelector('[data-drivers-state]'))).toBe(
        'Chargement des chauffeurs disponibles…',
      );
      const request = expectDrivers();
      expect(request.request.params.get('availability')).toBe('AVAILABLE');
      expect(request.request.params.get('limit')).toBe(String(AVAILABLE_DRIVERS_PAGE_SIZE));
      request.flush({ items: [ALIOU], nextCursor: null });
      await settle();
      expect(options()).toHaveLength(1);
    });

    it('rappelle la course : heure de la demande, trajet et client', async () => {
      await load();
      await open();

      const recap = text(drawer().querySelector('[data-testid="assign-ride-recap"]'));
      expect(recap).toContain('02/11/2026 · 10:18');
      expect(recap).toContain('Gare routière (démo)');
      expect(recap).toContain('Hôpital régional (démo)');
      expect(recap).toContain('Client DÉMO');
      expect(recap).toContain('+221 77 000 00 01');
    });

    it('rappelle une course anonymisée : mention et valeurs effacées, sans erreur', async () => {
      const anonymized = anonymizedRide({
        id: 'r-anon',
        origin: 'OPERATEUR',
        status: 'DISPATCH_OPERATEUR',
        driver: null,
        vehicle: null,
        createdAt: '2026-10-01T09:15:00Z',
      });
      await load([anonymized]);
      await open([ALIOU], anonymized.id);

      const recap = text(drawer().querySelector('[data-testid="assign-ride-recap"]'));
      expect(recap).toContain('Anonymisation 02/11/2027 · 03:00');
      expect(recap).not.toContain('Course anonymisée le');
      expect(recap).toContain('Effacé (course anonymisée)');
      expect(recap).not.toContain('undefined');
      expect(recap).not.toContain('Lieu sans libellé');
    });

    it('montre nom, matricule et tricycle de chaque chauffeur, dans l’ordre du serveur', async () => {
      await load();
      await open();

      expect(options()).toEqual([
        'Aliou Démo Matricule CH-DEMO-01 · DEMO-ZG-01 (N° 01)',
        'Binta Démo Matricule CH-DEMO-02 · DEMO-ZG-02',
        'Coumba Démo Matricule CH-DEMO-03 · DEMO-ZG-03 (N° 03)',
      ]);
      const radios = drawer().querySelectorAll('input[type="radio"]');
      expect(radios).toHaveLength(3);
      expect(text(drawer().querySelector('legend'))).toBe('Chauffeurs disponibles');
    });

    it('n’affiche jamais la note ni un classement par note, même si la réponse la contient (ADR 0033)', async () => {
      await load();
      await open();

      const content = drawer().textContent ?? '';
      expect(content).not.toMatch(/3[,.]1|4[,.]2|4[,.]9/);
      expect(content).not.toMatch(/★|note|étoile|classement/i);
      expect(drawer().querySelectorAll('[aria-label*="ote"]')).toHaveLength(0);
      // Ordre du serveur (par nom) : ni Aliou, Coumba, Binta (notes décroissantes), ni l'inverse.
      expect(options().map((option) => option.split(' ')[0])).toEqual(['Aliou', 'Binta', 'Coumba']);
    });

    it('écarte un chauffeur qui ne serait pas disponible', async () => {
      await load();
      await open([ALIOU, driver({ id: 'd-9', firstName: 'Ousmane', availability: 'ON_RIDE' })]);

      expect(options()).toHaveLength(1);
      expect(drawer().textContent).not.toContain('Ousmane');
    });

    it('annonce l’absence de chauffeur disponible et propose de relire la liste', async () => {
      await load();
      await open([]);

      expect(text(drawer().querySelector('[data-drivers-state]'))).toBe(
        'Aucun chauffeur disponible pour le moment. Actualisez la liste dans un instant, ou rappelez le client.',
      );
      button('Actualiser les chauffeurs', drawer()).click();
      await settle();
      expectDrivers().flush({ items: [BINTA], nextCursor: null });
      await settle();
      expect(options()).toHaveLength(1);
    });

    it('désactive « Attribuer la course » tant qu’aucun chauffeur n’est proposé', async () => {
      await load();
      await open([]);

      const confirm = button('Attribuer la course', drawer());
      expect(confirm.disabled).toBe(true);
      expect(confirm.classList).toContain('btn-primary');
      await submit();
      http.expectNone((r) => r.method === 'PUT');
      expect(text(drawer().querySelector('#assign-driver-error'))).toBe('');

      button('Actualiser les chauffeurs', drawer()).click();
      await settle();
      expectDrivers().flush({ items: [BINTA], nextCursor: null });
      await settle();
      expect(button('Attribuer la course', drawer()).disabled).toBe(false);
    });

    it('ne recopie pas les messages de champ du serveur quand la page suivante des chauffeurs est refusée', async () => {
      await load();
      (root.querySelector('[data-assign-ride="r-1"]') as HTMLButtonElement).click();
      await settle();
      expectDrivers().flush({ items: [ALIOU], nextCursor: 'curseur-2' });
      await settle();

      button('Afficher plus de chauffeurs', drawer()).click();
      await settle();
      expectDrivers().flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'cursor', message: 'message du serveur <b>brut</b>' }],
        }),
        { status: 400, statusText: 'Requête invalide' },
      );
      await settle();

      const alert = drawer().querySelector('[data-fj-error-alert]');
      expect(text(alert)).toContain('Le serveur a refusé un ou plusieurs champs.');
      expect(alert?.querySelector('.alert-list')).toBeNull();
      expect(drawer().textContent).not.toContain('message du serveur');
      expect(drawer().textContent).not.toContain('cursor');
      expect(options()).toHaveLength(1);
    });

    it('signale l’échec de la lecture des chauffeurs et réessaie', async () => {
      await load();
      (root.querySelector('[data-assign-ride="r-1"]') as HTMLButtonElement).click();
      await settle();
      expectDrivers().flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Erreur' });
      await settle();

      const state = drawer().querySelector('[data-drivers-state]');
      expect(state?.getAttribute('role')).toBe('alert');
      expect(text(state)).toContain('Le serveur a rencontré une erreur.');
      button('Réessayer', drawer()).click();
      await settle();
      expectDrivers().flush({ items: [ALIOU], nextCursor: null });
      await settle();
      expect(options()).toHaveLength(1);
    });

    it('ajoute la page suivante des chauffeurs avec le curseur', async () => {
      await load();
      (root.querySelector('[data-assign-ride="r-1"]') as HTMLButtonElement).click();
      await settle();
      expectDrivers().flush({ items: [ALIOU], nextCursor: 'curseur-2' });
      await settle();

      button('Afficher plus de chauffeurs', drawer()).click();
      await settle();
      const request = expectDrivers();
      expect(request.request.params.get('cursor')).toBe('curseur-2');
      expect(request.request.params.get('availability')).toBe('AVAILABLE');
      request.flush({ items: [BINTA], nextCursor: null });
      await settle();
      expect(options()).toHaveLength(2);
    });
  });

  describe('envoi', () => {
    it('demande de choisir un chauffeur avant tout envoi', async () => {
      await load();
      await open();

      await submit();
      http.expectNone((r) => r.method === 'PUT');
      expect(text(drawer().querySelector('#assign-driver-error'))).toBe('Choisissez un chauffeur.');
      expect(drawer().querySelector('fieldset')?.getAttribute('aria-invalid')).toBe('true');
    });

    it('attribue la course au chauffeur choisi, la retire de la liste et l’annonce', async () => {
      await load();
      await open();
      await choose('d-2');

      await submit();
      const request = expectAssign();
      expect(request.request.body).toEqual({ driverId: 'd-2' });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      // Le corps ne porte jamais la note.
      expect(JSON.stringify(request.request.body)).not.toContain('Rating');
      request.flush({
        ...WAITING,
        status: 'ACCEPTEE' as RideStatus,
        driver: { id: 'd-2', firstName: 'Binta', lastName: 'Démo' },
        vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02' },
      });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(root.querySelector('[data-ride-row="r-1"]')).toBeNull();
      expect(root.querySelectorAll('tbody tr')).toHaveLength(1);
      expect(text(root.querySelector('.notice-zone'))).toBe(
        'Course attribuée à Binta Démo. Appelez le chauffeur pour lui donner la course, puis prévenez le client. Elle apparaît dans « Courses » avec le statut « Acceptée ».',
      );
    });

    it('renvoie la même clé après une coupure, puis une nouvelle si le chauffeur change', async () => {
      await load();
      await open();
      await choose('d-1');

      await submit();
      const first = expectAssign();
      const key = first.request.headers.get('Idempotency-Key');
      first.flush(null, { status: 0, statusText: 'Réseau' });
      await settle();
      expect(errorText()).toContain('Le serveur ne répond pas.');

      await submit();
      const second = expectAssign();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      second.flush(null, { status: 503, statusText: 'Indisponible' });
      await settle();

      await choose('d-3');
      await submit();
      const third = expectAssign();
      expect(third.request.headers.get('Idempotency-Key')).not.toBe(key);
      third.flush({ ...WAITING, status: 'ACCEPTEE' as RideStatus });
      await settle();
    });

    it('même libellé sur le bouton occupé et dans l’annonce d’attente (anomalie #128)', async () => {
      await load();
      await open();
      await choose('d-1');
      await submit();

      const status = text(drawer().querySelector('[data-fj-drawer-status]'));
      expect(status).toBe('Enregistrement en cours…');
      expect(hasButton(status, drawer())).toBe(true);
      expectAssign().flush({ ...WAITING, status: 'ACCEPTEE' as RideStatus });
      await settle();
    });

    it('échec : le message prend le focus et porte seul l’annonce (anomalie #128)', async () => {
      await load();
      await open();
      await choose('d-1');
      await submit();
      expectAssign().flush(null, { status: 0, statusText: 'Réseau' });
      await settle();

      const alert = drawer().querySelector<HTMLElement>('[data-fj-error-alert]');
      expect(text(alert)).toContain('Le serveur ne répond pas.');
      expect(document.activeElement).toBe(alert);
      expect(alert?.getAttribute('role')).toBe('group');
      expect(drawer().querySelectorAll('[role="alert"]')).toHaveLength(0);
      expect(text(drawer().querySelector('[data-fj-drawer-status]'))).toBe('');
    });

    it('suite des chauffeurs en échec, puis attribution refusée : une annonce par échec (anomalie #128)', async () => {
      await load();
      (root.querySelector('[data-assign-ride="r-1"]') as HTMLButtonElement).click();
      await settle();
      expectDrivers().flush({ items: [ALIOU], nextCursor: 'curseur-2' });
      await settle();

      button('Afficher plus de chauffeurs', drawer()).click();
      await settle();
      expectDrivers().flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Erreur' });
      await settle();
      // L'échec de la suite de la liste s'annonce de lui-même, sans prendre le focus.
      const listAlert = drawer().querySelector<HTMLElement>('[data-fj-error-alert]');
      expect(listAlert?.getAttribute('role')).toBe('alert');
      expect(document.activeElement).not.toBe(listAlert);

      await choose('d-1');
      await submit();
      expectAssign().flush(null, { status: 0, statusText: 'Réseau' });
      await settle();

      const alerts = Array.from(drawer().querySelectorAll<HTMLElement>('[data-fj-error-alert]'));
      expect(alerts).toHaveLength(2);
      const assignAlert = alerts[1];
      expect(text(assignAlert)).toContain('Le serveur ne répond pas.');
      // Le focus va au message de l'attribution, pas au message de la liste déjà annoncé.
      expect(document.activeElement).toBe(assignAlert);
      expect(assignAlert.getAttribute('role')).toBe('group');
      expect(Array.from(drawer().querySelectorAll('[role="alert"]'))).toEqual([listAlert]);
      expect(text(drawer().querySelector('[data-fj-drawer-status]'))).toBe('');
    });

    it('relit la liste à la fermeture après un échec d’issue inconnue', async () => {
      await load();
      await open();
      await choose('d-1');
      await submit();
      expectAssign().flush(null, { status: 0, statusText: 'Réseau' });
      await settle();

      button('Fermer', drawer()).click();
      await settle();
      expectQueue().flush({ items: [OTHER], nextCursor: null });
      await settle();
      expect(root.querySelectorAll('tbody tr')).toHaveLength(1);
    });
  });

  describe('refus 409', () => {
    it('course plus en attente : message clair, liste des demandes relue, seul « Fermer » reste', async () => {
      await load();
      await open();
      await choose('d-1');

      await submit();
      expectAssign().flush(problem(409, 'RIDE_NOT_AWAITING_OPERATOR'), {
        status: 409,
        statusText: 'Conflit',
      });
      await settle();
      expectQueue().flush({ items: [OTHER], nextCursor: null });
      await settle();

      expect(errorText()).toBe(
        "Cette course n'attend plus d'attribution : elle a déjà été attribuée, annulée ou modifiée entre-temps. La liste des demandes a été relue.",
      );
      expect(hasButton('Attribuer la course', drawer())).toBe(false);
      // Le choix du chauffeur disparaît : récapitulatif, message et « Fermer » seulement.
      expect(drawer().querySelector('[data-testid="assign-drivers-group"]')).toBeNull();
      expect(drawer().querySelector('input[type="radio"]')).toBeNull();
      expect(drawer().querySelector('[data-testid="assign-ride-recap"]')).not.toBeNull();
      expect(drawer().textContent).not.toContain('Chauffeurs disponibles');
      expect(drawer().textContent).not.toContain('Actualiser les chauffeurs');
      expect(
        Array.from(drawer().querySelectorAll('.form-actions button')).map((item) => text(item)),
      ).toEqual(['Fermer']);
      button('Fermer', drawer().querySelector('.form-actions') as HTMLElement).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      expect(root.querySelector('[data-ride-row="r-1"]')).toBeNull();
    });

    it('chauffeur plus disponible : message clair, chauffeurs relus, choix effacé, nouvel envoi possible', async () => {
      await load();
      await open();
      await choose('d-1');

      await submit();
      const refused = expectAssign();
      const key = refused.request.headers.get('Idempotency-Key');
      refused.flush(problem(409, 'DRIVER_NOT_AVAILABLE'), { status: 409, statusText: 'Conflit' });
      await settle();

      expect(errorText()).toBe(
        "Ce chauffeur n'est plus disponible : il a pris une course ou fermé son service. La liste des chauffeurs disponibles a été relue : choisissez-en un autre.",
      );
      const reload = expectDrivers();
      expect(reload.request.params.get('availability')).toBe('AVAILABLE');
      reload.flush({ items: [BINTA, COUMBA], nextCursor: null });
      await settle();

      expect(options().map((option) => option.split(' ')[0])).toEqual(['Binta', 'Coumba']);
      expect(
        Array.from(drawer().querySelectorAll<HTMLInputElement>('input[type="radio"]')).some(
          (radio) => radio.checked,
        ),
      ).toBe(false);
      expect(hasButton('Attribuer la course', drawer())).toBe(true);

      await choose('d-2');
      await submit();
      const retry = expectAssign();
      expect(retry.request.headers.get('Idempotency-Key')).not.toBe(key);
      retry.flush({ ...WAITING, status: 'ACCEPTEE' as RideStatus });
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
    });

    it('n’affiche jamais le texte reçu du serveur', async () => {
      await load();
      await open();
      await choose('d-1');

      await submit();
      expectAssign().flush(
        problem(409, 'DRIVER_NOT_AVAILABLE', { detail: '<b>texte serveur</b>' }),
        { status: 409, statusText: 'Conflit' },
      );
      await settle();
      expectDrivers().flush({ items: [], nextCursor: null });
      await settle();

      expect(drawer().textContent).not.toContain('texte serveur');
    });
  });
});
