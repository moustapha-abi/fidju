import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { problem } from '../../../../testing/fleet-fixtures';
import { priceEstimate } from '../../../../testing/pricing-fixtures';
import { FakePlaceMap, ride } from '../../../../testing/ride-fixtures';
import { BackofficeRole } from '../../../auth/roles';
import { expectBackHome, expectNoBackHome } from '../../../../testing/back-home';
import { provideI18n } from '../../../i18n/i18n';
import { Rides } from '../rides';
import { phoneDigits } from './new-ride-form';
import { PLACE_MAP_FACTORY } from './place-map-adapter';

const RIDES_URL = '/api/v1/rides';
const ESTIMATES_URL = '/api/v1/pricing/estimates';
const OPERATOR_RIDES_URL = '/api/v1/operator/rides';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Numéro fictif du client, tel que l'opérateur le saisit au téléphone. */
const TYPED_PHONE = '77 000 00 00';
const E164_PHONE = '+221770000000';

/** Positions de test (`[lng, lat]`), avec plus de décimales que n'en garde l'envoi. */
const PICKUP: readonly [number, number] = [-16.27191234, 12.56812345];
const DROPOFF: readonly [number, number] = [-16.26541234, 12.57972345];

const CREATED = ride({
  id: 'r-new',
  origin: 'OPERATEUR',
  status: 'RECHERCHE',
  passenger: { id: null, displayName: 'Client DÉMO', phoneNumber: E164_PHONE },
  vehicle: null,
  driver: null,
});

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Courses : nouvelle course saisie par l’opérateur', () => {
  let fixture: ComponentFixture<Rides>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;
  let map: FakePlaceMap;

  async function render(roles: readonly BackofficeRole[] = ['OPERATOR'], failingMap = false) {
    auth = new FakeAuthService(roles);
    map = new FakePlaceMap();
    TestBed.configureTestingModule({
      imports: [Rides],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
        {
          provide: PLACE_MAP_FACTORY,
          useValue: failingMap ? () => Promise.reject(new Error('WebGL')) : map.factory(),
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Rides);
    root = fixture.nativeElement as HTMLElement;
    await settle();
    expectRides().flush({ items: [], nextCursor: null });
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectRides(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === RIDES_URL);
  }

  function expectEstimate(): TestRequest {
    return http.expectOne((r) => r.method === 'POST' && r.url === ESTIMATES_URL);
  }

  function expectCreate(): TestRequest {
    return http.expectOne((r) => r.method === 'POST' && r.url === OPERATOR_RIDES_URL);
  }

  function button(label: string, scope: ParentNode = root): HTMLButtonElement {
    const found = Array.from(scope.querySelectorAll('button')).find((item) => text(item) === label);
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  function hasButton(label: string): boolean {
    return Array.from(root.querySelectorAll('button')).some((item) => text(item) === label);
  }

  function drawer(): HTMLDialogElement {
    const dialog = root.querySelector('dialog');
    if (!dialog) {
      throw new Error('Volet fermé');
    }
    return dialog;
  }

  function field(id: string): HTMLInputElement {
    return drawer().querySelector(`#${id}`) as HTMLInputElement;
  }

  function status(): string {
    return text(drawer().querySelector('[data-testid="new-ride-status"]'));
  }

  async function open() {
    const opener = button('Créer une course pour un client');
    opener.focus();
    opener.click();
    await settle();
  }

  async function type(id: string, value: string) {
    const input = field(id);
    input.value = value;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('blur'));
    await settle();
  }

  async function click(position: readonly [number, number]) {
    map.click(position);
    await settle();
  }

  async function submit() {
    drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  /** Volet ouvert, numéro saisi, départ et destination placés. */
  async function fill() {
    await open();
    await type('new-ride-phone', TYPED_PHONE);
    await type('new-ride-name', 'Client DÉMO');
    await type('new-ride-pickup-label', 'Gare routière (démo)');
    await type('new-ride-dropoff-label', 'Hôpital régional (démo)');
    await click(PICKUP);
    await click(DROPOFF);
  }

  /** Saisie complète et tarif affiché. */
  async function fillAndEstimate() {
    await fill();
    await submit();
    expectEstimate().flush(priceEstimate(), { status: 201, statusText: 'Created' });
    await settle();
  }

  /** `scrollIntoView` n'existe pas dans le DOM de test : il est simulé et observé. */
  let scrolled: Element[];
  const nativeScrollIntoView = Object.getOwnPropertyDescriptor(Element.prototype, 'scrollIntoView');

  beforeEach(() => {
    scrolled = [];
    Object.defineProperty(Element.prototype, 'scrollIntoView', {
      configurable: true,
      writable: true,
      value: vi.fn(function (this: Element, options?: ScrollIntoViewOptions) {
        expect(options).toEqual({ block: 'nearest' });
        scrolled.push(this);
      }),
    });
  });

  afterEach(() => {
    if (nativeScrollIntoView) {
      Object.defineProperty(Element.prototype, 'scrollIntoView', nativeScrollIntoView);
    } else {
      delete (Element.prototype as Partial<Element>).scrollIntoView;
    }
    // Le bandeau du support lit ses alertes (`refund-alerts.spec.ts`).
    http.match((r) => r.url === '/api/v1/alerts');
    http.verify();
  });

  /** Le volet rouvert est vide : aucun champ saisi, aucun point placé, aucun tarif. */
  function expectEmptyForm() {
    for (const id of [
      'new-ride-phone',
      'new-ride-name',
      'new-ride-pickup-label',
      'new-ride-dropoff-label',
    ]) {
      expect(field(id).value).toBe('');
    }
    for (const role of ['pickup', 'dropoff']) {
      expect(text(drawer().querySelector(`[data-testid="${role}-point-state"]`))).toContain(
        'À placer sur la carte',
      );
    }
    expect(map.points).toEqual({ pickup: null, dropoff: null });
    expect(drawer().querySelector('[data-testid="new-ride-price"]')).toBeNull();
    expect(hasButton('Afficher le tarif')).toBe(true);
  }

  describe('accès', () => {
    it('propose la création à l’opérateur seulement (x-roles de createOperatorRide)', async () => {
      await render(['OPERATOR']);
      expect(hasButton('Créer une course pour un client')).toBe(true);
    });

    it.each<BackofficeRole>(['FLEET_MANAGER', 'SUPPORT'])(
      'ne la propose pas à %s, qui lit la liste',
      async (role) => {
        await render([role]);
        expect(hasButton('Créer une course pour un client')).toBe(false);
      },
    );
  });

  describe('formulaire', () => {
    it('ouvre le volet vide, le focus sur le téléphone, sans clé de traduction brute', async () => {
      await render();
      await open();

      expect(text(drawer().querySelector('.drawer-title'))).toBe('Nouvelle course');
      expect(document.activeElement).toBe(field('new-ride-phone'));
      expect(field('new-ride-phone').value).toBe('');
      expect(text(drawer().querySelector('[data-testid="pickup-point-state"]'))).toContain(
        'À placer sur la carte',
      );
      expect(drawer().querySelector('[data-testid="new-ride-price"]')).toBeNull();
      expect(hasButton('Afficher le tarif')).toBe(true);
      expect(root.textContent).not.toMatch(/\b(rides|errors|form|common|drawer)\.[a-zA-Z]/);
    });

    it('dit au client à quoi sert son numéro, et ce que montrent le nom et le repère', async () => {
      await render();
      await open();

      expect(text(drawer().querySelector('.form-text'))).toContain(
        'Prévenez le client : son numéro sert à lui envoyer par SMS les étapes de la course et son reçu.',
      );
      const nameHelp = drawer().querySelector('#new-ride-name-help');
      expect(text(nameHelp)).toBe("Facultatif. Prénom ou nom d'appel, montré au chauffeur.");
      expect(field('new-ride-name').getAttribute('aria-describedby')?.split(' ')).toContain(
        'new-ride-name-help',
      );
      expect(text(drawer().querySelector('#new-ride-pickup-label-help'))).toContain(
        'Pas de nom ni de numéro dans le repère.',
      );
    });

    it('refuse un envoi incomplet sans appeler le serveur, focus sur le premier champ', async () => {
      await render();
      await open();
      button('Afficher le tarif', drawer()).focus();
      await submit();

      expect(document.activeElement).toBe(field('new-ride-phone'));
      expect(field('new-ride-phone').getAttribute('aria-invalid')).toBe('true');
      expect(drawer().textContent).toContain('Ce champ est obligatoire.');
      expect(drawer().textContent).toContain('Placez le départ sur la carte.');
      expect(drawer().textContent).toContain('Placez la destination sur la carte.');
      // Aucun appel : vérifié par `http.verify`.
    });

    it('attend les 9 chiffres du numéro (forme du contrat), espaces et +221 tolérés', async () => {
      await render();
      await open();
      await type('new-ride-phone', '77 000');

      expect(drawer().textContent).toContain(
        "Saisissez les 9 chiffres du numéro, sans l'indicatif +221.",
      );
      expect(phoneDigits('77 000 00 00')).toBe('770000000');
      expect(phoneDigits('+221 77 000 00 00')).toBe('770000000');
    });

    it('va au choix du lieu manquant quand seul un point manque', async () => {
      await render();
      await open();
      await type('new-ride-phone', TYPED_PHONE);
      await click(PICKUP);
      await submit();

      const dropoffChoice = drawer().querySelector<HTMLInputElement>(
        'input[type="radio"][value="dropoff"]',
      );
      expect(document.activeElement).toBe(dropoffChoice);
      expect(dropoffChoice?.getAttribute('aria-invalid')).toBe('true');
    });

    it('place le départ puis la destination au clic, et l’annonce', async () => {
      await render();
      await open();
      await click(PICKUP);

      expect(map.points.pickup).toEqual(PICKUP);
      expect(status()).toBe('Départ placé sur la carte.');
      expect(text(drawer().querySelector('[data-testid="pickup-point-state"]'))).toContain(
        'Placé sur la carte',
      );
      // La destination devient le lieu choisi.
      expect(
        drawer().querySelector<HTMLInputElement>('input[type="radio"][value="dropoff"]')?.checked,
      ).toBe(true);

      await click(DROPOFF);
      expect(map.points.dropoff).toEqual(DROPOFF);
      expect(status()).toBe('Destination placée sur la carte.');
    });

    it('place le lieu choisi au centre de la carte, au clavier', async () => {
      await render();
      await open();
      map.mapCenter = [-16.2701, 12.5702];
      button('Placer le départ au centre de la carte', drawer()).click();
      await settle();

      expect(map.points.pickup).toEqual([-16.2701, 12.5702]);
      expect(hasButton('Placer la destination au centre de la carte')).toBe(true);
    });

    it('signale une carte qui ne peut pas s’afficher', async () => {
      await render(['OPERATOR'], true);
      await open();

      expect(drawer().querySelector('fj-place-map [role="alert"]')?.textContent).toContain(
        "La carte ne peut pas s'afficher",
      );
    });
  });

  describe('tarif avant validation', () => {
    it('demande l’estimation avec les points seuls et une Idempotency-Key, puis l’affiche', async () => {
      await render();
      await fill();
      await submit();

      const request = expectEstimate();
      expect(request.request.body).toEqual({
        pickup: { lat: 12.568123, lng: -16.271912 },
        dropoff: { lat: 12.579723, lng: -16.265412 },
      });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      // Sans code promotionnel, le numéro ne part pas avec l'estimation.
      expect(JSON.stringify(request.request.body)).not.toContain('770000000');
      expect(status()).toBe('Calcul du tarif en cours…');
      // Un seul texte pour cet état : le bouton occupé dit ce que l'annonce dit.
      expect(text(drawer().querySelector('button[type="submit"]'))).toBe(status());
      request.flush(priceEstimate({ priceXof: 1500, amountDueXof: 1500 }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();

      const price = drawer().querySelector('[data-testid="new-ride-price"]');
      expect(text(price)).toContain('Tarif unique en vigueur');
      expect(text(price)).toContain('1 500 FCFA');
      expect(text(price)).toContain('31/10/2026 · 10:27');
      expect(status()).toBe('Tarif : 1 500 FCFA. Annoncez-le au client, puis créez la course.');
      expect(hasButton('Créer la course')).toBe(true);
    });

    it('ramène le tarif et les boutons à l’écran, le focus restant sur le bouton', async () => {
      await render();
      await fill();
      const primary = button('Afficher le tarif', drawer());
      primary.focus();
      await submit();
      expect(scrolled).toEqual([]);
      expectEstimate().flush(priceEstimate(), { status: 201, statusText: 'Created' });
      await settle();

      expect(scrolled).toEqual([
        drawer().querySelector('[data-testid="new-ride-price"]'),
        drawer().querySelector('.form-actions'),
      ]);
      expect(document.activeElement).toBe(primary);
      expect(text(primary)).toBe('Créer la course');
    });

    it('efface le tarif quand un lieu est déplacé, et l’annonce', async () => {
      await render();
      await fillAndEstimate();
      drawer()
        .querySelector<HTMLInputElement>('input[type="radio"][value="pickup"]')
        ?.dispatchEvent(new Event('change'));
      await settle();
      await click([-16.2705, 12.5705]);

      expect(drawer().querySelector('[data-testid="new-ride-price"]')).toBeNull();
      expect(status()).toBe('Départ déplacé : le tarif est effacé, affichez-le à nouveau.');
      expect(hasButton('Afficher le tarif')).toBe(true);
    });

    it('affiche le refus hors zone de service et y place le focus', async () => {
      await render();
      await fill();
      await submit();
      expectEstimate().flush(problem(422, 'OUTSIDE_SERVICE_AREA'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      const alert = drawer().querySelector('[data-fj-error-alert]');
      expect(alert?.textContent).toContain('hors de la zone de service');
      expect(document.activeElement).toBe(alert);
      expect(hasButton('Afficher le tarif')).toBe(true);
    });

    it('reprend la même clé pour renvoyer l’estimation après une coupure', async () => {
      await render();
      await fill();
      await submit();
      const first = expectEstimate();
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();
      expect(drawer().textContent).toContain('Le serveur ne répond pas');

      await submit();
      const second = expectEstimate();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      second.flush(priceEstimate(), { status: 201, statusText: 'Created' });
      await settle();
    });

    it('ne crée jamais la course quand le montant du tarif n’est pas affichable', async () => {
      await render();
      await fill();
      await submit();
      // Au-delà des entiers exacts du navigateur : le montant ne peut pas être annoncé au client.
      expectEstimate().flush(priceEstimate({ priceXof: 2 ** 53 + 2, amountDueXof: 2 ** 53 + 2 }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();

      const price = drawer().querySelector('[data-testid="new-ride-price"]');
      expect(text(price)).toContain('Montant non affichable');
      expect(status()).toContain('Ne créez pas la course');
      expect(hasButton('Créer la course')).toBe(false);
      expect(hasButton('Afficher le tarif')).toBe(true);

      await submit();
      http.expectNone((r) => r.method === 'POST' && r.url === OPERATOR_RIDES_URL);
      // Le bouton redemande une estimation, sans jamais envoyer de création.
      expectEstimate().flush(priceEstimate({ priceXof: -1, amountDueXof: -1 }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();
      await submit();
      http.expectNone((r) => r.method === 'POST' && r.url === OPERATOR_RIDES_URL);
      expectEstimate();
      expect(hasButton('Créer la course')).toBe(false);
    });
  });

  describe('création', () => {
    it('envoie la course avec l’estimation, le numéro E.164 et une Idempotency-Key', async () => {
      await render();
      await fillAndEstimate();
      await submit();

      const request = expectCreate();
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      expect(request.request.body).toEqual({
        priceEstimateId: '0193f0c2-0000-7000-8000-0000000000e5',
        customerPhone: E164_PHONE,
        customerName: 'Client DÉMO',
        pickup: { point: { lat: 12.5681, lng: -16.2719 }, label: 'Gare routière (démo)' },
        dropoff: { point: { lat: 12.5797, lng: -16.2654 }, label: 'Hôpital régional (démo)' },
      });
      // Volet occupé : pas de fermeture, annonce de l'enregistrement.
      expect(button('Fermer', drawer()).disabled).toBe(true);
      expect(text(drawer().querySelector('[data-fj-drawer-status]'))).toBe(
        'Enregistrement en cours…',
      );
      // Même libellé sur le bouton occupé et dans l'annonce du volet (anomalie #128).
      expect(text(drawer().querySelector('button[type="submit"]'))).toBe(
        'Enregistrement en cours…',
      );
      request.flush(CREATED, { status: 201, statusText: 'Created' });
      await settle();

      // Volet fermé, focus rendu au bouton d'ouverture, liste relue sans filtre.
      expect(root.querySelector('dialog')).toBeNull();
      expect(document.activeElement).toBe(button('Créer une course pour un client'));
      expect(text(root.querySelector('.notice-zone'))).toBe(
        'Course créée. Elle apparaît en tête de la liste, sans filtre.',
      );
      const reload = expectRides();
      expect(reload.request.params.has('status')).toBe(false);
      reload.flush({ items: [CREATED], nextCursor: null });
      await settle();
      expect(root.querySelector('[data-testid="ride-origin"]')?.textContent).toContain('Opérateur');
    });

    it('n’envoie pas de nom ni de libellé vides', async () => {
      await render();
      await open();
      await type('new-ride-phone', '+221770000000');
      await click(PICKUP);
      await click(DROPOFF);
      await submit();
      expectEstimate().flush(priceEstimate(), { status: 201, statusText: 'Created' });
      await settle();
      await submit();

      const request = expectCreate();
      expect(request.request.body).toEqual({
        priceEstimateId: '0193f0c2-0000-7000-8000-0000000000e5',
        customerPhone: E164_PHONE,
        pickup: { point: { lat: 12.5681, lng: -16.2719 } },
        dropoff: { point: { lat: 12.5797, lng: -16.2654 } },
      });
      request.flush(CREATED, { status: 201, statusText: 'Created' });
      await settle();
      expectRides().flush({ items: [CREATED], nextCursor: null });
    });

    it('renvoie la même clé après une coupure, et relit la liste à la fermeture', async () => {
      await render();
      await fillAndEstimate();
      await submit();
      const first = expectCreate();
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      const alert = drawer().querySelector('[data-fj-error-alert]');
      expect(alert?.textContent).toContain('Le serveur ne répond pas');
      expect(document.activeElement).toBe(alert);
      // Une seule annonce de l'échec : le message qui prend le focus (anomalie #128).
      expect(text(drawer().querySelector('[data-fj-drawer-status]'))).toBe('');

      await submit();
      const second = expectCreate();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      expect(second.request.body).toEqual(first.request.body);
      second.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      // La course a pu être créée : la liste est relue à la fermeture du volet.
      button('Fermer', drawer()).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      expectRides().flush({ items: [CREATED], nextCursor: null });
    });

    describe('repères en échec, puis tarif ou création en échec (anomalie #128)', () => {
      const LANDMARKS_URL = '/api/v1/places/landmarks';

      /** Volet rempli, liste des repères du départ ouverte et lecture en échec. */
      async function fillWithLandmarksFailure(): Promise<HTMLElement | null> {
        await fill();
        drawer()
          .querySelector<HTMLButtonElement>('[data-testid="pickup-landmarks-toggle"]')
          ?.click();
        await settle();
        http
          .expectOne((r) => r.method === 'GET' && r.url === LANDMARKS_URL)
          .error(new ProgressEvent('error'), { status: 0, statusText: '' });
        await settle();
        const landmarksAlert = drawer().querySelector<HTMLElement>(
          '[data-testid="pickup-landmarks"] [data-fj-error-alert]',
        );
        // L'échec des repères s'annonce de lui-même (`role="alert"`), une fois.
        expect(landmarksAlert?.getAttribute('role')).toBe('alert');
        return landmarksAlert;
      }

      function formAlert(): HTMLElement | undefined {
        return Array.from(drawer().querySelectorAll<HTMLElement>('[data-fj-error-alert]')).find(
          (alert) => !alert.closest('[data-testid="pickup-landmarks"]'),
        );
      }

      it('tarif en échec : le focus va au message du tarif, pas à celui des repères', async () => {
        await render();
        const landmarksAlert = await fillWithLandmarksFailure();
        await submit();
        expectEstimate().error(new ProgressEvent('error'), { status: 0, statusText: '' });
        await settle();

        const alert = formAlert();
        expect(text(alert)).toContain('Le serveur ne répond pas');
        expect(document.activeElement).toBe(alert);
        expect(document.activeElement).not.toBe(landmarksAlert);
        expect(alert?.getAttribute('role')).toBe('group');
        expect(Array.from(drawer().querySelectorAll('[role="alert"]'))).toEqual([landmarksAlert]);
        expect(status()).toBe('');
        expect(text(drawer().querySelector('[data-fj-drawer-status]'))).toBe('');
      });

      it('création en échec : le focus va au message de la création, seule annonce', async () => {
        await render();
        const landmarksAlert = await fillWithLandmarksFailure();
        await submit();
        expectEstimate().flush(priceEstimate(), { status: 201, statusText: 'Created' });
        await settle();
        await submit();
        // Même libellé sur le bouton occupé et dans l'annonce du volet.
        expect(text(drawer().querySelector('[data-fj-drawer-status]'))).toBe(
          text(drawer().querySelector('button[type="submit"]')),
        );
        expectCreate().error(new ProgressEvent('error'), { status: 0, statusText: '' });
        await settle();

        const alert = formAlert();
        expect(text(alert)).toContain('Le serveur ne répond pas');
        expect(document.activeElement).toBe(alert);
        expect(document.activeElement).not.toBe(landmarksAlert);
        expect(Array.from(drawer().querySelectorAll('[role="alert"]'))).toEqual([landmarksAlert]);
        expect(status()).toBe('');
        expect(text(drawer().querySelector('[data-fj-drawer-status]'))).toBe('');

        // Issue inconnue : la liste des courses est relue à la fermeture.
        button('Fermer', drawer()).click();
        await settle();
        expectRides().flush({ items: [], nextCursor: null });
      });
    });

    it('signale sous le champ un numéro refusé, sans recopier le message du serveur', async () => {
      await render();
      await fillAndEstimate();
      await submit();
      const first = expectCreate();
      const key = first.request.headers.get('Idempotency-Key');
      first.flush(
        problem(422, 'INVALID_PHONE_NUMBER', {
          detail: `Numéro ${E164_PHONE} invalide`,
          errors: [{ field: 'customerPhone', message: `${E164_PHONE} n'est pas valide` }],
        }),
        { status: 422, statusText: 'Unprocessable Entity' },
      );
      await settle();

      expect(field('new-ride-phone').getAttribute('aria-invalid')).toBe('true');
      expect(drawer().textContent).toContain('Le serveur a refusé ce numéro');
      // Le numéro n'apparaît dans aucun message.
      for (const node of Array.from(drawer().querySelectorAll('.alert, .field-error'))) {
        expect(node.textContent).not.toContain('770000000');
        expect(node.textContent).not.toContain('77 000 00 00');
      }

      // Refus mémorisé : un nouvel envoi, après correction, part avec une autre clé.
      await type('new-ride-phone', '77 000 00 01');
      expect(field('new-ride-phone').getAttribute('aria-invalid')).toBe('false');
      await submit();
      const second = expectCreate();
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(key);
      second.flush(CREATED, { status: 201, statusText: 'Created' });
      await settle();
      expectRides().flush({ items: [CREATED], nextCursor: null });
    });

    it('redemande le tarif quand l’estimation a expiré', async () => {
      await render();
      await fillAndEstimate();
      await submit();
      expectCreate().flush(problem(422, 'ESTIMATE_EXPIRED'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      expect(drawer().textContent).toContain("Le tarif affiché n'est plus valable");
      expect(drawer().querySelector('[data-testid="new-ride-price"]')).toBeNull();
      expect(hasButton('Afficher le tarif')).toBe(true);

      await submit();
      expectEstimate().flush(priceEstimate({ id: 'estimation-2' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();
      await submit();
      const request = expectCreate();
      expect(request.request.body.priceEstimateId).toBe('estimation-2');
      request.flush(CREATED, { status: 201, statusText: 'Created' });
      await settle();
      expectRides().flush({ items: [CREATED], nextCursor: null });
    });

    it.each([401, 403])(
      'un refus %i de l’envoi ferme le volet, efface la liste et n’envoie plus la saisie',
      async (status) => {
        await render();
        await fillAndEstimate();
        await submit();
        expectCreate().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();

        expect(root.querySelector('dialog')).toBeNull();
        expect(root.querySelector('fj-new-ride-form')).toBeNull();
        expect(root.querySelector('tbody')).toBeNull();
        expect(text(root)).not.toContain('Client DÉMO');
        expect(text(root)).not.toContain('77 000 00 00');
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
        expect(text(root.querySelector('.state-error p'))).toBe(
          status === 401
            ? "Votre session n'est plus valide. Reconnectez-vous pour continuer."
            : "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
        );
        if (status === 401) {
          expectNoBackHome(root);
          button('Se reconnecter').click();
          expect(auth.login).toHaveBeenCalled();
        } else {
          expectBackHome(root);
          expect(hasButton('Se reconnecter')).toBe(false);
        }
        expect(hasButton('Réessayer')).toBe(false);
        // Ni la création ni la liste ne sont renvoyées d'elles-mêmes.
        http.expectNone((r) => r.url === OPERATOR_RIDES_URL || r.url === RIDES_URL);
      },
    );

    it.each([401, 403])(
      'un refus %i de l’estimation du tarif produit le même état',
      async (status) => {
        await render();
        await fill();
        await submit();
        expectEstimate().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();

        expect(root.querySelector('dialog')).toBeNull();
        expect(root.querySelector('tbody')).toBeNull();
        expect(text(root)).not.toContain('Client DÉMO');
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
        if (status === 403) {
          expectBackHome(root);
        } else {
          expectNoBackHome(root);
        }
        http.expectNone((r) => r.url === OPERATOR_RIDES_URL || r.url === RIDES_URL);
      },
    );

    it('signale une requête encore en cours (409) et garde la même clé', async () => {
      await render();
      await fillAndEstimate();
      await submit();
      const first = expectCreate();
      const key = first.request.headers.get('Idempotency-Key');
      first.flush(problem(409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();
      expect(drawer().textContent).toContain('La demande précédente est encore en cours');

      await submit();
      const second = expectCreate();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      second.flush(CREATED, { status: 201, statusText: 'Created' });
      await settle();
      expectRides().flush({ items: [CREATED], nextCursor: null });
    });

    it('ne journalise ni ne stocke le numéro ni le nom du client, ni dans l’URL', async () => {
      const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((name) =>
        vi.spyOn(console, name).mockImplementation(() => undefined),
      );
      try {
        await render();
        await fillAndEstimate();
        await submit();
        expectCreate().error(new ProgressEvent('error'), { status: 0, statusText: '' });
        await settle();

        // Le numéro sous ses deux formes, et le nom saisi (aussi encodé, comme dans une URL).
        const personal = ['770000000', '77 000 00 00', 'Client DÉMO', encodeURIComponent('DÉMO')];
        const urls = [TestBed.inject(Router).url, window.location.href];
        for (const value of personal) {
          for (const spy of spies) {
            for (const call of spy.mock.calls) {
              expect(JSON.stringify(call)).not.toContain(value);
            }
          }
          for (const storage of [localStorage, sessionStorage]) {
            for (let index = 0; index < storage.length; index++) {
              const name = storage.key(index) ?? '';
              expect(`${name}=${storage.getItem(name)}`).not.toContain(value);
            }
          }
          for (const url of urls) {
            expect(url).not.toContain(value);
          }
        }
        expect(document.cookie).toBe('');
      } finally {
        spies.forEach((spy) => spy.mockRestore());
      }
    });
  });

  describe('réouverture du volet', () => {
    it('rouvre un volet vide après une annulation', async () => {
      await render();
      await fillAndEstimate();
      button('Annuler', drawer()).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();

      await open();
      expectEmptyForm();
      expect(document.activeElement).toBe(field('new-ride-phone'));
    });

    it('rouvre un volet vide après la création d’une course', async () => {
      await render();
      await fillAndEstimate();
      await submit();
      expectCreate().flush(CREATED, { status: 201, statusText: 'Created' });
      await settle();
      expectRides().flush({ items: [CREATED], nextCursor: null });
      await settle();
      expect(root.querySelector('dialog')).toBeNull();

      await open();
      expectEmptyForm();
      expect(document.activeElement).toBe(field('new-ride-phone'));
    });
  });
});
