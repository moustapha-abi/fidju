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
import { problem } from '../../../../testing/fleet-fixtures';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import {
  DRIVER_PAGE_SIZE,
  DRIVER_RATING_ROLES,
  DRIVER_READ_ROLES,
  DriversList,
} from './drivers-list';
import { expectBackHome, expectNoBackHome } from '../../../../testing/back-home';

const DRIVERS_URL = '/api/v1/drivers';
const PHONE = '+221770000042';

/** Chauffeur tel que le serveur l'envoie : avec numéro de téléphone et, au besoin, note moyenne. */
function wire(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return { ...driver(), phoneNumber: PHONE, ...overrides };
}

const AWA = wire({
  id: 'd-1',
  firstName: 'Awa',
  lastName: 'Badji',
  employeeNumber: 'CH-DEMO-01',
  availability: 'AVAILABLE',
  currentVehicle: { id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' },
  enabled: true,
  averageRating: 4.8,
});
const IBOU = wire({
  id: 'd-2',
  firstName: 'Ibou',
  lastName: 'Diatta',
  employeeNumber: 'CH-DEMO-02',
  availability: 'ON_RIDE',
  currentVehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: null },
  enabled: true,
  averageRating: 4,
});
const MODOU = wire({
  id: 'd-3',
  firstName: 'Modou',
  lastName: 'Sané',
  employeeNumber: 'CH-DEMO-03',
  availability: 'OFF_DUTY',
  currentShiftId: null,
  currentVehicle: null,
  enabled: false,
  averageRating: null,
});

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Chauffeurs et services : liste des chauffeurs', () => {
  let fixture: ComponentFixture<DriversList>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function render(roles: readonly BackofficeRole[] = ['OPERATOR']) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [DriversList],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(DriversList);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectDrivers(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === DRIVERS_URL);
  }

  async function load(
    roles: readonly BackofficeRole[] = ['OPERATOR'],
    items: unknown[] = [AWA, IBOU, MODOU],
    nextCursor: string | null = null,
  ) {
    await render(roles);
    expectDrivers().flush({ items, nextCursor });
    await settle();
  }

  function rows(): HTMLTableRowElement[] {
    return Array.from(root.querySelectorAll('tbody tr'));
  }

  function cells(index: number): string[] {
    return Array.from(rows()[index].querySelectorAll('th, td')).map((cell) => text(cell));
  }

  function headers(): string[] {
    return Array.from(root.querySelectorAll('thead th')).map((cell) => text(cell));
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

  async function chooseAvailability(value: string) {
    const field = root.querySelector('#driver-availability') as HTMLSelectElement;
    field.value = value;
    field.dispatchEvent(new Event('change'));
    await settle();
  }

  async function submitFilters() {
    root.querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  afterEach(() => {
    vi.useRealTimers();
    http.verify();
  });

  describe('liste', () => {
    it('annonce le chargement, puis demande la première page sans filtre', async () => {
      await render();
      // Une seule mention visible : l'état de chargement ; l'en-tête reste vide.
      const visible = Array.from(root.querySelectorAll('p:not(.visually-hidden)')).filter(
        (node) => text(node) === 'Chargement des chauffeurs…',
      );
      expect(visible).toHaveLength(1);
      expect(text(root.querySelector('[data-testid="drivers-summary"]'))).toBe('');

      const request = expectDrivers();
      expect(request.request.params.keys()).toEqual(['limit']);
      expect(request.request.params.get('limit')).toBe(String(DRIVER_PAGE_SIZE));
      request.flush({ items: [AWA, IBOU, MODOU], nextCursor: null });
      await settle();

      expect(root.textContent).not.toContain('Chargement des chauffeurs…');
      expect(rows()).toHaveLength(3);
    });

    it('affiche nom, matricule, disponibilité en texte, véhicule actuel et état du compte', async () => {
      await load();

      expect(headers()).toEqual([
        'Chauffeur',
        'Matricule',
        'Disponibilité',
        'Véhicule actuel',
        'Compte',
      ]);
      expect(cells(0)).toEqual([
        'Awa Badji',
        'CH-DEMO-01',
        'Disponible',
        'DEMO-ZG-01N° 01',
        'Actif',
      ]);
      const vehicleCell = rows()[0].querySelectorAll('td')[2];
      expect(text(vehicleCell.querySelector('.strong'))).toBe('DEMO-ZG-01');
      expect(text(vehicleCell.querySelector('.sub'))).toBe('N° 01');
      expect(cells(1)).toEqual(['Ibou Diatta', 'CH-DEMO-02', 'En course', 'DEMO-ZG-02', 'Actif']);
      expect(cells(2)).toEqual([
        'Modou Sané',
        'CH-DEMO-03',
        'Hors service',
        'Aucun véhicule',
        'Désactivé',
      ]);
      // Le nom est l'en-tête de ligne du tableau.
      expect(rows()[0].querySelector('th')?.getAttribute('scope')).toBe('row');
    });

    it('garde l’ordre du serveur (tri par nom), sans retrier', async () => {
      await load(['FLEET_MANAGER'], [MODOU, AWA, IBOU]);

      expect(rows().map((row) => text(row.querySelector('th')))).toEqual([
        'Modou Sané',
        'Awa Badji',
        'Ibou Diatta',
      ]);
    });

    it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN'])(
      'n’affiche jamais le numéro de téléphone (rôle %s)',
      async (role) => {
        await load([role]);
        expect(rows()).toHaveLength(3);
        expect(root.textContent).not.toContain(PHONE);
        expect(root.innerHTML).not.toContain('770000042');
      },
    );

    it('affiche une disponibilité hors contrat en texte, avec la pastille « inconnue »', async () => {
      await load(['OPERATOR'], [wire({ availability: 'PAUSE' }), AWA]);
      expect(cells(0)[2]).toBe('Disponibilité inconnue');
      const unknown = rows()[0].querySelector('.badge');
      expect(unknown?.classList).toContain('availability-unknown');
      expect(unknown?.classList).not.toContain('availability-PAUSE');
      expect(rows()[1].querySelector('.badge')?.classList).toContain('availability-AVAILABLE');
    });

    it('montre « Désactivé » en badge gris, sans rouge, et « Actif » en texte simple', async () => {
      await load();
      const disabled = rows()[2].querySelectorAll('td')[3];
      expect(disabled.querySelector('.badge.account-disabled')).not.toBeNull();
      const enabled = rows()[0].querySelectorAll('td')[3];
      expect(enabled.querySelector('.badge')).toBeNull();
      expect(text(enabled)).toBe('Actif');
    });

    it('résume et annonce le nombre de chauffeurs affichés', async () => {
      vi.useFakeTimers();
      await render();
      expectDrivers().flush({ items: [AWA, IBOU], nextCursor: null });
      await settle();
      vi.advanceTimersByTime(ANNOUNCE_DELAY_MS);
      await settle();

      expect(text(root.querySelector('[data-testid="drivers-summary"]'))).toMatch(
        /^2 chauffeurs affichés · liste lue le \d{2}\/\d{2}\/\d{4} · \d{2}:\d{2}$/,
      );
      const zone = root.querySelector('[data-testid="drivers-announce"]');
      expect(zone?.getAttribute('role')).toBe('status');
      expect(zone?.getAttribute('aria-live')).toBe('polite');
      expect(text(zone)).toMatch(/^2 chauffeurs affichés · liste lue le /);
      // Espace insécable devant le « · » : le séparateur ne commence jamais une ligne.
      expect(root.querySelector('[data-testid="drivers-summary"]')?.textContent).toContain(
        'affichés\u00a0· liste',
      );
    });

    it('relit la première page avec « Actualiser », au libellé accessible explicite', async () => {
      await load(['OPERATOR'], [AWA]);

      const refresh = root.querySelector('[data-testid="drivers-refresh"]') as HTMLButtonElement;
      expect(text(refresh)).toBe('Actualiser');
      expect(refresh.getAttribute('aria-label')).toBe('Actualiser la liste des chauffeurs');
      expect(refresh.classList).toContain('btn');
      refresh.click();
      await settle();
      const request = expectDrivers();
      expect(request.request.params.keys()).toEqual(['limit']);
      request.flush({ items: [AWA, IBOU], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(2);
    });

    it('affiche la liste vide', async () => {
      await load(['OPERATOR'], []);

      expect(root.querySelector('table')).toBeNull();
      expect(root.textContent).toContain('Aucun chauffeur enregistré pour le moment.');
      expect(hasButton('Effacer le filtre')).toBe(true); // bouton du formulaire seulement
      expect(root.querySelectorAll('.state-empty button')).toHaveLength(0);
    });

    it('n’affiche aucune clé de traduction brute', async () => {
      await load(['FLEET_MANAGER']);
      expect(root.textContent).not.toMatch(/shifts\.|common\.|auth\./);
    });
  });

  describe('filtre de disponibilité', () => {
    it('propose les disponibilités du contrat, en texte', async () => {
      await load();

      const options = Array.from(root.querySelectorAll('#driver-availability option')).map((o) =>
        text(o),
      );
      expect(options).toEqual([
        'Toutes les disponibilités',
        'Disponible',
        'En course',
        'Hors service',
      ]);
      const label = root.querySelector('label[for="driver-availability"]');
      expect(text(label)).toBe('Disponibilité');
    });

    it('envoie le filtre `availability` et affiche le vide filtré', async () => {
      await load();
      await chooseAvailability('ON_RIDE');
      await submitFilters();

      const request = expectDrivers();
      expect(request.request.params.get('availability')).toBe('ON_RIDE');
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({ items: [], nextCursor: null });
      await settle();

      expect(root.querySelector('table')).toBeNull();
      expect(text(root.querySelector('.state-empty p'))).toBe(
        'Aucun chauffeur ne correspond à ce filtre.',
      );
    });

    it('efface le filtre depuis le vide filtré et relit la liste complète', async () => {
      await load();
      await chooseAvailability('OFF_DUTY');
      await submitFilters();
      expectDrivers().flush({ items: [], nextCursor: null });
      await settle();

      const reset = root.querySelector('.state-empty button') as HTMLButtonElement;
      expect(text(reset)).toBe('Effacer le filtre');
      reset.click();
      await settle();
      const request = expectDrivers();
      expect(request.request.params.keys()).toEqual(['limit']);
      request.flush({ items: [AWA], nextCursor: null });
      await settle();

      expect((root.querySelector('#driver-availability') as HTMLSelectElement).value).toBe('');
      expect(rows()).toHaveLength(1);
    });

    it('garde le filtre avec « Actualiser »', async () => {
      await load();
      await chooseAvailability('AVAILABLE');
      await submitFilters();
      expectDrivers().flush({ items: [AWA], nextCursor: null });
      await settle();

      button('Actualiser').click();
      await settle();
      const request = expectDrivers();
      expect(request.request.params.get('availability')).toBe('AVAILABLE');
      request.flush({ items: [AWA], nextCursor: null });
    });
  });

  describe('pagination', () => {
    it('ajoute la page suivante avec le curseur et le filtre, puis retire « Afficher plus »', async () => {
      await load();
      await chooseAvailability('AVAILABLE');
      await submitFilters();
      expectDrivers().flush({ items: [AWA], nextCursor: 'curseur-2' });
      await settle();

      button('Afficher plus').click();
      await settle();
      const request = expectDrivers();
      expect(request.request.params.get('cursor')).toBe('curseur-2');
      expect(request.request.params.get('availability')).toBe('AVAILABLE');
      expect(request.request.params.get('limit')).toBe(String(DRIVER_PAGE_SIZE));
      request.flush({ items: [IBOU], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(2);
      expect(hasButton('Afficher plus')).toBe(false);
    });

    it.each([
      [403, false, true],
      [401, true, false],
      [500, true, false],
    ])(
      'un refus de la page suivante des chauffeurs (%i) : « Afficher plus » visible = %s, « Retour à l’accueil » = %s',
      async (status, moreVisible, backHome) => {
        await load(['OPERATOR'], [AWA], 'curseur-2');
        button('Afficher plus').click();
        await settle();
        expectDrivers().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'X'), {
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

    it('garde la liste après l’échec de la page suivante et réessaie la même page', async () => {
      await load(['OPERATOR'], [AWA], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      expectDrivers().error(new ProgressEvent('error'));
      await settle();

      expect(rows()).toHaveLength(1);
      expect(root.textContent).toContain('Le serveur ne répond pas');

      button('Réessayer').click();
      await settle();
      const retry = expectDrivers();
      expect(retry.request.params.get('cursor')).toBe('curseur-2');
      retry.flush({ items: [IBOU], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(2);
      expect(root.textContent).not.toContain('Le serveur ne répond pas');
    });
  });

  describe('erreurs', () => {
    it('signale une erreur réseau, en alerte, et recharge à la demande', async () => {
      await render();
      expectDrivers().error(new ProgressEvent('error'));
      await settle();

      const alert = root.querySelector('.state-error');
      expect(alert?.getAttribute('role')).toBe('alert');
      expect(text(alert?.querySelector('p'))).toBe(
        'Le serveur ne répond pas. Vérifiez la connexion, puis réessayez.',
      );
      button('Réessayer').click();
      await settle();
      expectDrivers().flush({ items: [AWA], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(1);
    });

    it('signale un refus 403 sans proposer de réessayer', async () => {
      await render();
      expectDrivers().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(root.querySelector('.state-error p'))).toContain("n'a pas le droit");
      expect(root.querySelector('.state-error button')).toBeNull();
      expectBackHome(root);
    });

    it('propose de se reconnecter sur un 401', async () => {
      await render();
      expectDrivers().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalledOnce();
      expectNoBackHome(root);
    });
  });

  describe('dossier (L1-DRV-03)', () => {
    it.each<BackofficeRole>(['FLEET_MANAGER', 'ADMIN'])(
      'mène au dossier de chaque chauffeur pour le rôle %s',
      async (role) => {
        await load([role]);
        const links = Array.from(root.querySelectorAll('[data-testid="drivers-file"]'));
        expect(links).toHaveLength(3);
        expect(links[0].getAttribute('href')).toBe('/chauffeurs-services/d-1/dossier');
        expect(links[0].getAttribute('aria-label')).toBe('Ouvrir le dossier de Awa Badji');
      },
    );

    it.each<BackofficeRole>(['OPERATOR', 'SUPPORT'])(
      'ne montre pas la colonne au rôle %s',
      async (role) => {
        await load([role]);
        expect(headers()).not.toContain('Dossier');
        expect(root.querySelector('[data-testid="drivers-file"]')).toBeNull();
      },
    );
  });

  describe('note moyenne (ADR 0033)', () => {
    it('reprend les rôles du contrat', () => {
      expect(DRIVER_READ_ROLES).toEqual(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN']);
      expect(DRIVER_RATING_ROLES).toEqual(['FLEET_MANAGER', 'ADMIN']);
    });

    it.each<BackofficeRole>(['FLEET_MANAGER', 'ADMIN'])(
      'affiche la colonne au rôle %s, au format « 4,8 ★ » avec un libellé accessible',
      async (role) => {
        await load([role]);

        expect(headers()).toEqual([
          'Chauffeur',
          'Matricule',
          'Disponibilité',
          'Véhicule actuel',
          'Compte',
          'Note moyenne',
          'Dossier',
        ]);
        const ratings = Array.from(root.querySelectorAll('[data-testid="drivers-rating"]'));
        expect(ratings).toHaveLength(3);

        const visible = ratings[0].querySelector('.rating');
        expect(visible?.getAttribute('aria-hidden')).toBe('true');
        expect(text(visible)).toBe('4,8');
        expect(visible?.querySelector('svg.star')).not.toBeNull();
        expect(text(ratings[0].querySelector('.visually-hidden'))).toBe('Note moyenne 4,8 sur 5');

        // Valeur entière reçue : une décimale, telle quelle.
        expect(text(ratings[1].querySelector('.rating'))).toBe('4,0');
        expect(text(ratings[1].querySelector('.visually-hidden'))).toBe('Note moyenne 4,0 sur 5');

        // Moins de 5 notes (`null`) : texte gris, et explication pour le lecteur d'écran.
        expect(ratings[2].querySelector('.rating')).toBeNull();
        const none = ratings[2].querySelector('[aria-hidden="true"]');
        expect(text(none)).toBe('Moins de 5 notes');
        expect(none?.classList).toContain('muted');
        expect(text(ratings[2])).not.toContain('—');
        expect(text(ratings[2].querySelector('.visually-hidden'))).toBe(
          'Pas de note moyenne : moins de 5 notes sur les 12 derniers mois',
        );
        const intro = root.querySelector('[data-testid="drivers-rating-intro"]');
        expect(intro).not.toBeNull();
        expect(text(intro)).not.toContain('—');
      },
    );

    it.each<BackofficeRole>(['OPERATOR', 'SUPPORT'])(
      'n’affiche ni colonne ni note au rôle %s, même si le champ arrive par erreur',
      async (role) => {
        await load([role]);

        expect(headers()).not.toContain('Note moyenne');
        expect(root.querySelector('[data-testid="drivers-rating"]')).toBeNull();
        expect(root.querySelector('[data-testid="drivers-rating-intro"]')).toBeNull();
        expect(root.querySelector('.star')).toBeNull();
        expect(root.textContent).not.toContain('4,8');
        expect(root.textContent).not.toContain('★');
        expect(root.textContent).not.toContain('Note moyenne');
        expect(cells(0)).toHaveLength(5);
      },
    );

    it('affiche la note maximale au format « 5,0 » avec son libellé accessible', async () => {
      await load(['ADMIN'], [wire({ averageRating: 5 })]);

      const rating = root.querySelector('[data-testid="drivers-rating"]');
      expect(text(rating?.querySelector('.rating'))).toBe('5,0');
      expect(text(rating?.querySelector('.visually-hidden'))).toBe('Note moyenne 5,0 sur 5');
    });

    it('n’arrondit jamais : une note qui n’est pas au dixième est hors contrat', async () => {
      await load(
        ['FLEET_MANAGER'],
        [wire({ averageRating: 4.75 }), wire({ id: 'd-9', averageRating: 4.3 })],
      );

      const ratings = Array.from(root.querySelectorAll('[data-testid="drivers-rating"]'));
      expect(text(ratings[0].querySelector('[aria-hidden="true"]'))).toBe('Moins de 5 notes');
      expect(root.textContent).not.toContain('4,8');
      expect(root.textContent).not.toContain('4,7');
      expect(text(ratings[1].querySelector('.rating'))).toBe('4,3');
    });

    it('ne trie jamais sur la note : aucun en-tête triable, ordre du serveur gardé', async () => {
      await load(['ADMIN'], [MODOU, IBOU, AWA]);

      expect(root.querySelectorAll('thead button, th[aria-sort]')).toHaveLength(0);
      expect(rows().map((row) => row.getAttribute('data-driver'))).toEqual(['d-3', 'd-2', 'd-1']);
    });
  });
});
