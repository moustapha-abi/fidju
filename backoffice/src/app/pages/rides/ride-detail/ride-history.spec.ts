import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { expectBackHome, expectNoBackHome } from '../../../../testing/back-home';
import { problem } from '../../../../testing/fleet-fixtures';
import { RideEvent } from '../../../api/ride.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import { RIDE_HISTORY_ROLES } from '../ride-format';
import { RIDE_HISTORY_PAGE_SIZE, RideHistory } from './ride-history';

const RIDE_ID = '0193f0c2-0000-7000-8000-0000000000d1';
const EVENTS_URL = `/api/v1/rides/${RIDE_ID}/events`;

/** Identifiant de compte fictif, qui ne doit jamais apparaître. */
const OPERATOR_ID = '0193f0c2-0000-7000-8000-0000000000a9';
const DRIVER_ID = '0193f0c2-0000-7000-8000-0000000000c7';
const PASSENGER_ID = '0193f0c2-0000-7000-8000-0000000000f3';

/** Motif fictif de l'annulation : jamais repris dans l'historique. */
const REASON = 'Client injoignable (démo) <b>ne pas interpréter</b>';

function event(overrides: Partial<RideEvent> = {}): RideEvent {
  return {
    id: `e-${overrides.sequence ?? 1}`,
    rideId: RIDE_ID,
    sequence: 1,
    fromStatus: null,
    toStatus: 'DEMANDEE',
    actor: { userId: null, role: 'SYSTEM', displayName: null },
    position: null,
    reason: null,
    occurredAt: '2026-10-31T09:40:00Z',
    recordedAt: '2026-10-31T09:40:02Z',
    ...overrides,
  };
}

/** Course saisie par l'opérateur, attribuée par l'opérateur, puis annulée (données fictives). */
const CREATED = event({
  sequence: 1,
  toStatus: 'DEMANDEE',
  actor: { userId: OPERATOR_ID, role: 'OPERATOR', displayName: 'Opérateur Démo' },
  position: { lat: 12.5681, lng: -16.2719 },
  occurredAt: '2026-10-31T09:40:00Z',
  recordedAt: '2026-10-31T09:40:07Z',
});
const SEARCH = event({
  sequence: 2,
  fromStatus: 'DEMANDEE',
  toStatus: 'RECHERCHE',
  actor: { userId: null, role: 'SYSTEM', displayName: null },
  occurredAt: '2026-10-31T09:40:05Z',
});
const TO_OPERATOR = event({
  sequence: 3,
  fromStatus: 'RECHERCHE',
  toStatus: 'DISPATCH_OPERATEUR',
  actor: { userId: null, role: 'SYSTEM', displayName: null },
  occurredAt: '2026-10-31T09:43:05Z',
});
const ACCEPTED = event({
  sequence: 4,
  fromStatus: 'DISPATCH_OPERATEUR',
  toStatus: 'ACCEPTEE',
  actor: { userId: DRIVER_ID, role: 'DRIVER', displayName: null },
  position: { lat: 12.5797, lng: -16.2654 },
  occurredAt: '2026-10-31T09:45:00Z',
});
const CANCELLED = event({
  sequence: 5,
  fromStatus: 'ACCEPTEE',
  toStatus: 'ANNULEE',
  actor: { userId: OPERATOR_ID, role: 'OPERATOR', displayName: null },
  reason: REASON,
  occurredAt: '2026-10-31T09:52:00Z',
  recordedAt: '2026-10-31T09:53:41Z',
});

const ALL = [CREATED, SEARCH, TO_OPERATOR, ACCEPTED, CANCELLED];

/** Texte visible, un espace entre deux éléments, sans le texte masqué à l'œil. */
function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Courses : historique d’une course', () => {
  let fixture: ComponentFixture<RideHistory>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function create(
    roles: readonly BackofficeRole[] = ['OPERATOR'],
    version: number | null = null,
  ) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [RideHistory],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(RideHistory);
    fixture.componentRef.setInput('rideId', RIDE_ID);
    fixture.componentRef.setInput('version', version);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  function expectEvents(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === EVENTS_URL);
  }

  async function render(
    items: RideEvent[] = ALL,
    options: { nextCursor?: string | null; roles?: readonly BackofficeRole[] } = {},
  ) {
    await create(options.roles);
    expectEvents().flush({ items, nextCursor: options.nextCursor ?? null });
    await settle();
  }

  function rows(): HTMLElement[] {
    return Array.from(root.querySelectorAll<HTMLElement>('[data-ride-event]'));
  }

  /** Texte visible d'une ligne (sans la phrase réservée au lecteur d'écran). */
  function visible(row: Element | undefined, testId: string): string {
    const node = row?.querySelector(`[data-testid="${testId}"]`)?.cloneNode(true) as
      HTMLElement | undefined;
    node?.querySelectorAll('.visually-hidden').forEach((hidden) => hidden.remove());
    return text(node);
  }

  /** Phrase lue par le lecteur d'écran (sans ce qui est masqué par `aria-hidden`). */
  function spoken(row: Element | undefined, testId: string): string {
    const node = row?.querySelector(`[data-testid="${testId}"]`)?.cloneNode(true) as
      HTMLElement | undefined;
    node?.querySelectorAll('[aria-hidden="true"]').forEach((hidden) => hidden.remove());
    return text(node);
  }

  function button(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (item) => text(item) === label,
    );
  }

  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    const zone = root.querySelector('[data-testid="ride-history-announce"]');
    expect(zone?.getAttribute('role')).toBe('status');
    expect(zone?.getAttribute('aria-live')).toBe('polite');
    return text(zone);
  }

  afterEach(() => http?.verify());

  describe('rôles', () => {
    it('suit les rôles de listRideEvents au back-office (ceux de getRide)', () => {
      expect(RIDE_HISTORY_ROLES).toEqual(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT']);
    });

    for (const role of ['FLEET_MANAGER', 'SUPPORT'] as const) {
      it(`lit l’historique pour le rôle ${role}`, async () => {
        await render(ALL, { roles: [role] });

        expect(rows()).toHaveLength(5);
      });
    }

    it('ne lance aucune lecture et n’affiche rien pour l’administrateur', async () => {
      await create(['ADMIN']);

      http.expectNone((r) => r.url.includes('/events'));
      expect(root.querySelector('[data-testid="ride-history"]')).toBeNull();
      expect(root.textContent?.trim()).toBe('');
    });
  });

  describe('lecture', () => {
    it('lit la première page par pages de 20, sans curseur, et annonce le chargement', async () => {
      await create();

      const request = expectEvents();
      expect(request.request.params.get('limit')).toBe(String(RIDE_HISTORY_PAGE_SIZE));
      expect(RIDE_HISTORY_PAGE_SIZE).toBe(20);
      expect(request.request.params.has('cursor')).toBe(false);
      const section = root.querySelector('[data-testid="ride-history"]');
      expect(section?.getAttribute('aria-busy')).toBe('true');
      expect(text(root.querySelector('[data-testid="ride-history-loading"]'))).toBe(
        "Chargement de l'historique…",
      );
      expect(await announced()).toBe("Chargement de l'historique…");

      request.flush({ items: ALL, nextCursor: null });
      await settle();
      expect(section?.getAttribute('aria-busy')).toBe('false');
      expect(await announced()).toBe('5 changements de statut affichés.');
    });

    it('affiche une ligne par événement, par sequence croissante, même servis dans le désordre', async () => {
      await render([ACCEPTED, CREATED, CANCELLED, SEARCH, TO_OPERATOR]);

      expect(rows().map((row) => row.getAttribute('data-ride-event'))).toEqual([
        '1',
        '2',
        '3',
        '4',
        '5',
      ]);
      expect(root.querySelector('ol')?.getAttribute('aria-label')).toBe(
        'Changements de statut de la course, du plus ancien au plus récent',
      );
    });

    it('donne l’heure à Dakar, le statut précédent et le nouveau statut', async () => {
      await render();

      const [created, search, toOperator, accepted, cancelled] = rows();
      expect(visible(created, 'ride-event-time')).toBe('31/10/2026 · 09:40');
      expect(visible(cancelled, 'ride-event-time')).toBe('31/10/2026 · 09:52');
      expect(visible(search, 'ride-event-transition')).toBe("Demandée → Recherche d'un chauffeur");
      expect(visible(toOperator, 'ride-event-transition')).toBe(
        "Recherche d'un chauffeur → À attribuer",
      );
      expect(visible(accepted, 'ride-event-transition')).toBe('À attribuer → Acceptée');
      expect(visible(cancelled, 'ride-event-transition')).toBe('Acceptée → Annulée');
      // Le lecteur d'écran lit une phrase, pas une flèche.
      expect(spoken(cancelled, 'ride-event-transition')).toBe('De « Acceptée » à « Annulée »');
    });

    it('affiche l’heure à Dakar quel que soit le décalage reçu', async () => {
      await render([event({ occurredAt: '2026-10-31T00:05:00+01:00' })]);

      expect(visible(rows()[0], 'ride-event-time')).toBe('30/10/2026 · 23:05');
    });

    it('nomme l’événement de création sans statut précédent : « Course créée : Demandée »', async () => {
      await render([CREATED, event({ id: 'e-x', sequence: 2, fromStatus: undefined })]);

      expect(visible(rows()[0], 'ride-event-transition')).toBe('Course créée : Demandée');
      expect(visible(rows()[1], 'ride-event-transition')).toBe('Course créée : Demandée');
      expect(rows()[0].textContent).not.toContain('→');
    });

    it('nomme l’auteur : nom affiché avec le rôle, sinon le rôle, « Système » pour le système', async () => {
      await render();

      const authors = rows().map((row) => visible(row, 'ride-event-actor'));
      expect(authors).toEqual([
        "Auteur : Opérateur Démo (Opérateur d'exploitation)",
        'Auteur : Système',
        'Auteur : Système',
        'Auteur : Chauffeur',
        "Auteur : Opérateur d'exploitation",
      ]);
    });

    it('ignore un nom vide, et tout nom pour le système ou un passager', async () => {
      await render([
        event({ sequence: 1, actor: { role: 'SUPPORT', displayName: '   ' } }),
        event({ sequence: 2, actor: { role: 'SYSTEM', displayName: 'Ordonnanceur' } }),
        event({
          sequence: 3,
          actor: { userId: PASSENGER_ID, role: 'PASSENGER', displayName: 'Client DÉMO' },
        }),
        event({ sequence: 4, actor: { role: 'FLEET_MANAGER', displayName: 'Gestion Démo' } }),
      ]);

      expect(rows().map((row) => visible(row, 'ride-event-actor'))).toEqual([
        'Auteur : Support client',
        'Auteur : Système',
        'Auteur : Passager',
        'Auteur : Gestion Démo (Gestionnaire de flotte)',
      ]);
      expect(root.textContent).not.toContain('Client DÉMO');
      expect(root.textContent).not.toContain('Ordonnanceur');
    });

    it('rend un rôle ou un statut inconnu par un libellé fixe', async () => {
      await render([
        event({
          sequence: 1,
          fromStatus: 'EXPIREE' as RideEvent['toStatus'],
          toStatus: 'ANNULEE',
          actor: { role: 'ROBOT' as RideEvent['actor']['role'] },
        }),
      ]);

      expect(visible(rows()[0], 'ride-event-transition')).toBe('Statut inconnu → Annulée');
      expect(visible(rows()[0], 'ride-event-actor')).toBe('Auteur : Auteur inconnu');
    });

    it('affiche un nom contenant du HTML comme du texte, sans l’interpréter', async () => {
      await render([
        event({ actor: { role: 'OPERATOR', displayName: '<img src=x onerror=alert(1)>Démo' } }),
      ]);

      expect(root.querySelector('img')).toBeNull();
      expect(visible(rows()[0], 'ride-event-actor')).toBe(
        "Auteur : <img src=x onerror=alert(1)>Démo (Opérateur d'exploitation)",
      );
    });

    it('n’affiche ni position, ni identifiant de compte, ni heure d’enregistrement, ni motif', async () => {
      await render();

      const shown = root.textContent ?? '';
      expect(shown).not.toMatch(/12[.,]5\d|-?16[.,]2\d/);
      expect(shown).not.toContain(OPERATOR_ID);
      expect(shown).not.toContain(DRIVER_ID);
      expect(shown).not.toMatch(/0193f0c2/);
      // recordedAt : 09:40:07 et 09:53:41 (UTC) ne sont jamais rendus.
      expect(shown).not.toMatch(/09:53|:07|:41/);
      expect(shown).not.toContain('Client injoignable');
      expect(shown).not.toContain('ne pas interpréter');
      expect(root.querySelector('b')).toBeNull();
      expect(shown).not.toMatch(/rides\.|errors\.|common\./);
    });

    it('dit qu’aucun changement n’est enregistré quand la liste est vide', async () => {
      await render([]);

      expect(text(root.querySelector('[data-testid="ride-history-empty"]'))).toBe(
        'Aucun changement de statut enregistré pour cette course.',
      );
      expect(root.querySelector('ol')).toBeNull();
      expect(button('Afficher plus')).toBeUndefined();
      expect(await announced()).toBe('Aucun changement de statut enregistré pour cette course.');
    });

    it('n’écrit rien dans la console', async () => {
      const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((method) =>
        vi.spyOn(console, method).mockImplementation(() => undefined),
      );
      await render();

      for (const spy of spies) {
        expect(spy).not.toHaveBeenCalled();
        spy.mockRestore();
      }
    });
  });

  describe('« Afficher plus »', () => {
    it('suit nextCursor et ajoute la page suivante sous les lignes affichées', async () => {
      await render([CREATED, SEARCH], { nextCursor: 'curseur-2' });

      expect(rows()).toHaveLength(2);
      // Tant qu'une page reste à lire, aucun changement n'est marqué comme le dernier.
      expect(root.querySelector('.event-latest')).toBeNull();
      const more = button('Afficher plus');
      expect(more).toBeDefined();
      expect(more?.classList).toContain('btn');
      more?.click();
      await settle();

      const request = expectEvents();
      expect(request.request.params.get('cursor')).toBe('curseur-2');
      expect(request.request.params.get('limit')).toBe('20');
      expect(button('Chargement…')?.getAttribute('aria-disabled')).toBe('true');
      expect(await announced()).toBe('Chargement…');

      request.flush({ items: [TO_OPERATOR, ACCEPTED, CANCELLED], nextCursor: null });
      await settle();
      expect(rows().map((row) => row.getAttribute('data-ride-event'))).toEqual([
        '1',
        '2',
        '3',
        '4',
        '5',
      ]);
      expect(button('Afficher plus')).toBeUndefined();
      expect(root.querySelector('.event-latest')?.getAttribute('data-ride-event')).toBe('5');
      expect(await announced()).toBe('5 changements de statut affichés.');
    });

    it('ne répète pas un événement servi deux fois', async () => {
      await render([CREATED, SEARCH], { nextCursor: 'curseur-2' });
      button('Afficher plus')?.click();
      await settle();
      expectEvents().flush({ items: [SEARCH, TO_OPERATOR], nextCursor: null });
      await settle();

      expect(rows()).toHaveLength(3);
    });

    it('donne le focus au premier changement ajouté quand le bouton disparaît', async () => {
      await render([CREATED], { nextCursor: 'curseur-2' });
      const more = button('Afficher plus');
      more?.focus();
      more?.click();
      await settle();
      expectEvents().flush({ items: [SEARCH], nextCursor: null });
      await settle();
      await fixture.whenStable();

      expect(document.activeElement).toBe(rows()[1]);
    });

    it.each([
      [403, false, true],
      [401, true, false],
      [500, true, false],
    ])(
      'un refus de la page suivante de l’historique (%i) : « Afficher plus » visible = %s, « Retour à l’accueil » = %s',
      async (status, moreVisible, backHome) => {
        await render([CREATED], { nextCursor: 'curseur-2' });
        button('Afficher plus')?.click();
        await settle();
        expectEvents().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'X'), {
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

    it('en échec, garde les lignes affichées et propose « Réessayer », qui relit la même page', async () => {
      await render([CREATED], { nextCursor: 'curseur-2' });
      button('Afficher plus')?.click();
      await settle();
      expectEvents().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      expect(rows()).toHaveLength(1);
      const failure = root.querySelector('[data-testid="ride-history-more-error"]');
      expect(text(failure)).toContain(
        'Le serveur ne répond pas. Vérifiez la connexion, puis réessayez.',
      );
      expect(failure?.querySelector('[data-fj-error-alert]')?.getAttribute('role')).toBe('alert');
      expect(await announced()).toBe('');

      button('Réessayer')?.click();
      await settle();
      const request = expectEvents();
      expect(request.request.params.get('cursor')).toBe('curseur-2');
      request.flush({ items: [SEARCH], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(2);
      expect(root.querySelector('[data-testid="ride-history-more-error"]')).toBeNull();
    });
  });

  describe('erreurs', () => {
    function alert(): Element | null {
      return root.querySelector('[data-testid="ride-history-error"] [data-fj-error-alert]');
    }

    it('erreur du serveur : message clair sans texte reçu, une seule annonce, « Réessayer » relit', async () => {
      await create();
      expectEvents().flush(
        problem(500, 'INTERNAL_ERROR', {
          detail: 'NullPointerException in RideEventRepository',
          traceId: 'trace-demo-1',
        }),
        { status: 500, statusText: 'Server Error' },
      );
      await settle();

      expect(alert()?.getAttribute('data-fj-error-alert')).toBe('live');
      expect(alert()?.getAttribute('role')).toBe('alert');
      expect(root.querySelectorAll('[data-fj-error-alert]')).toHaveLength(1);
      expect(root.textContent).not.toContain('NullPointerException');
      expect(await announced()).toBe('');
      expect(root.querySelector('[data-testid="ride-history"]')?.getAttribute('aria-busy')).toBe(
        'false',
      );

      button('Réessayer')?.click();
      await settle();
      expect(root.querySelector('[data-testid="ride-history-loading"]')).not.toBeNull();
      const request = expectEvents();
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({ items: [CREATED], nextCursor: null });
      await settle();
      expect(rows()).toHaveLength(1);
      expect(alert()).toBeNull();
    });

    it('historique introuvable (404) : message neutre, sans réessai ni texte du serveur', async () => {
      await create();
      expectEvents().flush(
        problem(404, 'RESOURCE_NOT_FOUND', { detail: 'Ride not found in ride_events' }),
        { status: 404, statusText: 'Not Found' },
      );
      await settle();

      expect(text(alert())).toBe("L'historique de cette course n'est pas disponible.");
      expect(button('Réessayer')).toBeUndefined();
      expect(root.textContent).not.toMatch(/not found|ride_events|RESOURCE_NOT_FOUND/);
    });

    it('refus 403 : message clair, sans réessai ni reconnexion', async () => {
      await create();
      expectEvents().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(alert())).toBe(
        "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
      );
      expect(button('Réessayer')).toBeUndefined();
      expect(button('Se reconnecter')).toBeUndefined();
    });

    it('session expirée (401) : propose de se reconnecter', async () => {
      await create();
      expectEvents().flush(problem(401, 'UNAUTHORIZED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(button('Réessayer')).toBeUndefined();
      button('Se reconnecter')?.click();
      expect(auth.login).toHaveBeenCalledTimes(1);
    });
  });

  describe('relecture quand la version de la course avance (détail en direct)', () => {
    async function setVersion(version: number | null) {
      fixture.componentRef.setInput('version', version);
      await settle();
    }

    function titles(): string[] {
      return rows().map((row) => row.getAttribute('data-ride-event') ?? '');
    }

    it('ne relit rien à l’ouverture, ni quand la version reste la même ou est absente', async () => {
      await create(['OPERATOR'], 4);
      expectEvents().flush({ items: [CREATED, SEARCH, TO_OPERATOR, ACCEPTED], nextCursor: null });
      await settle();

      await setVersion(4);
      await setVersion(null);

      http.expectNone((r) => r.url.includes('/events'));
      expect(titles()).toEqual(['1', '2', '3', '4']);
    });

    it('relit la première page sans effacer l’historique ni l’annoncer, et ajoute le nouvel événement', async () => {
      await create(['OPERATOR'], 4);
      expectEvents().flush({ items: [CREATED, SEARCH, TO_OPERATOR, ACCEPTED], nextCursor: null });
      await settle();
      expect(await announced()).toBe('4 changements de statut affichés.');

      await setVersion(5);

      expect(root.querySelector('[data-testid="ride-history-loading"]')).toBeNull();
      expect(titles()).toEqual(['1', '2', '3', '4']);
      expectEvents().flush({ items: ALL, nextCursor: null });
      await settle();
      expect(titles()).toEqual(['1', '2', '3', '4', '5']);
      // Relecture silencieuse : le changement de statut est annoncé par le détail, pas ici.
      expect(await announced()).toBe('4 changements de statut affichés.');
    });

    it('sans doublon quand un événement est déjà affiché', async () => {
      await render([CREATED, SEARCH]);
      await setVersion(3);
      expectEvents().flush({ items: [CREATED, SEARCH, TO_OPERATOR], nextCursor: null });
      await settle();

      expect(titles()).toEqual(['1', '2', '3']);
    });

    it('version avancée pendant la première lecture : relecture dès qu’elle est terminée', async () => {
      await create(['OPERATOR'], 4);
      const first = expectEvents();
      await setVersion(5);
      http.expectNone((r) => r.url.includes('/events'));

      first.flush({ items: [CREATED, SEARCH, TO_OPERATOR, ACCEPTED], nextCursor: null });
      await settle();
      expectEvents().flush({ items: ALL, nextCursor: null });
      await settle();

      expect(titles()).toEqual(['1', '2', '3', '4', '5']);
    });

    it('plus d’une page affichée : le curseur d’« Afficher plus » est conservé', async () => {
      const first = Array.from({ length: RIDE_HISTORY_PAGE_SIZE }, (_, index) =>
        event({ sequence: index + 1, id: `e-${index + 1}` }),
      );
      const second = event({ sequence: RIDE_HISTORY_PAGE_SIZE + 1, id: 'e-21' });
      await create(['OPERATOR'], 21);
      expectEvents().flush({ items: first, nextCursor: 'curseur-2' });
      await settle();
      button('Afficher plus')?.click();
      await settle();
      expectEvents().flush({ items: [second], nextCursor: null });
      await settle();
      expect(button('Afficher plus')).toBeUndefined();

      await setVersion(22);
      // Plus d'événements que la première page : « Afficher plus » relit la suite.
      expectEvents().flush({ items: first, nextCursor: 'curseur-2' });
      await settle();

      expect(rows()).toHaveLength(RIDE_HISTORY_PAGE_SIZE + 1);
      expect(button('Afficher plus')).toBeDefined();
    });

    it('relecture en erreur 500 : historique gardé, sans message', async () => {
      await create(['OPERATOR'], 4);
      expectEvents().flush({ items: [CREATED, SEARCH, TO_OPERATOR, ACCEPTED], nextCursor: null });
      await settle();

      await setVersion(5);
      expectEvents().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Erreur',
      });
      await settle();

      expect(titles()).toEqual(['1', '2', '3', '4']);
      expect(root.querySelector('[data-fj-error-alert]')).toBeNull();
    });

    it.each([401, 403])(
      'relecture refusée (%i) : l’historique est remplacé par le message, « Retour à l’accueil » après un 403',
      async (code) => {
        await create(['OPERATOR'], 4);
        expectEvents().flush({ items: [CREATED, SEARCH, TO_OPERATOR, ACCEPTED], nextCursor: null });
        await settle();

        await setVersion(5);
        expectEvents().flush(problem(code, code === 401 ? 'UNAUTHORIZED' : 'FORBIDDEN'), {
          status: code,
          statusText: 'Refus',
        });
        await settle();

        expect(rows()).toHaveLength(0);
        expect(root.querySelector('[data-testid="ride-history-error"]')).not.toBeNull();
        if (code === 403) {
          expectBackHome(root);
        } else {
          expectNoBackHome(root);
        }
      },
    );

    it('sans droit de lecture (administrateur) : aucune relecture', async () => {
      await create(['ADMIN'], 3);

      await setVersion(4);
      await setVersion(5);

      http.expectNone((r) => r.url.includes('/events'));
    });
  });
});
