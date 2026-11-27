import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem } from '../../../testing/fleet-fixtures';
import { ride } from '../../../testing/ride-fixtures';
import { Ride } from '../../api/ride.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import {
  UNASSIGNED_PAGE_SIZE,
  UNASSIGNED_REFRESH_SECONDS,
} from '../unassigned-rides/unassigned-rides';
import { UnassignedSummary } from './unassigned-summary';

const QUEUE_URL = '/api/v1/dispatch/unassigned-rides';
const NOW = new Date('2026-11-27T10:30:00Z');
const NBSP = ' ';

function waiting(id: string, createdAt: string): Ride {
  return ride({
    id,
    origin: 'APP',
    status: 'DISPATCH_OPERATEUR',
    passenger: { id: 'p-LEAK', displayName: 'Awa LEAK', phoneNumber: '+221770009999' },
    driver: null,
    vehicle: null,
    pickup: { point: { lat: 12.5681, lng: -16.2719 }, label: 'Gare LEAK' },
    dropoff: { point: { lat: 12.5797, lng: -16.2654 }, label: 'Hôpital LEAK' },
    createdAt,
  });
}

/** Servies dans le désordre : la plus ancienne (09:15) n'est pas la première de la page. */
const OLDEST = waiting('r-1', '2026-11-27T09:15:00Z');
const MIDDLE = waiting('r-2', '2026-11-27T10:18:00Z');
const NEWEST = waiting('r-3', '2026-11-27T10:29:40Z');

/** Texte tel qu'écrit : espaces ordinaires réduites, espaces insécables gardées. */
function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/[ \t\n\r]+/g, ' ').trim();
}

describe('Flotte en direct : résumé des demandes sans chauffeur', () => {
  let fixture: ComponentFixture<UnassignedSummary>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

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
    TestBed.configureTestingModule({
      imports: [UnassignedSummary],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(UnassignedSummary);
    fixture.componentRef.setInput('now', new Date());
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

  async function load(items: Ride[] = [MIDDLE, OLDEST, NEWEST], nextCursor: string | null = null) {
    await render();
    expectQueue().flush({ items, nextCursor });
    await settle();
  }

  async function tick() {
    vi.advanceTimersByTime(UNASSIGNED_REFRESH_SECONDS * 1000);
    fixture.componentRef.setInput('now', new Date());
    await settle();
  }

  function part(testId: string): string {
    return text(root.querySelector(`[data-testid="${testId}"]`));
  }

  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    return part('unassigned-summary-announce');
  }

  it('lit la première page et affiche le nombre, la plus ancienne attente et le lien', async () => {
    await render();
    expect(part('unassigned-summary-loading')).toBe('Chargement des demandes…');
    const request = expectQueue();
    expect(request.request.params.keys()).toEqual(['limit']);
    expect(request.request.params.get('limit')).toBe(String(UNASSIGNED_PAGE_SIZE));
    request.flush({ items: [MIDDLE, OLDEST, NEWEST], nextCursor: null });
    await settle();

    expect(part('unassigned-summary-count')).toBe('3 demandes en attente');
    // 09:15 → 10:30 : 1 h 15 min, quel que soit l'ordre servi.
    expect(part('unassigned-summary-oldest')).toBe(
      `La plus ancienne attend depuis${NBSP}1${NBSP}h${NBSP}15${NBSP}min`,
    );
    const link = root.querySelector<HTMLAnchorElement>('[data-testid="unassigned-summary-link"]');
    expect(text(link)).toBe('Ouvrir les demandes sans chauffeur');
    expect(link?.getAttribute('href')).toBe('/demandes-sans-chauffeur');
  });

  it('écrit « 1 demande en attente » au singulier', async () => {
    await load([NEWEST]);
    expect(part('unassigned-summary-count')).toBe('1 demande en attente');
    expect(part('unassigned-summary-oldest')).toBe(
      `La plus ancienne attend depuis${NBSP}moins d'1${NBSP}min`,
    );
  });

  it('affiche « Aucune demande en attente » sans attente, avec le lien', async () => {
    await load([]);
    expect(part('unassigned-summary-empty')).toBe('Aucune demande en attente');
    expect(root.querySelector('[data-testid="unassigned-summary-count"]')).toBeNull();
    expect(root.querySelector('[data-testid="unassigned-summary-oldest"]')).toBeNull();
    expect(root.querySelector('[data-testid="unassigned-summary-link"]')).not.toBeNull();
  });

  it('donne un minimum « ou plus » quand d’autres pages existent, sans les lire', async () => {
    await load([MIDDLE, OLDEST, NEWEST], 'curseur-suivant');
    expect(part('unassigned-summary-count')).toBe('3 demandes en attente ou plus');
    http.expectNone((r) => r.url === QUEUE_URL);
  });

  it('ne rend ni nom, ni numéro, ni lieu, ni identifiant de client ou de course', async () => {
    await load();
    const shown = `${root.textContent} ${Array.from(root.querySelectorAll('[aria-label]'))
      .map((item) => item.getAttribute('aria-label'))
      .join(' ')} ${root.innerHTML}`;
    for (const leak of ['LEAK', '770009999', '77 000 99 99', 'p-LEAK', 'r-1', 'r-2', 'r-3']) {
      expect(shown).not.toContain(leak);
    }
    expect(root.querySelector('table')).toBeNull();
    expect(Array.from(root.querySelectorAll('button')).map((item) => text(item))).toEqual([]);
  });

  describe('rôles', () => {
    it.each<BackofficeRole>(['FLEET_MANAGER', 'SUPPORT', 'ADMIN'])(
      'n’appelle pas l’API pour le rôle %s, même après un tour du minuteur',
      async (role) => {
        await render([role]);
        await tick();
        http.expectNone((r) => r.url === QUEUE_URL);
        expect(root.querySelector('[data-testid="unassigned-summary-count"]')).toBeNull();
      },
    );
  });

  describe('relecture automatique', () => {
    it(`relit la première page toutes les ${UNASSIGNED_REFRESH_SECONDS} secondes, sans effacer le résumé`, async () => {
      await load([OLDEST]);
      vi.advanceTimersByTime((UNASSIGNED_REFRESH_SECONDS - 1) * 1000);
      http.expectNone((r) => r.url === QUEUE_URL);

      vi.advanceTimersByTime(1000);
      fixture.componentRef.setInput('now', new Date());
      await settle();
      const request = expectQueue();
      expect(request.request.params.get('limit')).toBe(String(UNASSIGNED_PAGE_SIZE));
      // Pendant la lecture, le résumé reste affiché.
      expect(part('unassigned-summary-count')).toBe('1 demande en attente');
      request.flush({ items: [OLDEST, MIDDLE], nextCursor: null });
      await settle();
      expect(part('unassigned-summary-count')).toBe('2 demandes en attente');
    });

    it('annonce une seule fois un changement du nombre, jamais la première lecture ni un nombre inchangé', async () => {
      await load([OLDEST]);
      expect(await announced()).toBe('');

      await tick();
      expectQueue().flush({ items: [OLDEST], nextCursor: null });
      await settle();
      expect(await announced()).toBe('');

      await tick();
      expectQueue().flush({ items: [OLDEST, MIDDLE, NEWEST], nextCursor: null });
      await settle();
      expect(await announced()).toBe('3 demandes sans chauffeur en attente.');
      expect(root.querySelectorAll('[aria-live]').length).toBe(1);

      await tick();
      expectQueue().flush({ items: [], nextCursor: null });
      await settle();
      expect(await announced()).toBe('Plus aucune demande sans chauffeur en attente.');
    });

    it('garde le dernier résumé quand une relecture échoue, puis réessaie au tour suivant', async () => {
      await load([OLDEST]);
      await tick();
      expectQueue().flush(problem(503, 'SERVICE_UNAVAILABLE'), {
        status: 503,
        statusText: 'Service Unavailable',
      });
      await settle();
      expect(part('unassigned-summary-count')).toBe('1 demande en attente');
      expect(root.querySelector('[data-testid="unassigned-summary-error"]')).toBeNull();

      await tick();
      expectQueue().flush({ items: [OLDEST, MIDDLE], nextCursor: null });
      await settle();
      expect(part('unassigned-summary-count')).toBe('2 demandes en attente');
    });

    it('ne lance pas de lecture pendant qu’une autre court', async () => {
      await load([OLDEST]);
      await tick();
      const first = expectQueue();
      vi.advanceTimersByTime(UNASSIGNED_REFRESH_SECONDS * 1000);
      http.expectNone((r) => r.url === QUEUE_URL);
      first.flush({ items: [OLDEST], nextCursor: null });
    });

    it('s’arrête à la destruction du composant', async () => {
      await load([OLDEST]);
      fixture.destroy();
      vi.advanceTimersByTime(UNASSIGNED_REFRESH_SECONDS * 3000);
      http.expectNone((r) => r.url === QUEUE_URL);
    });
  });

  describe('erreurs', () => {
    it('affiche l’échec avec « Réessayer », qui relit la première page', async () => {
      await render();
      expectQueue().flush(problem(503, 'SERVICE_UNAVAILABLE'), {
        status: 503,
        statusText: 'Service Unavailable',
      });
      await settle();
      const error = root.querySelector('[data-testid="unassigned-summary-error"]');
      expect(error?.getAttribute('role')).toBe('alert');
      expect(root.querySelector('[data-testid="unassigned-summary-mode"]')).toBeNull();
      const retry = Array.from(root.querySelectorAll('button')).find(
        (item) => text(item) === 'Réessayer',
      );
      expect(retry).toBeDefined();
      retry?.click();
      await settle();
      expect(part('unassigned-summary-loading')).toBe('Chargement des demandes…');
      expectQueue().flush({ items: [OLDEST], nextCursor: null });
      await settle();
      expect(part('unassigned-summary-count')).toBe('1 demande en attente');
    });

    it('un refus 403 arrête la relecture et affiche le mode « suspendu »', async () => {
      await render();
      expectQueue().flush(problem(403, 'ACCESS_DENIED'), {
        status: 403,
        statusText: 'Forbidden',
      });
      await settle();
      expect(part('unassigned-summary-mode')).toBe('Relecture automatique suspendue');
      expect(
        root.querySelector('[data-testid="unassigned-summary-mode"]')?.getAttribute('data-mode'),
      ).toBe('paused');
      expect(part('unassigned-summary-error')).toContain(
        "La relecture des demandes est suspendue tant que l'accès à cette liste est refusé.",
      );
      expect(root.querySelector('[data-testid="unassigned-summary-count"]')).toBeNull();
      expect(Array.from(root.querySelectorAll('button')).map((item) => text(item))).toEqual([]);
      await tick();
      await tick();
      http.expectNone((r) => r.url === QUEUE_URL);
    });

    it('un refus 401 arrête la relecture et propose « Se reconnecter »', async () => {
      await render();
      expectQueue().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();
      expect(part('unassigned-summary-mode')).toBe('Relecture automatique suspendue');
      const reconnect = Array.from(root.querySelectorAll('button')).find(
        (item) => text(item) === 'Se reconnecter',
      );
      expect(reconnect).toBeDefined();
      reconnect?.click();
      expect(auth.login).toHaveBeenCalled();
      await tick();
      http.expectNone((r) => r.url === QUEUE_URL);
    });

    it('un refus pendant une relecture automatique arrête aussi la relecture', async () => {
      await load([OLDEST]);
      await tick();
      expectQueue().flush(problem(403, 'ACCESS_DENIED'), { status: 403, statusText: 'Forbidden' });
      await settle();
      expect(part('unassigned-summary-mode')).toBe('Relecture automatique suspendue');
      expect(root.querySelector('[data-testid="unassigned-summary-count"]')).toBeNull();
      await tick();
      http.expectNone((r) => r.url === QUEUE_URL);
    });
  });
});
