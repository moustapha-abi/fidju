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

import { deletionRequest, lookupResult } from '../../../testing/account-deletion-fixtures';
import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem } from '../../../testing/fleet-fixtures';
import { AccountDeletionRequest } from '../../api/account-deletion.models';
import { routes } from '../../app.routes';
import { roleGuard } from '../../auth/auth.guards';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import {
  ACCOUNT_DELETION_ROLES,
  maskedPhone,
  mergeRequests,
  statusBadge,
} from './account-deletion-format';
import { AccountDeletions } from './account-deletions';
import { receivedAtError, referenceError } from './deletion-form/deletion-form';

const REQUESTS = '/api/v1/admin/account-deletion-requests';
const LOOKUP = '/api/v1/admin/passenger-accounts/lookup';

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Suppression des comptes (L1-ACC-03)', () => {
  let fixture: ComponentFixture<AccountDeletions>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function render(roles: readonly BackofficeRole[] = ['SUPPORT']) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [AccountDeletions],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(AccountDeletions);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  /** Les trois lectures de la liste, dans l'ordre : courriel, échecs, retards. */
  function listRequests(): TestRequest[] {
    const requests = http.match((r) => r.method === 'GET' && r.url === REQUESTS);
    expect(requests).toHaveLength(3);
    return requests;
  }

  async function answerList(
    email: AccountDeletionRequest[] = [],
    failed: AccountDeletionRequest[] = [],
    overdue: AccountDeletionRequest[] = [],
  ) {
    [email, failed, overdue].forEach((items, index) => {
      pending[index].flush({ items, nextCursor: null });
    });
    await settle();
  }

  let pending: TestRequest[] = [];

  async function load(items: AccountDeletionRequest[] = [deletionRequest()]) {
    await render();
    pending = listRequests();
    await answerList(items);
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

  async function type(selector: string, value: string) {
    const input = root.querySelector(selector) as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('change'));
    await settle();
  }

  async function search(value = '77 000 00 12') {
    await type('#sup-number', value);
    button('Rechercher').click();
    await settle();
  }

  async function openDrawer() {
    await search();
    http.expectOne(LOOKUP).flush(lookupResult());
    await settle();
    button('Supprimer ce compte').click();
    await settle();
  }

  async function fill(reference = 'DEMO-SUP-0004') {
    await type('#sup-received', '2026-10-22T16:00');
    await type('#sup-reference', reference);
    (root.querySelector('input[type="checkbox"]') as HTMLInputElement).click();
    await settle();
  }

  async function submit() {
    button('Supprimer définitivement').click();
    await settle();
  }

  function expectCreate(): TestRequest {
    return http.expectOne((r) => r.method === 'POST' && r.url === REQUESTS);
  }

  const alertText = () => text(root.querySelector('fj-deletion-form fj-error-alert .alert-text'));

  afterEach(() => http?.verify());

  describe('rôles', () => {
    it('réserve l’écran au support et à l’administrateur, menu compris', () => {
      expect(ACCOUNT_DELETION_ROLES).toEqual(['SUPPORT', 'ADMIN']);
      expect(NAVIGATION.find((item) => item.path === 'support')?.roles).toEqual(
        ACCOUNT_DELETION_ROLES,
      );
    });

    it('sert l’écran à la route « support »', async () => {
      const route = (routes[0].children ?? []).find((child) => child.path === 'support');
      expect(await (route?.loadComponent as () => Promise<unknown>)()).toBe(AccountDeletions);
    });

    function guard(roles: readonly BackofficeRole[], path: string): boolean | UrlTree {
      TestBed.configureTestingModule({
        providers: [provideRouter([]), provideFakeAuth(new FakeAuthService(roles))],
      });
      const route = (routes[0].children ?? []).find((child) => child.path === path);
      const snapshot = { data: route?.data ?? {} } as unknown as ActivatedRouteSnapshot;
      return TestBed.runInInjectionContext(
        () => roleGuard(snapshot, {} as RouterStateSnapshot) as boolean | UrlTree,
      );
    }

    it('laisse l’opérateur atteindre la page, qui porte son refus', () => {
      expect(guard(['OPERATOR'], 'support')).toBe(true);
    });

    it('refuse toujours un compte sans rôle du back-office', () => {
      expect(String(guard([], 'support'))).toBe('/acces-refuse');
    });

    it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER'])(
      'montre le refus au rôle %s sans appeler l’API',
      async (role) => {
        await render([role]);

        expect(text(root.querySelector('[data-testid="sup-refused"]'))).toContain(
          'Seuls le support client et l’administrateur traitent les demandes de suppression.',
        );
        expect(root.querySelector('#sup-number')).toBeNull();
        http.expectNone(() => true);
      },
    );

    it('efface les données après un 403 du serveur', async () => {
      await load();
      await search();
      http.expectOne(LOOKUP).flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'no' });
      await settle();

      expect(root.querySelector('[data-testid="sup-refused"]')).not.toBeNull();
      expect(text(root)).not.toContain('DEMO-SUP-0002');
    });
  });

  describe('suivi des demandes', () => {
    it('lit les demandes par courriel, les échecs et les retards, sans doublon', async () => {
      await render();
      pending = listRequests();
      expect(pending.map((r) => r.request.params.toString())).toEqual([
        'channel=EMAIL&limit=50',
        'status=FAILED&limit=50',
        'overdue=true&limit=50',
      ]);
      const failed = deletionRequest({
        id: 'del-3',
        status: 'FAILED',
        overdue: true,
        requestedAt: '2026-10-21T09:12:00Z',
        requestReference: 'DEMO-SUP-0003',
        failure: { step: 'ERASURE', failedAt: '2026-10-22T02:00:00Z', attempts: 2 },
      });
      const erased = deletionRequest({
        id: 'del-1',
        status: 'DATA_ERASED',
        requestedAt: '2026-10-02T14:30:00Z',
        erasedAt: '2026-10-09T02:00:00Z',
        phoneNumberMasked: null,
      });
      await answerList([failed, erased], [failed], [failed]);

      const rows = Array.from(root.querySelectorAll('tbody tr')).map(text);
      expect(rows).toHaveLength(2);
      expect(rows[0]).toContain('Échec de l’effacement');
      expect(rows[0]).toContain('Délai dépassé · Repris automatiquement');
      expect(rows[0]).toContain('+221 77 ••• •• 08');
      expect(rows[1]).toContain('Effacé');
      expect(rows[1]).toContain('09/10/2026 · 02:00');
    });

    it('dit qu’aucune demande n’est enregistrée', async () => {
      await load([]);
      expect(text(root.querySelector('[data-testid="sup-empty"]'))).toBe(
        'Aucune demande enregistrée.',
      );
    });

    it.each([500, 0])('propose de réessayer après un échec de lecture (%s)', async (status) => {
      await render();
      const [first] = listRequests();
      if (status) {
        first.flush(problem(status, 'INTERNAL'), { status, statusText: 'x' });
      } else {
        first.error(new ProgressEvent('error'));
      }
      await settle();

      expect(text(root.querySelector('[data-testid="sup-list-error"]'))).toBe(
        'La liste n’a pas pu être lue.',
      );
      button('Réessayer').click();
      await settle();
      pending = listRequests();
      await answerList();
      expect(root.querySelector('[data-testid="sup-empty"]')).not.toBeNull();
    });

    it('ajoute la page suivante des seules lectures qui en ont une', async () => {
      await render();
      pending = listRequests();
      pending[0].flush({ items: [deletionRequest()], nextCursor: 'suite' });
      pending[1].flush({ items: [], nextCursor: null });
      pending[2].flush({ items: [], nextCursor: null });
      await settle();

      button('Afficher plus').click();
      await settle();
      const next = http.expectOne((r) => r.url === REQUESTS);
      expect(next.request.params.get('cursor')).toBe('suite');
      next.flush({
        items: [deletionRequest({ id: 'del-1', requestedAt: '2026-10-01T00:00:00Z' })],
        nextCursor: null,
      });
      await settle();

      expect(root.querySelectorAll('tbody tr')).toHaveLength(2);
      expect(hasButton('Afficher plus')).toBe(false);
    });
  });

  describe('demande épinglée', () => {
    async function consult(request: AccountDeletionRequest) {
      await search();
      http.expectOne(LOOKUP).flush(lookupResult({ activeDeletionRequestId: request.id }));
      await settle();
      http.expectOne(`${REQUESTS}/${request.id}`).flush(request);
      await settle();
    }

    const failed = deletionRequest({
      status: 'FAILED',
      failure: { step: 'ERASURE', failedAt: '2026-10-22T02:00:00Z', attempts: 2 },
      phoneNumberMasked: '+221 77 *** ** 09',
    });

    it('prend la version rendue par la relecture de la liste', async () => {
      await load([]);
      await consult(deletionRequest({ status: 'RECEIVED', deactivatedAt: null }));
      expect(text(root.querySelector('tr.highlighted'))).toContain('Reçue');

      // Envoi resté sans réponse pour un autre compte : la liste est relue à la fermeture.
      await type('#sup-number', '77 000 00 13');
      await openDrawer();
      await fill();
      await submit();
      expectCreate().error(new ProgressEvent('error'));
      await settle();
      button('Ne pas supprimer').click();
      await settle();
      pending = listRequests();
      await answerList([failed], [failed]);

      const row = text(root.querySelector('tr.highlighted'));
      expect(row).toContain('Échec de l’effacement');
      expect(row).toContain('+221 77 ••• •• 09');
      expect(row).not.toContain('Reçue');
    });

    it('garde une consultation plus récente que la liste déjà lue', async () => {
      await load([deletionRequest()]);
      await consult(failed);

      expect(text(root.querySelector('tr.highlighted'))).toContain('Échec de l’effacement');
    });
  });

  describe('recherche', () => {
    it('refuse un numéro incomplet sans appel', async () => {
      await load();
      await search('77 000');

      expect(text(root.querySelector('#sup-number-error'))).toBe(
        'Saisissez un numéro sénégalais à 9 chiffres.',
      );
      http.expectNone(LOOKUP);
    });

    it('montre le compte trouvé, et le retire dès que le numéro change', async () => {
      await load();
      await search();
      const lookup = http.expectOne(LOOKUP);
      expect(lookup.request.body).toEqual({ phoneNumber: '+221770000012' });
      lookup.flush(lookupResult());
      await settle();

      expect(text(root.querySelector('.found'))).toContain(
        '+221 77 000 00 12 · Créé le 03/10/2026',
      );
      await type('#sup-number', '77 000 00 99');
      expect(root.querySelector('.found')).toBeNull();
    });

    it('dit qu’aucun compte ne correspond (404)', async () => {
      await load();
      await search();
      http
        .expectOne(LOOKUP)
        .flush(problem(404, 'RESOURCE_NOT_FOUND'), { status: 404, statusText: 'x' });
      await settle();

      expect(text(root.querySelector('[data-testid="sup-result"]'))).toBe(
        'Aucun compte passager pour ce numéro.',
      );
    });

    it('affiche l’erreur du serveur', async () => {
      await load();
      await search();
      http.expectOne(LOOKUP).flush(problem(500, 'INTERNAL'), { status: 500, statusText: 'x' });
      await settle();

      expect(root.querySelector('fj-error-alert')).not.toBeNull();
      expect(root.querySelector('.found')).toBeNull();
    });

    it('lit et met en évidence la demande déjà lancée, sans proposer de la relancer', async () => {
      await load();
      await search();
      http.expectOne(LOOKUP).flush(lookupResult({ activeDeletionRequestId: 'del-9' }));
      await settle();
      http
        .expectOne(`${REQUESTS}/del-9`)
        .flush(deletionRequest({ id: 'del-9', channel: 'APP', requestReference: null }));
      await settle();

      expect(hasButton('Supprimer ce compte')).toBe(false);
      expect(text(root.querySelector('.found'))).toContain('Suppression déjà lancée');
      expect(text(root.querySelector('tr.highlighted'))).toContain('Application');
    });
  });

  describe('lancement', () => {
    it('exige la date, la référence et la vérification cochée', async () => {
      await load();
      await openDrawer();
      expect(button('Supprimer définitivement').disabled).toBe(true);
      expect(root.querySelector('[data-testid="sup-incomplete"]')).not.toBeNull();

      await type('#sup-received', '2026-10-22T16:00');
      await type('#sup-reference', 'DEMO-SUP-0004');
      expect(button('Supprimer définitivement').disabled).toBe(true);
    });

    it.each([
      ['client@example.invalid', 'Lettres sans accent'],
      ['770000012', 'ne doit pas contenir le numéro'],
    ])('refuse la référence %s', async (reference, message) => {
      await load();
      await openDrawer();
      await fill(reference);

      expect(text(root.querySelector('#sup-reference-error'))).toContain(message);
      expect(button('Supprimer définitivement').disabled).toBe(true);
    });

    it('envoie la demande, ferme le volet et met la ligne en tête', async () => {
      await load();
      await openDrawer();
      await fill();
      await submit();

      const create = expectCreate();
      expect(create.request.body).toEqual({
        userId: 'u-12',
        channel: 'EMAIL',
        requestReference: 'DEMO-SUP-0004',
        receivedAt: '2026-10-22T16:00:00.000Z',
      });
      expect(create.request.headers.get('Idempotency-Key')).toBeTruthy();
      create.flush(
        deletionRequest({
          id: 'del-4',
          requestReference: 'DEMO-SUP-0004',
          requestedAt: '2026-10-23T10:24:00Z',
        }),
        { status: 201, statusText: 'Created' },
      );
      await settle();

      expect(root.querySelector('fj-drawer')).toBeNull();
      expect(text(root.querySelector('tbody tr.highlighted'))).toContain('DEMO-SUP-0004');
      expect(text(root.querySelector('[data-testid="sup-notice"]'))).toContain(
        'Répondez au demandeur par courriel sous [délai à fixer]',
      );
      expect((root.querySelector('#sup-number') as HTMLInputElement).value).toBe('');
    });

    it('donne la date de réponse quand le cœur la fournit', async () => {
      await load();
      await openDrawer();
      await fill();
      await submit();
      expectCreate().flush(deletionRequest({ responseDueAt: '2026-11-22T16:00:00Z' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();

      expect(text(root.querySelector('[data-testid="sup-notice"]'))).toContain(
        'avant le 22/11/2026',
      );
    });

    it('sans réponse, réessaie avec la même clé : aucune seconde demande', async () => {
      await load();
      await openDrawer();
      await fill();
      await submit();
      const first = expectCreate();
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'));
      await settle();
      expect(alertText()).toContain('la suppression n’est pas confirmée');

      await submit();
      await submit(); // second appui pendant l'envoi : ignoré
      const retry = expectCreate();
      expect(retry.request.headers.get('Idempotency-Key')).toBe(key);
      // Une erreur du serveur ne permet pas d'affirmer que le compte est actif.
      retry.flush(problem(500, 'INTERNAL'), { status: 500, statusText: 'x' });
      await settle();
      expect(alertText()).toContain('la suppression n’est pas confirmée');

      button('Ne pas supprimer').click();
      await settle();
      pending = listRequests();
      await answerList();
      expect(root.querySelector('.found')).toBeNull();
    });

    it('garde la clé après fermeture et réouverture du volet pour la même saisie', async () => {
      await load();
      await openDrawer();
      await fill();
      await submit();
      const first = expectCreate();
      const key = first.request.headers.get('Idempotency-Key');
      first.flush(problem(504, 'INTERNAL'), { status: 504, statusText: 'x' });
      await settle();
      button('Ne pas supprimer').click();
      await settle();
      pending = listRequests();
      await answerList();

      await openDrawer();
      await fill();
      await submit();
      const retry = expectCreate();
      expect(retry.request.headers.get('Idempotency-Key')).toBe(key);
      retry.flush(deletionRequest(), { status: 201, statusText: 'Created' });
      await settle();
    });

    it.each([
      [409, 'ACCOUNT_DELETION_RIDE_IN_PROGRESS', 'Ce passager a une course en cours.'],
      [409, 'ACCOUNT_DELETION_RIDE_UNPAID', 'Courses non payées'],
      [409, 'ACCOUNT_DELETION_IN_PROGRESS', 'Suppression déjà lancée'],
      [404, 'RESOURCE_NOT_FOUND', 'Aucun compte passager'],
      [400, 'VALIDATION_ERROR', 'Le compte reste actif.'],
      [500, 'INTERNAL', 'Le compte reste actif.'],
    ])('affiche le refus %s %s et garde le volet ouvert', async (status, code, message) => {
      await load();
      await openDrawer();
      await fill();
      await submit();
      expectCreate().flush(problem(status, code), { status, statusText: 'x' });
      await settle();

      expect(alertText()).toContain(message);
      expect(root.querySelector('fj-drawer')).not.toBeNull();
      expect(root.querySelector('tr.highlighted')).toBeNull();
    });

    it('propose de se reconnecter après un 401', async () => {
      await load();
      await openDrawer();
      await fill();
      await submit();
      expectCreate().flush(problem(401, 'UNAUTHENTICATED'), { status: 401, statusText: 'x' });
      await settle();

      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalled();
    });

    it('après un 403, ferme le volet et efface les données', async () => {
      await load();
      await openDrawer();
      await fill();
      await submit();
      expectCreate().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'x' });
      await settle();

      expect(root.querySelector('fj-drawer')).toBeNull();
      expect(root.querySelector('[data-testid="sup-refused"]')).not.toBeNull();
    });
  });

  describe('règles d’affichage et de saisie', () => {
    it('reprend le masque du serveur', () => {
      expect(maskedPhone('+221 77 *** ** 67')).toBe('+221 77 ••• •• 67');
      expect(maskedPhone(null)).toBeNull();
    });

    it('distingue l’échec de la désactivation de celui de l’effacement', () => {
      const failure = { step: 'DEACTIVATION' as const, failedAt: '', attempts: 1 };
      expect(statusBadge(deletionRequest({ status: 'FAILED', failure }))?.labelKey).toBe(
        'bo.sup.etat.echecDesactivation',
      );
    });

    it('trie par date d’enregistrement décroissante, puis par identifiant', () => {
      const ids = mergeRequests(
        [deletionRequest({ id: 'b' })],
        [deletionRequest({ id: 'a' }), deletionRequest({ id: 'b' })],
      ).map((item) => item.id);
      expect(ids).toEqual(['a', 'b']);
    });

    it('refuse une réception dans le futur', () => {
      const now = Date.parse('2026-10-23T10:00:00Z');
      expect(receivedAtError('2026-10-23T10:01', now)).toBe('bo.sup.recuFutur');
      expect(receivedAtError('2026-10-23T09:59', now)).toBeNull();
    });

    it('contrôle la référence du contrat', () => {
      expect(referenceError('SUP_1.2#/-', '+221770000012')).toBeNull();
      expect(referenceError('avec espace', '+221770000012')).toBe('bo.sup.referenceInvalide');
      expect(referenceError('T-77-000-00-12', '+221770000012')).toBe('bo.sup.referenceNumero');
    });
  });
});
