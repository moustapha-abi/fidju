import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { problem } from '../../../../testing/fleet-fixtures';
import { priceEstimate } from '../../../../testing/pricing-fixtures';
import { FakePlaceMap, LANDMARKS, ride } from '../../../../testing/ride-fixtures';
import { LANDMARK_MAX_PAGES } from '../../../api/landmark-api.service';
import { Landmark } from '../../../api/ride.models';
import { provideI18n } from '../../../i18n/i18n';
import { Rides } from '../rides';
import { PLACE_MAP_FACTORY } from './place-map-adapter';
import { expectBackHome } from '../../../../testing/back-home';

const RIDES_URL = '/api/v1/rides';
const LANDMARKS_URL = '/api/v1/places/landmarks';
const ESTIMATES_URL = '/api/v1/pricing/estimates';
const OPERATOR_RIDES_URL = '/api/v1/operator/rides';
const COPYRIGHT_URL = 'https://www.openstreetmap.org/copyright';

const [AIRPORT, BUS_STATION, MARKET] = LANDMARKS;

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Courses : repères proposés dans « Nouvelle course »', () => {
  let fixture: ComponentFixture<Rides>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;
  let map: FakePlaceMap;

  async function render() {
    auth = new FakeAuthService(['OPERATOR']);
    map = new FakePlaceMap();
    TestBed.configureTestingModule({
      imports: [Rides],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
        { provide: PLACE_MAP_FACTORY, useValue: map.factory() },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Rides);
    root = fixture.nativeElement as HTMLElement;
    await settle();
    http
      .expectOne((r) => r.method === 'GET' && r.url === RIDES_URL)
      .flush({ items: [], nextCursor: null });
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectLandmarks(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === LANDMARKS_URL);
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

  function field(id: string): HTMLInputElement {
    return drawer().querySelector(`#${id}`) as HTMLInputElement;
  }

  function toggle(role: 'pickup' | 'dropoff'): HTMLButtonElement {
    return drawer().querySelector(`[data-testid="${role}-landmarks-toggle"]`) as HTMLButtonElement;
  }

  function panel(role: 'pickup' | 'dropoff'): HTMLElement | null {
    return drawer().querySelector(`[data-testid="${role}-landmarks"]`);
  }

  function search(role: 'pickup' | 'dropoff'): HTMLInputElement {
    return field(`new-ride-${role}-landmarks-search`);
  }

  function options(role: 'pickup' | 'dropoff'): HTMLButtonElement[] {
    return Array.from(panel(role)?.querySelectorAll<HTMLButtonElement>('li button') ?? []);
  }

  function status(): string {
    return text(drawer().querySelector('[data-testid="new-ride-status"]'));
  }

  async function openDrawer() {
    button('Créer une course pour un client').click();
    await settle();
  }

  async function openList(role: 'pickup' | 'dropoff') {
    toggle(role).click();
    await settle();
  }

  /** Volet ouvert et liste du lieu ouverte, avec les repères donnés (une seule page). */
  async function openWith(role: 'pickup' | 'dropoff', items: readonly Landmark[] = LANDMARKS) {
    await openDrawer();
    await openList(role);
    expectLandmarks().flush({ items, nextCursor: null });
    await settle();
  }

  async function typeSearch(role: 'pickup' | 'dropoff', value: string) {
    const input = search(role);
    input.value = value;
    input.dispatchEvent(new Event('input'));
    await settle();
  }

  async function key(target: HTMLElement, name: string): Promise<KeyboardEvent> {
    const event = new KeyboardEvent('keydown', { key: name, bubbles: true, cancelable: true });
    target.dispatchEvent(event);
    await settle();
    return event;
  }

  function attribution(role: 'pickup' | 'dropoff'): HTMLAnchorElement | null {
    return panel(role)?.querySelector<HTMLAnchorElement>(
      '[data-testid="landmarks-attribution"] a',
    ) as HTMLAnchorElement | null;
  }

  function expectAttribution(role: 'pickup' | 'dropoff') {
    const paragraph = panel(role)?.querySelector('[data-testid="landmarks-attribution"]');
    expect(text(paragraph)).toBe("Repères : © les contributeurs d'OpenStreetMap (nouvel onglet)");
    const link = attribution(role);
    expect(link?.getAttribute('href')).toBe(COPYRIGHT_URL);
    expect(link?.getAttribute('target')).toBe('_blank');
    expect(link?.getAttribute('rel')).toBe('noopener noreferrer');
    expect(text(link)).toBe("© les contributeurs d'OpenStreetMap (nouvel onglet)");
  }

  afterEach(() => http.verify());

  describe('chargement', () => {
    it('ne lit pas les repères à l’ouverture du volet : la carte suffit pour saisir', async () => {
      await render();
      await openDrawer();

      expect(toggle('pickup').getAttribute('aria-expanded')).toBe('false');
      expect(text(toggle('pickup'))).toBe('Choisir le départ parmi les repères');
      expect(text(toggle('dropoff'))).toBe('Choisir la destination parmi les repères');
      expect(panel('pickup')).toBeNull();
      // Aucune requête des repères : vérifié par `http.verify`.
    });

    it('lit la liste à la première ouverture, montre le chargement et met le focus sur la recherche', async () => {
      await render();
      await openDrawer();
      await openList('pickup');

      const request = expectLandmarks();
      expect(request.request.params.get('limit')).toBe('100');
      expect(toggle('pickup').getAttribute('aria-expanded')).toBe('true');
      // Même bouton, libellé de fermeture tant que la liste est ouverte.
      expect(text(toggle('pickup'))).toBe('Fermer la liste des repères');
      expect(toggle('pickup').getAttribute('aria-controls')).toBe('new-ride-pickup-landmarks');
      expect(panel('pickup')?.getAttribute('aria-label')).toBe('Repères pour le départ');
      expect(text(panel('pickup')?.querySelector('[role="status"]'))).toBe(
        'Chargement des repères…',
      );
      expect(document.activeElement).toBe(search('pickup'));
      expectAttribution('pickup');

      request.flush({ items: LANDMARKS, nextCursor: null });
      await settle();

      expect(options('pickup').map((option) => text(option))).toEqual([
        'Aéroport de Ziguinchor, Kansahoudi',
        'Gare routière de Ziguinchor, Goumel',
        'Marché Saint-Maur, Boucotte Est',
        'Rond-point Aline Sitoé Diatta',
      ]);
      expect(text(drawer().querySelector('#new-ride-pickup-landmarks-count'))).toBe(
        '4 repères proposés',
      );
      expectAttribution('pickup');
    });

    it('suit les pages de la liste jusqu’à la dernière', async () => {
      await render();
      await openDrawer();
      await openList('pickup');

      expectLandmarks().flush({ items: [AIRPORT, BUS_STATION], nextCursor: 'page-2' });
      const second = expectLandmarks();
      expect(second.request.params.get('cursor')).toBe('page-2');
      second.flush({ items: [MARKET], nextCursor: null });
      await settle();

      expect(options('pickup')).toHaveLength(3);
      expect(drawer().textContent).not.toContain('Liste limitée');
    });

    it('signale une liste arrêtée à la limite de pages', async () => {
      await render();
      await openDrawer();
      await openList('pickup');

      for (let page = 1; page <= LANDMARK_MAX_PAGES; page++) {
        expectLandmarks().flush({
          items: [{ ...MARKET, id: `l${page}` }],
          nextCursor: `page-${page + 1}`,
        });
      }
      await settle();

      expect(options('pickup')).toHaveLength(LANDMARK_MAX_PAGES);
      expect(text(panel('pickup')?.querySelector('[data-testid="landmarks-incomplete"]'))).toBe(
        "Liste limitée aux 1 000 premiers repères : si le lieu n'y est pas, placez-le sur la carte.",
      );
    });

    it('signale une liste arrêtée sur un curseur déjà reçu, sans parler de limite', async () => {
      await render();
      await openDrawer();
      await openList('pickup');

      expectLandmarks().flush({ items: [AIRPORT], nextCursor: 'boucle' });
      expectLandmarks().flush({ items: [MARKET], nextCursor: 'boucle' });
      await settle();

      expect(options('pickup')).toHaveLength(2);
      expect(text(panel('pickup')?.querySelector('[data-testid="landmarks-incomplete"]'))).toBe(
        "La liste des repères est incomplète : si le lieu n'y est pas, placez-le sur la carte.",
      );
      expect(text(panel('pickup'))).not.toContain('Liste limitée');
    });

    it('ne relit pas la liste en ouvrant celle de la destination', async () => {
      await render();
      await openWith('pickup');
      await openList('dropoff');

      // La liste du départ se ferme : une seule ouverte à la fois.
      expect(panel('pickup')).toBeNull();
      expect(toggle('pickup').getAttribute('aria-expanded')).toBe('false');
      expect(options('dropoff')).toHaveLength(LANDMARKS.length);
      expectAttribution('dropoff');
    });

    it('dit quand aucun repère n’est disponible', async () => {
      await render();
      await openWith('pickup', []);

      expect(options('pickup')).toHaveLength(0);
      expect(text(drawer().querySelector('#new-ride-pickup-landmarks-count'))).toBe(
        "Aucun repère n'est disponible pour l'instant. Placez le lieu sur la carte.",
      );
      expectAttribution('pickup');
    });
  });

  describe('recherche', () => {
    it('filtre par nom ou par quartier, sans accents, et annonce le nombre trouvé', async () => {
      await render();
      await openWith('pickup');

      await typeSearch('pickup', 'marche');
      expect(options('pickup').map((option) => text(option))).toEqual([
        'Marché Saint-Maur, Boucotte Est',
      ]);
      const count = drawer().querySelector('#new-ride-pickup-landmarks-count');
      expect(count?.getAttribute('role')).toBe('status');
      expect(text(count)).toBe('1 repère correspond à « marche »');

      await typeSearch('pickup', 'Goumel');
      expect(options('pickup').map((option) => text(option))).toEqual([
        'Gare routière de Ziguinchor, Goumel',
      ]);

      await typeSearch('pickup', 'ziguinchor');
      expect(text(count)).toBe('2 repères correspondent à « ziguinchor »');
      expect(search('pickup').getAttribute('aria-describedby')).toBe(
        'new-ride-pickup-landmarks-help new-ride-pickup-landmarks-count',
      );
    });

    it('dit qu’aucun repère ne correspond, et rappelle la carte', async () => {
      await render();
      await openWith('pickup');
      await typeSearch('pickup', 'stade');

      expect(options('pickup')).toHaveLength(0);
      expect(text(drawer().querySelector('#new-ride-pickup-landmarks-count'))).toBe(
        'Aucun repère ne correspond à « stade ». Essayez un autre nom ou un quartier, ou placez le lieu sur la carte.',
      );
      expectAttribution('pickup');
    });
  });

  describe('choix d’un repère', () => {
    it('place le point sur la carte, remplit le libellé et ferme la liste', async () => {
      await render();
      await openWith('pickup');
      options('pickup')[2].click();
      await settle();

      expect(map.points.pickup).toEqual([-16.275688, 12.574136]);
      // Seul le départ est placé : il est ramené dans la vue, sans cadrage des deux lieux.
      expect(map.revealed).toEqual([{ pickup: [-16.275688, 12.574136], dropoff: null }]);
      expect(field('new-ride-pickup-label').value).toBe('Marché Saint-Maur');
      expect(text(drawer().querySelector('[data-testid="pickup-point-state"]'))).toContain(
        'Placé sur la carte au repère « Marché Saint-Maur »',
      );
      expect(status()).toBe('Départ placé sur la carte au repère « Marché Saint-Maur ».');
      expect(panel('pickup')).toBeNull();
      expect(document.activeElement).toBe(toggle('pickup'));
      // La destination devient le lieu à placer sur la carte.
      expect(
        drawer().querySelector<HTMLInputElement>('input[type="radio"][value="dropoff"]')?.checked,
      ).toBe(true);
    });

    it('transmet landmarkId avec le libellé, et le retire si le point est replacé sur la carte', async () => {
      await render();
      await openWith('pickup');
      options('pickup')[2].click();
      await settle();
      await openList('dropoff');
      options('dropoff')[1].click();
      await settle();
      expect(status()).toBe(
        'Destination placée sur la carte au repère « Gare routière de Ziguinchor ».',
      );
      // Les deux lieux placés : la carte les cadre ensemble.
      expect(map.revealed.at(-1)).toEqual({
        pickup: [-16.275688, 12.574136],
        dropoff: [-16.26192, 12.583667],
      });

      const phone = field('new-ride-phone');
      phone.value = '77 000 00 00';
      phone.dispatchEvent(new Event('input'));
      await settle();

      drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      const estimate = http.expectOne((r) => r.method === 'POST' && r.url === ESTIMATES_URL);
      expect(estimate.request.body).toEqual({
        pickup: { lat: 12.574136, lng: -16.275688 },
        dropoff: { lat: 12.583667, lng: -16.26192 },
      });
      estimate.flush(
        priceEstimate({
          pickup: { lat: 12.574136, lng: -16.275688 },
          dropoff: { lat: 12.583667, lng: -16.26192 },
        }),
        { status: 201, statusText: 'Created' },
      );
      await settle();

      drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      const create = http.expectOne((r) => r.method === 'POST' && r.url === OPERATOR_RIDES_URL);
      expect(create.request.body.pickup).toEqual({
        point: { lat: 12.574136, lng: -16.275688 },
        label: 'Marché Saint-Maur',
        landmarkId: MARKET.id,
      });
      expect(create.request.body.dropoff).toEqual({
        point: { lat: 12.583667, lng: -16.26192 },
        label: 'Gare routière de Ziguinchor',
        landmarkId: BUS_STATION.id,
      });
      create.flush(ride({ origin: 'OPERATEUR', status: 'RECHERCHE' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === RIDES_URL)
        .flush({ items: [], nextCursor: null });
      await settle();
    });

    it('retire le repère quand le lieu est replacé par un clic sur la carte', async () => {
      await render();
      await openWith('pickup');
      options('pickup')[0].click();
      await settle();
      drawer()
        .querySelector<HTMLInputElement>('input[type="radio"][value="pickup"]')
        ?.dispatchEvent(new Event('change'));
      await settle();
      map.click([-16.27, 12.57]);
      await settle();

      expect(map.points.pickup).toEqual([-16.27, 12.57]);
      expect(text(drawer().querySelector('[data-testid="pickup-point-state"]'))).toBe(
        'D Placé sur la carte',
      );
      // Le libellé saisi reste : l'opérateur le corrige s'il le faut.
      expect(field('new-ride-pickup-label').value).toBe('Aéroport de Ziguinchor');
    });

    it('efface le tarif affiché quand un repère déplace le lieu', async () => {
      await render();
      await openDrawer();
      const phone = field('new-ride-phone');
      phone.value = '77 000 00 00';
      phone.dispatchEvent(new Event('input'));
      map.click([-16.27, 12.57]);
      map.click([-16.26, 12.58]);
      await settle();
      drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      http
        .expectOne((r) => r.method === 'POST' && r.url === ESTIMATES_URL)
        .flush(priceEstimate(), { status: 201, statusText: 'Created' });
      await settle();
      expect(drawer().querySelector('[data-testid="new-ride-price"]')).not.toBeNull();

      await openList('dropoff');
      expectLandmarks().flush({ items: LANDMARKS, nextCursor: null });
      await settle();
      options('dropoff')[3].click();
      await settle();

      expect(drawer().querySelector('[data-testid="new-ride-price"]')).toBeNull();
      expect(status()).toBe(
        'Destination déplacée au repère « Rond-point Aline Sitoé Diatta » : le tarif est effacé, affichez-le à nouveau.',
      );
    });
  });

  describe('erreurs', () => {
    it('dit en clair que la liste n’a pas pu être lue, sans texte du serveur, et réessaie', async () => {
      await render();
      await openDrawer();
      await openList('pickup');
      expectLandmarks().flush(
        problem(500, 'INTERNAL_ERROR', { detail: 'Détail interne du serveur', traceId: 'trace-1' }),
        { status: 500, statusText: 'Server Error' },
      );
      await settle();

      const alert = panel('pickup')?.querySelector('[data-fj-error-alert]');
      expect(alert?.getAttribute('role')).toBe('alert');
      expect(text(alert)).toContain(
        "La liste des repères n'a pas pu être chargée. Réessayez, ou placez le lieu sur la carte.",
      );
      expect(drawer().textContent).not.toContain('Détail interne du serveur');
      expect(drawer().textContent).not.toContain('INTERNAL_ERROR');
      expectAttribution('pickup');

      // La carte reste utilisable.
      map.click([-16.27, 12.57]);
      await settle();
      expect(map.points.pickup).toEqual([-16.27, 12.57]);

      button('Réessayer', panel('pickup') as HTMLElement).click();
      await settle();
      expectLandmarks().flush({ items: LANDMARKS, nextCursor: null });
      await settle();
      expect(options('pickup')).toHaveLength(LANDMARKS.length);
    });

    it('propose « Se reconnecter » quand la session a expiré (401)', async () => {
      await render();
      await openDrawer();
      await openList('pickup');
      expectLandmarks().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(panel('pickup')?.textContent).toContain(
        "Votre session n'est plus valide. Reconnectez-vous pour continuer.",
      );
      expect(() => button('Réessayer', panel('pickup') as HTMLElement)).toThrow();
      button('Se reconnecter', panel('pickup') as HTMLElement).click();
      expect(auth.login).toHaveBeenCalledTimes(1);
    });

    it('garde le message de droits sur un refus (403), sans « Réessayer »', async () => {
      await render();
      await openDrawer();
      await openList('pickup');
      expectLandmarks().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      const alert = panel('pickup')?.querySelector('[data-fj-error-alert]');
      expect(text(alert)).toContain(
        "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
      );
      expect(text(alert)).not.toContain("La liste des repères n'a pas pu être chargée.");
      expect(() => button('Réessayer', panel('pickup') as HTMLElement)).toThrow();
      expect(() => button('Se reconnecter', panel('pickup') as HTMLElement)).toThrow();
      expectAttribution('pickup');
      expectBackHome(panel('pickup') as HTMLElement);
    });

    it('dit que le serveur ne répond pas sans bloquer la saisie', async () => {
      await render();
      await openDrawer();
      await openList('dropoff');
      expectLandmarks().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      expect(panel('dropoff')?.textContent).toContain(
        "La liste des repères n'a pas pu être chargée.",
      );
      expect(button('Réessayer', panel('dropoff') as HTMLElement)).toBeTruthy();
    });
  });

  describe('pas de soumission depuis le sélecteur', () => {
    /** Compte les soumissions du formulaire « Nouvelle course ». */
    function watchSubmit(): () => number {
      let count = 0;
      drawer()
        .querySelector('form')
        ?.addEventListener('submit', () => count++);
      return () => count;
    }

    /** Volet ouvert, deux lieux placés sur la carte et tarif affiché. */
    async function withPrice() {
      await openDrawer();
      const phone = field('new-ride-phone');
      phone.value = '77 000 00 00';
      phone.dispatchEvent(new Event('input'));
      map.click([-16.27, 12.57]);
      map.click([-16.26, 12.58]);
      await settle();
      drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      http
        .expectOne((r) => r.method === 'POST' && r.url === ESTIMATES_URL)
        .flush(priceEstimate(), { status: 201, statusText: 'Created' });
      await settle();
      expect(drawer().querySelector('[data-testid="new-ride-price"]')).not.toBeNull();
    }

    function price(): Element | null {
      return drawer().querySelector('[data-testid="new-ride-price"]');
    }

    it('Entrée dans la recherche, avec des résultats et un tarif affiché, ne crée pas la course', async () => {
      await render();
      await withPrice();
      await openList('dropoff');
      expectLandmarks().flush({ items: LANDMARKS, nextCursor: null });
      await settle();
      const submits = watchSubmit();

      await typeSearch('dropoff', 'marche');
      const enter = await key(search('dropoff'), 'Enter');

      expect(enter.defaultPrevented).toBe(true);
      expect(submits()).toBe(0);
      // Aucun repère choisi implicitement : la liste reste ouverte, le lieu et le tarif restent.
      expect(panel('dropoff')).not.toBeNull();
      expect(options('dropoff')).toHaveLength(1);
      expect(map.points.dropoff).toEqual([-16.26, 12.58]);
      expect(price()).not.toBeNull();
      expect(document.activeElement).toBe(search('dropoff'));
      // Aucune création de course : vérifié par `http.verify`.
    });

    it('Entrée dans la recherche sans résultat ne soumet pas non plus', async () => {
      await render();
      await withPrice();
      await openList('pickup');
      expectLandmarks().flush({ items: LANDMARKS, nextCursor: null });
      await settle();
      const submits = watchSubmit();

      await typeSearch('pickup', 'stade');
      expect(options('pickup')).toHaveLength(0);
      const enter = await key(search('pickup'), 'Enter');

      expect(enter.defaultPrevented).toBe(true);
      expect(submits()).toBe(0);
      expect(price()).not.toBeNull();

      // Recherche vide (avant chargement compris) : même chose.
      await typeSearch('pickup', '');
      expect((await key(search('pickup'), 'Enter')).defaultPrevented).toBe(true);
      expect(submits()).toBe(0);
    });

    it('choisir un repère au clic ne soumet pas le formulaire', async () => {
      await render();
      await withPrice();
      await openList('dropoff');
      expectLandmarks().flush({ items: LANDMARKS, nextCursor: null });
      await settle();
      const submits = watchSubmit();

      options('dropoff')[2].click();
      await settle();

      expect(submits()).toBe(0);
      expect(map.points.dropoff).toEqual([-16.275688, 12.574136]);
      // Le lieu a changé : le tarif est effacé, aucune course créée.
      expect(price()).toBeNull();
    });

    it('choisir un repère à Entrée ne soumet pas le formulaire', async () => {
      await render();
      await withPrice();
      await openList('dropoff');
      expectLandmarks().flush({ items: LANDMARKS, nextCursor: null });
      await settle();
      const submits = watchSubmit();
      await key(search('dropoff'), 'ArrowDown');
      await key(options('dropoff')[0], 'ArrowDown');
      const option = options('dropoff')[1];
      expect(document.activeElement).toBe(option);

      // Entrée sur un bouton : le navigateur le déclenche (clic), ce que jsdom ne simule pas.
      const enter = await key(option, 'Enter');
      expect(enter.defaultPrevented).toBe(false);
      option.click();
      await settle();

      expect(submits()).toBe(0);
      expect(map.points.dropoff).toEqual([-16.26192, 12.583667]);
      expect(price()).toBeNull();
      expect(document.activeElement).toBe(toggle('dropoff'));
    });

    it('n’a que des boutons de type « button » dans le sélecteur', async () => {
      await render();
      await openDrawer();
      await openList('pickup');
      expectLandmarks().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();
      await openList('dropoff');
      // La liste est relue en échec ; un 401 fait apparaître « Se reconnecter ».
      expectLandmarks().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();
      expect(button('Se reconnecter', panel('dropoff') as HTMLElement)).toBeTruthy();
      const pickers = Array.from(drawer().querySelectorAll('fj-landmark-picker'));
      expect(pickers).toHaveLength(2);
      for (const picker of pickers) {
        for (const item of Array.from(picker.querySelectorAll('button'))) {
          expect(item.getAttribute('type')).toBe('button');
        }
      }

      toggle('dropoff').click();
      await settle();
      await openList('pickup');
      expectLandmarks().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();
      const retry = button('Réessayer', panel('pickup') as HTMLElement);
      expect(retry.getAttribute('type')).toBe('button');
    });
  });

  describe('clavier', () => {
    it('ne laisse qu’un arrêt de tabulation dans la liste et s’y déplace aux flèches', async () => {
      await render();
      await openWith('pickup');
      const items = () => options('pickup');

      expect(items().map((item) => item.getAttribute('tabindex'))).toEqual(['0', '-1', '-1', '-1']);

      const down = await key(search('pickup'), 'ArrowDown');
      expect(down.defaultPrevented).toBe(true);
      expect(document.activeElement).toBe(items()[0]);

      await key(items()[0], 'ArrowDown');
      expect(document.activeElement).toBe(items()[1]);
      expect(items().map((item) => item.getAttribute('tabindex'))).toEqual(['-1', '0', '-1', '-1']);

      await key(items()[1], 'End');
      expect(document.activeElement).toBe(items()[3]);
      await key(items()[3], 'ArrowDown');
      expect(document.activeElement).toBe(items()[3]);

      await key(items()[3], 'Home');
      expect(document.activeElement).toBe(items()[0]);
      await key(items()[0], 'ArrowUp');
      expect(document.activeElement).toBe(search('pickup'));
    });

    it('revient au premier repère trouvé après une nouvelle recherche', async () => {
      await render();
      await openWith('pickup');
      await key(search('pickup'), 'ArrowDown');
      await key(options('pickup')[0], 'End');

      await typeSearch('pickup', 'ziguinchor');
      expect(options('pickup').map((item) => item.getAttribute('tabindex'))).toEqual(['0', '-1']);
    });

    it('ferme la liste à Échap sans fermer le volet, focus sur son bouton', async () => {
      await render();
      await openWith('pickup');
      await key(search('pickup'), 'ArrowDown');

      const escape = await key(options('pickup')[0], 'Escape');

      expect(escape.defaultPrevented).toBe(true);
      expect(panel('pickup')).toBeNull();
      expect(root.querySelector('dialog')).not.toBeNull();
      expect(document.activeElement).toBe(toggle('pickup'));
      expect(toggle('pickup').getAttribute('aria-expanded')).toBe('false');
    });

    it('referme la liste avec son bouton, focus gardé', async () => {
      await render();
      await openWith('pickup');
      toggle('pickup').click();
      await settle();

      expect(panel('pickup')).toBeNull();
      expect(document.activeElement).toBe(toggle('pickup'));
      expect(toggle('pickup').getAttribute('aria-expanded')).toBe('false');
      expect(text(toggle('pickup'))).toBe('Choisir le départ parmi les repères');
    });

    it('propose des repères qui sont de vrais boutons, nommés par le nom et le quartier', async () => {
      await render();
      await openWith('pickup');

      const list = panel('pickup')?.querySelector('ul');
      expect(list?.getAttribute('aria-label')).toBe('Repères proposés pour le départ');
      for (const item of options('pickup')) {
        expect(item.tagName).toBe('BUTTON');
        expect(item.getAttribute('type')).toBe('button');
      }
      expect(root.textContent).not.toMatch(/\b(rides|errors|common)\.[a-zA-Z]/);
    });
  });
});
