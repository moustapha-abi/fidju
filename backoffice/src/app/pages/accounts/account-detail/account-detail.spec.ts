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
import { provideI18n } from '../../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import { Accounts } from '../accounts';

const USERS_URL = '/api/v1/admin/users';

/** Chauffeur actif, avec son profil (matricule et permis fictifs). */
const DRIVER = user();

/** Gestionnaire du back-office, sans profil chauffeur ; courriel fictif. */
const MANAGER = user({
  id: '0193f0c2-0000-7000-8000-0000000000c2',
  phoneNumber: '+221770000012',
  email: 'gestionnaire.demo@example.invalid',
  firstName: 'Fatou',
  lastName: 'Démo',
  language: 'wo',
  roles: ['FLEET_MANAGER', 'ADMIN'],
  driverProfile: null,
  createdAt: '2026-11-01T10:00:00Z',
});

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Comptes : détail d’un compte', () => {
  let fixture: ComponentFixture<Accounts>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function render(items: User[] = [DRIVER, MANAGER]) {
    auth = new FakeAuthService(['ADMIN']);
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
    await settle();
    http
      .expectOne((r) => r.method === 'GET' && r.url === USERS_URL)
      .flush({ items, nextCursor: null });
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectGetUser(userId: string): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === `${USERS_URL}/${userId}`);
  }

  function opener(userId: string): HTMLButtonElement {
    const found = root.querySelector<HTMLButtonElement>(`[data-account-detail="${userId}"]`);
    if (!found) {
      throw new Error(`Pas d’accès au détail : ${userId}`);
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
    return drawer().querySelector<HTMLElement>('[data-testid="account-detail"]') as HTMLElement;
  }

  function field(testId: string): string {
    return text(drawer().querySelector(`[data-testid="${testId}"]`));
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

  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    const zone = drawer().querySelector('[data-testid="account-detail-announce"]');
    expect(zone?.getAttribute('role')).toBe('status');
    expect(zone?.getAttribute('aria-live')).toBe('polite');
    return text(zone);
  }

  async function open(userId: string) {
    const target = opener(userId);
    target.focus();
    target.click();
    await settle();
  }

  async function openWith(userId: string, served: User) {
    await open(userId);
    expectGetUser(userId).flush(served);
    await settle();
  }

  async function close() {
    button('Fermer', drawer()).click();
    await settle();
  }

  afterEach(() => http.verify());

  describe('ouverture', () => {
    it('relit le compte par son identifiant (getUser), titre et nom en tête du volet', async () => {
      await render();
      await open(DRIVER.id);

      expect(text(drawer().querySelector('.drawer-title'))).toBe('Détail du compte');
      expect(text(drawer().querySelector('.drawer-subtitle'))).toBe('Aliou Démo');
      expectGetUser(DRIVER.id).flush(DRIVER);
      await settle();
      expect(field('account-detail-state')).toBe('Actif');
    });

    it('relit le compte à chaque ouverture', async () => {
      await render();
      await openWith(DRIVER.id, DRIVER);
      await close();

      await open(DRIVER.id);
      expectGetUser(DRIVER.id).flush({ ...DRIVER, enabled: false });
      await settle();
      expect(field('account-detail-state')).toBe('Désactivé');
    });

    it('annonce le chargement, puis le détail affiché', async () => {
      await render();
      await open(DRIVER.id);

      expect(field('account-detail-loading')).toBe('Chargement du compte…');
      expect(await announced()).toBe('Chargement du compte…');

      expectGetUser(DRIVER.id).flush(DRIVER);
      await settle();
      expect(drawer().querySelector('[data-testid="account-detail-loading"]')).toBeNull();
      expect(await announced()).toBe('Détail du compte affiché.');
    });

    it('place le focus dans le volet, puis le rend au nom à la fermeture', async () => {
      await render();
      await open(MANAGER.id);

      expect(document.activeElement).toBe(detail());
      expect(detail().getAttribute('tabindex')).toBe('-1');
      expect(detail().getAttribute('aria-label')).toBe('Détail du compte');

      expectGetUser(MANAGER.id).flush(MANAGER);
      await settle();
      expect(drawer().contains(document.activeElement)).toBe(true);

      await close();
      expect(root.querySelector('dialog')).toBeNull();
      expect(document.activeElement).toBe(opener(MANAGER.id));
    });

    it('se ferme avec Échap, même pendant le chargement, et abandonne la lecture', async () => {
      await render();
      await open(DRIVER.id);
      const pending = expectGetUser(DRIVER.id);

      drawer().dispatchEvent(new Event('cancel', { cancelable: true }));
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(pending.cancelled).toBe(true);
      expect(document.activeElement).toBe(opener(DRIVER.id));
    });
  });

  describe('contenu', () => {
    it('affiche un chauffeur : identité, rôle, état, profil chauffeur et coordonnées', async () => {
      await render();
      await openWith(DRIVER.id, DRIVER);

      expect(field('account-detail-first-name')).toBe('Aliou');
      expect(field('account-detail-last-name')).toBe('Démo');
      expect(field('account-detail-roles')).toBe('Chauffeur');
      expect(field('account-detail-state')).toBe('Actif');
      expect(field('account-detail-created-at')).toBe('02/11/2026 · 08:30');
      expect(field('account-detail-employee-number')).toBe('CH-DEMO-01');
      expect(field('account-detail-license-number')).toBe('PERMIS-DEMO-01');
      expect(field('account-detail-phone')).toBe('+221 77 000 00 11');
      expect(field('account-detail-email')).toBe('Non renseigné');
      expect(field('account-detail-language')).toBe('Français');
    });

    it('affiche un compte back-office sans profil chauffeur, avec ses rôles et son courriel', async () => {
      await render();
      await openWith(MANAGER.id, MANAGER);

      expect(drawer().querySelector('[data-testid="account-detail-driver"]')).toBeNull();
      expect(
        Array.from(drawer().querySelectorAll('[data-testid="account-detail-roles"] span')).map(
          text,
        ),
      ).toEqual(['Gestionnaire de flotte', 'Administrateur']);
      expect(field('account-detail-email')).toBe('gestionnaire.demo@example.invalid');
      // Compte reçu en `wo` (valeur réservée, ADR 0057) : affiché sans erreur, en français.
      expect(field('account-detail-language')).toBe('Français');
    });

    it('montre le compte relu, pas la ligne de la liste', async () => {
      await render();
      await openWith(DRIVER.id, { ...DRIVER, firstName: 'Ousmane', enabled: false });

      expect(field('account-detail-first-name')).toBe('Ousmane');
      expect(field('account-detail-state')).toBe('Désactivé');
    });

    it('affiche sans erreur un compte reçu en `wo`, valeur réservée, comme « Français »', async () => {
      await render();
      await openWith(DRIVER.id, { ...DRIVER, language: 'wo' });
      expect(field('account-detail-language')).toBe('Français');
      expect(drawer().textContent).not.toMatch(/Wolof|wo\b|accounts\./);
    });

    it('rend une langue absente ou inconnue par un libellé fixe', async () => {
      await render();
      await openWith(DRIVER.id, { ...DRIVER, language: undefined });
      expect(field('account-detail-language')).toBe('Non renseignée');
    });

    it('n’affiche jamais l’identifiant technique du compte', async () => {
      await render();
      await openWith(DRIVER.id, DRIVER);

      expect(drawer().textContent).not.toContain(DRIVER.id);
      expect(drawer().innerHTML).not.toContain(DRIVER.id);
    });

    it('affiche un nom contenant du HTML comme du texte, sans l’interpréter', async () => {
      const served = user({ firstName: '<img src=x onerror=alert(1)>', lastName: '<b>Démo</b>' });
      await render([served]);
      await openWith(served.id, served);

      expect(field('account-detail-first-name')).toBe('<img src=x onerror=alert(1)>');
      expect(field('account-detail-last-name')).toBe('<b>Démo</b>');
      expect(text(drawer().querySelector('.drawer-subtitle'))).toBe(
        '<img src=x onerror=alert(1)> <b>Démo</b>',
      );
      expect(drawer().querySelector('img, b')).toBeNull();
    });

    it('n’offre que la modification et la désactivation comme actions sur le compte', async () => {
      await render();
      await openWith(DRIVER.id, DRIVER);

      const labels = Array.from(drawer().querySelectorAll('button')).map(text);
      expect(labels).toEqual(['Fermer', 'Modifier le compte', 'Désactiver le compte']);
    });
  });

  describe('erreurs', () => {
    function errorAlert(): HTMLElement | null {
      return drawer().querySelector<HTMLElement>('[data-fj-error-alert]');
    }

    /** Liste derrière le volet : effacée, avec le message d'un échec de première lecture. */
    function listError(): Element | null {
      return root.querySelector('[data-testid="accounts-error"]');
    }

    it('session expirée (401) à l’ouverture : liste effacée derrière le volet, « Se reconnecter »', async () => {
      await render();
      await open(DRIVER.id);
      expectGetUser(DRIVER.id).flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(root.querySelector('table')).toBeNull();
      expect(text(listError()?.querySelector('p'))).toBe(
        "Votre session n'est plus valide. Reconnectez-vous pour continuer.",
      );
      expect(hasButton('Se reconnecter', drawer())).toBe(true);

      await close();
      expect(root.querySelector('dialog')).toBeNull();
      expect(root.querySelector('table')).toBeNull();
      expect(root.textContent).not.toContain('Fatou Démo');
      expect(hasButton('Réessayer')).toBe(false);
      expect(document.activeElement).toBe(root.querySelector('[data-testid="accounts-refresh"]'));
      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalledTimes(1);
    });

    it('refus 403 à l’ouverture : liste effacée derrière le volet, ni réessai ni reconnexion', async () => {
      await render();
      await open(DRIVER.id);
      expectGetUser(DRIVER.id).flush(problem(403, 'FORBIDDEN', { detail: 'Access denied' }), {
        status: 403,
        statusText: 'Forbidden',
      });
      await settle();

      expect(root.querySelector('table')).toBeNull();
      await close();
      expect(root.querySelector('table')).toBeNull();
      expect(root.textContent).not.toContain('Fatou Démo');
      expect(text(listError()?.querySelector('p'))).toBe(
        "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
      );
      expect(hasButton('Réessayer')).toBe(false);
      expect(hasButton('Se reconnecter')).toBe(false);
      expect(root.textContent).not.toContain('Access denied');
    });

    it('après un 404, garde la liste derrière le volet', async () => {
      await render();
      await open(DRIVER.id);
      expectGetUser(DRIVER.id).flush(problem(404, 'RESOURCE_NOT_FOUND'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();
      await close();
      expect(root.querySelectorAll('tbody tr')).toHaveLength(2);
    });

    it('compte introuvable (404) : message clair, focus dessus, ni réessai ni texte du serveur', async () => {
      await render();
      await open(DRIVER.id);
      expectGetUser(DRIVER.id).flush(
        problem(404, 'RESOURCE_NOT_FOUND', { detail: 'User not found in Keycloak realm' }),
        { status: 404, statusText: 'Not Found' },
      );
      await settle();

      expect(text(errorAlert())).toBe(
        'Ce compte est introuvable. Fermez le volet, puis actualisez la liste.',
      );
      expect(document.activeElement).toBe(errorAlert());
      expect(hasButton('Réessayer', drawer())).toBe(false);
      expect(hasButton('Fermer', drawer())).toBe(true);
      expect(drawer().textContent).not.toMatch(/not found|RESOURCE_NOT_FOUND|Keycloak/);
      expect(await announced()).toBe('');
    });

    it('refus 403 : message clair, sans réessai ni reconnexion', async () => {
      await render();
      await open(DRIVER.id);
      expectGetUser(DRIVER.id).flush(problem(403, 'FORBIDDEN', { detail: 'Access denied' }), {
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

    it('coupure réseau : message clair, puis « Réessayer » relit le compte, focus dans le volet', async () => {
      await render();
      await open(DRIVER.id);
      expectGetUser(DRIVER.id).error(new ProgressEvent('error'), { status: 0, statusText: '' });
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

      expectGetUser(DRIVER.id).flush(DRIVER);
      await settle();
      expect(field('account-detail-employee-number')).toBe('CH-DEMO-01');
    });

    it('erreur du serveur (5xx) : message clair sans texte reçu, avec « Réessayer »', async () => {
      await render();
      await open(DRIVER.id);
      expectGetUser(DRIVER.id).flush(
        problem(500, 'INTERNAL_ERROR', { detail: 'NullPointerException at UserService' }),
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
      await open(DRIVER.id);
      expectGetUser(DRIVER.id).flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'userId', message: '<b>identifiant invalide</b>' }],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      expect(drawer().textContent).not.toContain('identifiant invalide');
      expect(drawer().querySelector('.alert-list')).toBeNull();
    });

    it('session expirée (401) : propose de se reconnecter', async () => {
      await render();
      await open(DRIVER.id);
      expectGetUser(DRIVER.id).flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(hasButton('Réessayer', drawer())).toBe(false);
      button('Se reconnecter', drawer()).click();
      expect(auth.login).toHaveBeenCalledTimes(1);
    });
  });
});
