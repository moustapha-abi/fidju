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
import { Ride, RideStatus } from '../../api/ride.models';
import { routes } from '../../app.routes';
import { roleGuard } from '../../auth/auth.guards';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { NAVIGATION } from '../../layout/navigation';
import {
  UNASSIGNED_PAGE_SIZE,
  UNASSIGNED_REFRESH_SECONDS,
  UNASSIGNED_RIDE_ROLES,
  UnassignedRides,
} from './unassigned-rides';
import { waitingTime } from './waiting-time';
import { expectBackHome, expectNoBackHome } from '../../../testing/back-home';

const QUEUE_URL = '/api/v1/dispatch/unassigned-rides';
const NOW = new Date('2026-11-02T10:30:00Z');

/** Demande la plus ancienne : course de l'app, client avec compte. */
const OLDEST = ride({
  id: 'r-1',
  origin: 'APP',
  status: 'DISPATCH_OPERATEUR',
  passenger: { id: 'p-1', displayName: 'Awa (démo)', phoneNumber: '+221770000001' },
  driver: null,
  vehicle: null,
  pickup: { point: { lat: 12.5681, lng: -16.2719 }, label: 'Gare routière (démo)' },
  dropoff: { point: { lat: 12.5797, lng: -16.2654 }, label: 'Hôpital régional (démo)' },
  announcedPriceXof: 500,
  discountXof: 100,
  amountDueXof: 400,
  createdAt: '2026-11-02T09:15:00Z',
});

/** Course saisie par l'opérateur pour un client sans compte. */
const MIDDLE = ride({
  id: 'r-2',
  origin: 'OPERATEUR',
  status: 'DISPATCH_OPERATEUR',
  passenger: { id: null, displayName: 'Client DÉMO', phoneNumber: '+221770000002' },
  driver: null,
  vehicle: null,
  pickup: { point: { lat: 12.56, lng: -16.27 }, label: 'Marché Saint-Maur (démo)' },
  dropoff: { point: { lat: 12.57, lng: -16.26 }, label: null },
  announcedPriceXof: 1500,
  amountDueXof: 1500,
  createdAt: '2026-11-02T10:18:00Z',
});

/** Demande la plus récente : à l'instant. */
const NEWEST = ride({
  id: 'r-3',
  origin: 'APP',
  status: 'DISPATCH_OPERATEUR',
  passenger: null,
  driver: null,
  vehicle: null,
  createdAt: '2026-11-02T10:29:40Z',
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

const AUTO_FAILED = `La dernière relecture automatique a échoué${NBSP}: les demandes affichées peuvent ne plus être à jour.`;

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

describe('Demandes sans chauffeur : liste', () => {
  let fixture: ComponentFixture<UnassignedRides>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;
  let realtime: FakeRealtimeService;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(NOW);
  });

  afterEach(() => {
    http.verify();
    vi.useRealTimers();
  });

  async function render(roles: readonly BackofficeRole[] = ['OPERATOR']) {
    auth = new FakeAuthService(roles);
    realtime = new FakeRealtimeService();
    TestBed.configureTestingModule({
      imports: [UnassignedRides],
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
    fixture = TestBed.createComponent(UnassignedRides);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectQueue(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === QUEUE_URL);
  }

  async function load(items: Ride[] = [OLDEST, MIDDLE, NEWEST], nextCursor: string | null = null) {
    await render();
    expectQueue().flush({ items, nextCursor });
    await settle();
  }

  function buttons(): string[] {
    return Array.from(root.querySelectorAll('button')).map((item) => text(item));
  }

  /** Un tour du minuteur de relecture automatique. */
  async function tick() {
    vi.advanceTimersByTime(UNASSIGNED_REFRESH_SECONDS * 1000);
    await settle();
  }

  function rows(): HTMLTableRowElement[] {
    return Array.from(root.querySelectorAll('tbody tr'));
  }

  function cells(index: number): string[] {
    return Array.from(rows()[index].querySelectorAll('th, td')).map((cell) => visible(cell));
  }

  function button(label: string): HTMLButtonElement {
    const found = Array.from(root.querySelectorAll('button')).find((item) => text(item) === label);
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  function summary(): string {
    return visible(root.querySelector('[data-testid="unassigned-summary"]'));
  }

  /** Zone d'annonce, lue après le délai d'écriture du message (`ANNOUNCE_DELAY_MS`). */
  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    return text(root.querySelector('[data-testid="unassigned-announce"]'));
  }

  describe('affichage', () => {
    it('demande la première page, puis affiche les demandes dans l’ordre du serveur (plus anciennes d’abord)', async () => {
      await render();
      expect(summary()).toBe('Chargement des demandes…');
      const request = expectQueue();
      expect(request.request.params.keys()).toEqual(['limit']);
      expect(request.request.params.get('limit')).toBe(String(UNASSIGNED_PAGE_SIZE));
      request.flush({ items: [OLDEST, MIDDLE, NEWEST], nextCursor: null });
      await settle();

      expect(rows().map((row) => row.getAttribute('data-ride-row'))).toEqual(['r-1', 'r-2', 'r-3']);
      expect(summary()).toBe('3 demandes en attente · liste lue le 02/11/2026 · 10:30');
      expect(await announced()).toBe('3 demandes en attente · liste lue le 02/11/2026 · 10:30');
    });

    it('montre l’heure de la demande, l’attente, l’origine, le trajet, le client et le montant dû', async () => {
      await load();

      expect(cells(0)).toEqual([
        '02/11/2026 · 09:15 Attente : 1 h 15 min',
        'App',
        'Gare routière (démo) Hôpital régional (démo)',
        'Awa (démo)+221 77 000 00 01',
        '400 FCFA',
        'Attribuer Annuler',
      ]);
      expect(cells(1)).toEqual([
        '02/11/2026 · 10:18 Attente : 12 min',
        'Opérateur',
        'Marché Saint-Maur (démo) Lieu sans libellé',
        'Client DÉMO+221 77 000 00 02',
        '1 500 FCFA',
        'Attribuer Annuler',
      ]);
      expect(cells(2)[0]).toBe("02/11/2026 · 10:29 Attente : moins d'1 min");
      expect(cells(2)[3]).toBe('—');
    });

    it('affiche une demande anonymisée sans erreur, avec la mention, et des actions nommées sans départ', async () => {
      const anonymized = anonymizedRide({
        id: 'r-anon',
        origin: 'OPERATEUR',
        status: 'DISPATCH_OPERATEUR',
        createdAt: '2026-10-01T09:15:00Z',
        driver: null,
        vehicle: null,
      });
      await load([anonymized]);

      const row = rows()[0];
      expect(visible(row.querySelector('[data-testid="ride-erased-trip"]'))).toBe(
        'Effacé (course anonymisée)',
      );
      expect(visible(row.querySelector('[data-testid="ride-customer"]'))).toBe(
        'Effacé (course anonymisée)',
      );
      expect(text(row)).not.toContain('undefined');
      expect(
        Array.from(row.querySelectorAll('button')).map((item) => item.getAttribute('aria-label')),
      ).toEqual([
        'Attribuer la course anonymisée demandée le 01/10/2026 · 09:15',
        'Annuler la course anonymisée demandée le 01/10/2026 · 09:15',
      ]);
    });

    it('ne lit jamais les valeurs restantes d’une demande marquée anonymisée : ni texte, ni aria-label', async () => {
      const leaky = ride({
        id: 'r-leak',
        origin: 'OPERATEUR',
        status: 'DISPATCH_OPERATEUR',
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

      expectNoLeak(root);
    });

    it('nomme chaque action par la course qu’elle vise, pour le lecteur d’écran', async () => {
      await load();

      const actions = Array.from(rows()[1].querySelectorAll('button')).map((item) =>
        item.getAttribute('aria-label'),
      );
      expect(actions).toEqual([
        'Attribuer la course demandée le 02/11/2026 · 10:18 au départ de Marché Saint-Maur (démo)',
        'Annuler la course demandée le 02/11/2026 · 10:18 au départ de Marché Saint-Maur (démo)',
      ]);
    });

    it('présente un tableau accessible qui défile dans sa propre zone', async () => {
      await load();

      expect(text(root.querySelector('caption'))).toBe(
        'Demandes sans chauffeur, de la plus ancienne à la plus récente',
      );
      expect(root.querySelector('tbody th')?.getAttribute('scope')).toBe('row');
      const region = root.querySelector('.table-scroll');
      expect(region?.getAttribute('tabindex')).toBe('0');
      expect(region?.getAttribute('role')).toBe('region');
      expect(region?.getAttribute('aria-label')).toBe('Demandes en attente');
    });

    it('n’affiche ni coordonnée, ni note, ni clé de traduction brute', async () => {
      await load();

      expect(root.textContent).not.toMatch(/12[.,]5\d|-?16[.,]2\d|lat|lng/);
      expect(root.textContent).not.toMatch(/★|note/i);
      expect(root.textContent).not.toMatch(/unassigned\.|rides\.|common\.|nav\./);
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

    it('affiche l’état vide', async () => {
      await load([]);

      expect(root.querySelector('table')).toBeNull();
      expect(text(root.querySelector('[data-testid="unassigned-empty"]'))).toBe(
        'Aucune demande sans chauffeur. Les nouvelles demandes apparaîtront ici.',
      );
      expect(summary()).toBe('Aucune demande en attente · liste lue le 02/11/2026 · 10:30');
    });
  });

  describe('erreurs', () => {
    it('signale une erreur du serveur et relit à la demande', async () => {
      await render();
      expectQueue().flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Erreur' });
      await settle();

      const alert = root.querySelector('.state-error');
      expect(alert?.getAttribute('role')).toBe('alert');
      expect(text(alert)).toContain('Le serveur a rencontré une erreur.');
      button('Réessayer').click();
      await settle();
      expectQueue().flush({ items: [OLDEST], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(1);
    });

    it('signale un refus 403 sans proposer de réessayer', async () => {
      await render();
      expectQueue().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Interdit' });
      await settle();

      expect(text(root.querySelector('.state-error'))).toContain("n'a pas le droit");
      expect(root.querySelector('.state-error button')).toBeNull();
      expectBackHome(root);
    });

    it('propose de se reconnecter sur un 401', async () => {
      await render();
      expectQueue().flush(problem(401, 'UNAUTHENTICATED'), { status: 401, statusText: 'Non' });
      await settle();

      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalled();
      expectNoBackHome(root);
    });
  });

  describe('pagination', () => {
    it('ajoute la page suivante avec le curseur, sans répéter une demande déjà affichée', async () => {
      await load([OLDEST, MIDDLE], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      const request = expectQueue();
      expect(request.request.params.get('cursor')).toBe('curseur-2');
      expect(request.request.params.get('limit')).toBe(String(UNASSIGNED_PAGE_SIZE));
      request.flush({ items: [MIDDLE, NEWEST], nextCursor: null });
      await settle();

      expect(rows().map((row) => row.getAttribute('data-ride-row'))).toEqual(['r-1', 'r-2', 'r-3']);
      expect(root.textContent).not.toContain('Afficher plus');
    });

    /** Textes successifs (non vides) de la zone d'annonce pendant `run`, délai d'écriture compris. */
    async function announcedDuring(run: () => Promise<void>): Promise<string[]> {
      const zone = root.querySelector('[data-testid="unassigned-announce"]') as Element;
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
      await load([OLDEST], 'curseur-2');
      await announced();

      const second = await announcedDuring(async () => {
        button('Afficher plus').click();
        await settle();
        expectQueue().flush({ items: [MIDDLE], nextCursor: 'curseur-3' });
        await settle();
      });
      expect(second).toEqual([text({ textContent: MORE_PAUSED } as Element)]);
      expect(typed(root.querySelector('[data-testid="unassigned-announce"]'))).toBe(MORE_PAUSED);

      // Troisième page : la suspension, déjà annoncée, n'est pas répétée.
      const third = await announcedDuring(async () => {
        button('Afficher plus').click();
        await settle();
        expectQueue().flush({ items: [NEWEST], nextCursor: null });
        await settle();
      });
      expect(third).toEqual([]);
      expect(rows()).toHaveLength(3);
    });

    it('annonce la suspension quand la page suivante arrive après « Réessayer »', async () => {
      await load([OLDEST], 'curseur-2');
      button('Afficher plus').click();
      await settle();
      expectQueue().flush(null, { status: 0, statusText: 'Réseau' });
      await settle();

      const said = await announcedDuring(async () => {
        button('Réessayer').click();
        await settle();
        expectQueue().flush({ items: [MIDDLE], nextCursor: null });
        await settle();
      });
      expect(said).toEqual([text({ textContent: MORE_PAUSED } as Element)]);
    });

    it('réserve la place de la note dans tous les états : le bloc ne change pas de hauteur', async () => {
      await render();
      const slot = () =>
        root.querySelector('[data-testid="unassigned-summary"] .read-at-note-slot');
      // Chargement : place réservée, vide.
      const reserved = slot();
      expect(reserved).not.toBeNull();
      expect(text(reserved)).toBe('');

      expectQueue().flush({ items: [OLDEST], nextCursor: 'curseur-2' });
      await settle();
      // Sans note : la même place, toujours vide.
      expect(slot()).toBe(reserved);
      expect(reserved?.querySelector('.read-at-note')).toBeNull();

      button('Afficher plus').click();
      await settle();
      expectQueue().flush({ items: [MIDDLE], nextCursor: null });
      await settle();
      // Avec la note : elle prend la place réservée, sans nouvel élément autour.
      expect(slot()).toBe(reserved);
      expect(typed(reserved?.querySelector('.read-at-note'))).toContain(
        'Relecture automatique suspendue',
      );

      button('Actualiser').click();
      await settle();
      expect(slot()).toBe(reserved);
      expectQueue().flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Erreur' });
      await settle();
      // Échec de la lecture : la place reste réservée.
      expect(slot()).toBe(reserved);
      expect(text(reserved)).toBe('');
    });

    it('garde la liste après l’échec de la page suivante et réessaie la même page', async () => {
      await load([OLDEST], 'curseur-2');
      button('Afficher plus').click();
      await settle();
      expectQueue().flush(null, { status: 0, statusText: 'Réseau' });
      await settle();

      expect(rows()).toHaveLength(1);
      expect(text(root.querySelector('.more-error'))).toContain('Le serveur ne répond pas.');
      button('Réessayer').click();
      await settle();
      expect(expectQueue().request.params.get('cursor')).toBe('curseur-2');
    });
  });

  describe('« Afficher plus » refusé', () => {
    async function refuseMore(status: number, code: string) {
      await load([OLDEST], 'curseur-2');
      button('Afficher plus').click();
      await settle();
      expectQueue().flush(problem(status, code), { status, statusText: 'Refus' });
      await settle();
    }

    it('403 : garde la liste, propose « Retour à l’accueil » et non « Réessayer »', async () => {
      await refuseMore(403, 'FORBIDDEN');

      expect(rows()).toHaveLength(1);
      expectBackHome(root.querySelector('.more-error') as HTMLElement);
      expect(buttons().includes('Réessayer')).toBe(false);
      expect(buttons().includes('Afficher plus')).toBe(false);
      expect(root.querySelector('.more-error .btn-small')).not.toBeNull();
    });

    it('401 : « Se reconnecter », sans « Retour à l’accueil »', async () => {
      await refuseMore(401, 'UNAUTHENTICATED');

      expectNoBackHome(root);
      expect(buttons().includes('Se reconnecter')).toBe(true);
      expect(buttons().includes('Afficher plus')).toBe(true);
    });

    it('5xx : « Réessayer », sans « Retour à l’accueil »', async () => {
      await refuseMore(500, 'INTERNAL_ERROR');

      expectNoBackHome(root);
      expect(buttons().includes('Réessayer')).toBe(true);
      expect(buttons().includes('Afficher plus')).toBe(true);
    });
  });

  describe('actualisation', () => {
    it('relit la première page avec « Actualiser » et annonce le résumé', async () => {
      await load([OLDEST, MIDDLE], 'curseur-2');

      button('Actualiser').click();
      await settle();
      const request = expectQueue();
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({ items: [MIDDLE], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(1);
      expect(await announced()).toBe('1 demande en attente · liste lue le 02/11/2026 · 10:30');
    });

    it(`relit la première page toutes les ${UNASSIGNED_REFRESH_SECONDS} secondes sans effacer la liste`, async () => {
      await load([OLDEST, MIDDLE]);

      await tick();
      const request = expectQueue();
      expect(request.request.params.has('cursor')).toBe(false);
      // Pendant la relecture, la liste reste affichée.
      expect(rows()).toHaveLength(2);
      request.flush({ items: [OLDEST, MIDDLE, NEWEST], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(3);
      expect(summary()).toBe('3 demandes en attente · liste lue le 02/11/2026 · 10:30');
      expect(await announced()).toBe('Liste relue : 3 demandes en attente.');
    });

    it('n’annonce pas une relecture automatique qui ne change pas le nombre de demandes', async () => {
      await load([OLDEST, MIDDLE]);
      const before = await announced();

      await tick();
      expectQueue().flush({ items: [OLDEST, MIDDLE], nextCursor: null });
      await settle();

      expect(await announced()).toBe(before);
    });

    it('fait avancer l’attente à chaque tour du minuteur', async () => {
      await load([MIDDLE]);
      expect(cells(0)[0]).toBe('02/11/2026 · 10:18 Attente : 12 min');

      vi.setSystemTime(new Date(NOW.getTime() + 3 * 60_000));
      await tick();
      // Relecture lancée ; l'attente est déjà avancée sans attendre la réponse.
      expect(cells(0)[0]).toBe('02/11/2026 · 10:18 Attente : 15 min');
      expectQueue().flush({ items: [MIDDLE], nextCursor: null });
      await settle();
    });

    it('laisse aboutir une relecture automatique lente au lieu de la relancer', async () => {
      await load([OLDEST]);

      await tick();
      const pending = expectQueue();
      // Le tour suivant arrive avant la réponse : aucune nouvelle lecture, la première n'est pas annulée.
      await tick();
      http.expectNone((r) => r.url === QUEUE_URL);
      expect(pending.cancelled).toBe(false);

      pending.flush({ items: [OLDEST, MIDDLE], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(2);

      await tick();
      expectQueue().flush({ items: [OLDEST, MIDDLE], nextCursor: null });
      await settle();
    });

    it('abandonne une relecture automatique en cours quand un volet s’ouvre', async () => {
      await load([OLDEST, MIDDLE]);

      await tick();
      const pending = expectQueue();
      button('Annuler').click();
      await settle();

      // Sa réponse, arrivée après le traitement de la course, ne doit pas remettre la course dans la liste.
      expect(pending.cancelled).toBe(true);
    });

    it('garde la liste et le signale quand la relecture automatique échoue', async () => {
      await load([OLDEST]);

      await tick();
      expectQueue().flush(null, { status: 0, statusText: 'Réseau' });
      await settle();

      expect(rows()).toHaveLength(1);
      expect(typed(root.querySelector('[data-testid="unassigned-summary"] .read-at-warning'))).toBe(
        AUTO_FAILED,
      );
      expect(root.querySelector('[role="alert"]')).toBeNull();
    });

    it.each([401, 403])(
      'traite un refus %i de la relecture comme une lecture manuelle en échec : liste effacée (#175)',
      async (status) => {
        await load([OLDEST, MIDDLE]);

        await tick();
        expectQueue().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();

        expect(rows()).toHaveLength(0);
        expect(root.querySelector('tbody')).toBeNull();
        expect(
          root.querySelector('[data-testid="unassigned-summary"] .read-at-warning'),
        ).toBeNull();
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
        expect(text(root.querySelector('.state-error p'))).toBe(
          status === 401
            ? "Votre session n'est plus valide. Reconnectez-vous pour continuer."
            : "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
        );
        expect(buttons()).not.toContain('Réessayer');
        if (status === 401) {
          button('Se reconnecter').click();
          expect(auth.login).toHaveBeenCalledOnce();
        } else {
          expect(buttons()).not.toContain('Se reconnecter');
        }

        // Aucune relecture sans geste de l'utilisateur tant que l'accès est refusé.
        await tick();
        await tick();
        http.expectNone((r) => r.url === QUEUE_URL);
      },
    );

    const INTRO = `Courses qui attendent un chauffeur, de la plus ancienne à la plus récente${NBSP}: attribuez chacune à un chauffeur disponible, ou annulez-la après avoir prévenu le client. Les heures sont celles de Dakar.`;
    const PAUSED_LABEL = 'Relecture automatique suspendue';
    const PAUSED_TEXT =
      "La liste n'est plus relue automatiquement tant que l'accès à cette page est refusé.";

    it.each([401, 403])(
      'remplace l’indication de la relecture par « Relecture automatique suspendue » après un refus %i',
      async (status) => {
        await load([OLDEST, MIDDLE]);
        expect(typed(root.querySelector('[data-testid="unassigned-mode"]'))).toContain(
          `la liste est relue toutes les ${UNASSIGNED_REFRESH_SECONDS}${NBSP}secondes`,
        );
        expect(typed(root.querySelector('[data-testid="unassigned-intro"]'))).toBe(INTRO);

        await tick();
        expectQueue().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();

        expect(typed(root.querySelector('[data-testid="unassigned-intro"]'))).toBe(INTRO);
        const mode = root.querySelector('[data-testid="unassigned-mode"]');
        expect(typed(mode?.querySelector('.mode-badge'))).toBe(PAUSED_LABEL);
        expect(typed(mode?.querySelector('.mode-badge + span'))).toBe(PAUSED_TEXT);
        expect(mode?.getAttribute('data-mode')).toBe('paused');
        expect(typed(root)).not.toContain('est relue toutes les');
      },
    );

    it.each([401, 403])(
      'affiche « Relecture automatique suspendue » aussi quand la première lecture est refusée (%i)',
      async (status) => {
        await render();
        expectQueue().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();
        expect(typed(root.querySelector('[data-testid="unassigned-mode"] .mode-badge'))).toBe(
          PAUSED_LABEL,
        );
        expect(typed(root.querySelector('[data-testid="unassigned-intro"]'))).toBe(INTRO);
        expect(typed(root)).not.toContain('est relue toutes les');
      },
    );

    it('garde l’indication de la relecture sur une erreur 500 de la relecture automatique', async () => {
      await load([OLDEST]);
      await tick();
      expectQueue().flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Erreur' });
      await settle();
      expect(root.querySelector('[data-testid="unassigned-mode"]')?.getAttribute('data-mode')).toBe(
        'pending',
      );
      expect(typed(root.querySelector('[data-testid="unassigned-mode"]'))).toContain(
        `la liste est relue toutes les ${UNASSIGNED_REFRESH_SECONDS}${NBSP}secondes`,
      );
    });

    it('garde la liste sur une erreur 500 ou réseau de la relecture automatique (#175)', async () => {
      await load([OLDEST, MIDDLE]);

      await tick();
      expectQueue().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Internal Server Error',
      });
      await settle();
      expect(rows()).toHaveLength(2);
      expect(root.querySelector('[role="alert"]')).toBeNull();

      await tick();
      expectQueue().flush(null, { status: 0, statusText: 'Réseau' });
      await settle();
      expect(rows()).toHaveLength(2);
      expect(root.querySelector('[role="alert"]')).toBeNull();
    });

    it('annonce une fois le premier échec de la relecture automatique, pas les suivants', async () => {
      await load([OLDEST]);

      await tick();
      expectQueue().flush(null, { status: 0, statusText: 'Réseau' });
      await settle();
      // Zone d'état existante (role="status", polie) : aucune alerte.
      expect(await announced()).toBe(text({ textContent: AUTO_FAILED } as Element));
      expect(root.querySelector('[role="alert"]')).toBeNull();

      // Deuxième échec de suite : la zone n'est pas touchée, rien n'est réannoncé.
      const zone = root.querySelector('[data-testid="unassigned-announce"]') as Element;
      const records: MutationRecord[] = [];
      const observer = new MutationObserver((batch) => records.push(...batch));
      observer.observe(zone, { childList: true, subtree: true, characterData: true });
      await tick();
      expectQueue().flush(null, { status: 0, statusText: 'Réseau' });
      await settle();
      await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
      await settle();
      records.push(...observer.takeRecords());
      expect(records).toHaveLength(0);
      observer.disconnect();
      expect(await announced()).toBe(text({ textContent: AUTO_FAILED } as Element));
    });

    it('écrit la suspension avec des espaces insécables', async () => {
      await load([OLDEST], 'curseur-2');
      button('Afficher plus').click();
      await settle();
      expectQueue().flush({ items: [MIDDLE], nextCursor: null });
      await settle();

      expect(typed(root.querySelector('[data-testid="unassigned-summary"] .read-at-note'))).toBe(
        `Relecture automatique suspendue tant que plusieurs pages sont affichées${NBSP}: utilisez «${NBSP}Actualiser${NBSP}».`,
      );
      expect(typed(root.querySelector('[data-testid="unassigned-mode"]'))).toBe(
        `Connexion au direct… Le direct est indisponible${NBSP}: la liste est relue toutes les ${UNASSIGNED_REFRESH_SECONDS}${NBSP}secondes, et à tout moment avec «${NBSP}Actualiser${NBSP}». Elle n'est pas relue pendant qu'un volet est ouvert, qu'une lecture est en cours ou que plusieurs pages sont affichées.`,
      );
    });

    it('suspend la relecture automatique quand plusieurs pages sont affichées', async () => {
      await load([OLDEST], 'curseur-2');
      button('Afficher plus').click();
      await settle();
      expectQueue().flush({ items: [MIDDLE], nextCursor: null });
      await settle();

      await tick();
      http.expectNone((r) => r.url === QUEUE_URL);
      expect(summary()).toContain('Relecture automatique suspendue');
    });

    it('suspend la relecture automatique pendant qu’un volet est ouvert, et contrôle seulement l’accès', async () => {
      await load([OLDEST]);
      button('Annuler').click();
      await settle();

      await tick();
      // Un seul contrôle d'accès (une ligne), jamais la liste complète ; sa réponse est écartée.
      const probe = expectQueue();
      expect(probe.request.params.get('limit')).toBe('1');
      probe.flush({ items: [], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(1);
      expect(root.querySelector('dialog')).not.toBeNull();
    });
  });

  describe('volets « Attribuer » et « Annuler » après un refus 401 ou 403', () => {
    const DRIVERS_URL = '/api/v1/drivers';
    const REFUSALS = [
      { status: 401, code: 'UNAUTHENTICATED', statusText: 'Unauthorized' },
      { status: 403, code: 'FORBIDDEN', statusText: 'Forbidden' },
    ] as const;

    async function openAssign() {
      (root.querySelector('[data-assign-ride="r-2"]') as HTMLButtonElement).click();
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === DRIVERS_URL)
        .flush({ items: [], nextCursor: null });
      await settle();
    }

    async function openCancel() {
      (root.querySelector('[data-cancel-ride="r-2"]') as HTMLButtonElement).click();
      await settle();
    }

    const OPENERS = [
      { name: '« Attribuer »', open: openAssign },
      { name: '« Annuler la course »', open: openCancel },
    ] as const;

    function refuse(request: TestRequest, status: number) {
      const refusal = REFUSALS.find((item) => item.status === status)!;
      request.flush(problem(status, refusal.code), { status, statusText: refusal.statusText });
    }

    function closeDrawer(label: string) {
      (
        Array.from(root.querySelectorAll('dialog button')).find(
          (item) => text(item) === label,
        ) as HTMLButtonElement
      ).click();
    }

    /** Ni le nom ni le numéro du client, ni le trajet, ne restent à l'écran. */
    function expectNoCustomerData() {
      const content = text(root);
      for (const secret of [
        'Client DÉMO',
        'Awa (démo)',
        '77 000 00 02',
        '77 000 00 01',
        'Marché Saint-Maur (démo)',
      ]) {
        expect(content).not.toContain(secret);
      }
      expect(root.querySelector('dialog')).toBeNull();
      expect(root.querySelector('tbody')).toBeNull();
      expect(rows()).toHaveLength(0);
    }

    function expectRefusalState(status: number) {
      expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
      expect(text(root.querySelector('.state-error p'))).toBe(
        status === 401
          ? "Votre session n'est plus valide. Reconnectez-vous pour continuer."
          : "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
      );
      expect(buttons()).not.toContain('Réessayer');
      if (status === 403) {
        expectBackHome(root);
        expect(buttons()).not.toContain('Se reconnecter');
      } else {
        expectNoBackHome(root);
        expect(buttons()).toContain('Se reconnecter');
      }
    }

    describe.each(OPENERS)('volet $name', ({ open }) => {
      it.each([401, 403])(
        'un refus %i du contrôle d’accès ferme le volet, efface la liste et les données du client',
        async (status) => {
          await load([OLDEST, MIDDLE]);
          await open();
          expect(text(root.querySelector('dialog'))).toContain('Marché Saint-Maur (démo)');

          await tick();
          http.expectNone((r) => r.url === DRIVERS_URL);
          refuse(expectQueue(), status);
          await settle();

          expectNoCustomerData();
          expectRefusalState(status);

          // Plus aucune lecture ni contrôle sans geste de l'utilisateur.
          await tick();
          await tick();
          http.expectNone((r) => r.url === QUEUE_URL || r.url === DRIVERS_URL);
        },
      );

      it('une erreur 500 du contrôle laisse le volet ouvert et réessaie au tour suivant', async () => {
        await load([OLDEST, MIDDLE]);
        await open();

        await tick();
        expectQueue().flush(problem(500, 'INTERNAL_ERROR'), {
          status: 500,
          statusText: 'Internal Server Error',
        });
        await settle();
        expect(root.querySelector('dialog')).not.toBeNull();
        expect(rows()).toHaveLength(2);
        expect(root.querySelector('[role="alert"]')).toBeNull();

        await tick();
        expectQueue().flush({ items: [], nextCursor: null });
        await settle();
        expect(root.querySelector('dialog')).not.toBeNull();
      });

      it('ne lance pas un second contrôle tant que le premier n’a pas de réponse', async () => {
        await load([OLDEST, MIDDLE]);
        await open();

        await tick();
        const first = expectQueue();
        await tick();
        await tick();
        http.expectNone((r) => r.url === QUEUE_URL);
        first.flush({ items: [], nextCursor: null });
        await settle();
      });

      it('volet fermé avant la réponse du contrôle : le contrôle est abandonné, la liste reste', async () => {
        await load([OLDEST, MIDDLE]);
        await open();

        await tick();
        const pending = expectQueue();
        closeDrawer('Fermer');
        await settle();
        expect(pending.cancelled).toBe(true);
        expect(root.querySelector('dialog')).toBeNull();
        expect(rows()).toHaveLength(2);
      });
    });

    it.each([401, 403])(
      '« Attribuer » : un refus %i de l’envoi produit le même état, sans renvoyer l’attribution',
      async (status) => {
        await load([OLDEST, MIDDLE]);
        (root.querySelector('[data-assign-ride="r-2"]') as HTMLButtonElement).click();
        await settle();
        http
          .expectOne((r) => r.method === 'GET' && r.url === DRIVERS_URL)
          .flush({
            items: [
              {
                id: 'd-1',
                firstName: 'Aliou',
                lastName: 'Démo',
                employeeNumber: 'CH-DEMO-01',
                availability: 'AVAILABLE',
                currentVehicle: { id: 'v-1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01' },
              },
            ],
            nextCursor: null,
          });
        await settle();
        (root.querySelector('[data-driver="d-1"] input') as HTMLInputElement).click();
        await settle();
        root.querySelector('dialog form')?.dispatchEvent(new Event('submit'));
        await settle();

        refuse(
          http.expectOne((r) => r.method === 'PUT' && r.url.endsWith('/rides/r-2/assignment')),
          status,
        );
        await settle();

        expectNoCustomerData();
        expectRefusalState(status);
        await tick();
        await tick();
        http.expectNone((r) => r.url === QUEUE_URL || r.url.endsWith('/assignment'));
      },
    );

    it.each([401, 403])(
      '« Attribuer » : un refus %i de la liste des chauffeurs produit le même état',
      async (status) => {
        await load([OLDEST, MIDDLE]);
        (root.querySelector('[data-assign-ride="r-2"]') as HTMLButtonElement).click();
        await settle();
        refuse(
          http.expectOne((r) => r.method === 'GET' && r.url === DRIVERS_URL),
          status,
        );
        await settle();

        expectNoCustomerData();
        expectRefusalState(status);
      },
    );

    it.each([401, 403])(
      '« Annuler la course » : un refus %i de l’envoi produit le même état, motif non renvoyé',
      async (status) => {
        await load([OLDEST, MIDDLE]);
        await openCancel();
        const reason = root.querySelector('#cancel-ride-reason') as HTMLTextAreaElement;
        reason.value = 'Client injoignable (démo)';
        reason.dispatchEvent(new Event('input'));
        root.querySelector('dialog form')?.dispatchEvent(new Event('submit'));
        await settle();

        refuse(
          http.expectOne((r) => r.method === 'POST' && r.url.endsWith('/rides/r-2/cancel')),
          status,
        );
        await settle();

        expectNoCustomerData();
        expectRefusalState(status);
        await tick();
        await tick();
        http.expectNone((r) => r.url === QUEUE_URL || r.url.endsWith('/cancel'));
      },
    );

    it('pas de contrôle d’accès pendant un envoi : sa réponse suffit', async () => {
      await load([OLDEST, MIDDLE]);
      await openCancel();
      const reason = root.querySelector('#cancel-ride-reason') as HTMLTextAreaElement;
      reason.value = 'Client injoignable (démo)';
      reason.dispatchEvent(new Event('input'));
      root.querySelector('dialog form')?.dispatchEvent(new Event('submit'));
      await settle();
      const pending = http.expectOne((r) => r.method === 'POST' && r.url.endsWith('/cancel'));

      await tick();
      http.expectNone((r) => r.url === QUEUE_URL);
      pending.flush({ ...MIDDLE, status: 'ANNULEE' as RideStatus });
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
    });
  });
});

describe('Demandes sans chauffeur : annulation', () => {
  let fixture: ComponentFixture<UnassignedRides>;
  let http: HttpTestingController;
  let root: HTMLElement;

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function load(items: Ride[]) {
    TestBed.configureTestingModule({
      imports: [UnassignedRides],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(['OPERATOR'])),
        provideFakeRealtime(new FakeRealtimeService()),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(UnassignedRides);
    root = fixture.nativeElement as HTMLElement;
    await settle();
    http.expectOne((r) => r.url === QUEUE_URL).flush({ items, nextCursor: null });
    await settle();
  }

  afterEach(() => http.verify());

  it('réutilise le volet d’annulation avec motif, puis retire la course de la liste', async () => {
    await load([OLDEST, MIDDLE]);

    const action = root.querySelector('[data-cancel-ride="r-2"]') as HTMLButtonElement;
    action.click();
    await settle();
    const dialog = root.querySelector('dialog');
    expect(text(dialog?.querySelector('.drawer-title'))).toBe('Annuler la course');
    expect(dialog?.querySelector('fj-cancel-ride-form')).not.toBeNull();

    const reason = dialog?.querySelector('#cancel-ride-reason') as HTMLTextAreaElement;
    reason.value = 'Client injoignable (démo)';
    reason.dispatchEvent(new Event('input'));
    dialog?.querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();

    const request = http.expectOne('/api/v1/rides/r-2/cancel');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ reason: 'Client injoignable (démo)' });
    expect(request.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    request.flush({ ...MIDDLE, status: 'ANNULEE' as RideStatus });
    await settle();

    expect(root.querySelector('dialog')).toBeNull();
    expect(root.querySelector('[data-ride-row="r-2"]')).toBeNull();
    expect(root.querySelectorAll('tbody tr')).toHaveLength(1);
    expect(text(root.querySelector('.notice-zone'))).toBe(
      "Course annulée. Elle a quitté la liste des demandes. Si ce n'est pas déjà fait, prévenez le client.",
    );
  });
});

describe('Demandes sans chauffeur : attente', () => {
  it('arrondit à la minute inférieure et passe aux heures au-delà de 59 min', () => {
    const now = new Date('2026-11-02T12:00:00Z');
    expect(waitingTime('2026-11-02T11:59:31Z', now)?.params).toEqual({});
    expect(waitingTime('2026-11-02T11:59:00Z', now)?.params).toEqual({ minutes: 1 });
    expect(waitingTime('2026-11-02T11:00:01Z', now)?.params).toEqual({ minutes: 59 });
    expect(waitingTime('2026-11-02T10:55:00Z', now)?.params).toEqual({ hours: 1, minutes: 5 });
  });

  it('ne rend jamais une attente négative ni une date illisible', () => {
    const now = new Date('2026-11-02T12:00:00Z');
    expect(waitingTime('2026-11-02T12:05:00Z', now)?.key).toBe('unassigned.waiting.lessThanMinute');
    expect(waitingTime('pas une date', now)).toBeNull();
  });
});

describe('Demandes sans chauffeur : rôles', () => {
  function guard(roles: readonly BackofficeRole[]): boolean | UrlTree {
    const fake = new FakeAuthService(roles);
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideFakeAuth(fake)] });
    const route = (routes[0].children ?? []).find(
      (child) => child.path === 'demandes-sans-chauffeur',
    );
    const snapshot = { data: route?.data ?? {} } as unknown as ActivatedRouteSnapshot;
    return TestBed.runInInjectionContext(
      () => roleGuard(snapshot, {} as RouterStateSnapshot) as boolean | UrlTree,
    );
  }

  it('reprend les rôles du contrat (x-roles de listUnassignedRides) : l’opérateur seul', () => {
    expect(UNASSIGNED_RIDE_ROLES).toEqual(['OPERATOR']);
    const item = NAVIGATION.find((entry) => entry.path === 'demandes-sans-chauffeur');
    expect(item?.labelKey).toBe('nav.unassignedRides');
    expect(item?.roles).toEqual(UNASSIGNED_RIDE_ROLES);
  });

  it('sert l’écran des demandes sans chauffeur, plus la page « À venir »', async () => {
    const route = (routes[0].children ?? []).find(
      (child) => child.path === 'demandes-sans-chauffeur',
    );
    const component = await (route?.loadComponent as () => Promise<unknown>)();
    expect(component).toBe(UnassignedRides);
  });

  it('ouvre l’écran à l’opérateur', () => {
    expect(guard(['OPERATOR'])).toBe(true);
  });

  it.each<BackofficeRole>(['FLEET_MANAGER', 'SUPPORT', 'ADMIN'])(
    'conduit le rôle %s à « Accès refusé »',
    (role) => {
      const result = guard([role]);
      expect(result instanceof UrlTree).toBe(true);
      expect(String(result)).toBe('/acces-refuse');
    },
  );
});
