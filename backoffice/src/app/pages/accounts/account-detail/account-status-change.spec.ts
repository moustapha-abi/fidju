import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { user } from '../../../../testing/account-fixtures';
import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { problem } from '../../../../testing/fleet-fixtures';
import { User } from '../../../api/account.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { Accounts } from '../accounts';

const USERS_URL = '/api/v1/admin/users';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Chauffeur actif, avec son profil (matricule et permis fictifs). */
const DRIVER = user();

/** Opératrice désactivée, sans profil chauffeur. */
const OPERATOR = user({
  id: '0193f0c2-0000-7000-8000-0000000000c3',
  phoneNumber: '+221770000013',
  firstName: 'Awa',
  lastName: 'Démo',
  roles: ['OPERATOR'],
  enabled: false,
  driverProfile: null,
  createdAt: '2026-11-01T09:00:00Z',
});

/** Administrateur actif : aucune règle du client n'empêche sa désactivation. */
const ADMIN = user({
  id: '0193f0c2-0000-7000-8000-0000000000c4',
  phoneNumber: '+221770000014',
  firstName: 'Mariama',
  lastName: 'Démo',
  roles: ['ADMIN'],
  driverProfile: null,
  createdAt: '2026-10-30T09:00:00Z',
});

/** Texte affiché, espaces insécables de la typographie française ramenées à des espaces. */
function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Comptes : désactivation et réactivation', () => {
  let fixture: ComponentFixture<Accounts>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function render(
    items: User[] = [DRIVER, OPERATOR, ADMIN],
    roles: readonly BackofficeRole[] = ['ADMIN'],
  ) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [Accounts],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Accounts);
    root = fixture.nativeElement as HTMLElement;
    document.body.appendChild(root);
    await settle();
    expectList().flush({ items, nextCursor: null });
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    await fixture.whenStable();
  }

  function expectList(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === USERS_URL);
  }

  function expectAction(userId: string, action: 'deactivate' | 'activate'): TestRequest {
    return http.expectOne(
      (r) => r.method === 'POST' && r.url === `${USERS_URL}/${userId}/${action}`,
    );
  }

  function drawer(): HTMLDialogElement {
    const dialog = root.querySelector('dialog');
    if (!dialog) {
      throw new Error('Volet fermé');
    }
    return dialog;
  }

  function byTestId(testId: string, scope: ParentNode = root): HTMLElement | null {
    return scope.querySelector<HTMLElement>(`[data-testid="${testId}"]`);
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

  function rowState(userId: string): string {
    const row = root.querySelector(`[data-account-detail="${userId}"]`)?.closest('tr');
    return text(row?.querySelector('[data-testid="account-state"]'));
  }

  function drawerStatus(): string {
    return text(drawer().querySelector('[data-fj-drawer-status]'));
  }

  function errorAlert(): HTMLElement | null {
    return drawer().querySelector<HTMLElement>('[data-fj-error-alert]');
  }

  async function openDetail(served: User) {
    const opener = root.querySelector<HTMLButtonElement>(`[data-account-detail="${served.id}"]`);
    opener?.focus();
    opener?.click();
    await settle();
    http
      .expectOne((r) => r.method === 'GET' && r.url === `${USERS_URL}/${served.id}`)
      .flush(served);
    await settle();
  }

  async function click(target: HTMLButtonElement) {
    target.focus();
    target.click();
    await settle();
  }

  async function confirm(label: string): Promise<void> {
    await click(button(label, byTestId('account-status-confirm', drawer()) as HTMLElement));
  }

  async function fail(request: TestRequest, status: number, code: string, detail?: string) {
    request.flush(problem(status, code, detail ? { detail } : {}), {
      status,
      statusText: 'Erreur',
    });
    await settle();
  }

  afterEach(() => {
    http.verify();
    root.remove();
  });

  describe('compte actif', () => {
    it('propose « Désactiver le compte », puis une confirmation qui dit l’effet', async () => {
      await render();
      await openDetail(DRIVER);

      expect(text(byTestId('account-status-current', drawer()))).toBe(
        'Ce compte peut se connecter.',
      );
      await click(button('Désactiver le compte', drawer()));

      const confirmation = byTestId('account-status-confirm', drawer()) as HTMLElement;
      expect(document.activeElement).toBe(confirmation);
      expect(confirmation.getAttribute('role')).toBe('group');
      expect(text(confirmation.querySelector('h4'))).toBe('Désactiver le compte « Aliou Démo » ?');
      expect(confirmation.getAttribute('aria-labelledby')).toBe(
        confirmation.querySelector('h4')?.id,
      );
      expect(confirmation.getAttribute('aria-describedby')).toBe('account-status-effect');
      expect(text(byTestId('account-status-effect', drawer()))).toBe(
        "La désactivation ferme aussitôt toutes les sessions ouvertes de ce compte, et toute nouvelle connexion est refusée jusqu'à sa réactivation.",
      );
      expect(text(byTestId('account-status-driver-note', drawer()))).toBe(
        'La connexion à la tablette est refusée elle aussi. Un chauffeur en course ne peut pas être désactivé : attendez la fin de sa course.',
      );
      expect(hasButton('Ne pas désactiver', confirmation)).toBe(true);
      expect(hasButton('Désactiver le compte', confirmation)).toBe(true);
    });

    it('« Ne pas désactiver » referme la confirmation sans requête, focus sur le bouton', async () => {
      await render();
      await openDetail(DRIVER);
      await click(button('Désactiver le compte', drawer()));

      await confirm('Ne pas désactiver');

      expect(byTestId('account-status-confirm', drawer())).toBeNull();
      expect(document.activeElement).toBe(byTestId('account-status-open', drawer()));
      expect(text(byTestId('account-detail-state', drawer()))).toBe('Actif');
    });

    it('désactive : POST avec une Idempotency-Key, état mis à jour dans le détail et la liste', async () => {
      await render();
      await openDetail(DRIVER);
      await click(button('Désactiver le compte', drawer()));
      await confirm('Désactiver le compte');

      const request = expectAction(DRIVER.id, 'deactivate');
      expect(request.request.body).toBeNull();
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);

      // Pendant l'envoi : bouton occupé qui garde le focus, volet impossible à fermer.
      const submit = byTestId('account-status-submit', drawer()) as HTMLButtonElement;
      expect(text(submit)).toBe('Enregistrement en cours…');
      expect(submit.getAttribute('aria-disabled')).toBe('true');
      expect(document.activeElement).toBe(submit);
      expect(button('Fermer', drawer()).disabled).toBe(true);
      expect(button('Ne pas désactiver', drawer()).disabled).toBe(true);
      drawer().dispatchEvent(new Event('cancel', { cancelable: true }));
      await settle();
      expect(root.querySelector('dialog')).not.toBeNull();

      request.flush({ ...DRIVER, enabled: false });
      await settle();

      expect(byTestId('account-status-confirm', drawer())).toBeNull();
      expect(text(byTestId('account-detail-state', drawer()))).toBe('Désactivé');
      // Pas de doublon : la ligne d'état revient seulement quand le message disparaît.
      expect(byTestId('account-status-current', drawer())).toBeNull();
      const notice = byTestId('account-status-notice', drawer());
      expect(text(notice)).toBe(
        'Compte désactivé : ses sessions sont fermées et toute nouvelle connexion est refusée.',
      );
      // Une seule annonce : celle du volet, le message affiché n'est pas une zone live.
      expect(notice?.closest('[aria-live]')).toBeNull();
      expect(notice?.getAttribute('role')).toBeNull();
      expect(drawerStatus()).toBe(text(notice));
      expect(document.activeElement).toBe(button('Réactiver le compte', drawer()));
      expect(button('Fermer', drawer()).disabled).toBe(false);
      expect(rowState(DRIVER.id)).toBe('Désactivé');

      // Liste sans filtre : la ligne est déjà à jour, aucune relecture à la fermeture.
      await click(button('Fermer', drawer()));
      expect(root.querySelector('dialog')).toBeNull();
      expect(rowState(DRIVER.id)).toBe('Désactivé');
    });

    it('n’ajoute aucune règle : un compte administrateur se désactive comme les autres', async () => {
      await render();
      await openDetail(ADMIN);
      await click(button('Désactiver le compte', drawer()));

      expect(byTestId('account-status-driver-note', drawer())).toBeNull();
      await confirm('Désactiver le compte');
      expectAction(ADMIN.id, 'deactivate').flush({ ...ADMIN, enabled: false });
      await settle();
      expect(text(byTestId('account-detail-state', drawer()))).toBe('Désactivé');
    });
  });

  describe('compte désactivé', () => {
    it('réactive : confirmation, POST activate, état mis à jour dans le détail et la liste', async () => {
      await render();
      await openDetail(OPERATOR);

      expect(hasButton('Désactiver le compte', drawer())).toBe(false);
      await click(button('Réactiver le compte', drawer()));
      const confirmation = byTestId('account-status-confirm', drawer()) as HTMLElement;
      expect(document.activeElement).toBe(confirmation);
      expect(text(confirmation.querySelector('h4'))).toBe('Réactiver le compte « Awa Démo » ?');
      expect(text(byTestId('account-status-effect', drawer()))).toBe(
        'Le compte pourra de nouveau se connecter avec ses identifiants habituels. Ses rôles ne changent pas.',
      );
      expect(hasButton('Ne pas réactiver', confirmation)).toBe(true);

      await confirm('Réactiver le compte');
      const request = expectAction(OPERATOR.id, 'activate');
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      request.flush({ ...OPERATOR, enabled: true });
      await settle();

      expect(text(byTestId('account-detail-state', drawer()))).toBe('Actif');
      expect(text(byTestId('account-status-notice', drawer()))).toBe(
        'Compte réactivé : il peut de nouveau se connecter.',
      );
      expect(drawerStatus()).toBe('Compte réactivé : il peut de nouveau se connecter.');
      expect(document.activeElement).toBe(button('Désactiver le compte', drawer()));
      expect(rowState(OPERATOR.id)).toBe('Actif');
    });
  });

  describe('refus et échecs', () => {
    it('409 RIDE_IN_PROGRESS : message en clair, focus dessus, nouvel essai avec une clé neuve', async () => {
      await render();
      await openDetail(DRIVER);
      await click(button('Désactiver le compte', drawer()));
      await confirm('Désactiver le compte');

      const first = expectAction(DRIVER.id, 'deactivate');
      const firstKey = first.request.headers.get('Idempotency-Key');
      await fail(first, 409, 'RIDE_IN_PROGRESS', 'Driver has an active ride');

      expect(text(errorAlert())).toBe(
        'Ce chauffeur est en course : son compte ne peut pas être désactivé pendant la course. Réessayez après la fin de la course.',
      );
      expect(document.activeElement).toBe(errorAlert());
      expect(drawerStatus()).toBe('');
      expect(drawer().textContent).not.toMatch(/active ride|RIDE_IN_PROGRESS/);
      // Le refus dit déjà ce que rappelait la note chauffeur : elle est masquée.
      expect(byTestId('account-status-driver-note', drawer())).toBeNull();
      expect(text(byTestId('account-detail-state', drawer()))).toBe('Actif');
      expect(rowState(DRIVER.id)).toBe('Actif');

      // Le 409 est mémorisé avec sa clé par le serveur : le nouvel essai en prend une neuve.
      await confirm('Désactiver le compte');
      const second = expectAction(DRIVER.id, 'deactivate');
      const secondKey = second.request.headers.get('Idempotency-Key');
      expect(secondKey).toMatch(UUID);
      expect(secondKey).not.toBe(firstKey);
      expect(errorAlert()).toBeNull();
      second.flush({ ...DRIVER, enabled: false });
      await settle();
      expect(text(byTestId('account-detail-state', drawer()))).toBe('Désactivé');
    });

    it('après une désactivation refusée puis rouverte, la tentative suivante a une clé neuve', async () => {
      await render();
      await openDetail(DRIVER);
      await click(button('Désactiver le compte', drawer()));
      await confirm('Désactiver le compte');
      const first = expectAction(DRIVER.id, 'deactivate');
      const firstKey = first.request.headers.get('Idempotency-Key');
      await fail(first, 409, 'RIDE_IN_PROGRESS');

      await confirm('Ne pas désactiver');
      await click(button('Désactiver le compte', drawer()));
      await confirm('Désactiver le compte');
      const second = expectAction(DRIVER.id, 'deactivate');
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
      second.flush({ ...DRIVER, enabled: false });
      await settle();
    });

    it('erreur du serveur (5xx) : issue incertaine, renvoi avec la même clé, liste relue à la fermeture', async () => {
      await render();
      await openDetail(DRIVER);
      await click(button('Désactiver le compte', drawer()));
      await confirm('Désactiver le compte');

      const first = expectAction(DRIVER.id, 'deactivate');
      const firstKey = first.request.headers.get('Idempotency-Key');
      await fail(first, 500, 'INTERNAL_ERROR', 'Keycloak timeout');

      expect(text(errorAlert())).toBe(
        "La désactivation n'est peut-être pas enregistrée. Réessayez ; un nouvel essai ne désactive pas le compte deux fois.",
      );
      expect(document.activeElement).toBe(errorAlert());
      expect(drawer().textContent).not.toContain('Keycloak');

      // Le serveur n'a rien mémorisé : le renvoi garde la clé (contrat, « Idempotence »).
      await confirm('Désactiver le compte');
      const second = expectAction(DRIVER.id, 'deactivate');
      expect(second.request.headers.get('Idempotency-Key')).toBe(firstKey);
      await fail(second, 503, 'SERVICE_UNAVAILABLE');

      await click(button('Fermer', drawer()));
      expectList().flush({ items: [{ ...DRIVER, enabled: false }, OPERATOR], nextCursor: null });
      await settle();
      expect(rowState(DRIVER.id)).toBe('Désactivé');
    });

    it('coupure réseau : message propre à l’action, état inchangé, renvoi avec la même clé', async () => {
      await render();
      await openDetail(OPERATOR);
      await click(button('Réactiver le compte', drawer()));
      await confirm('Réactiver le compte');

      const first = expectAction(OPERATOR.id, 'activate');
      const firstKey = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      expect(text(errorAlert())).toBe(
        "La réactivation n'est peut-être pas enregistrée : vérifiez la connexion, puis réessayez. Un nouvel essai ne réactive pas le compte deux fois.",
      );
      expect(text(byTestId('account-detail-state', drawer()))).toBe('Désactivé');
      expect(hasButton('Réactiver le compte', drawer())).toBe(true);

      // Le serveur a pu traiter la demande : le renvoi garde la clé (contrat, « Idempotence »).
      await confirm('Réactiver le compte');
      const second = expectAction(OPERATOR.id, 'activate');
      expect(second.request.headers.get('Idempotency-Key')).toBe(firstKey);
      second.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      await click(button('Fermer', drawer()));
      expectList().flush({ items: [DRIVER, OPERATOR], nextCursor: null });
      await settle();
    });

    for (const [status, code, message] of [
      [
        429,
        'RATE_LIMITED',
        'Trop de demandes en peu de temps. Patientez un instant, puis réessayez.',
      ],
      [
        409,
        'IDEMPOTENCY_REQUEST_IN_PROGRESS',
        'La demande précédente est encore en cours de traitement. Réessayez dans un instant.',
      ],
    ] as const) {
      it(`${status} ${code} : rien de mémorisé, renvoi avec la même clé`, async () => {
        await render();
        await openDetail(DRIVER);
        await click(button('Désactiver le compte', drawer()));
        await confirm('Désactiver le compte');

        const first = expectAction(DRIVER.id, 'deactivate');
        const firstKey = first.request.headers.get('Idempotency-Key');
        await fail(first, status, code);
        expect(text(errorAlert())).toBe(message);
        expect(document.activeElement).toBe(errorAlert());

        await confirm('Désactiver le compte');
        const second = expectAction(DRIVER.id, 'deactivate');
        expect(second.request.headers.get('Idempotency-Key')).toBe(firstKey);
        second.flush({ ...DRIVER, enabled: false });
        await settle();
        expect(text(byTestId('account-detail-state', drawer()))).toBe('Désactivé');
      });
    }

    it('compte introuvable (404) : message, plus d’envoi possible, liste relue à la fermeture', async () => {
      await render();
      await openDetail(DRIVER);
      await click(button('Désactiver le compte', drawer()));
      await confirm('Désactiver le compte');
      await fail(expectAction(DRIVER.id, 'deactivate'), 404, 'RESOURCE_NOT_FOUND');

      expect(text(errorAlert())).toBe(
        'Ce compte est introuvable. Fermez le volet : la liste des comptes sera relue.',
      );
      const confirmation = byTestId('account-status-confirm', drawer()) as HTMLElement;
      expect(hasButton('Désactiver le compte', confirmation)).toBe(false);
      expect(byTestId('account-status-effect', drawer())).toBeNull();
      expect(hasButton('Retour au détail', confirmation)).toBe(true);

      await click(button('Fermer', drawer()));
      expectList().flush({ items: [OPERATOR], nextCursor: null });
      await settle();
    });

    it('droit refusé (403 FORBIDDEN) : message de l’action, liste effacée derrière le volet', async () => {
      await render();
      await openDetail(DRIVER);
      await click(button('Désactiver le compte', drawer()));
      await confirm('Désactiver le compte');
      await fail(expectAction(DRIVER.id, 'deactivate'), 403, 'FORBIDDEN', 'Access denied');

      expect(text(errorAlert())).toBe(
        "Votre compte n'a pas le droit de désactiver ou de réactiver un compte : seul l'administrateur le peut.",
      );
      expect(root.querySelector('table')).toBeNull();
      const confirmation = byTestId('account-status-confirm', drawer()) as HTMLElement;
      expect(hasButton('Désactiver le compte', confirmation)).toBe(false);
      expect(drawer().textContent).not.toContain('Access denied');
    });

    it('compte connecté désactivé (403 ACCOUNT_DISABLED) : message du compte désactivé', async () => {
      await render();
      await openDetail(DRIVER);
      await click(button('Désactiver le compte', drawer()));
      await confirm('Désactiver le compte');
      await fail(expectAction(DRIVER.id, 'deactivate'), 403, 'ACCOUNT_DISABLED');

      expect(text(errorAlert())).toBe(
        'Votre compte est désactivé. Prévenez un administrateur de FIDJU.',
      );
      expect(root.querySelector('table')).toBeNull();
    });

    it('session expirée (401) : propose de se reconnecter', async () => {
      await render();
      await openDetail(DRIVER);
      await click(button('Désactiver le compte', drawer()));
      await confirm('Désactiver le compte');
      await fail(expectAction(DRIVER.id, 'deactivate'), 401, 'UNAUTHENTICATED');

      expect(text(errorAlert())).toBe(
        "Votre session n'est plus valide. Reconnectez-vous pour continuer.",
      );
      button('Se reconnecter', drawer()).click();
      expect(auth.login).toHaveBeenCalledTimes(1);
    });
  });

  describe('liste filtrée et rôles', () => {
    it('avec un filtre d’état, relit la liste à la fermeture du volet', async () => {
      await render();
      const form = root.querySelector('form') as HTMLFormElement;
      const state = form.querySelector<HTMLSelectElement>('#account-state') as HTMLSelectElement;
      state.value = 'true';
      state.dispatchEvent(new Event('change'));
      form.dispatchEvent(new Event('submit'));
      await settle();
      expectList().flush({ items: [DRIVER, ADMIN], nextCursor: null });
      await settle();

      await openDetail(DRIVER);
      await click(button('Désactiver le compte', drawer()));
      await confirm('Désactiver le compte');
      expectAction(DRIVER.id, 'deactivate').flush({ ...DRIVER, enabled: false });
      await settle();

      await click(button('Fermer', drawer()));
      const reload = expectList();
      expect(reload.request.params.get('enabled')).toBe('true');
      reload.flush({ items: [ADMIN], nextCursor: null });
      await settle();
      expect(root.querySelector(`[data-account-detail="${DRIVER.id}"]`)).toBeNull();
    });

    it('n’affiche pas l’action à un compte sans le rôle administrateur', async () => {
      await render([DRIVER, OPERATOR], ['SUPPORT']);
      await openDetail(DRIVER);

      expect(byTestId('account-detail-access', drawer())).toBeNull();
      expect(hasButton('Désactiver le compte', drawer())).toBe(false);
      expect(hasButton('Réactiver le compte', drawer())).toBe(false);
    });
  });
});
