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
import { payment } from '../../../../testing/payment-fixtures';
import { anonymizedRide, ride } from '../../../../testing/ride-fixtures';
import { DriverSummary, Ride, RideCancellationInfo } from '../../../api/ride.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import { Rides, RIDE_READ_ROLES, RIDES_REFRESH_SECONDS } from '../rides';

const RIDES_URL = '/api/v1/rides';

/** Course en cours, attribuée : chauffeur fictif dont la note ne doit jamais sortir. */
const ONGOING = ride({
  id: 'r-1',
  origin: 'APP',
  status: 'EN_COURSE',
  driver: { id: 'd-1', firstName: 'Aliou', lastName: 'Démo', averageRating: 4.8 } as DriverSummary,
  vehicle: { id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' },
  announcedPriceXof: 500,
  discountXof: 100,
  amountDueXof: 400,
  paymentMethod: 'WAVE',
  createdAt: '2026-10-31T09:10:00Z',
  acceptedAt: '2026-10-31T09:11:00Z',
  arrivedAt: '2026-10-31T09:18:00Z',
  startedAt: '2026-10-31T09:20:00Z',
  completedAt: null,
  paidAt: null,
  cancelledAt: null,
});

/** Course saisie par l'opérateur, sans chauffeur, telle que la liste l'affiche. */
const TO_ASSIGN = ride({
  id: 'r-2',
  origin: 'OPERATEUR',
  status: 'DISPATCH_OPERATEUR',
  passenger: { id: null, displayName: 'Client DÉMO', phoneNumber: '+221770000001' },
  driver: null,
  vehicle: null,
  createdAt: '2026-10-31T09:40:00Z',
});

/** Motif long, saisi d'un trait par l'opérateur (fictif). */
const LONG_REASON =
  'Client injoignable après trois appels (démo) : la demande a été saisie en double par erreur, ' +
  'la course correcte reste en attente. Aucune donnée personnelle dans ce motif de démonstration.';

/** Annulation par l'opérateur, auteur fictif. */
const CANCELLATION: RideCancellationInfo = {
  cancelledBy: {
    userId: '0193f0c2-0000-7000-8000-0000000000a9',
    role: 'OPERATOR',
    displayName: 'Opérateur Démo',
  },
  reason: LONG_REASON,
  fromStatus: 'DISPATCH_OPERATEUR',
  cancelledAt: '2026-10-31T09:52:00Z',
};

/** La même course, annulée entre-temps par l'opérateur : la liste ne le sait pas encore. */
const CANCELLED: Ride = {
  ...TO_ASSIGN,
  status: 'ANNULEE',
  version: 2,
  revision: 3,
  cancellation: CANCELLATION,
  cancelledAt: '2026-10-31T09:52:00Z',
};

const LEAKY = ride({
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

describe('Courses : détail d’une course', () => {
  let fixture: ComponentFixture<Rides>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function render(
    items: Ride[] = [ONGOING, TO_ASSIGN],
    roles: readonly BackofficeRole[] = ['OPERATOR'],
  ) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [Rides],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Rides);
    root = fixture.nativeElement as HTMLElement;
    await settle();
    expectRides().flush({ items, nextCursor: null });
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

  function expectGetRide(rideId: string): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${rideId}`);
  }

  function opener(rideId: string): HTMLButtonElement {
    const found = root.querySelector<HTMLButtonElement>(`[data-ride-detail="${rideId}"]`);
    if (!found) {
      throw new Error(`Pas d’accès au détail : ${rideId}`);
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

  function detail(): HTMLElement {
    return drawer().querySelector('[data-testid="ride-detail"]') as HTMLElement;
  }

  function field(testId: string): string {
    return text(drawer().querySelector(`[data-testid="${testId}"]`));
  }

  /** Paires « libellé : valeur » d'un récapitulatif. */
  function pairs(testId: string): string[] {
    return Array.from(drawer().querySelectorAll(`[data-testid="${testId}"] .recap-item`)).map(
      (item) => `${text(item.querySelector('dt'))} : ${text(item.querySelector('dd'))}`,
    );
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

  /** Zone d'annonce du volet, lue après le délai d'écriture du message. */
  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    const zone = drawer().querySelector('[data-testid="ride-detail-announce"]');
    expect(zone?.getAttribute('role')).toBe('status');
    expect(zone?.getAttribute('aria-live')).toBe('polite');
    return text(zone);
  }

  async function open(rideId: string) {
    const target = opener(rideId);
    target.focus();
    target.click();
    await settle();
  }

  async function openWith(rideId: string, served: Ride) {
    await open(rideId);
    expectGetRide(rideId).flush(served);
    await settle();
  }

  async function close() {
    button('Fermer', drawer()).click();
    await settle();
  }

  function expectHistory(rideId: string): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${rideId}/events`);
  }

  afterEach(() => {
    // L'historique, lu après la course, a sa propre suite de tests (`ride-history.spec.ts`) : les
    // lectures que les tests du volet laissent en attente sont écartées ici.
    http.match((r) => r.url.endsWith('/events'));
    // Idem pour les paiements (`ride-payments.spec.ts`).
    http.match((r) => r.url.endsWith('/payments'));
    // Le bandeau du support lit ses alertes (`refund-alerts.spec.ts`).
    http.match((r) => r.url === '/api/v1/alerts');
    http.verify();
  });

  describe('ouverture', () => {
    it('ouvre chaque course par sa date, nommée pour le lecteur d’écran', async () => {
      await render();

      const target = opener(TO_ASSIGN.id);
      expect(text(target)).toBe('31/10/2026 · 09:40');
      expect(target.getAttribute('aria-label')).toBe(
        'Voir le détail de la course créée le 31/10/2026 · 09:40',
      );
      expect(target.closest('th')?.getAttribute('scope')).toBe('row');
      expect(target.classList).toContain('btn');
    });

    for (const role of RIDE_READ_ROLES) {
      it(`s’ouvre pour le rôle ${role} et relit la course par son identifiant (getRide)`, async () => {
        await render([ONGOING, TO_ASSIGN], [role]);
        await open(TO_ASSIGN.id);

        expect(text(drawer().querySelector('.drawer-title'))).toBe('Détail de la course');
        expect(text(drawer().querySelector('.drawer-subtitle'))).toBe(
          'Course créée le 31/10/2026 · 09:40',
        );
        expectGetRide(TO_ASSIGN.id).flush(TO_ASSIGN);
        await settle();
        expect(field('ride-detail-status')).toBe('À attribuer');
      });
    }

    it('annonce le chargement, puis le détail affiché', async () => {
      await render();
      await open(ONGOING.id);

      expect(text(drawer().querySelector('[data-testid="ride-detail-loading"]'))).toBe(
        'Chargement de la course…',
      );
      expect(await announced()).toBe('Chargement de la course…');

      expectGetRide(ONGOING.id).flush(ONGOING);
      await settle();
      expect(drawer().querySelector('[data-testid="ride-detail-loading"]')).toBeNull();
      expect(await announced()).toBe('Détail de la course affiché.');
    });

    it('montre la course relue, pas la ligne de la liste', async () => {
      await render();
      // La liste la montre encore « À attribuer » : le serveur la sert annulée.
      await openWith(TO_ASSIGN.id, CANCELLED);

      expect(field('ride-detail-status')).toBe('Annulée');
      expect(drawer().querySelector('[data-testid="ride-detail-cancellation"]')).not.toBeNull();
    });

    it('place le focus dans le volet, puis le rend à la date à la fermeture', async () => {
      await render();
      await open(ONGOING.id);

      expect(document.activeElement).toBe(detail());
      expect(detail().getAttribute('tabindex')).toBe('-1');
      expect(detail().getAttribute('aria-label')).toBe('Détail de la course');

      expectGetRide(ONGOING.id).flush(ONGOING);
      await settle();
      expect(drawer().contains(document.activeElement)).toBe(true);

      await close();
      expect(root.querySelector('dialog')).toBeNull();
      expect(document.activeElement).toBe(opener(ONGOING.id));
    });

    it('se ferme avec Échap, même pendant le chargement, et abandonne la lecture', async () => {
      await render();
      await open(ONGOING.id);
      const pending = expectGetRide(ONGOING.id);

      drawer().dispatchEvent(new Event('cancel', { cancelable: true }));
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(pending.cancelled).toBe(true);
      expect(document.activeElement).toBe(opener(ONGOING.id));
    });
  });

  describe('contenu', () => {
    it('affiche une course en cours attribuée : statut, origine, trajet, chauffeur et véhicule', async () => {
      await render();
      await openWith(ONGOING.id, ONGOING);

      expect(field('ride-detail-status')).toBe('En course');
      expect(field('ride-detail-origin')).toBe('App');
      expect(field('ride-detail-pickup')).toBe('Gare routière (démo)');
      expect(field('ride-detail-dropoff')).toBe('Hôpital régional (démo)');
      expect(pairs('ride-detail-assignment')).toEqual([
        'Chauffeur : Aliou Démo',
        'Véhicule : DEMO-ZG-01 N° 01',
      ]);
      // Pas de bloc d'annulation pour une course qui n'est pas annulée.
      expect(drawer().querySelector('[data-testid="ride-detail-cancellation"]')).toBeNull();
    });

    it('affiche les montants en FCFA entiers et le mode de paiement prévu', async () => {
      await render();
      await openWith(ONGOING.id, ONGOING);

      expect(pairs('ride-detail-amounts')).toEqual([
        'Prix annoncé : 500 FCFA',
        'Réduction : 100 FCFA',
        'Montant dû : 400 FCFA',
        'Mode de paiement prévu : Wave',
      ]);
    });

    it('dit « Aucune » sans réduction, et nomme chaque mode de paiement du contrat', async () => {
      await render();
      await openWith(TO_ASSIGN.id, { ...TO_ASSIGN, paymentMethod: 'ORANGE_MONEY' });

      expect(pairs('ride-detail-amounts')).toEqual([
        'Prix annoncé : 500 FCFA',
        'Réduction : Aucune',
        'Montant dû : 500 FCFA',
        'Mode de paiement prévu : Orange Money',
      ]);
      await close();

      await openWith(TO_ASSIGN.id, { ...TO_ASSIGN, paymentMethod: 'CASH' });
      expect(pairs('ride-detail-amounts')).toContain('Mode de paiement prévu : Espèces');
    });

    it('n’affiche jamais un montant arrondi ou invalide', async () => {
      await render();
      await openWith(TO_ASSIGN.id, {
        ...TO_ASSIGN,
        announcedPriceXof: 2 ** 53,
        discountXof: -1,
        amountDueXof: 1.5,
      });

      expect(pairs('ride-detail-amounts').slice(0, 3)).toEqual([
        'Prix annoncé : Montant non affichable',
        'Réduction : Montant non affichable',
        'Montant dû : Montant non affichable',
      ]);
    });

    it('liste les seules étapes horodatées, à l’heure de Dakar', async () => {
      await render();
      await openWith(ONGOING.id, ONGOING);

      // Dakar est en UTC+0 toute l'année : l'heure affichée est celle du serveur, quel que soit
      // le fuseau du poste.
      expect(pairs('ride-detail-steps')).toEqual([
        'Créée le : 31/10/2026 · 09:10',
        'Acceptée le : 31/10/2026 · 09:11',
        'Chauffeur sur place le : 31/10/2026 · 09:18',
        'Client pris en charge le : 31/10/2026 · 09:20',
      ]);
    });

    it('signale une course non attribuée et une destination non saisie', async () => {
      await render();
      await openWith(TO_ASSIGN.id, { ...TO_ASSIGN, dropoff: null });

      expect(pairs('ride-detail-assignment')).toEqual(['Attribution : Non attribuée']);
      expect(field('ride-detail-dropoff')).toBe('Destination non saisie');
    });

    it('n’affiche ni la note du chauffeur, ni coordonnée, ni identifiant brut, ni le client', async () => {
      await render();
      await openWith(ONGOING.id, ONGOING);

      const shown = detail().textContent ?? '';
      expect(shown).not.toMatch(/4[,.]8|★|note/i);
      expect(shown).not.toMatch(/12[.,]5\d|-?16[.,]2\d/);
      expect(shown).not.toMatch(/0193f0c2|r-1|d-1|v-1/);
      await close();

      // Course opérateur dont le serveur sert le nom et le numéro du client : ni l'un ni l'autre
      // n'apparaît dans le volet (constat 1 de la revue de conformité).
      await openWith(TO_ASSIGN.id, CANCELLED);
      const withCustomer = (detail().textContent ?? '').replace(/\s+/g, ' ');
      expect(withCustomer).not.toContain('Client DÉMO');
      expect(withCustomer).not.toContain('77 000 00 01');
      expect(withCustomer).not.toContain('+221770000001');
      expect(withCustomer).not.toContain('770000001');
    });

    it('n’affiche aucune clé de traduction brute', async () => {
      await render();
      await openWith(TO_ASSIGN.id, CANCELLED);

      expect(drawer().textContent).not.toMatch(/rides\.|errors\.|common\./);
    });

    it('rend un mode de paiement inconnu par un libellé fixe', async () => {
      await render();
      await openWith(ONGOING.id, { ...ONGOING, paymentMethod: 'CARTE' as Ride['paymentMethod'] });

      expect(pairs('ride-detail-amounts')).toContain('Mode de paiement prévu : Mode inconnu');
    });
  });

  describe('annulation', () => {
    it('affiche le motif, le rôle de l’auteur, le statut avant l’annulation et l’heure', async () => {
      await render();
      await openWith(TO_ASSIGN.id, CANCELLED);

      const block = drawer().querySelector('[data-testid="ride-detail-cancellation"]');
      expect(text(block?.querySelector('h3'))).toBe('Annulation');
      expect(field('ride-detail-reason')).toBe(LONG_REASON);
      expect(field('ride-detail-cancelled-by')).toBe("Opérateur d'exploitation");
      expect(field('ride-detail-from-status')).toBe('À attribuer');
      expect(field('ride-detail-cancelled-at')).toBe('31/10/2026 · 09:52');
      // Rôle seulement : ni identifiant ni nom de l'auteur.
      expect(text(block)).not.toContain('0193f0c2-0000-7000-8000-0000000000a9');
      expect(text(block)).not.toContain('Opérateur Démo');
      // L'heure d'annulation figure aussi dans les étapes.
      expect(pairs('ride-detail-steps')).toContain('Annulée le : 31/10/2026 · 09:52');
    });

    it('affiche un motif contenant du HTML comme du texte, sans l’interpréter', async () => {
      const markup = '<img src="x" onerror="alert(1)"><b>gras</b> <script>alert(2)</script>';
      await render();
      await openWith(TO_ASSIGN.id, {
        ...CANCELLED,
        cancellation: { ...CANCELLATION, reason: markup },
      });

      const reason = drawer().querySelector('[data-testid="ride-detail-reason"]');
      expect(reason?.textContent).toBe(markup);
      expect(reason?.children).toHaveLength(0);
      expect(drawer().querySelector('img, b, script')).toBeNull();
    });

    it('garde les retours à la ligne du motif, sans débordement horizontal', async () => {
      await render();
      await openWith(TO_ASSIGN.id, {
        ...CANCELLED,
        cancellation: { ...CANCELLATION, reason: 'Ligne 1\nLigne 2' },
      });

      const reason = drawer().querySelector('[data-testid="ride-detail-reason"]');
      expect(reason?.textContent).toBe('Ligne 1\nLigne 2');
      expect(reason?.classList).toContain('reason');
    });

    it('nomme chaque auteur possible par son rôle, et un rôle inconnu par un libellé fixe', async () => {
      const labels: Record<string, string> = {
        PASSENGER: 'Passager',
        DRIVER: 'Chauffeur',
        OPERATOR: "Opérateur d'exploitation",
        FLEET_MANAGER: 'Gestionnaire de flotte',
        SUPPORT: 'Support client',
        ADMIN: 'Administrateur',
        SYSTEM: 'Système (automatique)',
        ROBOT: 'Auteur inconnu',
      };
      await render();
      for (const [role, label] of Object.entries(labels)) {
        await openWith(TO_ASSIGN.id, {
          ...CANCELLED,
          cancellation: {
            ...CANCELLATION,
            cancelledBy: { role: role as 'SYSTEM', userId: null },
          },
        });
        expect(field('ride-detail-cancelled-by')).toBe(label);
        await close();
      }
    });

    it('sans statut d’origine, ne montre pas la ligne ; sans annulation servie, le dit', async () => {
      await render();
      await openWith(TO_ASSIGN.id, {
        ...CANCELLED,
        cancellation: { ...CANCELLATION, fromStatus: undefined },
      });
      expect(drawer().querySelector('[data-testid="ride-detail-from-status"]')).toBeNull();
      await close();

      await openWith(TO_ASSIGN.id, { ...CANCELLED, cancellation: null });
      expect(text(drawer().querySelector('[data-testid="ride-detail-cancellation"]'))).toBe(
        "Annulation Le motif et l'auteur de l'annulation ne sont pas disponibles pour cette course.",
      );
    });

    it('ne journalise ni le motif ni la course dans la console', async () => {
      const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((method) =>
        vi.spyOn(console, method).mockImplementation(() => undefined),
      );
      await render();
      await openWith(TO_ASSIGN.id, CANCELLED);

      for (const spy of spies) {
        expect(spy).not.toHaveBeenCalled();
        spy.mockRestore();
      }
    });
  });

  describe('course anonymisée', () => {
    const ANONYMIZED = anonymizedRide({ id: 'r-anon', origin: 'OPERATEUR', status: 'PAYEE' });
    const ANONYMIZED_CANCELLED = anonymizedRide({
      id: 'r-anon-c',
      origin: 'OPERATEUR',
      status: 'ANNULEE',
      cancellation: {
        cancelledBy: { userId: 'u-9', role: 'OPERATOR', displayName: null },
        fromStatus: 'DISPATCH_OPERATEUR',
        cancelledAt: '2026-10-31T09:52:00Z',
      },
      cancelledAt: '2026-10-31T09:52:00Z',
    });

    it('affiche la mention, sans départ ni destination ni « undefined », et dit que la course reste une donnée personnelle', async () => {
      expect('pickup' in ANONYMIZED).toBe(false);
      await render([ANONYMIZED]);
      await openWith(ANONYMIZED.id, ANONYMIZED);

      expect(field('ride-detail-anonymized')).toContain('Course anonymisée le 02/11/2027');
      expect(field('ride-detail-anonymized')).toContain(
        "la langue du client, l'indication pour le chauffeur",
      );
      expect(field('ride-detail-anonymized')).toContain('(pseudonymisée).');
      expect(field('ride-detail-anonymized')).toContain('encore une donnée personnelle');
      expect(field('ride-detail-pickup')).toBe('Effacé (course anonymisée)');
      expect(field('ride-detail-dropoff')).toBe('Effacé (course anonymisée)');
      expect(text(detail())).not.toContain('undefined');
      expect(text(detail())).not.toContain('Lieu sans libellé');
      expect(text(detail())).not.toContain('Destination non saisie');
      // Les montants et le paiement sont gardés.
      expect(pairs('ride-detail-amounts')).toContain('Prix annoncé : 500 FCFA');
    });

    it('affiche une course anonymisée annulée, au motif effacé, avec l’auteur et l’heure gardés', async () => {
      await render([ANONYMIZED_CANCELLED]);
      await openWith(ANONYMIZED_CANCELLED.id, ANONYMIZED_CANCELLED);

      expect(field('ride-detail-reason')).toBe('Effacé (course anonymisée)');
      expect(field('ride-detail-cancelled-by')).toBe("Opérateur d'exploitation");
      expect(field('ride-detail-cancelled-at')).toBe('31/10/2026 · 09:52');
      expect(text(detail())).not.toContain('undefined');
    });

    it('lit l’historique aux positions et motifs nuls sans erreur', async () => {
      await render([ANONYMIZED_CANCELLED]);
      await openWith(ANONYMIZED_CANCELLED.id, ANONYMIZED_CANCELLED);
      expectHistory(ANONYMIZED_CANCELLED.id).flush({
        items: [
          {
            id: 'e-1',
            rideId: ANONYMIZED_CANCELLED.id,
            sequence: 1,
            fromStatus: null,
            toStatus: 'DEMANDEE',
            actor: { userId: null, role: 'SYSTEM', displayName: null },
            position: null,
            reason: null,
            occurredAt: '2026-10-31T09:40:00Z',
            recordedAt: '2026-10-31T09:40:01Z',
          },
          {
            id: 'e-2',
            rideId: ANONYMIZED_CANCELLED.id,
            sequence: 2,
            fromStatus: 'DEMANDEE',
            toStatus: 'ANNULEE',
            actor: { userId: 'u-9', role: 'OPERATOR', displayName: null },
            position: null,
            reason: null,
            occurredAt: '2026-10-31T09:52:00Z',
            recordedAt: '2026-10-31T09:52:01Z',
          },
        ],
        nextCursor: null,
      });
      await settle();

      expect(drawer().querySelectorAll('[data-testid="ride-event-transition"]').length).toBe(2);
      expect(text(drawer().querySelector('[data-testid="ride-history"]'))).not.toContain(
        'undefined',
      );
    });

    it('ne lit jamais les valeurs restantes d’une course marquée anonymisée : ni texte, ni aria-label', async () => {
      await render([LEAKY]);
      await openWith(LEAKY.id, LEAKY);
      expectHistory(LEAKY.id).flush({
        items: [
          {
            id: 'e-1',
            rideId: LEAKY.id,
            sequence: 1,
            fromStatus: 'DEMANDEE',
            toStatus: 'ANNULEE',
            actor: { userId: 'u-9', role: 'OPERATOR', displayName: null },
            position: { lat: 12.5, lng: -16.2 },
            reason: 'LEAK-MOTIF',
            occurredAt: '2026-10-31T09:52:00Z',
            recordedAt: '2026-10-31T09:52:01Z',
          },
        ],
        nextCursor: null,
      });
      await settle();

      expect(field('ride-detail-reason')).toBe('Effacé (course anonymisée)');
      expect(field('ride-detail-pickup')).toBe('Effacé (course anonymisée)');
      expect(field('ride-detail-dropoff')).toBe('Effacé (course anonymisée)');
      expectNoLeak(root);
    });

    it('ne marque pas comme anonymisée une course hélée sans destination : affichage inchangé', async () => {
      const hailed = ride({ id: 'r-h', origin: 'HELEE', dropoff: null });
      await render([hailed]);
      await openWith(hailed.id, hailed);

      expect(drawer().querySelector('[data-testid="ride-detail-anonymized"]')).toBeNull();
      expect(field('ride-detail-dropoff')).toBe('Destination non saisie');
      expect(field('ride-detail-pickup')).toBe('Gare routière (démo)');
    });
  });

  describe('historique', () => {
    const CREATED_EVENT = {
      id: 'e-1',
      rideId: TO_ASSIGN.id,
      sequence: 1,
      fromStatus: null,
      toStatus: 'DEMANDEE',
      actor: { userId: null, role: 'SYSTEM', displayName: null },
      position: null,
      reason: null,
      occurredAt: '2026-10-31T09:40:00Z',
      recordedAt: '2026-10-31T09:40:01Z',
    };

    it('est lu une fois la course affichée, et placé après les étapes', async () => {
      await render();
      await open(TO_ASSIGN.id);
      http.expectNone((r) => r.url.endsWith('/events'));

      expectGetRide(TO_ASSIGN.id).flush(TO_ASSIGN);
      await settle();
      const request = expectHistory(TO_ASSIGN.id);
      expect(request.request.params.get('limit')).toBe('20');
      request.flush({ items: [CREATED_EVENT], nextCursor: null });
      await settle();

      const sections = Array.from(detail().querySelectorAll('section')).map((section) =>
        text(section.querySelector('h3')),
      );
      expect(sections.at(-2)).toBe('Étapes');
      expect(sections.at(-1)).toBe('Historique');
      expect(text(drawer().querySelector('[data-testid="ride-event-transition"]'))).toBe(
        'Course créée : Demandée',
      );
    });

    it('n’est pas lu quand la course ne l’est pas (404)', async () => {
      await render();
      await open(ONGOING.id);
      expectGetRide(ONGOING.id).flush(problem(404, 'RESOURCE_NOT_FOUND'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();

      http.expectNone((r) => r.url.endsWith('/events'));
      expect(drawer().querySelector('[data-testid="ride-history"]')).toBeNull();
    });

    it('en échec, laisse le reste du volet affiché et le focus en place, une seule alerte', async () => {
      await render();
      await openWith(ONGOING.id, ONGOING);
      const focused = document.activeElement;

      expectHistory(ONGOING.id).flush(problem(500, 'INTERNAL_ERROR', { detail: 'stack trace' }), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();

      expect(field('ride-detail-status')).toBe('En course');
      expect(pairs('ride-detail-steps').length).toBeGreaterThan(0);
      expect(document.activeElement).toBe(focused);
      const alerts = drawer().querySelectorAll('[data-fj-error-alert]');
      expect(alerts).toHaveLength(1);
      expect(alerts[0].getAttribute('data-fj-error-alert')).toBe('live');
      expect(alerts[0].getAttribute('role')).toBe('alert');
      expect(drawer().textContent).not.toContain('stack trace');
      expect(hasButton('Réessayer', drawer())).toBe(true);
    });
  });

  describe('erreurs', () => {
    function errorAlert(): HTMLElement | null {
      return drawer().querySelector<HTMLElement>('[data-fj-error-alert]');
    }

    it('course introuvable (404) : message clair, focus dessus, ni réessai ni texte du serveur', async () => {
      await render();
      await open(ONGOING.id);
      expectGetRide(ONGOING.id).flush(
        problem(404, 'RESOURCE_NOT_FOUND', { detail: 'Ride r-1 not found in table rides' }),
        { status: 404, statusText: 'Not Found' },
      );
      await settle();

      expect(text(errorAlert())).toBe(
        'Cette course est introuvable. Fermez le volet, puis actualisez la liste.',
      );
      expect(document.activeElement).toBe(errorAlert());
      expect(hasButton('Réessayer', drawer())).toBe(false);
      expect(hasButton('Fermer', drawer())).toBe(true);
      expect(drawer().textContent).not.toMatch(/not found|RESOURCE_NOT_FOUND|table/);
      expect(await announced()).toBe('');
    });

    it('refus 403 : message clair, sans réessai ni reconnexion', async () => {
      await render();
      await open(ONGOING.id);
      expectGetRide(ONGOING.id).flush(problem(403, 'FORBIDDEN', { detail: 'Access denied' }), {
        status: 403,
        statusText: 'Forbidden',
      });
      await settle();

      expect(text(errorAlert())).toBe(
        "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
      );
      expect(hasButton('Réessayer', drawer())).toBe(false);
      expect(hasButton('Se reconnecter', drawer())).toBe(false);
      expect(drawer().textContent).not.toContain('Access denied');
    });

    it('coupure réseau : message clair, puis « Réessayer » relit la course, focus dans le volet', async () => {
      await render();
      await open(ONGOING.id);
      expectGetRide(ONGOING.id).error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      expect(text(errorAlert())).toBe(
        'Le serveur ne répond pas. Vérifiez la connexion, puis réessayez.',
      );
      expect(document.activeElement).toBe(errorAlert());

      const retry = button('Réessayer', drawer());
      retry.focus();
      retry.click();
      await settle();
      expect(document.activeElement).toBe(detail());
      expect(drawer().querySelector('[data-testid="ride-detail-loading"]')).not.toBeNull();

      expectGetRide(ONGOING.id).flush(ONGOING);
      await settle();
      expect(field('ride-detail-status')).toBe('En course');
      expect(document.activeElement).toBe(detail());
    });

    it('erreur du serveur (5xx) : message clair sans texte reçu, avec « Réessayer »', async () => {
      await render();
      await open(ONGOING.id);
      expectGetRide(ONGOING.id).flush(
        { ...problem(500, 'INTERNAL_ERROR', { detail: 'NullPointerException at RideService' }) },
        { status: 500, statusText: 'Server Error' },
      );
      await settle();

      expect(text(errorAlert())).toBe(
        "Le serveur a rencontré une erreur. Réessayez ; si le problème continue, prévenez l'administrateur.",
      );
      expect(hasButton('Réessayer', drawer())).toBe(true);
      expect(drawer().textContent).not.toMatch(/NullPointer|INTERNAL_ERROR/);
    });

    it('n’affiche jamais les messages de champ reçus du serveur', async () => {
      await render();
      await open(ONGOING.id);
      expectGetRide(ONGOING.id).flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'rideId', message: '<b>identifiant invalide</b>' }],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      expect(drawer().textContent).not.toContain('identifiant invalide');
      expect(drawer().querySelector('.alert-list')).toBeNull();
    });

    it('session expirée (401) : propose de se reconnecter', async () => {
      await render();
      await open(ONGOING.id);
      expectGetRide(ONGOING.id).flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(hasButton('Réessayer', drawer())).toBe(false);
      button('Se reconnecter', drawer()).click();
      expect(auth.login).toHaveBeenCalledTimes(1);
    });
  });

  describe('relecture automatique de la liste', () => {
    beforeEach(() => {
      vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] });
    });

    afterEach(() => {
      vi.useRealTimers();
    });

    async function tick() {
      vi.advanceTimersByTime(RIDES_REFRESH_SECONDS * 1000);
      await settle();
    }

    it('est suspendue tant que le volet de détail est ouvert, puis reprend à sa fermeture', async () => {
      await render();
      await openWith(ONGOING.id, ONGOING);

      // La liste n'est pas relue derrière le volet ; seul l'accès est contrôlé (`getRide`, écarté).
      await tick();
      expectGetRide(ONGOING.id).flush(ONGOING);
      await tick();
      expectGetRide(ONGOING.id).flush(ONGOING);
      http.expectNone((r) => r.url === RIDES_URL);

      await close();
      expect(document.activeElement).toBe(opener(ONGOING.id));
      await tick();
      expectRides().flush({ items: [ONGOING, TO_ASSIGN], nextCursor: null });
      await settle();
      expect(document.activeElement).toBe(opener(ONGOING.id));
    });

    it('abandonne une relecture automatique en cours quand le détail s’ouvre', async () => {
      await render();
      await tick();
      const pending = expectRides();

      await open(ONGOING.id);
      expect(pending.cancelled).toBe(true);
      expectGetRide(ONGOING.id).flush(ONGOING);
      await settle();
    });
  });

  it('garde le volet ouvert pendant l’envoi d’un remboursement (L1-PAY-03)', async () => {
    const paid = { ...ONGOING, status: 'PAYEE' as const, paymentStatus: 'SUCCEEDED' as const };
    await render([paid], ['SUPPORT']);
    opener(paid.id).click();
    await settle();
    expectGetRide(paid.id).flush(paid);
    await settle();
    http
      .expectOne((r) => r.url === `${RIDES_URL}/${paid.id}/payments`)
      .flush({
        items: [payment({ id: 'p-1', rideId: paid.id, method: 'CASH', status: 'SUCCEEDED' })],
        nextCursor: null,
      });
    http.expectOne((r) => r.url === '/api/v1/refunds').flush({ items: [], nextCursor: null });
    await settle();

    const press = async (id: string) => {
      root.querySelector<HTMLElement>(`[data-testid="${id}"]`)!.click();
      await settle();
    };
    await press('ride-payment-refund');
    for (const id of ['refund-reason', 'refund-details']) {
      const field = root.querySelector<HTMLTextAreaElement>(`#${id}`)!;
      field.value = 'Texte démo';
      field.dispatchEvent(new Event('input'));
    }
    await settle();
    await press('refund-check');
    await press('refund-send');

    const close = drawer().querySelector<HTMLButtonElement>('.drawer-head button')!;
    expect(close.disabled).toBe(true);
    http.expectOne('/api/v1/payments/p-1/refunds').flush({}, { status: 500, statusText: 'x' });
    await settle();
    expect(close.disabled).toBe(false);
  });
});
