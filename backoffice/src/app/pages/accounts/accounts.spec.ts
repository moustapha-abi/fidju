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

import { expectBackHome } from '../../../testing/back-home';
import { user } from '../../../testing/account-fixtures';
import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem } from '../../../testing/fleet-fixtures';
import { STAFF_ROLES, User } from '../../api/account.models';
import { routes } from '../../app.routes';
import { roleGuard } from '../../auth/auth.guards';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { ACCOUNT_PAGE_SIZE, ACCOUNT_READ_ROLES, Accounts } from './accounts';

const USERS_URL = '/api/v1/admin/users';

/** Chauffeur actif, avec son profil (matricule fictif). */
const DRIVER = user();

/** Opératrice du back-office, sans profil chauffeur ; courriel fictif. */
const OPERATOR = user({
  id: '0193f0c2-0000-7000-8000-0000000000c2',
  phoneNumber: '+221770000012',
  email: 'operatrice.demo@example.invalid',
  firstName: 'Awa',
  lastName: 'Démo',
  roles: ['OPERATOR', 'SUPPORT'],
  driverProfile: null,
  createdAt: '2026-11-01T10:00:00Z',
});

/** Chauffeur désactivé. */
const DISABLED = user({
  id: '0193f0c2-0000-7000-8000-0000000000c3',
  firstName: 'Modou',
  lastName: 'Démo',
  enabled: false,
  driverProfile: { employeeNumber: 'CH-DEMO-02', licenseNumber: 'PERMIS-DEMO-02' },
  createdAt: '2026-10-30T09:00:00Z',
});

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Comptes : liste', () => {
  let fixture: ComponentFixture<Accounts>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function render(roles: readonly BackofficeRole[] = ['ADMIN']) {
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
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectUsers(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === USERS_URL);
  }

  async function load(
    items: User[] = [DRIVER, OPERATOR, DISABLED],
    nextCursor: string | null = null,
  ) {
    await render();
    expectUsers().flush({ items, nextCursor });
    await settle();
  }

  function cell(index: number, testId: string): string {
    const row = root.querySelectorAll('tbody tr')[index];
    return text(row.querySelector(`[data-testid="${testId}"]`));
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

  async function choose(id: string, value: string) {
    const field = root.querySelector(`#${id}`) as HTMLSelectElement;
    field.value = value;
    field.dispatchEvent(new Event('change'));
    await settle();
  }

  async function submitFilters() {
    root.querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    const zone = root.querySelector('[data-testid="accounts-announce"]');
    expect(zone?.getAttribute('role')).toBe('status');
    expect(zone?.getAttribute('aria-live')).toBe('polite');
    return text(zone);
  }

  afterEach(() => http.verify());

  describe('affichage', () => {
    it('annonce le chargement, puis demande la première page avec la taille prévue, sans filtre', async () => {
      await render();

      expect(text(root.querySelector('[data-testid="accounts-loading"]'))).toBe(
        'Chargement des comptes…',
      );
      expect(await announced()).toBe('Chargement des comptes…');

      const request = expectUsers();
      expect(request.request.params.get('limit')).toBe(String(ACCOUNT_PAGE_SIZE));
      expect(request.request.params.has('cursor')).toBe(false);
      expect(request.request.params.has('role')).toBe(false);
      expect(request.request.params.has('enabled')).toBe(false);
      request.flush({ items: [DRIVER, OPERATOR, DISABLED], nextCursor: null });
      await settle();

      expect(root.querySelectorAll('tbody tr')).toHaveLength(3);
      expect(text(root.querySelector('[data-testid="accounts-summary"]'))).toBe(
        '3 comptes affichés',
      );
      expect(await announced()).toBe('3 comptes affichés');
    });

    it('montre le nom, les rôles en français, le matricule d’un chauffeur et l’état', async () => {
      await load();

      expect(text(root.querySelector('h1'))).toBe('Comptes');
      expect(Array.from(root.querySelectorAll('thead th')).map(text)).toEqual([
        'Nom',
        'Rôles',
        'Matricule',
        'État',
      ]);

      expect(cell(0, 'account-name')).toBe('Aliou Démo');
      expect(cell(0, 'account-roles')).toBe('Chauffeur');
      expect(cell(0, 'account-employee-number')).toBe('CH-DEMO-01');
      expect(cell(0, 'account-state')).toBe('Actif');

      expect(cell(1, 'account-name')).toBe('Awa Démo');
      const roles = root.querySelectorAll('tbody tr')[1].querySelectorAll('.role-list li');
      expect(Array.from(roles).map(text)).toEqual(["Opérateur d'exploitation", 'Support client']);
      expect(cell(1, 'account-employee-number')).toBe('—');

      expect(cell(2, 'account-state')).toBe('Désactivé');
    });

    it('n’affiche ni identifiant technique, ni numéro, ni courriel, ni permis dans la liste', async () => {
      await load();

      const table = root.querySelector('table');
      const content = table?.textContent ?? '';
      expect(content).not.toContain('0193f0c2');
      expect(content).not.toMatch(/\+221|77 000/);
      expect(content).not.toContain('example.invalid');
      expect(content).not.toContain('PERMIS-DEMO');
      expect(table?.innerHTML ?? '').not.toContain('example.invalid');
    });

    it('nomme chaque rôle du contrat, et un rôle inconnu par un libellé fixe', async () => {
      await load([
        user({ roles: [...STAFF_ROLES] }),
        user({ id: 'u-x', roles: ['ROOT' as never], driverProfile: null }),
        user({ id: 'u-y', roles: [], driverProfile: null }),
      ]);

      const roles = root.querySelectorAll('tbody tr')[0].querySelectorAll('.role-list li');
      expect(Array.from(roles).map(text)).toEqual([
        'Chauffeur',
        "Opérateur d'exploitation",
        'Gestionnaire de flotte',
        'Support client',
        'Administrateur',
      ]);
      expect(cell(1, 'account-roles')).toBe('Rôle inconnu');
      expect(cell(2, 'account-roles')).toBe('Aucun rôle');
      expect(root.textContent).not.toContain('ROOT');
    });

    it('affiche un nom contenant du HTML comme du texte, sans l’interpréter', async () => {
      await load([user({ firstName: '<img src=x onerror=alert(1)>', lastName: '<b>Démo</b>' })]);

      const name = root.querySelector('[data-testid="account-name"]');
      expect(text(name)).toBe('<img src=x onerror=alert(1)> <b>Démo</b>');
      expect(name?.querySelector('img, b')).toBeNull();
      expect(root.querySelector('tbody img')).toBeNull();
    });

    it('ouvre chaque compte par son nom, bouton nommé pour le lecteur d’écran', async () => {
      await load();

      const opener = root.querySelector<HTMLButtonElement>(`[data-account-detail="${DRIVER.id}"]`);
      expect(opener?.tagName).toBe('BUTTON');
      expect(opener?.classList).toContain('btn');
      expect(opener?.getAttribute('aria-label')).toBe('Voir le détail du compte de Aliou Démo');
      expect(opener?.closest('th')?.getAttribute('scope')).toBe('row');
    });

    it('fait défiler le tableau dans sa propre zone, nommée et atteignable au clavier', async () => {
      await load();

      const region = root.querySelector('.table-scroll');
      expect(region?.getAttribute('role')).toBe('region');
      expect(region?.getAttribute('tabindex')).toBe('0');
      expect(region?.getAttribute('aria-label')).toBe('Liste des comptes');
    });

    it('n’affiche aucun bouton de modification ; la création seule est proposée', async () => {
      await load();

      const labels = Array.from(root.querySelectorAll('button')).map(text);
      expect(labels.some((label) => /Modifier|Désactiver|Réactiver/.test(label))).toBe(false);
      expect(labels.filter((label) => /Créer/.test(label))).toEqual(['Créer un compte']);
    });

    it('dit qu’aucun compte n’est enregistré', async () => {
      await load([]);

      expect(text(root.querySelector('[data-testid="accounts-empty"]'))).toBe(
        'Aucun compte chauffeur ou back-office enregistré pour le moment.',
      );
      expect(root.querySelector('table')).toBeNull();
      expect(await announced()).toBe('Aucun compte affiché');
    });
  });

  describe('filtres', () => {
    it('envoie le rôle et l’état choisis à l’API', async () => {
      await load();

      await choose('account-role', 'DRIVER');
      await choose('account-state', 'false');
      await submitFilters();

      const request = expectUsers();
      expect(request.request.params.get('role')).toBe('DRIVER');
      expect(request.request.params.get('enabled')).toBe('false');
      expect(request.request.params.get('limit')).toBe(String(ACCOUNT_PAGE_SIZE));
      request.flush({ items: [DISABLED], nextCursor: null });
      await settle();

      expect(root.querySelectorAll('tbody tr')).toHaveLength(1);
    });

    it('envoie « actifs » comme enabled=true, et « tous les états » sans paramètre', async () => {
      await load();

      await choose('account-state', 'true');
      await submitFilters();
      let request = expectUsers();
      expect(request.request.params.get('enabled')).toBe('true');
      expect(request.request.params.has('role')).toBe(false);
      request.flush({ items: [DRIVER], nextCursor: null });
      await settle();

      await choose('account-state', '');
      await submitFilters();
      request = expectUsers();
      expect(request.request.params.has('enabled')).toBe(false);
      request.flush({ items: [DRIVER], nextCursor: null });
      await settle();
    });

    it('propose chaque rôle attribuable du contrat, en français', async () => {
      await load();

      const options = Array.from(
        root.querySelectorAll<HTMLOptionElement>('#account-role option'),
      ).map((option) => [option.value, text(option)]);
      expect(options).toEqual([
        ['', 'Tous les rôles'],
        ['DRIVER', 'Chauffeur'],
        ['OPERATOR', "Opérateur d'exploitation"],
        ['FLEET_MANAGER', 'Gestionnaire de flotte'],
        ['SUPPORT', 'Support client'],
        ['ADMIN', 'Administrateur'],
      ]);
      const states = Array.from(
        root.querySelectorAll<HTMLOptionElement>('#account-state option'),
      ).map((option) => [option.value, text(option)]);
      expect(states).toEqual([
        ['', 'Tous les états'],
        ['true', 'Actifs'],
        ['false', 'Désactivés'],
      ]);
      expect(root.querySelector('label[for="account-role"]')).not.toBeNull();
      expect(root.querySelector('label[for="account-state"]')).not.toBeNull();
    });

    it('dit qu’aucun compte ne correspond, puis efface les filtres', async () => {
      await load();

      await choose('account-role', 'ADMIN');
      await submitFilters();
      expectUsers().flush({ items: [], nextCursor: null });
      await settle();
      expect(text(root.querySelector('[data-testid="accounts-empty"]'))).toBe(
        'Aucun compte ne correspond à ces filtres.',
      );

      button('Effacer les filtres').click();
      await settle();
      const request = expectUsers();
      expect(request.request.params.has('role')).toBe(false);
      expect((root.querySelector('#account-role') as HTMLSelectElement).value).toBe('');
      request.flush({ items: [DRIVER], nextCursor: null });
      await settle();
    });
  });

  describe('pagination', () => {
    it('lit la page suivante avec le curseur et les mêmes filtres, ajoutée sous la liste', async () => {
      await render();
      expectUsers().flush({ items: [DRIVER], nextCursor: null });
      await settle();

      await choose('account-role', 'DRIVER');
      await submitFilters();
      expectUsers().flush({ items: [DRIVER], nextCursor: 'curseur-2' });
      await settle();

      button('Afficher plus').click();
      await settle();
      expect(button('Chargement…').disabled).toBe(true);

      const request = expectUsers();
      expect(request.request.params.get('cursor')).toBe('curseur-2');
      expect(request.request.params.get('role')).toBe('DRIVER');
      expect(request.request.params.get('limit')).toBe(String(ACCOUNT_PAGE_SIZE));
      request.flush({ items: [DISABLED], nextCursor: null });
      await settle();

      expect(root.querySelectorAll('tbody tr')).toHaveLength(2);
      expect(hasButton('Afficher plus')).toBe(false);
      expect(text(root.querySelector('[data-testid="accounts-summary"]'))).toBe(
        '2 comptes affichés',
      );
    });

    it('garde la liste après l’échec de la page suivante, puis réessaie cette page', async () => {
      await load([DRIVER], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      expectUsers().flush(
        problem(500, 'INTERNAL_ERROR', { detail: 'Keycloak admin client timeout' }),
        { status: 500, statusText: 'Server Error' },
      );
      await settle();

      expect(root.querySelectorAll('tbody tr')).toHaveLength(1);
      expect(root.textContent).not.toContain('Keycloak admin');
      button('Réessayer').click();
      await settle();
      expect(expectUsers().request.params.get('cursor')).toBe('curseur-2');
    });

    it('session expirée (401) sur « Afficher plus » : liste effacée, « Se reconnecter »', async () => {
      await load([DRIVER, OPERATOR], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      expectUsers().flush(problem(401, 'UNAUTHENTICATED', { detail: 'Jwt expired' }), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(root.querySelector('table')).toBeNull();
      expect(root.textContent).not.toContain('Aliou Démo');
      expect(root.textContent).not.toContain('CH-DEMO-01');
      const error = root.querySelector('[data-testid="accounts-error"]');
      expect(error?.getAttribute('role')).toBe('alert');
      expect(text(error?.querySelector('p'))).toBe(
        "Votre session n'est plus valide. Reconnectez-vous pour continuer.",
      );
      expect(hasButton('Réessayer')).toBe(false);
      expect(hasButton('Afficher plus')).toBe(false);
      expect(root.textContent).not.toContain('Jwt');
      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalledTimes(1);
    });

    it('refus 403 sur « Afficher plus » : liste effacée, ni réessai ni reconnexion', async () => {
      await load([DRIVER, OPERATOR], 'curseur-2');

      button('Afficher plus').click();
      await settle();
      expectUsers().flush(problem(403, 'FORBIDDEN', { detail: 'Missing role ADMIN' }), {
        status: 403,
        statusText: 'Forbidden',
      });
      await settle();

      expect(root.querySelector('table')).toBeNull();
      expect(root.textContent).not.toContain('Aliou Démo');
      expect(text(root.querySelector('[data-testid="accounts-error"] p'))).toBe(
        "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
      );
      expect(hasButton('Réessayer')).toBe(false);
      expect(hasButton('Se reconnecter')).toBe(false);
      expectBackHome(root);
      expect(hasButton('Afficher plus')).toBe(false);
      expect(root.textContent).not.toContain('Missing role');
    });

    it('relit la première page avec « Actualiser »', async () => {
      await load();

      button('Actualiser').click();
      await settle();
      const request = expectUsers();
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({ items: [DRIVER], nextCursor: null });
      await settle();
      expect(root.querySelectorAll('tbody tr')).toHaveLength(1);
    });
  });

  describe('erreurs', () => {
    async function failWith(status: number, body: object, statusText = '') {
      await render();
      expectUsers().flush(body, { status, statusText });
      await settle();
    }

    function errorBlock(): Element | null {
      return root.querySelector('[data-testid="accounts-error"]');
    }

    it('session expirée (401) : propose de se reconnecter, sans réessai', async () => {
      await failWith(401, problem(401, 'UNAUTHENTICATED', { detail: 'Jwt expired at 10:00' }));

      expect(errorBlock()?.getAttribute('role')).toBe('alert');
      expect(text(errorBlock()?.querySelector('p'))).toBe(
        "Votre session n'est plus valide. Reconnectez-vous pour continuer.",
      );
      expect(hasButton('Réessayer')).toBe(false);
      expect(root.textContent).not.toContain('Jwt');
      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalledTimes(1);
    });

    it('refus 403 : message clair, ni réessai ni reconnexion', async () => {
      await failWith(403, problem(403, 'FORBIDDEN', { detail: 'Missing role ADMIN' }));

      expect(text(errorBlock()?.querySelector('p'))).toBe(
        "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
      );
      expect(hasButton('Réessayer')).toBe(false);
      expect(hasButton('Se reconnecter')).toBe(false);
      expect(root.textContent).not.toContain('Missing role');
    });

    it('coupure réseau : message clair, puis « Réessayer » relit la liste', async () => {
      await render();
      expectUsers().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      expect(text(errorBlock()?.querySelector('p'))).toBe(
        'Le serveur ne répond pas. Vérifiez la connexion, puis réessayez.',
      );
      button('Réessayer').click();
      await settle();
      expectUsers().flush({ items: [DRIVER], nextCursor: null });
      await settle();
      expect(root.querySelectorAll('tbody tr')).toHaveLength(1);
    });

    it('erreur du serveur (5xx) : message clair sans texte reçu, avec « Réessayer »', async () => {
      await failWith(
        503,
        problem(503, 'INTERNAL_ERROR', { detail: '<script>NullPointerException</script>' }),
        'Service Unavailable',
      );

      expect(text(errorBlock()?.querySelector('p'))).toBe(
        "Le serveur a rencontré une erreur. Réessayez ; si le problème continue, prévenez l'administrateur.",
      );
      expect(hasButton('Réessayer')).toBe(true);
      expect(root.textContent).not.toMatch(/NullPointer|INTERNAL_ERROR/);
      expect(root.querySelector('script')).toBeNull();
    });
  });
});

describe('Comptes : rôles', () => {
  function guard(roles: readonly BackofficeRole[]): boolean | UrlTree {
    const fake = new FakeAuthService(roles);
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideFakeAuth(fake)] });
    const route = (routes[0].children ?? []).find((child) => child.path === 'comptes');
    const snapshot = { data: route?.data ?? {} } as unknown as ActivatedRouteSnapshot;
    return TestBed.runInInjectionContext(
      () => roleGuard(snapshot, {} as RouterStateSnapshot) as boolean | UrlTree,
    );
  }

  it('reprend le rôle de listUsers et getUser dans le contrat : ADMIN seul', () => {
    expect(ACCOUNT_READ_ROLES).toEqual(['ADMIN']);
    const item = NAVIGATION.find((entry) => entry.path === 'comptes');
    expect(item?.labelKey).toBe('nav.accounts');
    expect(item?.roles).toEqual(ACCOUNT_READ_ROLES);
  });

  it('place « Comptes » en fin de menu, après « Support »', () => {
    const paths = NAVIGATION.map((entry) => entry.path);
    expect(paths.slice(-2)).toEqual(['support', 'comptes']);
  });

  it('sert l’écran de l’annuaire, plus la page « À venir »', async () => {
    const route = (routes[0].children ?? []).find((child) => child.path === 'comptes');
    const component = await (route?.loadComponent as () => Promise<unknown>)();
    expect(component).toBe(Accounts);
  });

  it('ouvre l’écran à l’administrateur', () => {
    expect(guard(['ADMIN'])).toBe(true);
  });

  it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'])(
    'conduit le rôle %s à « Accès refusé »',
    (role) => {
      const result = guard([role]);
      expect(result instanceof UrlTree).toBe(true);
      expect(String(result)).toBe('/acces-refuse');
    },
  );

  it('conduit à « Accès refusé » un compte qui a tous les rôles sauf ADMIN', () => {
    const result = guard(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT']);
    expect(result instanceof UrlTree).toBe(true);
  });
});
