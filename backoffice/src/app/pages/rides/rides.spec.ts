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

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../testing/fake-realtime';
import { problem } from '../../../testing/fleet-fixtures';
import { anonymizedRide, ride } from '../../../testing/ride-fixtures';
import { DriverSummary, Ride, RIDE_STATUSES } from '../../api/ride.models';
import { routes } from '../../app.routes';
import { roleGuard } from '../../auth/auth.guards';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { CreatedRideHandoff } from './created-ride-handoff';
import { KnownRides } from './ride-feed';
import { RidesPage } from './rides-page';
import { formatPhoneNumber } from './ride-format';
import { FLEET_RIDES_TOPIC } from '../../realtime/realtime.service';
import {
  RIDE_PAGE_SIZE,
  RIDE_READ_ROLES,
  Rides,
  RIDES_PUSH_ANNOUNCE_MS,
  RIDES_REFRESH_SECONDS,
} from './rides';
import { expectBackHome, expectNoBackHome } from '../../../testing/back-home';
import { discardSupportAlerts } from '../../../testing/support-banner';

const RIDES_URL = '/api/v1/rides';

/** Course hélée en cours, sans destination ni client (cas le plus fréquent). */
const HAILED = ride({
  id: 'r-3',
  origin: 'HELEE',
  status: 'EN_COURSE',
  passenger: null,
  vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' },
  pickup: { point: { lat: 12.5612, lng: -16.2733 }, label: 'Lyndiane (démo)' },
  dropoff: null,
  announcedPriceXof: 500,
  amountDueXof: 500,
  createdAt: '2026-10-31T10:12:00Z',
});

/** Course saisie par l'opérateur, sans chauffeur : à attribuer. */
const OPERATOR = ride({
  id: 'r-2',
  origin: 'OPERATEUR',
  status: 'DISPATCH_OPERATEUR',
  passenger: { id: null, displayName: 'Client DÉMO', phoneNumber: '+221770000001' },
  vehicle: null,
  driver: null,
  announcedPriceXof: 500,
  amountDueXof: 500,
  createdAt: '2026-10-31T09:40:00Z',
});

/** Course de l'app, payée, avec une réduction ; le chauffeur porte une note qui ne doit pas sortir. */
const PAID = ride({
  id: 'r-1',
  origin: 'APP',
  status: 'PAYEE',
  passenger: { id: 'p-1', displayName: 'Passager DÉMO', phoneNumber: null },
  // Champ hors du type du client : on vérifie qu'il n'est pas affiché s'il arrive quand même.
  driver: { id: 'd-1', firstName: 'Modou', lastName: 'DÉMO', averageRating: 4.8 } as DriverSummary,
  announcedPriceXof: 500,
  discountXof: 100,
  amountDueXof: 400,
  createdAt: '2026-10-30T18:05:00Z',
});

/** Texte rendu et tous les noms accessibles (`aria-label`) d'un élément. */
function exposed(node: Element): string {
  const labels = Array.from(node.querySelectorAll('[aria-label]')).map((item) =>
    item.getAttribute('aria-label'),
  );
  return `${node.textContent} ${labels.join(' ')}`;
}

/** Valeurs qui doivent rester invisibles quand `anonymizedAt` est renseigné, même si servies. */
const LEAKS = ['LEAK-', '77 000 99 99', '770009999'];

function expectNoLeak(node: Element): void {
  const shown = exposed(node);
  for (const leak of LEAKS) {
    expect(shown).not.toContain(leak);
  }
}

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

/** Espace insécable U+00A0 des textes français (devant « : », dans les guillemets). */
const NBSP = '\u00a0';

/** Texte tel qu'écrit : espaces ordinaires réduites, espaces insécables gardées. */
function typed(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/[ \t\n\r]+/g, ' ').trim();
}

/** Texte vu à l'écran : sans les libellés réservés aux lecteurs d'écran ni les décors. */
function visible(node: Element | null | undefined): string {
  if (!node) {
    return '';
  }
  const copy = node.cloneNode(true) as Element;
  copy.querySelectorAll('.visually-hidden, [aria-hidden="true"]').forEach((item) => item.remove());
  return text(copy);
}

describe('Courses : liste', () => {
  let fixture: ComponentFixture<Rides>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;
  let realtime: FakeRealtimeService;

  async function render(
    roles: readonly BackofficeRole[] = ['OPERATOR'],
    beforeCreate: () => void = () => undefined,
  ) {
    auth = new FakeAuthService(roles);
    realtime = new FakeRealtimeService();
    TestBed.configureTestingModule({
      imports: [Rides],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
        provideFakeRealtime(realtime),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    beforeCreate();
    fixture = TestBed.createComponent(Rides);
    root = fixture.nativeElement as HTMLElement;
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

  async function load(items: Ride[] = [HAILED, OPERATOR, PAID], nextCursor: string | null = null) {
    await render();
    expectRides().flush({ items, nextCursor });
    await settle();
  }

  function rows(): string[] {
    return Array.from(root.querySelectorAll('tbody tr')).map((row) => text(row));
  }

  function cells(index: number): string[] {
    const row = root.querySelectorAll('tbody tr')[index];
    return Array.from(row.querySelectorAll('th, td')).map((cell) => visible(cell));
  }

  function cell(index: number, testId: string): string {
    const row = root.querySelectorAll('tbody tr')[index];
    return visible(row.querySelector(`[data-testid="${testId}"]`));
  }

  /** Textes des lignes d'une cellule (éléments `span` empilés). */
  function lines(index: number, testId: string): string[] {
    const row = root.querySelectorAll('tbody tr')[index];
    return Array.from(row.querySelectorAll(`[data-testid="${testId}"] > span`)).map(text);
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

  async function chooseStatus(value: string) {
    const field = root.querySelector('#ride-status') as HTMLSelectElement;
    field.value = value;
    field.dispatchEvent(new Event('change'));
    await settle();
  }

  async function submitFilters() {
    root.querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  function summaryText(): string {
    return text(root.querySelector('[data-testid="rides-summary"]'));
  }

  /**
   * Zone `aria-live` du bloc, seule annoncée au lecteur d'écran, lue après le délai d'écriture
   * du message (`ANNOUNCE_DELAY_MS`).
   */
  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    const zone = root.querySelector('[data-testid="rides-announce"]');
    expect(zone?.getAttribute('role')).toBe('status');
    expect(zone?.getAttribute('aria-live')).toBe('polite');
    return text(zone);
  }

  afterEach(() => {
    // Les paiements d'une course, lus à l'ouverture du volet, ont leur suite (`ride-payments.spec.ts`).
    http.match((r) => r.url.endsWith('/payments'));
    discardSupportAlerts(http);
    http.verify();
  });

  describe('affichage', () => {
    it('annonce le chargement, puis demande la première page avec la taille prévue', async () => {
      await render();
      const summary = root.querySelector('[data-testid="rides-summary"]');
      // Le résumé visible n'est pas annoncé : la zone d'annonce du bloc s'en charge.
      expect(summary?.getAttribute('aria-live')).toBeNull();
      expect(text(summary)).toBe('Chargement des courses…');
      expect(await announced()).toBe('Chargement des courses…');
      // Le bouton reste actif (le focus clavier n'est pas perdu pendant la lecture).
      expect(button('Actualiser').disabled).toBe(false);

      const request = expectRides();
      expect(request.request.params.keys()).toEqual(['limit']);
      expect(request.request.params.get('limit')).toBe(String(RIDE_PAGE_SIZE));
      request.flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(2);
      expect(text(summary)).toMatch(
        /^2 courses affichées · liste lue le \d{2}\/\d{2}\/\d{4} · \d{2}:\d{2}$/,
      );
      expect(await announced()).toBe(text(summary));
      expect(button('Actualiser').disabled).toBe(false);
    });

    it('affiche une course hélée sans destination ni client', async () => {
      await load();

      expect(lines(0, 'ride-driver')).toEqual(['DEMO-ZG-02', 'N° 02']);
      expect(cells(0)).toEqual([
        '31/10/2026 · 10:12',
        'En course',
        'Hélée',
        'Lyndiane (démo) Destination non saisie',
        '—',
        'DEMO-ZG-02N° 02',
        '500 FCFA',
      ]);
      expect(cell(0, 'ride-pickup')).toBe('Lyndiane (démo)');
      expect(cell(0, 'ride-dropoff')).toBe('Destination non saisie');
      // « non saisie » ne se coupe pas : « saisie » ne reste jamais seul sur sa ligne.
      expect(typed(root.querySelector('tbody tr .no-dropoff'))).toBe(
        `Destination non${NBSP}saisie`,
      );
      // Lecteur d'écran : chaque ligne du trajet est annoncée par son libellé.
      const row = root.querySelectorAll('tbody tr')[0];
      expect(
        Array.from(row.querySelectorAll('.place .visually-hidden')).map((label) => text(label)),
      ).toEqual(['Départ :', 'Destination :']);
    });

    it('affiche une course anonymisée sans erreur, avec la mention, à côté d’une course normale', async () => {
      const anonymized = anonymizedRide({
        id: 'r-anon',
        origin: 'OPERATEUR',
        status: 'PAYEE',
        createdAt: '2026-10-01T09:40:00Z',
        anonymizedAt: '2027-10-02T03:00:00Z',
      });
      expect('pickup' in anonymized).toBe(false);
      await load([HAILED, anonymized]);

      expect(cell(1, 'ride-erased-trip')).toBe('Effacé (course anonymisée)');
      expect(cell(1, 'ride-customer')).toBe('Effacé (course anonymisée)');
      expect(cell(1, 'ride-anonymized')).toContain('Course anonymisée le 02/10/2027');
      expect(cell(1, 'ride-pickup')).toBe('');
      expect(rows()[1]).not.toContain('undefined');
      expect(rows()[1]).not.toContain('Destination non saisie');
      expect(rows()[1]).not.toContain('Lieu sans libellé');
      // Le prix et le chauffeur sont gardés.
      expect(cell(1, 'ride-price')).toBe('500 FCFA');
      // La course normale garde son affichage, sans mention.
      expect(cell(0, 'ride-pickup')).toBe('Lyndiane (démo)');
      expect(root.querySelectorAll('[data-testid="ride-anonymized"]').length).toBe(1);
    });

    it('ne lit jamais les valeurs restantes d’une course marquée anonymisée : ni texte, ni aria-label', async () => {
      const leaky = ride({
        id: 'r-leak',
        origin: 'OPERATEUR',
        status: 'ANNULEE',
        anonymizedAt: '2027-11-01T03:00:00Z',
        passenger: { id: 'p-1', displayName: 'LEAK-NOM', phoneNumber: '+221770009999' },
        pickup: { point: { lat: 12.5, lng: -16.2 }, label: 'LEAK-DEPART' },
        dropoff: { point: { lat: 12.6, lng: -16.3 }, label: 'LEAK-ARRIVEE' },
        cancellation: {
          cancelledBy: { userId: 'u-9', role: 'OPERATOR', displayName: null },
          reason: 'LEAK-MOTIF',
          fromStatus: 'DEMANDEE',
          cancelledAt: '2026-10-31T09:52:00Z',
        },
      });
      await load([leaky]);

      expect(cell(0, 'ride-erased-trip')).toBe('Effacé (course anonymisée)');
      expect(cell(0, 'ride-customer')).toBe('Effacé (course anonymisée)');
      expectNoLeak(root);
    });

    it('garde l’affichage d’une course hélée sans destination quand elle n’est pas anonymisée', async () => {
      await load([HAILED]);

      expect(cell(0, 'ride-dropoff')).toBe('Destination non saisie');
      expect(root.querySelector('[data-testid="ride-erased-trip"]')).toBeNull();
      expect(root.querySelector('[data-testid="ride-anonymized"]')).toBeNull();
    });

    it('affiche une course opérateur à attribuer, avec le client et son numéro servis par l’API', async () => {
      await load();

      expect(cell(1, 'ride-status')).toBe('À attribuer');
      expect(cell(1, 'ride-origin')).toBe('Opérateur');
      expect(lines(1, 'ride-customer')).toEqual(['Client DÉMO', '+221 77 000 00 01']);
      expect(cell(1, 'ride-driver')).toBe('Non attribuée');
      expect(cell(1, 'ride-dropoff')).toBe('Hôpital régional (démo)');
    });

    it('affiche le chauffeur et le véhicule, sans jamais la note du chauffeur (ADR 0033)', async () => {
      await load();

      expect(cell(2, 'ride-origin')).toBe('App');
      expect(cell(2, 'ride-status')).toBe('Payée');
      expect(lines(2, 'ride-driver')).toEqual(['Modou DÉMO', 'DEMO-ZG-01', 'N° 01']);
      expect(cell(2, 'ride-customer')).toBe('Passager DÉMO');
      expect(root.textContent).not.toMatch(/4[,.]8|★|note/i);
    });

    it('n’affiche aucune coordonnée brute', async () => {
      await load();

      expect(root.textContent).not.toMatch(/12[.,]5\d|-?16[.,]2\d|lat|lng/);
    });

    it('rend chaque statut du contrat par son libellé français', async () => {
      await load(RIDE_STATUSES.map((status, index) => ride({ id: `r-${index}`, status })));

      expect(Array.from(root.querySelectorAll('[data-testid="ride-status"]')).map(text)).toEqual([
        'Demandée',
        "Recherche d'un chauffeur",
        'À attribuer',
        'Acceptée',
        'Sur place',
        'En course',
        'Terminée',
        'Payée',
        'Annulée',
      ]);
    });

    it('rend un statut ou une origine inconnus par un libellé fixe', async () => {
      await load([ride({ status: 'NOUVEAU' as never, origin: 'AUTRE' as never })]);

      expect(cell(0, 'ride-status')).toBe('Statut inconnu');
      expect(cell(0, 'ride-origin')).toBe('Origine inconnue');
    });

    it('affiche le prix annoncé en FCFA entiers avec séparateur des milliers, et le montant dû', async () => {
      await load([
        OPERATOR,
        PAID,
        ride({ id: 'r-big', announcedPriceXof: 1_234_567, amountDueXof: 1_234_567 }),
      ]);

      // Tarif unique (ADR 0007) : 500 FCFA ; la troisième course vérifie les milliers.
      expect(cell(0, 'ride-price')).toBe('500 FCFA');
      // Espace insécable fine des milliers et espace insécable avant l'unité (charte).
      const big = root.querySelectorAll('[data-testid="ride-price"] .strong')[2];
      expect(big?.textContent?.trim()).toBe('1\u202f234\u202f567\u00a0FCFA');
      expect(lines(1, 'ride-price')).toEqual(['500 FCFA', 'Dû : 400 FCFA']);
      expect(cell(2, 'ride-price')).toBe('1 234 567 FCFA');
    });

    it('n’affiche jamais un montant arrondi ou invalide', async () => {
      await load([
        ride({ id: 'r-a', announcedPriceXof: 500.5 }),
        ride({ id: 'r-b', announcedPriceXof: Number.MAX_SAFE_INTEGER + 2 }),
        ride({ id: 'r-c', announcedPriceXof: 0, amountDueXof: 0 }),
      ]);

      expect(cell(0, 'ride-price')).toBe('Montant non affichable');
      expect(cell(1, 'ride-price')).toBe('Montant non affichable');
      expect(cell(2, 'ride-price')).toBe('0 FCFA');
    });

    it('affiche l’heure de création dans le fuseau Africa/Dakar, pas dans celui du poste', async () => {
      await load([ride({ createdAt: '2026-10-30T22:45:00-02:00' })]);

      // 22:45 à UTC−2 : 00:45 le lendemain à Dakar (UTC+0).
      expect(cells(0)[0]).toBe('31/10/2026 · 00:45');
    });

    it('distingue un lieu sans libellé d’une destination non saisie', async () => {
      await load([
        ride({
          pickup: { point: { lat: 12.56, lng: -16.27 }, label: null },
          dropoff: { point: { lat: 12.57, lng: -16.26 }, label: '  ' },
        }),
      ]);

      expect(cell(0, 'ride-pickup')).toBe('Lieu sans libellé');
      expect(cell(0, 'ride-dropoff')).toBe('Lieu sans libellé');
    });

    it('garde l’ordre du serveur : création décroissante', async () => {
      await load();

      expect(rows().map((row) => row.slice(0, 18))).toEqual([
        '31/10/2026 · 10:12',
        '31/10/2026 · 09:40',
        '30/10/2026 · 18:05',
      ]);
    });

    it('présente un tableau accessible : légende, en-têtes de colonne et de ligne', async () => {
      await load();

      expect(text(root.querySelector('caption'))).toBe(
        'Courses, de la plus récemment créée à la plus ancienne',
      );
      expect(
        Array.from(root.querySelectorAll('thead th')).map((th) => th.getAttribute('scope')),
      ).toEqual(Array(7).fill('col'));
      expect(root.querySelector('tbody th')?.getAttribute('scope')).toBe('row');
      const region = root.querySelector('.table-scroll');
      expect(region?.getAttribute('tabindex')).toBe('0');
      expect(region?.getAttribute('aria-label')).toBe('Liste des courses');
    });

    it('ne journalise aucune donnée de la course dans la console', async () => {
      const spies = (['log', 'info', 'debug', 'warn', 'error'] as const).map((name) =>
        vi.spyOn(console, name).mockImplementation(() => undefined),
      );
      await load();
      for (const spy of spies) {
        expect(spy).not.toHaveBeenCalled();
        spy.mockRestore();
      }
    });

    it('n’affiche aucune clé de traduction brute', async () => {
      await load();
      expect(root.textContent).not.toMatch(/rides\.|nav\.|common\./);
    });

    it('affiche la liste vide', async () => {
      await load([]);

      expect(root.querySelector('table')).toBeNull();
      expect(root.textContent).toContain('Aucune course enregistrée pour le moment.');
      expect(text(root.querySelector('[data-testid="rides-summary"]'))).toMatch(
        /^Aucune course affichée · liste lue le /,
      );
    });
  });

  describe('course créée depuis « Flotte en direct » (L1-RID-02)', () => {
    it('affiche une seule fois le message de création, avec la liste sans filtre', async () => {
      await render(['OPERATOR'], () => TestBed.inject(CreatedRideHandoff).leave());
      expectRides().flush({ items: [OPERATOR], nextCursor: null });
      await settle();
      const zone = root.querySelector('.notice-zone');
      expect(zone?.getAttribute('role')).toBe('status');
      expect(text(zone)).toBe('Course créée. Elle apparaît en tête de la liste, sans filtre.');
      expect(root.querySelectorAll('.alert-success')).toHaveLength(1);
      expect(rows()).toHaveLength(1);

      // « Courses » rouvert : le message n'est plus dû.
      fixture.destroy();
      const again = TestBed.createComponent(Rides);
      again.detectChanges();
      await again.whenStable();
      again.detectChanges();
      expectRides().flush({ items: [OPERATOR], nextCursor: null });
      expect(text((again.nativeElement as HTMLElement).querySelector('.notice-zone'))).toBe('');
    });
  });

  describe('actualisation', () => {
    it('relit la première page avec le filtre appliqué et remplace la liste', async () => {
      await load([HAILED, OPERATOR], 'curseur-2');
      await chooseStatus('EN_COURSE');
      await submitFilters();
      expectRides().flush({ items: [HAILED], nextCursor: null });
      await settle();

      button('Actualiser').click();
      await settle();
      const request = expectRides();
      expect(request.request.params.getAll('status')).toEqual(['EN_COURSE']);
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({
        items: [ride({ id: 'r-new', status: 'EN_COURSE', createdAt: '2026-10-31T10:30:00Z' })],
        nextCursor: null,
      });
      await settle();

      expect(rows()).toHaveLength(1);
      expect(cells(0)[0]).toBe('31/10/2026 · 10:30');
      expect(text(root.querySelector('[data-testid="rides-summary"]'))).toMatch(
        /^1 course affichée · /,
      );
    });

    it('abandonne une page suivante en cours : ses lignes ne rejoignent pas la liste relue', async () => {
      await load([HAILED], 'curseur-2');
      button('Afficher plus').click();
      await settle();
      const pending = expectRides();

      button('Actualiser').click();
      await settle();
      expect(pending.cancelled).toBe(true);
      expectRides().flush({ items: [OPERATOR], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(1);
      expect(cell(0, 'ride-origin')).toBe('Opérateur');
    });
  });

  describe('« Afficher plus » refusé', () => {
    async function refuseMore(status: number, code: string) {
      await load([HAILED], 'curseur-2');
      button('Afficher plus').click();
      await settle();
      expectRides().flush(problem(status, code), { status, statusText: 'Refus' });
      await settle();
    }

    it('403 : traité comme tout refus d’accès (#461) : liste vidée, « Retour à l’accueil », ni « Réessayer » ni « Afficher plus »', async () => {
      await refuseMore(403, 'FORBIDDEN');

      expect(rows()).toHaveLength(0);
      expect(root.querySelector('tbody')).toBeNull();
      expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
      expectBackHome(root);
      expect(hasButton('Réessayer')).toBe(false);
      expect(hasButton('Afficher plus')).toBe(false);
      expect(root.querySelector('.more-error')).toBeNull();
    });

    it('401 (#461) : liste vidée, « Se reconnecter », sans « Retour à l’accueil » ni « Afficher plus »', async () => {
      await refuseMore(401, 'UNAUTHENTICATED');

      expect(rows()).toHaveLength(0);
      expectNoBackHome(root);
      expect(hasButton('Se reconnecter')).toBe(true);
      expect(hasButton('Afficher plus')).toBe(false);
    });

    it('5xx : « Réessayer », sans « Retour à l’accueil »', async () => {
      await refuseMore(500, 'INTERNAL_ERROR');

      expectNoBackHome(root);
      expect(hasButton('Réessayer')).toBe(true);
      expect(hasButton('Afficher plus')).toBe(true);
      // Autre erreur : liste et direct conservés (#461).
      expect(rows()).toHaveLength(1);
      expect(realtime.listeners).toBe(1);
      expect(realtime.sessionListeners).toBe(1);
    });
  });

  describe('relecture automatique', () => {
    beforeEach(() => {
      vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] });
    });

    afterEach(() => {
      vi.useRealTimers();
    });

    /** Un tour du minuteur de relecture automatique. */
    async function tick() {
      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
      await settle();
    }

    const AUTO_FAILED = `La dernière relecture automatique a échoué${NBSP}: les courses affichées peuvent ne plus être à jour.`;

    /**
     * Relève les changements de la zone d'annonce à partir de maintenant. Le lecteur d'écran ne
     * réannonce un message que si la zone change ; aucun changement veut dire aucune annonce.
     */
    function watchAnnounce(): () => Promise<MutationRecord[]> {
      const zone = root.querySelector('[data-testid="rides-announce"]');
      if (!zone) {
        throw new Error('Zone d’annonce introuvable');
      }
      // Les relevés livrés au rappel entre deux rendus sont gardés, puis complétés à la fin.
      const records: MutationRecord[] = [];
      const observer = new MutationObserver((batch) => records.push(...batch));
      observer.observe(zone, { childList: true, subtree: true, characterData: true });
      return async () => {
        await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
        await settle();
        records.push(...observer.takeRecords());
        observer.disconnect();
        return records;
      };
    }

    /** Texte des nœuds ajoutés dans la zone d'annonce. */
    function addedText(records: MutationRecord[]): string {
      return records
        .flatMap((record) => Array.from(record.addedNodes))
        .map((node) => node.textContent ?? '')
        .join(' ')
        .replace(/\s+/g, ' ')
        .trim();
    }

    function cancelAction(rideId: string): HTMLButtonElement | null {
      return root.querySelector<HTMLButtonElement>(`[data-cancel-ride="${rideId}"]`);
    }

    function drawer(): HTMLDialogElement {
      const dialog = root.querySelector('dialog');
      if (!dialog) {
        throw new Error('Volet fermé');
      }
      return dialog;
    }

    function drawerButton(label: string): HTMLButtonElement {
      const found = Array.from(drawer().querySelectorAll('button')).find(
        (item) => text(item) === label,
      );
      if (!found) {
        throw new Error(`Bouton du volet introuvable : ${label}`);
      }
      return found;
    }

    async function openCancel(rideId = OPERATOR.id) {
      const opener = cancelAction(rideId);
      if (!opener) {
        throw new Error(`Pas d’action d’annulation : ${rideId}`);
      }
      opener.focus();
      opener.click();
      await settle();
    }

    const NEW_RIDE = ride({
      id: 'r-4',
      origin: 'APP',
      status: 'RECHERCHE',
      createdAt: '2026-10-31T10:20:00Z',
    });

    it(`l’introduction, puis la ligne du mode, annoncent la relecture toutes les ${RIDES_REFRESH_SECONDS} secondes et ses suspensions`, async () => {
      await load();
      realtime.drop();
      await settle();

      const intro = typed(root.querySelector('[data-testid="rides-intro"]'));
      expect(intro).toBe(
        `Toutes les courses, de la plus récente à la plus ancienne${NBSP}: commandées dans l'app, saisies par l'opérateur ou hélées dans la rue. Ouvrez une course par sa date pour voir son détail et, pour une course annulée, le motif. Les heures sont celles de Dakar.`,
      );
      // Le badge n'est plus dans le paragraphe d'introduction.
      expect(root.querySelector('.page-intro .badge')).toBeNull();
      const mode = root.querySelector('p.page-mode[data-testid="rides-mode"]');
      expect(mode?.getAttribute('data-mode')).toBe('fallback');
      expect(typed(mode?.querySelector('.mode-badge'))).toBe(
        `Relecture toutes les ${RIDES_REFRESH_SECONDS}${NBSP}s`,
      );
      expect(typed(mode?.querySelector('.mode-badge + span'))).toBe(
        `Le direct est indisponible${NBSP}: «${NBSP}Actualiser${NBSP}» relit la liste à tout moment. La relecture automatique s'arrête pendant qu'un volet est ouvert ou que plusieurs pages sont affichées.`,
      );
    });

    it(`relit la première page toutes les ${RIDES_REFRESH_SECONDS} secondes sans effacer la liste, et annonce le changement`, async () => {
      await load([HAILED, OPERATOR]);

      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 - 1);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);

      vi.advanceTimersByTime(1);
      await settle();
      const request = expectRides();
      expect(request.request.params.keys()).toEqual(['limit']);
      expect(request.request.params.get('limit')).toBe(String(RIDE_PAGE_SIZE));
      // Pendant la relecture, la liste reste affichée.
      expect(rows()).toHaveLength(2);
      expect(root.querySelector('.state-loading')).toBeNull();
      request.flush({ items: [NEW_RIDE, HAILED, OPERATOR], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(3);
      expect(cell(0, 'ride-status')).toBe("Recherche d'un chauffeur");
      expect(summaryText()).toMatch(/^3 courses affichées · liste lue le /);
      expect(await announced()).toBe('Liste relue : la page a changé, 3 courses affichées.');

      // Tour suivant : la relecture continue.
      await tick();
      expectRides().flush({ items: [NEW_RIDE, HAILED, OPERATOR], nextCursor: null });
      await settle();
    });

    it('met à jour les statuts sans rien annoncer quand les courses affichées sont les mêmes', async () => {
      await load([HAILED, OPERATOR]);
      const before = await announced();

      await tick();
      expectRides().flush({
        items: [
          { ...HAILED, status: 'TERMINEE' },
          { ...OPERATOR, status: 'ACCEPTEE' },
        ],
        nextCursor: null,
      });
      await settle();

      expect(cell(0, 'ride-status')).toBe('Terminée');
      expect(cell(1, 'ride-status')).toBe('Acceptée');
      expect(await announced()).toBe(before);
    });

    it('garde le filtre appliqué, sans toucher au filtre en cours de saisie', async () => {
      await load();
      await chooseStatus('EN_COURSE');
      await submitFilters();
      expectRides().flush({ items: [HAILED], nextCursor: null });
      await settle();
      // L'opérateur choisit un autre statut sans valider encore.
      await chooseStatus('ANNULEE');

      await tick();
      const request = expectRides();
      expect(request.request.params.getAll('status')).toEqual(['EN_COURSE']);
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({ items: [HAILED], nextCursor: null });
      await settle();

      expect((root.querySelector('#ride-status') as HTMLSelectElement).value).toBe('ANNULEE');
      expect(rows()).toHaveLength(1);
    });

    it('ne déplace pas le focus', async () => {
      await load([HAILED, OPERATOR]);
      const select = root.querySelector<HTMLSelectElement>('#ride-status');
      select?.focus();

      await tick();
      expectRides().flush({ items: [NEW_RIDE, HAILED, OPERATOR], nextCursor: null });
      await settle();
      expect(document.activeElement).toBe(select);

      // Focus sur l'action d'une course toujours annulable : il y reste.
      const action = cancelAction(OPERATOR.id);
      action?.focus();
      await tick();
      expectRides().flush({ items: [NEW_RIDE, HAILED, OPERATOR], nextCursor: null });
      await settle();
      expect(document.activeElement).toBe(action);
      expect(cancelAction(OPERATOR.id)).toBe(action);
    });

    it('met le focus sur la ligne quand l’action qui l’avait disparaît', async () => {
      await load([HAILED, OPERATOR]);
      cancelAction(OPERATOR.id)?.focus();

      await tick();
      expectRides().flush({
        items: [HAILED, { ...OPERATOR, status: 'EN_COURSE' }],
        nextCursor: null,
      });
      await settle();

      expect(cancelAction(OPERATOR.id)).toBeNull();
      expect(document.activeElement).toBe(root.querySelector(`[data-ride-row="${OPERATOR.id}"]`));
    });

    it('laisse aboutir une relecture automatique lente au lieu de la relancer', async () => {
      await load([HAILED]);

      await tick();
      const pending = expectRides();
      // Le tour suivant arrive avant la réponse : aucune nouvelle lecture, la première n'est pas annulée.
      await tick();
      http.expectNone((r) => r.url === RIDES_URL);
      expect(pending.cancelled).toBe(false);

      pending.flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(2);

      await tick();
      expectRides().flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();
    });

    it('est suspendue pendant une lecture lancée par l’opérateur, puis reprend', async () => {
      await load([HAILED]);

      button('Actualiser').click();
      await settle();
      const manual = expectRides();
      await tick();
      // Seule la lecture de l'opérateur est en cours.
      http.expectNone((r) => r.url === RIDES_URL);
      expect(manual.cancelled).toBe(false);
      manual.flush({ items: [HAILED], nextCursor: null });
      await settle();

      await tick();
      expectRides().flush({ items: [HAILED], nextCursor: null });
      await settle();
    });

    it('est suspendue pendant « Afficher plus », puis tant que plusieurs pages sont affichées', async () => {
      await load([HAILED], 'curseur-2');
      button('Afficher plus').click();
      await settle();
      const more = expectRides();

      await tick();
      http.expectNone((r) => r.url === RIDES_URL);
      expect(more.cancelled).toBe(false);
      more.flush({ items: [OPERATOR], nextCursor: null });
      await settle();

      await tick();
      await tick();
      http.expectNone((r) => r.url === RIDES_URL);
      expect(rows()).toHaveLength(2);
      expect(typed(root.querySelector('[data-testid="rides-summary"] .read-at-note'))).toBe(
        `Relecture automatique suspendue tant que plusieurs pages sont affichées${NBSP}: utilisez «${NBSP}Actualiser${NBSP}».`,
      );

      // « Actualiser » revient à la première page : la relecture reprend.
      button('Actualiser').click();
      await settle();
      expectRides().flush({ items: [HAILED], nextCursor: 'curseur-2' });
      await settle();
      expect(summaryText()).not.toContain('Relecture automatique suspendue');
      await tick();
      expectRides().flush({ items: [HAILED], nextCursor: 'curseur-2' });
      await settle();
    });

    /** Contrôle d'accès du volet d'annulation : la course du volet, relue par son identifiant. */
    function cancelProbe(item: Ride): TestRequest {
      return http.expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${item.id}`);
    }

    it('est suspendue pendant que le volet d’annulation est ouvert, puis reprend à sa fermeture', async () => {
      await load([HAILED, OPERATOR]);
      await openCancel();

      await tick();
      http.expectNone((r) => r.url === RIDES_URL);
      cancelProbe(OPERATOR).flush(OPERATOR);
      await tick();
      http.expectNone((r) => r.url === RIDES_URL);
      cancelProbe(OPERATOR).flush(OPERATOR);

      drawerButton('Garder la course').click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      expect(document.activeElement).toBe(cancelAction(OPERATOR.id));

      await tick();
      expectRides().flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();
      expect(document.activeElement).toBe(cancelAction(OPERATOR.id));
    });

    it('est suspendue pendant que le volet de détail est ouvert, puis reprend à sa fermeture', async () => {
      await load([HAILED, OPERATOR]);
      const opener = root.querySelector<HTMLButtonElement>(`[data-ride-detail="${OPERATOR.id}"]`);
      opener?.focus();
      opener?.click();
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${OPERATOR.id}`)
        .flush(OPERATOR);
      await settle();
      // L'historique de la course, lu une fois la course affichée.
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${OPERATOR.id}/events`)
        .flush({ items: [], nextCursor: null });
      await settle();

      await tick();
      http.expectNone((r) => r.url === RIDES_URL);
      // Seul l'accès est contrôlé derrière le volet (`getRide`, réponse écartée).
      detailProbe(OPERATOR).flush(OPERATOR);
      await tick();
      http.expectNone((r) => r.url === RIDES_URL);
      detailProbe(OPERATOR).flush(OPERATOR);

      drawerButton('Fermer').click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      expect(document.activeElement).toBe(opener);

      await tick();
      expectRides().flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();
    });

    /** Relecture de la course du volet de détail, faite par le minuteur pour contrôler l'accès. */
    function detailProbe(item: Ride): TestRequest {
      return http.expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${item.id}`);
    }

    async function openDetail(item: Ride) {
      root.querySelector<HTMLElement>(`[data-ride-detail="${item.id}"]`)?.click();
      await settle();
      detailProbe(item).flush(item);
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${item.id}/events`)
        .flush({ items: [], nextCursor: null });
      await settle();
    }

    function refusal(status: number) {
      return {
        body: problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'),
        init: {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        },
      };
    }

    const PAUSED_LABEL = 'Relecture automatique suspendue';
    const PAUSED_TEXT =
      "La liste n'est plus relue automatiquement tant que l'accès à cette page est refusé.";

    it.each([401, 403])(
      'remplace l’indication du mode par « Relecture automatique suspendue » après un refus %i',
      async (status) => {
        await load([HAILED, OPERATOR]);
        realtime.drop();
        await settle();
        expect(typed(root.querySelector('[data-testid="rides-mode"] .mode-badge'))).toBe(
          `Relecture toutes les ${RIDES_REFRESH_SECONDS}${NBSP}s`,
        );

        await tick();
        const { body, init } = refusal(status);
        expectRides().flush(body, init);
        await settle();

        const mode = root.querySelector('[data-testid="rides-mode"]');
        expect(typed(mode?.querySelector('.mode-badge'))).toBe(PAUSED_LABEL);
        expect(typed(mode?.querySelector('.mode-badge + span'))).toBe(PAUSED_TEXT);
        expect(typed(mode)).not.toContain('toutes les');
        expect(typed(mode)).not.toContain('Le direct est indisponible');
      },
    );

    it.each([401, 403])(
      'affiche « Relecture automatique suspendue » aussi après un refus %i d’une lecture manuelle',
      async (status) => {
        await load([HAILED]);
        button('Actualiser').click();
        await settle();
        const { body, init } = refusal(status);
        expectRides().flush(body, init);
        await settle();
        expect(typed(root.querySelector('[data-testid="rides-mode"] .mode-badge'))).toBe(
          PAUSED_LABEL,
        );
      },
    );

    it('garde l’indication du mode sur une erreur 500 de la relecture automatique', async () => {
      await load([HAILED]);
      realtime.drop();
      await settle();
      await tick();
      expectRides().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Internal Server Error',
      });
      await settle();
      expect(typed(root.querySelector('[data-testid="rides-mode"] .mode-badge'))).toBe(
        `Relecture toutes les ${RIDES_REFRESH_SECONDS}${NBSP}s`,
      );
    });

    it('volet de détail ouvert : l’accès est contrôlé à chaque tour, sans relire la liste ni toucher au volet', async () => {
      await load([HAILED, OPERATOR]);
      await openDetail(OPERATOR);
      expect(root.querySelector('dialog')).not.toBeNull();
      const before = text(root.querySelector('dialog'));

      for (let turn = 0; turn < 3; turn++) {
        await tick();
        http.expectNone((r) => r.url === RIDES_URL);
        detailProbe(OPERATOR).flush({ ...OPERATOR, status: 'ACCEPTEE', revision: 9 });
        await settle();
      }

      // La réponse du contrôle est écartée : le volet et la liste gardent leurs données.
      expect(root.querySelector('dialog')).not.toBeNull();
      expect(text(root.querySelector('dialog'))).toBe(before);
      expect(rows()).toHaveLength(2);
      expect(cell(1, 'ride-status')).not.toBe('Acceptée');
      expect(root.querySelector('[role="alert"]')).toBeNull();
    });

    it('volet de détail ouvert : ne lance pas un second contrôle tant que le premier n’a pas de réponse', async () => {
      await load([HAILED, OPERATOR]);
      await openDetail(OPERATOR);

      await tick();
      const first = detailProbe(OPERATOR);
      await tick();
      await tick();
      http.expectNone((r) => r.url === `${RIDES_URL}/${OPERATOR.id}`);
      first.flush(OPERATOR);
      await settle();

      await tick();
      detailProbe(OPERATOR).flush(OPERATOR);
    });

    it.each([401, 403])(
      'volet de détail ouvert : un refus %i ferme le volet, efface ses données et affiche l’erreur',
      async (status) => {
        await load([HAILED, OPERATOR]);
        await openDetail(OPERATOR);
        expect(root.querySelector('dialog')).not.toBeNull();
        expect(text(root.querySelector('dialog'))).toContain('Hôpital régional (démo)');

        await tick();
        const { body, init } = refusal(status);
        detailProbe(OPERATOR).flush(body, init);
        await settle();

        expect(root.querySelector('dialog')).toBeNull();
        expect(root.querySelector('fj-ride-detail')).toBeNull();
        expect(text(root)).not.toContain('Hôpital régional (démo)');
        expect(text(root)).not.toContain(formatPhoneNumber('+221770000001'));
        expect(rows()).toHaveLength(0);
        expect(root.querySelector('tbody')).toBeNull();
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
        expect(text(root.querySelector('.state-error p'))).toBe(
          status === 401
            ? "Votre session n'est plus valide. Reconnectez-vous pour continuer."
            : "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
        );
        expect(typed(root.querySelector('[data-testid="rides-mode"] .mode-badge'))).toBe(
          PAUSED_LABEL,
        );

        // Plus aucune lecture sans geste de l'utilisateur.
        await tick();
        await tick();
        http.expectNone((r) => r.url === RIDES_URL || r.url === `${RIDES_URL}/${OPERATOR.id}`);
      },
    );

    it('volet de détail ouvert : une erreur 500 du contrôle laisse le volet ouvert et réessaie au tour suivant', async () => {
      await load([HAILED, OPERATOR]);
      await openDetail(OPERATOR);

      await tick();
      detailProbe(OPERATOR).flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Internal Server Error',
      });
      await settle();
      expect(root.querySelector('dialog')).not.toBeNull();
      expect(root.querySelector('[role="alert"]')).toBeNull();

      await tick();
      detailProbe(OPERATOR).flush(OPERATOR);
      await settle();
      expect(root.querySelector('dialog')).not.toBeNull();
    });

    it('volet de détail fermé avant la réponse du contrôle : le contrôle est abandonné, la liste reste', async () => {
      await load([HAILED, OPERATOR]);
      await openDetail(OPERATOR);

      await tick();
      const pending = detailProbe(OPERATOR);
      drawerButton('Fermer').click();
      await settle();
      expect(pending.cancelled).toBe(true);
      expect(rows()).toHaveLength(2);
    });

    it('est suspendue pendant que le volet « Nouvelle course » est ouvert, et contrôle seulement l’accès', async () => {
      await load([HAILED]);
      button('Créer une course pour un client').click();
      await settle();
      expect(root.querySelector('dialog')).not.toBeNull();

      await tick();
      // Une seule ligne demandée, réponse écartée : ni la liste ni le volet ne changent.
      const probe = expectRides();
      expect(probe.request.params.get('limit')).toBe('1');
      probe.flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(1);

      drawerButton('Fermer').click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      await tick();
      expectRides().flush({ items: [HAILED], nextCursor: null });
      await settle();
    });

    describe('volets « Nouvelle course » et « Annuler » après un refus 401 ou 403', () => {
      async function openCreate() {
        button('Créer une course pour un client').click();
        await settle();
      }

      const VOLETS = [
        {
          name: '« Nouvelle course »',
          open: openCreate,
          probe: () => expectRides(),
        },
        {
          name: '« Annuler la course »',
          open: () => openCancel(),
          probe: () => cancelProbe(OPERATOR),
        },
      ] as const;

      function expectNoRideData() {
        const content = text(root);
        expect(content).not.toContain('Hôpital régional (démo)');
        expect(content).not.toContain('Client DÉMO');
        expect(content).not.toContain(formatPhoneNumber('+221770000001'));
        expect(root.querySelector('dialog')).toBeNull();
        expect(root.querySelector('tbody')).toBeNull();
        expect(rows()).toHaveLength(0);
      }

      function expectState(status: number) {
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
        expect(text(root.querySelector('.state-error p'))).toBe(
          status === 401
            ? "Votre session n'est plus valide. Reconnectez-vous pour continuer."
            : "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
        );
        expect(typed(root.querySelector('[data-testid="rides-mode"] .mode-badge'))).toBe(
          PAUSED_LABEL,
        );
        expect(hasButton('Réessayer')).toBe(false);
        if (status === 403) {
          expectBackHome(root);
          expect(hasButton('Se reconnecter')).toBe(false);
        } else {
          expectNoBackHome(root);
          expect(hasButton('Se reconnecter')).toBe(true);
        }
      }

      describe.each(VOLETS)('volet $name', ({ open, probe }) => {
        it.each([401, 403])(
          'un refus %i du contrôle d’accès ferme le volet, efface la liste et affiche l’état de refus',
          async (status) => {
            await load([HAILED, OPERATOR]);
            await open();
            expect(root.querySelector('dialog')).not.toBeNull();

            await tick();
            const { body, init } = refusal(status);
            probe().flush(body, init);
            await settle();

            expectNoRideData();
            expectState(status);

            // Plus aucune lecture ni contrôle sans geste de l'utilisateur.
            await tick();
            await tick();
            http.expectNone((r) => r.url.startsWith(RIDES_URL));
          },
        );

        it('une erreur 500 du contrôle laisse le volet ouvert et réessaie au tour suivant', async () => {
          await load([HAILED, OPERATOR]);
          await open();

          await tick();
          probe().flush(problem(500, 'INTERNAL_ERROR'), {
            status: 500,
            statusText: 'Internal Server Error',
          });
          await settle();
          expect(root.querySelector('dialog')).not.toBeNull();
          expect(rows()).toHaveLength(2);
          expect(root.querySelector('[role="alert"]')).toBeNull();

          await tick();
          probe().flush({ items: [], nextCursor: null });
          await settle();
          expect(root.querySelector('dialog')).not.toBeNull();
        });

        it('volet fermé avant la réponse du contrôle : le contrôle est abandonné, la liste reste', async () => {
          await load([HAILED, OPERATOR]);
          await open();

          await tick();
          const pending = probe();
          drawerButton('Fermer').click();
          await settle();
          expect(pending.cancelled).toBe(true);
          expect(rows()).toHaveLength(2);
        });
      });

      it('un refus de la liste relue à la fermeture du volet garde le comportement de #338', async () => {
        await load([HAILED, OPERATOR]);
        await openCancel();
        drawerButton('Garder la course').click();
        await settle();

        await tick();
        const { body, init } = refusal(403);
        expectRides().flush(body, init);
        await settle();
        expectNoRideData();
        expectState(403);
      });

      it.each([401, 403])(
        'un refus %i de l’envoi de l’annulation (denied) ferme le volet et efface liste et client',
        async (status) => {
          await load([HAILED, OPERATOR]);
          await openCancel();
          const reason = drawer().querySelector('#cancel-ride-reason') as HTMLTextAreaElement;
          reason.value = 'Client injoignable (démo)';
          reason.dispatchEvent(new Event('input'));
          drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
          await settle();
          const { body, init } = refusal(status);
          http.expectOne((r) => r.method === 'POST' && r.url.endsWith('/cancel')).flush(body, init);
          await settle();

          expectNoRideData();
          expectState(status);
          expect(text(root)).not.toContain('Client injoignable (démo)');
        },
      );

      it('pas de contrôle d’accès pendant l’envoi de l’annulation : sa réponse suffit', async () => {
        await load([HAILED, OPERATOR]);
        await openCancel();
        const reason = drawer().querySelector('#cancel-ride-reason') as HTMLTextAreaElement;
        reason.value = 'Client injoignable (démo)';
        reason.dispatchEvent(new Event('input'));
        drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
        await settle();
        const pending = http.expectOne((r) => r.method === 'POST' && r.url.endsWith('/cancel'));

        await tick();
        http.expectNone((r) => r.method === 'GET' && r.url.startsWith(RIDES_URL));
        pending.flush({ ...OPERATOR, status: 'ANNULEE', revision: 9 });
        await settle();
        expect(root.querySelector('dialog')).toBeNull();
      });
    });

    it('abandonne une relecture automatique en cours quand un volet s’ouvre', async () => {
      await load([HAILED, OPERATOR]);

      await tick();
      const pending = expectRides();
      await openCancel();

      // Sa réponse, arrivée après l'annulation, remettrait l'ancien statut dans la liste.
      expect(pending.cancelled).toBe(true);
      expect(drawer()).not.toBeNull();
    });

    it('garde la liste et le signale quand la relecture automatique échoue, puis efface l’avertissement', async () => {
      await load([HAILED]);

      await tick();
      expectRides().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();

      expect(rows()).toHaveLength(1);
      expect(typed(root.querySelector('[data-testid="rides-summary"] .read-at-warning'))).toBe(
        AUTO_FAILED,
      );
      expect(root.querySelector('[role="alert"]')).toBeNull();

      await tick();
      expectRides().flush({ items: [HAILED], nextCursor: null });
      await settle();
      expect(summaryText()).not.toContain('a échoué');
    });

    it.each([401, 403])(
      'traite un refus %i de la relecture comme une lecture manuelle en échec : liste effacée (#175)',
      async (status) => {
        await load([HAILED, OPERATOR]);

        await tick();
        expectRides().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();

        expect(rows()).toHaveLength(0);
        expect(root.querySelector('tbody')).toBeNull();
        expect(root.querySelector('[data-testid="rides-summary"] .read-at-warning')).toBeNull();
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
        expect(text(root.querySelector('.state-error p'))).toBe(
          status === 401
            ? "Votre session n'est plus valide. Reconnectez-vous pour continuer."
            : "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
        );
        expect(hasButton('Réessayer')).toBe(false);
        if (status === 401) {
          button('Se reconnecter').click();
          expect(auth.login).toHaveBeenCalledOnce();
        } else {
          expect(hasButton('Se reconnecter')).toBe(false);
        }

        // Aucune relecture sans geste de l'utilisateur tant que l'accès est refusé.
        await tick();
        await tick();
        http.expectNone((r) => r.url === RIDES_URL);
      },
    );

    it('garde la liste sur une erreur 500 ou réseau de la relecture automatique (#175)', async () => {
      await load([HAILED, OPERATOR]);

      await tick();
      expectRides().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Internal Server Error',
      });
      await settle();
      expect(rows()).toHaveLength(2);
      expect(root.querySelector('[role="alert"]')).toBeNull();

      await tick();
      expectRides().flush(null, { status: 0, statusText: 'Réseau' });
      await settle();
      expect(rows()).toHaveLength(2);
      expect(root.querySelector('[role="alert"]')).toBeNull();
    });

    it('annonce une fois le premier échec de la relecture automatique, pas les suivants', async () => {
      await load([HAILED]);

      await tick();
      expectRides().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();
      // Zone d'état existante (role="status", polie) : aucune alerte.
      expect(await announced()).toBe(text({ textContent: AUTO_FAILED } as Element));
      expect(root.querySelector('[role="alert"]')).toBeNull();

      // Deuxième échec de suite : la zone n'est pas touchée, rien n'est réannoncé.
      const changes = watchAnnounce();
      await tick();
      expectRides().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();
      expect(await changes()).toHaveLength(0);

      // Relecture réussie, puis nouvel échec : il est annoncé de nouveau.
      await tick();
      expectRides().flush({ items: [HAILED], nextCursor: null });
      await settle();
      const again = watchAnnounce();
      await tick();
      expectRides().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();
      expect(addedText(await again())).toContain('La dernière relecture automatique a échoué');
      expect(await announced()).toBe(text({ textContent: AUTO_FAILED } as Element));
    });

    it('annonce de nouveau deux changements successifs de la page à effectif constant', async () => {
      await load([HAILED, OPERATOR]);

      await tick();
      expectRides().flush({ items: [NEW_RIDE, HAILED], nextCursor: null });
      await settle();
      expect(await announced()).toBe('Liste relue : la page a changé, 2 courses affichées.');

      // Même nombre de courses, mais d'autres courses : même texte, qui doit être réannoncé.
      const changes = watchAnnounce();
      await tick();
      expectRides().flush({ items: [PAID, NEW_RIDE], nextCursor: null });
      await settle();
      const records = await changes();
      // La zone a été vidée, puis le message rétabli lors d'un rendu distinct.
      expect(records.some((record) => record.removedNodes.length > 0)).toBe(true);
      expect(addedText(records)).toContain('Liste relue : la page a changé, 2 courses affichées.');
      expect(await announced()).toBe('Liste relue : la page a changé, 2 courses affichées.');
    });

    it('n’annonce ni le nom ni le numéro d’un client après une relecture automatique', async () => {
      const customer = ride({
        id: 'r-5',
        origin: 'OPERATEUR',
        status: 'DISPATCH_OPERATEUR',
        passenger: { id: null, displayName: 'Cliente DÉMO', phoneNumber: '+221770000009' },
        createdAt: '2026-10-31T10:25:00Z',
      });
      await load([HAILED]);

      const changes = watchAnnounce();
      await tick();
      expectRides().flush({ items: [customer, HAILED], nextCursor: null });
      await settle();

      expect(cell(0, 'ride-customer')).toContain('Cliente DÉMO');
      const said = [await announced(), addedText(await changes())].join(' ');
      expect(said).toContain('Liste relue');
      for (const forbidden of [
        'Cliente',
        'DÉMO',
        '770000009',
        formatPhoneNumber('+221770000009'),
        '00 09',
      ]) {
        expect(said).not.toContain(forbidden);
      }
    });

    it('est suspendue quand l’onglet est masqué', async () => {
      await load([HAILED]);
      const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');

      try {
        await tick();
        http.expectNone((r) => r.url === RIDES_URL);
      } finally {
        visibility.mockRestore();
      }

      await tick();
      expectRides().flush({ items: [HAILED], nextCursor: null });
      await settle();
    });

    it('arrête le minuteur et la lecture en cours à la destruction de la page', async () => {
      await load([HAILED]);
      await tick();
      const pending = expectRides();
      const clear = vi.spyOn(globalThis, 'clearInterval');

      fixture.destroy();

      expect(pending.cancelled).toBe(true);
      expect(clear).toHaveBeenCalledOnce();
      clear.mockRestore();
      // Plus aucun tour : aucune lecture après la destruction.
      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 * 3);
      http.expectNone((r) => r.url === RIDES_URL);
    });
  });

  describe('mises à jour poussées (/topic/fleet/rides)', () => {
    beforeEach(() => {
      vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] });
    });

    afterEach(() => {
      vi.useRealTimers();
    });

    /** Course déjà affichée, dans un état plus récent (`revision` supérieure). */
    function newer(item: Ride, changes: Partial<Ride>): Ride {
      return { ...item, ...changes, revision: item.revision + 1 };
    }

    /** Session ouverte : la page relit la première page (resynchronisation), servie par `items`. */
    async function goLive(items: Ride[], nextCursor: string | null = null) {
      realtime.open();
      await settle();
      expectRides().flush({ items, nextCursor });
      await settle();
    }

    async function push(item: Ride) {
      realtime.pushRide(item);
      await settle();
    }

    /** Refus 401 ou 403 servi à la prochaine lecture de la première page. */
    function refuse(status: number) {
      expectRides().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
        status,
        statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
      });
    }

    it.each([401, 403])(
      'ne réaffiche aucune ligne sur un message poussé après un refus %i de la relecture automatique (#175)',
      async (status) => {
        await load([HAILED, OPERATOR]);
        vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
        await settle();
        refuse(status);
        await settle();
        expect(rows()).toHaveLength(0);
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);

        // Le flux s'ouvre après le refus : la liste reste vide, l'erreur reste affichée.
        realtime.open();
        await settle();
        http.expectNone((r) => r.url === RIDES_URL);
        await push(newer(HAILED, { status: 'TERMINEE' }));
        await push(ride({ id: 'r-9', status: 'DEMANDEE', createdAt: '2026-10-31T11:00:00Z' }));
        await settle();

        expect(rows()).toHaveLength(0);
        expect(root.querySelector('tbody')).toBeNull();
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
        http.expectNone((r) => r.url === RIDES_URL);
      },
    );

    it.each([401, 403])(
      'vide la liste et affiche l’erreur sur un refus %i de la resynchronisation en direct (#175)',
      async (status) => {
        await load([HAILED, OPERATOR]);
        await goLive([HAILED, OPERATOR]);
        expect(rows()).toHaveLength(2);

        // Session rouverte : resynchronisation, refusée.
        realtime.open();
        await settle();
        refuse(status);
        await settle();

        expect(rows()).toHaveLength(0);
        expect(root.querySelector('tbody')).toBeNull();
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
        expect(hasButton('Se reconnecter')).toBe(status === 401);

        // Aucune relecture ni ligne sans geste de l'utilisateur, minuteur et flux compris.
        await push(newer(OPERATOR, { status: 'ACCEPTEE' }));
        vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 * 3);
        await settle();
        realtime.open();
        await settle();
        http.expectNone((r) => r.url === RIDES_URL);
        expect(rows()).toHaveLength(0);
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
      },
    );

    describe('direct fermé à tout refus 401 ou 403 (#461)', () => {
      function expectLiveClosed(): void {
        expect(realtime.listeners).toBe(0);
        expect(realtime.sessionListeners).toBe(0);
      }

      /** Rien ne revient à l'écran : ni message poussé, ni session rouverte, ni relecture. */
      async function expectNothingComesBack(): Promise<void> {
        await push(newer(HAILED, { status: 'TERMINEE' }));
        await push(
          ride({
            id: 'r-9',
            status: 'DEMANDEE',
            createdAt: '2026-10-31T11:00:00Z',
            passenger: { id: null, displayName: 'Client TARDIF', phoneNumber: '+221770000009' },
          }),
        );
        realtime.open();
        await settle();
        http.expectNone((r) => r.url === RIDES_URL);
        expect(rows()).toHaveLength(0);
        expect(text(root)).not.toContain('Client TARDIF');
        expect(text(root)).not.toContain(formatPhoneNumber('+221770000009'));
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
      }

      it.each([401, 403])('lecture initiale refusée (%i) : abonnement fermé', async (status) => {
        await render();
        expect(realtime.listeners).toBe(1);
        expect(realtime.sessionListeners).toBe(1);
        refuse(status);
        await settle();

        expectLiveClosed();
        await expectNothingComesBack();
      });

      it.each([401, 403])(
        'relecture automatique refusée (%i) : abonnement fermé',
        async (status) => {
          await load([HAILED, OPERATOR]);
          vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
          await settle();
          refuse(status);
          await settle();

          expectLiveClosed();
          await expectNothingComesBack();
        },
      );

      it.each([401, 403])('resynchronisation refusée (%i) : abonnement fermé', async (status) => {
        await load([HAILED, OPERATOR]);
        await goLive([HAILED, OPERATOR]);
        realtime.open();
        await settle();
        refuse(status);
        await settle();

        expectLiveClosed();
        await expectNothingComesBack();
      });

      it.each([401, 403])('« Afficher plus » refusé (%i) : abonnement fermé', async (status) => {
        await load([HAILED], 'curseur-2');
        await goLive([HAILED], 'curseur-2');
        button('Afficher plus').click();
        await settle();
        refuse(status);
        await settle();

        expectLiveClosed();
        expect(rows()).toHaveLength(0);
        expect(hasButton('Afficher plus')).toBe(false);
        if (status === 403) {
          expectBackHome(root);
        } else {
          expectNoBackHome(root);
          expect(hasButton('Se reconnecter')).toBe(true);
        }
        await expectNothingComesBack();
      });

      it.each([401, 403])(
        'contrôle d’accès du volet refusé (%i) : abonnement fermé',
        async (status) => {
          await load([HAILED, OPERATOR]);
          await goLive([HAILED, OPERATOR]);
          root.querySelector<HTMLElement>(`[data-ride-detail="${OPERATOR.id}"]`)?.click();
          await settle();
          http
            .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${OPERATOR.id}`)
            .flush(OPERATOR);
          await settle();
          http
            .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${OPERATOR.id}/events`)
            .flush({ items: [], nextCursor: null });
          await settle();
          // La page et le volet ouvert (`/topic/rides/{rideId}/status`) sont abonnés.
          expect(realtime.listeners).toBe(2);

          vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
          await settle();
          http
            .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${OPERATOR.id}`)
            .flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
              status,
              statusText: 'Refus',
            });
          await settle();

          expect(root.querySelector('dialog')).toBeNull();
          expectLiveClosed();
          await expectNothingComesBack();
        },
      );

      it.each([401, 403])(
        'lecture complète réussie après un refus %i : abonnement rouvert une seule fois',
        async (status) => {
          await load([HAILED, OPERATOR]);
          await goLive([HAILED, OPERATOR]);
          realtime.open();
          await settle();
          refuse(status);
          await settle();
          expectLiveClosed();

          button('Actualiser').click();
          await settle();
          expectRides().flush({ items: [HAILED, OPERATOR], nextCursor: null });
          await settle();
          expect(realtime.listeners).toBe(1);
          expect(realtime.sessionListeners).toBe(1);
          expect(rows()).toHaveLength(2);

          // Une relecture réussie de plus ne double pas l'abonnement.
          button('Actualiser').click();
          await settle();
          expectRides().flush({ items: [HAILED, OPERATOR], nextCursor: null });
          await settle();
          expect(realtime.listeners).toBe(1);
          expect(realtime.sessionListeners).toBe(1);

          // Le direct fonctionne de nouveau.
          await push(newer(OPERATOR, { status: 'ACCEPTEE' }));
          expect(cell(1, 'ride-status')).toBe('Acceptée');
        },
      );

      it('lecture refusée puis encore refusée : jamais d’abonnement rouvert', async () => {
        await load([HAILED, OPERATOR]);
        refuse403Via('Actualiser');
        await settle();
        expectLiveClosed();
        refuse403Via('Actualiser');
        await settle();
        expectLiveClosed();
      });

      function refuse403Via(label: string): void {
        button(label).click();
        fixture.detectChanges();
        refuse(403);
      }
    });

    function modeText(): string {
      return typed(root.querySelector('[data-testid="rides-mode"]'));
    }

    async function modeAnnounced(): Promise<string> {
      await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
      await settle();
      const zone = root.querySelector('[data-testid="rides-mode-announce"]');
      expect(zone?.getAttribute('role')).toBe('status');
      expect(zone?.getAttribute('aria-live')).toBe('polite');
      return text(zone);
    }

    it.each([401, 403])(
      'après un refus %i, un changement de mode n’annonce plus de relecture (#337)',
      async (status) => {
        await load([HAILED, OPERATOR]);
        await goLive([HAILED, OPERATOR]);
        button('Actualiser').click();
        await settle();
        expectRides().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();
        expect(typed(root.querySelector('[data-testid="rides-mode"] .mode-badge'))).toBe(
          'Relecture automatique suspendue',
        );

        realtime.drop();
        await settle();
        expect(await modeAnnounced()).toBe('');
      },
    );

    it('s’abonne à /topic/fleet/rides et se désabonne à la destruction de la page', async () => {
      await load();
      expect(realtime.watched).toEqual([FLEET_RIDES_TOPIC]);
      expect(realtime.listeners).toBe(1);

      fixture.destroy();

      expect(realtime.listeners).toBe(0);
    });

    it('dit le mode actif dans l’introduction et n’annonce que ses changements', async () => {
      await load([HAILED, OPERATOR]);
      // Attente de la première connexion : badge neutre, relecture en attendant.
      const pending = root.querySelector('[data-testid="rides-mode"]');
      expect(pending?.getAttribute('data-mode')).toBe('pending');
      expect(pending?.querySelector('.mode-badge')?.classList).toContain('mode-pending');
      expect(pending?.querySelector('.mode-fallback')).toBeNull();
      expect(modeText()).toBe(
        `Connexion au direct… «${NBSP}Actualiser${NBSP}» relit la liste à tout moment.`,
      );

      // Premier mode établi à l'ouverture de la page : déjà dit par l'introduction, pas annoncé.
      await goLive([HAILED, OPERATOR]);
      expect(root.querySelector('[data-testid="rides-mode"]')?.getAttribute('data-mode')).toBe(
        'live',
      );
      expect(modeText()).toBe(
        `En direct Chaque changement de course s'affiche dès qu'il a lieu. «${NBSP}Actualiser${NBSP}» relit la liste à tout moment.`,
      );
      expect(await modeAnnounced()).toBe('');

      realtime.drop();
      await settle();
      expect(root.querySelector('[data-testid="rides-mode"]')?.getAttribute('data-mode')).toBe(
        'fallback',
      );
      expect(modeText()).toMatch(/^Relecture toutes les 30\u00a0s Le direct est indisponible/);
      expect(await modeAnnounced()).toBe(
        `Mises à jour en direct interrompues : la liste est relue toutes les ${RIDES_REFRESH_SECONDS} secondes.`,
      );

      await goLive([HAILED, OPERATOR]);
      expect(await modeAnnounced()).toBe(
        `Mises à jour en direct rétablies : chaque changement de course s'affiche dès qu'il a lieu.`,
      );

      // Les messages eux-mêmes ne touchent pas à cette zone.
      await push(newer(HAILED, { status: 'TERMINEE' }));
      expect(await modeAnnounced()).toBe(
        `Mises à jour en direct rétablies : chaque changement de course s'affiche dès qu'il a lieu.`,
      );
    });

    it('met à jour la ligne de la course, sans relire la liste ni l’annoncer', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);
      const before = await announced();

      await push(newer(OPERATOR, { status: 'ACCEPTEE' }));

      expect(cell(1, 'ride-status')).toBe('Acceptée');
      expect(rows()).toHaveLength(2);
      http.expectNone((r) => r.url === RIDES_URL);
      expect(await announced()).toBe(before);
    });

    it('ignore un message plus ancien que la ligne affichée', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);

      await push(newer(OPERATOR, { status: 'ACCEPTEE' }));
      // Message en retard : revision inférieure, même si version est plus grande.
      await push({ ...OPERATOR, status: 'RECHERCHE', version: OPERATOR.version + 5 });

      expect(cell(1, 'ride-status')).toBe('Acceptée');
    });

    it('refus d’accès : l’annonce regroupée en attente est annulée avec les volets', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);
      await push(ride({ id: 'r-4', revision: 1, createdAt: '2026-10-31T10:25:00Z' }));
      expect(rows()).toHaveLength(3);

      // Volet d'annulation ouvert puis envoi refusé, avant la fin du délai de regroupement.
      (root.querySelector(`[data-cancel-ride="${OPERATOR.id}"]`) as HTMLButtonElement).click();
      await settle();
      const dialog = root.querySelector('dialog') as HTMLDialogElement;
      const reason = dialog.querySelector('#cancel-ride-reason') as HTMLTextAreaElement;
      reason.value = 'Client injoignable (démo)';
      reason.dispatchEvent(new Event('input'));
      dialog.querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      http
        .expectOne((r) => r.method === 'POST' && r.url.endsWith('/cancel'))
        .flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();
      expect(root.querySelector('.state-error')).not.toBeNull();

      // Le délai passé, aucune annonce « Liste mise à jour » ne vient décrire une liste effacée.
      await new Promise((resolve) => setTimeout(resolve, RIDES_PUSH_ANNOUNCE_MS));
      expect(await announced()).toBe('');
    });

    it('ajoute une nouvelle course en tête et l’annonce une seule fois, regroupée', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);

      const created = ride({
        id: 'r-4',
        origin: 'HELEE',
        status: 'EN_COURSE',
        revision: 1,
        passenger: null,
        createdAt: '2026-10-31T10:25:00Z',
      });
      const other = ride({ id: 'r-5', revision: 1, createdAt: '2026-10-31T10:26:00Z' });
      await push(created);
      await push(other);

      expect(rows()).toHaveLength(4);
      expect(root.querySelectorAll('[data-ride-row]')[0].getAttribute('data-ride-row')).toBe('r-5');
      expect(root.querySelectorAll('[data-ride-row]')[1].getAttribute('data-ride-row')).toBe('r-4');
      await new Promise((resolve) => setTimeout(resolve, RIDES_PUSH_ANNOUNCE_MS));
      expect(await announced()).toBe(`Liste mise à jour en direct : 4 courses affichées.`);
    });

    it('ignore une nouvelle course hors du filtre, et retire celle qui en sort', async () => {
      await load([HAILED, OPERATOR]);
      await chooseStatus('DISPATCH_OPERATEUR');
      await submitFilters();
      expectRides().flush({ items: [OPERATOR], nextCursor: null });
      await settle();
      await goLive([OPERATOR]);

      await push(
        ride({ id: 'r-4', status: 'RECHERCHE', revision: 1, createdAt: '2026-10-31T10:25:00Z' }),
      );
      expect(rows()).toHaveLength(1);

      await push(
        ride({
          id: 'r-5',
          status: 'DISPATCH_OPERATEUR',
          revision: 1,
          createdAt: '2026-10-31T10:26:00Z',
        }),
      );
      expect(rows()).toHaveLength(2);

      await push(newer(OPERATOR, { status: 'ACCEPTEE' }));
      expect(rows()).toHaveLength(1);
      expect(root.querySelector('[data-ride-row="r-2"]')).toBeNull();
      http.expectNone((r) => r.url === RIDES_URL);
    });

    it('arrête la relecture toutes les 30 secondes, la reprend pendant une coupure, puis relit à la reconnexion', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);

      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 * 3);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);

      // Coupure : repli.
      realtime.drop();
      await settle();
      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
      await settle();
      expectRides().flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();

      // Reconnexion : relecture complète aussitôt, puis plus de relecture périodique.
      realtime.open();
      await settle();
      const resync = expectRides();
      expect(resync.request.params.keys()).toEqual(['limit']);
      resync.flush({ items: [HAILED, newer(OPERATOR, { status: 'ACCEPTEE' })], nextCursor: null });
      await settle();
      expect(cell(1, 'ride-status')).toBe('Acceptée');

      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 * 2);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);
    });

    it('réessaie au tour suivant une resynchronisation en échec, WebSocket toujours connecté, puis ne relit plus', async () => {
      await load([HAILED, OPERATOR]);
      realtime.open();
      await settle();
      // Relecture de reconnexion en échec ponctuel : la liste reste, l'échec est signalé.
      expectRides().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();
      expect(rows()).toHaveLength(2);
      expect(text(root.querySelector('[data-testid="rides-note-slot"]'))).toContain(
        'La dernière relecture automatique a échoué',
      );

      // Rien avant l'intervalle habituel : pas de boucle serrée.
      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 - 1);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);

      // Tour suivant : nouvelle tentative, toujours en direct.
      vi.advanceTimersByTime(1);
      await settle();
      expect(root.querySelector('[data-testid="rides-mode"]')?.getAttribute('data-mode')).toBe(
        'live',
      );
      const retry = expectRides();
      expect(retry.request.params.keys()).toEqual(['limit']);
      retry.flush({ items: [HAILED, newer(OPERATOR, { status: 'ACCEPTEE' })], nextCursor: null });
      await settle();
      expect(cell(1, 'ride-status')).toBe('Acceptée');
      expect(text(root.querySelector('[data-testid="rides-note-slot"]'))).toBe('');

      // Resynchronisation faite : plus de relecture en direct.
      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 * 3);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);
    });

    it('réessaie à chaque tour tant que la resynchronisation échoue, sans réannoncer l’échec', async () => {
      await load([HAILED, OPERATOR]);
      realtime.open();
      await settle();
      expectRides().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();
      const failure = await announced();
      expect(failure).toContain('La dernière relecture automatique a échoué');

      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
      await settle();
      expectRides().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();
      expect(await announced()).toBe(failure);

      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
      await settle();
      expectRides().flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();

      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 * 2);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);
    });

    it('ne réessaie pas la resynchronisation en échec tant qu’un volet est ouvert', async () => {
      await load([HAILED, OPERATOR]);
      realtime.open();
      await settle();
      expectRides().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();

      root.querySelector<HTMLElement>(`[data-ride-detail="${HAILED.id}"]`)?.click();
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${HAILED.id}`)
        .flush(HAILED);
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${HAILED.id}/events`)
        .flush({ items: [], nextCursor: null });
      await settle();

      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 * 2);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);
      // Seul l'accès est contrôlé derrière le volet (`getRide`, réponse écartée).
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${HAILED.id}`)
        .flush(HAILED);
      await settle();

      // Volet fermé : la tentative reprend au tour suivant du minuteur.
      Array.from(root.querySelectorAll<HTMLButtonElement>('dialog button'))
        .find((item) => text(item) === 'Fermer')
        ?.click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      http.expectNone((r) => r.url === RIDES_URL);
      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
      await settle();
      expectRides().flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();
    });

    it('garde l’état poussé pendant la relecture de resynchronisation quand il est plus récent', async () => {
      await load([HAILED, OPERATOR]);
      realtime.open();
      await settle();
      const resync = expectRides();

      await push(newer(OPERATOR, { status: 'ACCEPTEE' }));
      // Réponse servie avant la transition : plus ancienne.
      resync.flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();

      expect(cell(1, 'ride-status')).toBe('Acceptée');
    });

    it('session ouverte pendant la première lecture : la liste est relue à sa réponse', async () => {
      await render();
      const first = expectRides();
      realtime.open();
      await settle();

      first.flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();

      expectRides().flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(2);
    });

    it('volet ouvert : la ligne prend le nouvel état, aucune ligne n’est ajoutée, et la liste est relue à la fermeture', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);
      const opener = root.querySelector<HTMLElement>(`[data-ride-detail="${HAILED.id}"]`);
      opener?.click();
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${HAILED.id}`)
        .flush(HAILED);
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${HAILED.id}/events`)
        .flush({ items: [], nextCursor: null });
      await settle();

      await push(newer(OPERATOR, { status: 'ACCEPTEE' }));
      await push(ride({ id: 'r-4', revision: 1, createdAt: '2026-10-31T10:25:00Z' }));
      expect(cell(1, 'ride-status')).toBe('Acceptée');
      expect(rows()).toHaveLength(2);
      http.expectNone((r) => r.url === RIDES_URL);

      const close = Array.from(root.querySelectorAll<HTMLButtonElement>('dialog button')).find(
        (item) => text(item) === 'Fermer',
      );
      close?.click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();

      const resync = expectRides();
      resync.flush({
        items: [
          ride({ id: 'r-4', revision: 1, createdAt: '2026-10-31T10:25:00Z' }),
          HAILED,
          newer(OPERATOR, { status: 'ACCEPTEE' }),
        ],
        nextCursor: null,
      });
      await settle();
      expect(rows()).toHaveLength(3);
    });

    it('volet de détail ouvert, en direct : un message retenu est abandonné après un refus 403 du contrôle d’accès', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);
      root.querySelector<HTMLElement>(`[data-ride-detail="${OPERATOR.id}"]`)?.click();
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${OPERATOR.id}`)
        .flush(OPERATOR);
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${OPERATOR.id}/events`)
        .flush({ items: [], nextCursor: null });
      await settle();

      // Course avec un numéro de client, retenue derrière le volet.
      const phone = formatPhoneNumber('+221770000009');
      await push(
        ride({
          id: 'r-9',
          revision: 1,
          status: 'DEMANDEE',
          createdAt: '2026-10-31T11:00:00Z',
          passenger: { id: null, displayName: 'Client RETENU', phoneNumber: '+221770000009' },
        }),
      );
      expect(rows()).toHaveLength(2);

      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${OPERATOR.id}`)
        .flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(rows()).toHaveLength(0);
      expect(root.querySelector('tbody')).toBeNull();
      expect(text(root)).not.toContain(phone);
      expect(text(root)).not.toContain('Client RETENU');

      // Message reçu après le refus : rien n'est affiché, aucune lecture n'est lancée.
      await push(
        ride({
          id: 'r-10',
          revision: 1,
          status: 'DEMANDEE',
          createdAt: '2026-10-31T11:05:00Z',
          passenger: { id: null, displayName: 'Client TARDIF', phoneNumber: '+221770000010' },
        }),
      );
      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 * 2);
      await settle();
      expect(rows()).toHaveLength(0);
      expect(root.querySelector('tbody')).toBeNull();
      expect(text(root)).not.toContain(formatPhoneNumber('+221770000010'));
      expect(text(root)).not.toContain('Client TARDIF');
      http.expectNone((r) => r.url === RIDES_URL);
    });

    it('volet de détail ouvert, en direct : un refus 403 ferme le volet, efface la liste et affiche l’erreur', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);
      root.querySelector<HTMLElement>(`[data-ride-detail="${OPERATOR.id}"]`)?.click();
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${OPERATOR.id}`)
        .flush(OPERATOR);
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${OPERATOR.id}/events`)
        .flush({ items: [], nextCursor: null });
      await settle();

      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${OPERATOR.id}`)
        .flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(rows()).toHaveLength(0);
      expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
      expect(typed(root.querySelector('[data-testid="rides-mode"] .mode-badge'))).toBe(
        'Relecture automatique suspendue',
      );
    });

    it('volet ouvert : la relecture de fermeture en échec est réessayée au tour suivant, puis plus de relecture', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);
      root.querySelector<HTMLElement>(`[data-ride-detail="${HAILED.id}"]`)?.click();
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${HAILED.id}`)
        .flush(HAILED);
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${HAILED.id}/events`)
        .flush({ items: [], nextCursor: null });
      await settle();

      // Nouvelle course retenue par le volet.
      const created = ride({ id: 'r-4', revision: 1, createdAt: '2026-10-31T10:25:00Z' });
      await push(created);
      expect(rows()).toHaveLength(2);

      Array.from(root.querySelectorAll<HTMLButtonElement>('dialog button'))
        .find((item) => text(item) === 'Fermer')
        ?.click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      // Relecture de fermeture en échec : la liste reste, sans la nouvelle course.
      expectRides().flush(null, { status: 503, statusText: 'Service Unavailable' });
      await settle();
      expect(rows()).toHaveLength(2);

      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 - 1);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);

      // Tour suivant : nouvelle tentative, toujours en direct.
      vi.advanceTimersByTime(1);
      await settle();
      expect(root.querySelector('[data-testid="rides-mode"]')?.getAttribute('data-mode')).toBe(
        'live',
      );
      const retry = expectRides();
      expect(retry.request.params.keys()).toEqual(['limit']);
      retry.flush({ items: [created, HAILED, OPERATOR], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(3);

      // Relecture faite : plus de relecture en direct.
      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000 * 3);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);
    });

    it('filtre avec pages suivantes : une liste vidée accepte une nouvelle course récente, pas une plus ancienne que les pages lues', async () => {
      const searching = ride({
        id: 'r-6',
        status: 'RECHERCHE',
        revision: 2,
        createdAt: '2026-10-31T10:20:00Z',
      });
      await load([HAILED, OPERATOR]);
      await chooseStatus('RECHERCHE');
      await submitFilters();
      expectRides().flush({ items: [searching], nextCursor: 'curseur-2' });
      await settle();
      await goLive([searching], 'curseur-2');

      // La seule course affichée sort du filtre : liste vide, d'autres pages restent.
      await push({ ...searching, status: 'ACCEPTEE', revision: 3 });
      expect(rows()).toHaveLength(0);

      // Nouvelle course du filtre, plus récente que les pages lues : ajoutée.
      await push(
        ride({ id: 'r-7', status: 'RECHERCHE', revision: 1, createdAt: '2026-10-31T10:30:00Z' }),
      );
      expect(rows()).toHaveLength(1);
      expect(root.querySelector('[data-ride-row="r-7"]')).not.toBeNull();

      // Plus ancienne que la plus ancienne course lue : laissée à « Afficher plus ».
      await push(
        ride({ id: 'r-8', status: 'RECHERCHE', revision: 1, createdAt: '2026-10-31T08:00:00Z' }),
      );
      expect(rows()).toHaveLength(1);
      expect(root.querySelector('[data-ride-row="r-8"]')).toBeNull();
      http.expectNone((r) => r.url === RIDES_URL);
    });

    it('plusieurs pages : les messages s’appliquent, et la reconnexion revient à la première page, annoncée', async () => {
      await load([HAILED, OPERATOR], 'curseur-2');
      await goLive([HAILED, OPERATOR], 'curseur-2');
      button('Afficher plus').click();
      await settle();
      expectRides().flush({ items: [PAID], nextCursor: 'curseur-3' });
      await settle();
      expect(rows()).toHaveLength(3);
      // Rien n'est suspendu en direct : pas de note de suspension.
      expect(text(root.querySelector('[data-testid="rides-note-slot"]'))).toBe('');

      await push(newer(PAID, { status: 'ANNULEE' }));
      expect(cell(2, 'ride-status')).toBe('Annulée');

      // Coupure : un changement d'une course de la page 2 serait perdu, le courtier ne rejoue rien.
      realtime.drop();
      await settle();
      realtime.open();
      await settle();
      const resync = expectRides();
      expect(resync.request.params.keys()).toEqual(['limit']);
      resync.flush({
        items: [HAILED, newer(OPERATOR, { status: 'ACCEPTEE' })],
        nextCursor: 'curseur-2',
      });
      await settle();

      // Seule la première page, relue, reste affichée : aucune ligne non vérifiée n'est gardée.
      expect(rows()).toHaveLength(2);
      expect(root.querySelector(`[data-ride-row="${PAID.id}"]`)).toBeNull();
      expect(cell(1, 'ride-status')).toBe('Acceptée');
      expect(await announced()).toBe(
        `Liste resynchronisée avec le direct : retour à la première page, 2 courses affichées.`,
      );

      // « Afficher plus » relit la page suivante, à jour.
      button('Afficher plus').click();
      await settle();
      const more = expectRides();
      expect(more.request.params.get('cursor')).toBe('curseur-2');
      more.flush({
        items: [{ ...PAID, status: 'ANNULEE', revision: PAID.revision + 2 }],
        nextCursor: null,
      });
      await settle();
      expect(rows()).toHaveLength(3);
      expect(cell(2, 'ride-status')).toBe('Annulée');
    });

    it('filtre RECHERCHE : une course retirée ne réapparaît pas sur un état plus ancien reçu ensuite', async () => {
      const searching = ride({
        id: 'r-6',
        status: 'RECHERCHE',
        revision: 2,
        createdAt: '2026-10-31T10:20:00Z',
      });
      await load([HAILED, OPERATOR]);
      await chooseStatus('RECHERCHE');
      await submitFilters();
      expectRides().flush({ items: [searching], nextCursor: null });
      await settle();
      await goLive([searching]);
      expect(rows()).toHaveLength(1);

      // Révision 3 (ACCEPTEE) : la course sort du filtre.
      await push({ ...searching, status: 'ACCEPTEE', revision: 3 });
      expect(rows()).toHaveLength(0);

      // Révision 2 (RECHERCHE), en retard, avec un autre messageId : ignorée.
      await push(searching);
      expect(rows()).toHaveLength(0);

      // Une relecture REST plus ancienne (révision 2) ne la fait pas revenir non plus.
      button('Actualiser').click();
      await settle();
      expectRides().flush({ items: [searching], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(0);

      // Un état plus récent qui correspond de nouveau au filtre n'est pas bloqué.
      await push({ ...searching, revision: 5 });
      expect(rows()).toHaveLength(1);
    });

    /** Mémoire interne de la page (dernier état connu et messages en attente), lue par le test. */
    function memory(): { known: KnownRides; received: Map<string, Ride> } {
      return fixture.componentInstance as unknown as {
        known: KnownRides;
        received: Map<string, Ride>;
      };
    }

    it('course hors du filtre reçue par message : ni client, ni chauffeur, ni lieu, ni motif gardés', async () => {
      const searching = ride({
        id: 'r-6',
        status: 'RECHERCHE',
        revision: 2,
        createdAt: '2026-10-31T10:20:00Z',
      });
      await load([HAILED, OPERATOR]);
      await chooseStatus('RECHERCHE');
      await submitFilters();
      expectRides().flush({ items: [searching], nextCursor: null });
      await settle();
      await goLive([searching]);

      const cancelled = ride({
        id: 'r-8',
        status: 'ANNULEE',
        revision: 7,
        passenger: { id: null, displayName: 'Client DÉMO', phoneNumber: '+221770000009' },
        driver: { id: 'd-1', firstName: 'Modou', lastName: 'DÉMO' },
        cancellation: {
          cancelledBy: { userId: null, role: 'OPERATOR' },
          reason: 'Motif DÉMO',
          cancelledAt: '2026-10-31T10:25:00Z',
        },
        createdAt: '2026-10-31T10:15:00Z',
      });
      await push(cancelled);
      expect(rows()).toHaveLength(1);

      const { known, received } = memory();
      expect(received.size).toBe(0);
      const kept = known.get('r-8');
      expect(Object.keys(kept ?? {}).sort()).toEqual(['createdAt', 'id', 'revision', 'status']);
      expect(JSON.stringify(kept)).not.toMatch(/DÉMO|221770000009|Motif|Gare|Hôpital/);
      // La course affichée non plus : l'état complet n'est que dans la ligne.
      expect(Object.keys(known.get('r-6') ?? {}).sort()).toEqual([
        'createdAt',
        'id',
        'revision',
        'status',
      ]);
      // La projection suffit à écarter un état plus ancien de la course filtrée.
      await push({ ...cancelled, status: 'RECHERCHE', revision: 6 });
      expect(rows()).toHaveLength(1);
    });

    it('relecture REST plus ancienne qu’une course connue dans le filtre et non affichée : retirée, puis relue au tour suivant', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);
      // Le cœur rend OPERATOR plus récente (révision supérieure), puis l'opérateur choisit un
      // autre filtre : la ligne disparaît, seule la projection reste.
      await push(newer(OPERATOR, { status: 'RECHERCHE' }));
      await chooseStatus('EN_COURSE');
      await submitFilters();
      expectRides().flush({ items: [HAILED], nextCursor: null });
      await settle();
      await chooseStatus('');
      await submitFilters();
      // Réponse plus ancienne que la projection (révision d'avant le message) : pas affichée.
      expectRides().flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(1);
      expect(cell(0, 'ride-status')).toBe('En course');

      // La resynchronisation est due : le minuteur relit la première page, à jour.
      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
      await settle();
      expectRides().flush({
        items: [HAILED, newer(OPERATOR, { status: 'RECHERCHE' })],
        nextCursor: null,
      });
      await settle();
      expect(rows()).toHaveLength(2);
      expect(cell(1, 'ride-status')).toBe("Recherche d'un chauffeur");
      // Lecture réussie : plus de relecture en direct.
      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);
    });

    it('« Actualiser » servi plus ancien qu’une ligne affichée : la ligne garde son état poussé, sans relecture', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);
      await push(newer(OPERATOR, { status: 'ACCEPTEE' }));

      button('Actualiser').click();
      await settle();
      expectRides().flush({ items: [HAILED, OPERATOR], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(2);
      expect(cell(1, 'ride-status')).toBe('Acceptée');

      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
      await settle();
      http.expectNone((r) => r.url === RIDES_URL);
    });

    it('vide le dernier état connu et les messages en attente à la destruction de la page', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);
      await push(newer(PAID, { status: 'ANNULEE' }));
      button('Actualiser').click();
      await settle();
      // Message reçu pendant la lecture : en attente de sa réponse.
      await push(newer(HAILED, { status: 'TERMINEE' }));
      const { known, received } = memory();
      expect(known.size).toBeGreaterThan(0);
      expect(received.size).toBe(1);
      const pending = expectRides();

      fixture.destroy();

      expect(pending.cancelled).toBe(true);
      expect(known.size).toBe(0);
      expect(received.size).toBe(0);
    });

    it('une relecture REST plus récente que le dernier message l’emporte, et l’ancien message reste ignoré', async () => {
      await load([HAILED, OPERATOR]);
      await goLive([HAILED, OPERATOR]);
      await push(newer(OPERATOR, { status: 'ACCEPTEE' }));

      button('Actualiser').click();
      await settle();
      const fresher: Ride = { ...OPERATOR, status: 'SUR_PLACE', revision: OPERATOR.revision + 3 };
      expectRides().flush({ items: [HAILED, fresher], nextCursor: null });
      await settle();
      expect(cell(1, 'ride-status')).toBe('Sur place');

      await push({ ...OPERATOR, status: 'ACCEPTEE', revision: OPERATOR.revision + 2 });
      expect(cell(1, 'ride-status')).toBe('Sur place');
    });
  });

  describe('pagination', () => {
    it('ajoute la page suivante avec le curseur, puis retire « Afficher plus »', async () => {
      await load([HAILED, OPERATOR], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      const request = expectRides();
      expect(request.request.params.get('cursor')).toBe('curseur-2');
      expect(request.request.params.get('limit')).toBe(String(RIDE_PAGE_SIZE));
      request.flush({ items: [PAID], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(3);
      expect(hasButton('Afficher plus')).toBe(false);
    });

    /** Textes successifs (non vides) de la zone d'annonce pendant `run`, délai d'écriture compris. */
    async function announcedDuring(run: () => Promise<void>): Promise<string[]> {
      const zone = root.querySelector('[data-testid="rides-announce"]') as Element;
      const said: string[] = [];
      const observer = new MutationObserver(() => {
        const current = text(zone);
        if (current) {
          said.push(current);
        }
      });
      observer.observe(zone, { childList: true, subtree: true, characterData: true });
      await run();
      await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
      await settle();
      observer.disconnect();
      return said;
    }

    const MORE_PAUSED = `Page suivante affichée. Relecture automatique suspendue tant que plusieurs pages sont affichées${NBSP}: utilisez «${NBSP}Actualiser${NBSP}».`;

    it('annonce la suspension une seule fois avec la page suivante, et pas aux pages d’après', async () => {
      await load([HAILED], 'curseur-2');
      await announced();

      const second = await announcedDuring(async () => {
        button('Afficher plus').click();
        await settle();
        expectRides().flush({ items: [OPERATOR], nextCursor: 'curseur-3' });
        await settle();
      });
      expect(second).toEqual([text({ textContent: MORE_PAUSED } as Element)]);
      expect(typed(root.querySelector('[data-testid="rides-announce"]'))).toBe(MORE_PAUSED);

      // Troisième page : la suspension, déjà annoncée, n'est pas répétée.
      const third = await announcedDuring(async () => {
        button('Afficher plus').click();
        await settle();
        expectRides().flush({ items: [PAID], nextCursor: null });
        await settle();
      });
      expect(third).toEqual([]);
      expect(rows()).toHaveLength(3);
    });

    it('annonce la suspension quand la page suivante arrive après « Réessayer »', async () => {
      await load([HAILED], 'curseur-2');
      button('Afficher plus').click();
      await settle();
      expectRides().error(new ProgressEvent('error'));
      await settle();

      const said = await announcedDuring(async () => {
        button('Réessayer').click();
        await settle();
        expectRides().flush({ items: [OPERATOR], nextCursor: null });
        await settle();
      });
      expect(said).toEqual([text({ textContent: MORE_PAUSED } as Element)]);
    });

    it('réserve la place de la note dans tous les états : le bloc ne change pas de hauteur', async () => {
      await render();
      const slot = () => root.querySelector('[data-testid="rides-summary"] .read-at-note-slot');
      // Chargement : place réservée, vide.
      const reserved = slot();
      expect(reserved).not.toBeNull();
      expect(text(reserved)).toBe('');

      expectRides().flush({ items: [HAILED], nextCursor: 'curseur-2' });
      await settle();
      // Sans note : la même place, toujours vide.
      expect(slot()).toBe(reserved);
      expect(reserved?.querySelector('.read-at-note')).toBeNull();

      button('Afficher plus').click();
      await settle();
      expectRides().flush({ items: [OPERATOR], nextCursor: null });
      await settle();
      // Avec la note : elle prend la place réservée, sans nouvel élément autour.
      expect(slot()).toBe(reserved);
      expect(typed(reserved?.querySelector('.read-at-note'))).toContain(
        'Relecture automatique suspendue',
      );

      button('Actualiser').click();
      await settle();
      expect(slot()).toBe(reserved);
      expectRides().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();
      // Échec de la lecture : la place reste réservée.
      expect(slot()).toBe(reserved);
      expect(text(reserved)).toBe('');
    });

    it('garde le filtre sur la page suivante', async () => {
      await load();
      await chooseStatus('PAYEE');
      await submitFilters();
      expectRides().flush({ items: [PAID], nextCursor: 'curseur-f' });
      await settle();

      button('Afficher plus').click();
      await settle();
      const request = expectRides();
      expect(request.request.params.getAll('status')).toEqual(['PAYEE']);
      expect(request.request.params.get('cursor')).toBe('curseur-f');
      request.flush({ items: [], nextCursor: null });
    });

    it('garde la liste après l’échec de la page suivante et réessaie la même page', async () => {
      await load([HAILED, OPERATOR], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      expectRides().error(new ProgressEvent('error'));
      await settle();

      expect(rows()).toHaveLength(2);
      expect(root.querySelector('[role="alert"]')?.textContent).toContain(
        'Le serveur ne répond pas',
      );

      button('Réessayer').click();
      await settle();
      const retry = expectRides();
      expect(retry.request.params.get('cursor')).toBe('curseur-2');
      retry.flush({ items: [PAID], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(3);
      expect(root.textContent).not.toContain('Le serveur ne répond pas');
    });

    it('propose de se reconnecter sur un 401 de la page suivante et vide la liste (#461)', async () => {
      await load([HAILED, OPERATOR], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      expectRides().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(rows()).toHaveLength(0);
      expect(hasButton('Réessayer')).toBe(false);
      expect(hasButton('Afficher plus')).toBe(false);
      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalledOnce();
      expectNoBackHome(root);
    });
  });

  describe('filtre', () => {
    it('propose tous les statuts du contrat', async () => {
      await load();

      const options = Array.from(root.querySelectorAll('#ride-status option')).map((o) => text(o));
      expect(options).toEqual([
        'Tous les statuts',
        'Demandée',
        "Recherche d'un chauffeur",
        'À attribuer',
        'Acceptée',
        'Sur place',
        'En course',
        'Terminée',
        'Payée',
        'Annulée',
      ]);
      expect(text(root.querySelector('label[for="ride-status"]'))).toBe('Statut');
    });

    it('envoie le statut choisi, sans curseur, et annonce une liste filtrée vide', async () => {
      await load();
      await chooseStatus('ANNULEE');
      await submitFilters();

      const request = expectRides();
      expect(request.request.params.getAll('status')).toEqual(['ANNULEE']);
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({ items: [], nextCursor: null });
      await settle();

      expect(root.querySelector('table')).toBeNull();
      expect(root.textContent).toContain('Aucune course ne correspond à ce filtre.');
    });

    it('efface le filtre et relit la liste complète', async () => {
      await load();
      await chooseStatus('EN_COURSE');
      await submitFilters();
      expectRides().flush({ items: [HAILED], nextCursor: null });
      await settle();

      button('Effacer le filtre').click();
      await settle();
      const request = expectRides();
      expect(request.request.params.keys()).toEqual(['limit']);
      request.flush({ items: [HAILED, OPERATOR, PAID], nextCursor: null });
      await settle();

      expect((root.querySelector('#ride-status') as HTMLSelectElement).value).toBe('');
      expect(rows()).toHaveLength(3);
    });
  });

  describe('erreurs', () => {
    it('signale une erreur réseau et recharge à la demande', async () => {
      await render();
      expectRides().error(new ProgressEvent('error'));
      await settle();

      const alert = root.querySelector('.state-error');
      expect(alert?.getAttribute('role')).toBe('alert');
      expect(text(alert?.querySelector('p'))).toBe(
        'Le serveur ne répond pas. Vérifiez la connexion, puis réessayez.',
      );
      button('Réessayer').click();
      await settle();
      expectRides().flush({ items: [HAILED], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(1);
    });

    it('signale un refus 403 de l’API sans proposer de réessayer', async () => {
      await render(['SUPPORT']);
      expectRides().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(root.querySelector('.state-error p'))).toContain("n'a pas le droit");
      expect(root.querySelector('.state-error button')).toBeNull();
      expectBackHome(root);
    });

    it('propose de se reconnecter sur un 401', async () => {
      await render();
      expectRides().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalledOnce();
    });

    it('signale une erreur du serveur sans montrer de code technique', async () => {
      await render();
      expectRides().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Internal Server Error',
      });
      await settle();

      expect(text(root.querySelector('.state-error p'))).toContain(
        'Le serveur a rencontré une erreur.',
      );
      expect(root.textContent).not.toContain('INTERNAL_ERROR');
    });
  });

  it('dit dans la zone d’avis que l’alerte du support est fermée après l’accusé', async () => {
    const alert = {
      id: 'alerte-rapprochement-demo',
      type: 'PAYMENT_RECONCILIATION_REQUIRED',
      status: 'OPEN',
      createdAt: '2027-01-02T09:15:00Z',
    };
    const click = async (testId: string) => {
      root.querySelector<HTMLElement>(`[data-testid="${testId}"]`)!.click();
      await settle();
    };
    const expectAlerts = () => http.expectOne((r) => r.url === '/api/v1/alerts');
    const zone = () => text(root.querySelector('.notice-zone'));
    await render(['SUPPORT']);
    expectRides().flush({ items: [PAID], nextCursor: null });
    expectAlerts().flush({ items: [alert], nextCursor: null });
    await settle();

    await click('reconciliation-acknowledge');
    await click('alert-ack-submit');
    http
      .expectOne(`/api/v1/alerts/${alert.id}/acknowledge`)
      .flush({ ...alert, status: 'RESOLVED' });
    await settle();
    expectAlerts().flush({ items: [], nextCursor: null });
    await settle();

    expect(zone()).toBe('Accusé de réception enregistré. L’alerte est fermée.');
    expect(root.querySelector('.notice-zone .alert-success')).not.toBeNull();
  });
});

describe('Courses : format du numéro du client', () => {
  it('groupe un numéro sénégalais E.164 et laisse tout autre texte tel quel', () => {
    expect(formatPhoneNumber('+221770000001')).toBe('+221 77 000 00 01');
    expect(formatPhoneNumber('0770000001')).toBe('0770000001');
    expect(formatPhoneNumber(null)).toBe('');
  });
});

describe('Courses : rôles', () => {
  function guard(roles: readonly BackofficeRole[]): boolean | UrlTree {
    const fake = new FakeAuthService(roles);
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideFakeAuth(fake)] });
    const route = (routes[0].children ?? []).find((child) => child.path === 'courses');
    const snapshot = { data: route?.data ?? {} } as unknown as ActivatedRouteSnapshot;
    return TestBed.runInInjectionContext(
      () => roleGuard(snapshot, {} as RouterStateSnapshot) as boolean | UrlTree,
    );
  }

  it('reprend les rôles du back-office de listRides dans le contrat, sans ADMIN', () => {
    expect(RIDE_READ_ROLES).toEqual(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT']);
    const item = NAVIGATION.find((entry) => entry.path === 'courses');
    expect(item?.roles).toEqual(RIDE_READ_ROLES);
    expect(item?.roles).not.toContain('ADMIN');
  });

  it('sert l’écran des courses, plus la page « À venir »', async () => {
    const route = (routes[0].children ?? []).find((child) => child.path === 'courses');
    const component = await (route?.loadComponent as () => Promise<unknown>)();
    // Page à deux vues : « Toutes les courses » (`Rides`) et « Non payées » (L1-PAY-02).
    expect(component).toBe(RidesPage);
  });

  it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'])(
    'ouvre l’écran au rôle %s',
    (role) => {
      expect(guard([role])).toBe(true);
    },
  );

  it('conduit l’administrateur à « Accès refusé »', () => {
    const result = guard(['ADMIN']);
    expect(result instanceof UrlTree).toBe(true);
    expect(String(result)).toBe('/acces-refuse');
  });
});
