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
import { problem } from '../../../testing/fleet-fixtures';
import { DispatchSettings } from '../../api/dispatch-api.service';
import { roleGuard } from '../../auth/auth.guards';
import { BACKOFFICE_ROLES, BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import { routes } from '../../app.routes';
import { DispatchSettingsPage } from './dispatch-settings';
import { dispatchSettingValidator, parseDispatchSetting } from './dispatch-settings-format';
import { expectBackHome } from '../../../testing/back-home';

const URL = '/api/v1/admin/dispatch/settings';

/** Valeurs d'exemple des tests : aucune n'est une valeur recommandée. */
const SAMPLE: DispatchSettings = {
  searchRadiusMeters: 1234,
  offerTimeoutSeconds: 56,
  maxAttempts: 7,
};

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Réglages d’attribution', () => {
  let fixture: ComponentFixture<DispatchSettingsPage>;
  let http: HttpTestingController;
  let root: HTMLElement;

  async function render(roles: readonly BackofficeRole[]) {
    TestBed.configureTestingModule({
      imports: [DispatchSettingsPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(roles)),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(DispatchSettingsPage);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectGet(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === URL);
  }

  function expectPut(): TestRequest {
    return http.expectOne((r) => r.method === 'PUT' && r.url === URL);
  }

  function input(id: string): HTMLInputElement {
    return root.querySelector<HTMLInputElement>(`#${id}`) as HTMLInputElement;
  }

  const RADIUS = 'dispatch-search-radius';
  const TIMEOUT = 'dispatch-offer-timeout';
  const ATTEMPTS = 'dispatch-max-attempts';

  async function type(id: string, value: string) {
    const field = input(id);
    field.value = value;
    field.dispatchEvent(new Event('input'));
    field.dispatchEvent(new Event('blur'));
    await settle();
  }

  function submit(): HTMLButtonElement {
    return root.querySelector<HTMLButtonElement>('button[type="submit"]') as HTMLButtonElement;
  }

  async function notSetAdmin() {
    await render(['ADMIN']);
    expectGet().flush(problem(404, 'DISPATCH_SETTINGS_NOT_SET'), {
      status: 404,
      statusText: 'Not Found',
    });
    await settle();
  }

  async function loadedAdmin(settings: DispatchSettings = SAMPLE) {
    await render(['ADMIN']);
    expectGet().flush(settings);
    await settle();
  }

  async function fillAll(radius: string, timeout: string, attempts: string) {
    await type(RADIUS, radius);
    await type(TIMEOUT, timeout);
    await type(ATTEMPTS, attempts);
  }

  afterEach(() => http.verify());

  describe('états', () => {
    it('affiche le chargement tant que la réponse n’est pas arrivée', async () => {
      await render(['ADMIN']);

      expect(root.querySelector('.state-loading')).not.toBeNull();
      expectGet().flush(SAMPLE);
    });

    it('jamais saisi (404 DISPATCH_SETTINGS_NOT_SET) : le dit en clair, champs vides', async () => {
      await notSetAdmin();

      const notSet = text(root.querySelector('[data-testid="not-set"]'));
      expect(notSet).toContain("Aucun réglage d'attribution n'a encore été saisi");
      expect(notSet).toContain('dispatch opérateur');
      expect(root.querySelector('[data-testid="current-values"]')).toBeNull();
      for (const id of [RADIUS, TIMEOUT, ATTEMPTS]) {
        expect(input(id).value).toBe('');
      }
      expect(root.querySelector('.state-error')).toBeNull();
    });

    it('valeurs en vigueur : affichées et préremplies dans le formulaire', async () => {
      await loadedAdmin();

      expect(text(root.querySelector('[data-testid="value-searchRadiusMeters"]'))).toBe('1 234 m');
      expect(text(root.querySelector('[data-testid="value-offerTimeoutSeconds"]'))).toBe('56 s');
      expect(text(root.querySelector('[data-testid="value-maxAttempts"]'))).toBe('7');
      expect(input(RADIUS).value).toBe('1234');
      expect(input(TIMEOUT).value).toBe('56');
      expect(input(ATTEMPTS).value).toBe('7');
    });

    it('erreur serveur : message en clair et « Réessayer » qui relit les réglages', async () => {
      await render(['ADMIN']);
      expectGet().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();

      expect(text(root.querySelector('.state-error'))).toContain(
        'Le serveur a rencontré une erreur',
      );
      const retry = root.querySelector<HTMLButtonElement>('.state-error button');
      expect(text(retry)).toBe('Réessayer');
      retry?.click();
      await settle();

      expectGet().flush(SAMPLE);
      await settle();
      expect(root.querySelector('.state-error')).toBeNull();
      expect(input(RADIUS).value).toBe('1234');
    });

    it('erreur réseau : message en clair et « Réessayer »', async () => {
      await render(['OPERATOR']);
      expectGet().error(new ProgressEvent('error'));
      await settle();

      expect(text(root.querySelector('.state-error'))).toContain('Le serveur ne répond pas');
      expect(root.querySelector('.state-error button')).not.toBeNull();
    });

    it('404 d’un autre code : erreur, pas « jamais saisi »', async () => {
      await render(['ADMIN']);
      expectGet().flush(problem(404, 'RESOURCE_NOT_FOUND'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();

      expect(root.querySelector('[data-testid="not-set"]')).toBeNull();
      expect(root.querySelector('.state-error')).not.toBeNull();
    });

    it('403 : message d’accès refusé, sans « Réessayer » (comme les autres pages)', async () => {
      await render(['OPERATOR']);
      expectGet().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(root.querySelector('.state-error'))).toContain("n'a pas le droit");
      expect(root.querySelector('.state-error button')).toBeNull();
      expectBackHome(root);
    });

    it('401 : propose de se reconnecter', async () => {
      await render(['OPERATOR']);
      expectGet().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(text(root.querySelector('.state-error button'))).toBe('Se reconnecter');
    });
  });

  describe('opérateur (lecture seule)', () => {
    it('montre les valeurs sans formulaire ni bouton d’enregistrement', async () => {
      await render(['OPERATOR']);
      expectGet().flush(SAMPLE);
      await settle();

      expect(text(root.querySelector('[data-testid="value-maxAttempts"]'))).toBe('7');
      expect(root.querySelector('form')).toBeNull();
      expect(root.querySelector('input')).toBeNull();
      expect(root.querySelector('button[type="submit"]')).toBeNull();
      expect(text(root)).toContain('Lecture seule');
    });

    it('jamais saisi : le dit, sans formulaire', async () => {
      await render(['OPERATOR']);
      expectGet().flush(problem(404, 'DISPATCH_SETTINGS_NOT_SET'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();

      expect(root.querySelector('[data-testid="not-set"]')).not.toBeNull();
      expect(root.querySelector('form')).toBeNull();
      expect(text(root)).toContain("Seul l'administrateur saisit ces réglages");
    });
  });

  describe('formulaire de l’administrateur', () => {
    it('désactive l’enregistrement tant que le formulaire est invalide (jamais saisi)', async () => {
      await notSetAdmin();

      expect(submit().disabled).toBe(true);
      await type(RADIUS, '10');
      await type(TIMEOUT, '20');
      expect(submit().disabled).toBe(true);
      await type(ATTEMPTS, '3');
      expect(submit().disabled).toBe(false);
    });

    it('explique le bouton grisé tant que le formulaire est incomplet ou invalide', async () => {
      await notSetAdmin();

      const hint = () => root.querySelector('#dispatch-empty');
      expect(text(hint())).toBe('Renseignez les trois valeurs pour pouvoir enregistrer.');
      expect(submit().getAttribute('aria-describedby')).toBe('dispatch-empty');

      await type(RADIUS, '10');
      await type(TIMEOUT, '0');
      await type(ATTEMPTS, '3');
      expect(hint()).not.toBeNull();

      await type(TIMEOUT, '20');
      expect(hint()).toBeNull();
      expect(submit().getAttribute('aria-describedby')).toBeNull();
      expect(submit().disabled).toBe(false);
    });

    it('désactive l’enregistrement quand rien n’a changé, et le dit', async () => {
      await loadedAdmin();

      expect(submit().disabled).toBe(true);
      expect(text(root)).toContain('Modifiez au moins une valeur');
      await type(ATTEMPTS, '8');
      expect(submit().disabled).toBe(false);
      await type(ATTEMPTS, '7');
      expect(submit().disabled).toBe(true);
    });

    for (const [label, value, message] of [
      ['0', '0', 'au moins 1'],
      ['un nombre négatif', '-3', 'au moins 1'],
      ['une décimale avec virgule', '1,5', 'nombre entier'],
      ['une décimale avec point', '2.5', 'nombre entier'],
      ['une notation scientifique', '5e2', 'nombre entier'],
      ['du texte', 'abc', 'nombre entier'],
      ['un nombre au-delà de int32', '2147483648', 'trop grand'],
    ] as const) {
      it(`refuse ${label} (« ${value} »)`, async () => {
        await notSetAdmin();
        await fillAll('10', '20', '3');

        await type(RADIUS, value);

        expect(submit().disabled).toBe(true);
        expect(input(RADIUS).getAttribute('aria-invalid')).toBe('true');
        expect(text(root.querySelector(`#${RADIUS}-error`))).toContain(message);
        submit().click();
        await settle();
        http.expectNone(URL);
      });
    }

    it('refuse un champ vide', async () => {
      await notSetAdmin();
      await fillAll('10', '20', '3');

      await type(TIMEOUT, '');

      expect(submit().disabled).toBe(true);
      expect(text(root.querySelector(`#${TIMEOUT}-error`))).toContain('obligatoire');
    });

    it('accepte les bornes du contrat : 1 et 2 147 483 647', async () => {
      await notSetAdmin();

      await fillAll('1', '2147483647', '1');

      expect(submit().disabled).toBe(false);
      submit().click();
      await settle();
      expect(expectPut().request.body).toEqual({
        searchRadiusMeters: 1,
        offerTimeoutSeconds: 2147483647,
        maxAttempts: 1,
      });
    });

    it('envoie les trois valeurs ensemble avec une clé d’idempotence, puis annonce le succès', async () => {
      await notSetAdmin();
      await fillAll('1234', '56', '7');

      submit().click();
      await settle();

      const request = expectPut();
      expect(request.request.body).toEqual(SAMPLE);
      expect(request.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
      expect(submit().getAttribute('aria-disabled')).toBe('true');
      request.flush(SAMPLE);
      await settle();

      expect(text(root.querySelector('[data-testid="notice"]'))).toContain('Réglages enregistrés');
      expect(text(root.querySelector('[data-testid="value-searchRadiusMeters"]'))).toBe('1 234 m');
      expect(root.querySelector('[data-testid="not-set"]')).toBeNull();
      expect(submit().disabled).toBe(true);
    });

    it('ne laisse pas partir deux envois pendant l’enregistrement', async () => {
      await notSetAdmin();
      await fillAll('1234', '56', '7');

      submit().click();
      await settle();
      submit().click();
      await settle();

      expectPut().flush(SAMPLE);
    });

    it('reprend la même clé pour un renvoi après une coupure, une nouvelle si les valeurs changent', async () => {
      await notSetAdmin();
      await fillAll('1234', '56', '7');

      submit().click();
      await settle();
      const first = expectPut();
      const firstKey = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'));
      await settle();
      expect(text(root.querySelector('fj-error-alert'))).toContain('Le serveur ne répond pas');

      submit().click();
      await settle();
      const second = expectPut();
      expect(second.request.headers.get('Idempotency-Key')).toBe(firstKey);
      second.error(new ProgressEvent('error'));
      await settle();

      await type(ATTEMPTS, '8');
      submit().click();
      await settle();
      const third = expectPut();
      expect(third.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
      third.flush({ ...SAMPLE, maxAttempts: 8 });
    });

    it('après une réponse rejouée, relit les réglages et n’affiche pas les valeurs rejouées', async () => {
      await loadedAdmin();
      await type(RADIUS, '9999');

      submit().click();
      await settle();
      // Réponse mémorisée de la requête d'origine : 4321 m, différent de la saisie comme des valeurs en vigueur.
      expectPut().flush(
        { ...SAMPLE, searchRadiusMeters: 4321 },
        { headers: { 'Idempotent-Replayed': 'true' } },
      );
      await settle();

      expect(text(root.querySelector('[data-testid="value-searchRadiusMeters"]'))).not.toContain(
        '4 321',
      );
      expectGet().flush({ ...SAMPLE, searchRadiusMeters: 2000 });
      await settle();

      expect(text(root.querySelector('[data-testid="notice"]'))).toContain('déjà été enregistrée');
      expect(text(root.querySelector('[data-testid="value-searchRadiusMeters"]'))).toBe('2 000 m');
      expect(input(RADIUS).value).toBe('2000');
    });

    async function replayOnLoadedPage(): Promise<void> {
      await loadedAdmin();
      await type(RADIUS, '9999');
      submit().click();
      await settle();
      expectPut().flush(
        { ...SAMPLE, searchRadiusMeters: 4321 },
        { headers: { 'Idempotent-Replayed': 'true' } },
      );
      await settle();
    }

    it('rejeu sur une page déjà chargée : pendant la relecture, bouton inactif et aucun envoi', async () => {
      await replayOnLoadedPage();

      // Relecture en attente : le formulaire reste affiché, mais l'enregistrement est bloqué.
      expect(root.querySelector('form')).not.toBeNull();
      expect(submit().disabled).toBe(true);
      expect(submit().getAttribute('aria-disabled')).toBe('true');
      submit().click();
      root.querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      http.expectNone((r) => r.method === 'PUT');

      expectGet().flush({ ...SAMPLE, searchRadiusMeters: 2000 });
      await settle();

      // Relecture finie : valeurs relues, rien ne diffère, bouton toujours inactif et sans état occupé.
      expect(input(RADIUS).value).toBe('2000');
      expect(submit().disabled).toBe(true);
      expect(submit().getAttribute('aria-disabled')).toBeNull();

      // La saisie d'une nouvelle valeur réactive l'enregistrement.
      await type(RADIUS, '3000');
      expect(submit().disabled).toBe(false);
      submit().click();
      await settle();
      expectPut().flush({ ...SAMPLE, searchRadiusMeters: 3000 });
    });

    it('rejeu sur une page déjà chargée, relecture en échec : enregistrement débloqué par l’erreur affichée', async () => {
      await replayOnLoadedPage();
      expect(submit().disabled).toBe(true);

      expectGet().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();

      // Le formulaire laisse la place à l'erreur de chargement : plus de bouton d'enregistrement.
      expect(text(root.querySelector('.state-error'))).toContain(
        'Le serveur a rencontré une erreur',
      );
      expect(root.querySelector('button[type="submit"]')).toBeNull();

      root.querySelector<HTMLButtonElement>('.state-error button')?.click();
      await settle();
      expectGet().flush({ ...SAMPLE, searchRadiusMeters: 2000 });
      await settle();
      expect(input(RADIUS).value).toBe('2000');
      expect(submit().getAttribute('aria-disabled')).toBeNull();
    });

    it('400 : message en clair, champs refusés signalés, messages du serveur non recopiés', async () => {
      await loadedAdmin();
      await type(ATTEMPTS, '9');

      submit().click();
      await settle();
      expectPut().flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'maxAttempts', message: 'Texte brut du serveur' }],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      expect(text(root.querySelector('fj-error-alert'))).toContain('refusé un ou plusieurs champs');
      expect(text(root)).not.toContain('Texte brut du serveur');
      expect(input(ATTEMPTS).getAttribute('aria-invalid')).toBe('true');
      expect(text(root.querySelector(`#${ATTEMPTS}-error`))).toContain('Le serveur a refusé');
      expect(document.activeElement).toBe(root.querySelector('fj-error-alert .alert'));
    });

    it('409 IDEMPOTENCY_REQUEST_IN_PROGRESS : demande encore en cours, même clé au renvoi', async () => {
      await loadedAdmin();
      await type(ATTEMPTS, '9');

      submit().click();
      await settle();
      const first = expectPut();
      first.flush(problem(409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();
      expect(text(root.querySelector('fj-error-alert'))).toContain('encore en cours');

      submit().click();
      await settle();
      const second = expectPut();
      expect(second.request.headers.get('Idempotency-Key')).toBe(
        first.request.headers.get('Idempotency-Key'),
      );
      second.flush({ ...SAMPLE, maxAttempts: 9 });
    });

    it('422 IDEMPOTENCY_KEY_REUSED : message en français, nouvelle clé au renvoi', async () => {
      await loadedAdmin();
      await type(ATTEMPTS, '9');

      submit().click();
      await settle();
      const first = expectPut();
      first.flush(problem(422, 'IDEMPOTENCY_KEY_REUSED'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();
      expect(text(root.querySelector('fj-error-alert'))).toContain(
        'ne correspond plus à la première demande',
      );

      submit().click();
      await settle();
      const second = expectPut();
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(
        first.request.headers.get('Idempotency-Key'),
      );
      second.flush({ ...SAMPLE, maxAttempts: 9 });
    });

    it('403 à l’enregistrement : message en clair', async () => {
      await loadedAdmin();
      await type(ATTEMPTS, '9');

      submit().click();
      await settle();
      expectPut().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(root.querySelector('fj-error-alert'))).toContain("n'a pas le droit");
    });
  });

  describe('validation d’une valeur', () => {
    const check = (value: string) =>
      dispatchSettingValidator({ value } as Parameters<typeof dispatchSettingValidator>[0]);

    it('applique les bornes du contrat', () => {
      expect(check('1')).toBeNull();
      expect(check(' 12 ')).toBeNull();
      expect(check('2147483647')).toBeNull();
      expect(check('')).toEqual({ required: true });
      expect(check('0')).toEqual({ min: { min: 1, actual: 0 } });
      expect(check('2147483648')).toEqual({ tooLarge: true });
      expect(check('1.5')).toEqual({ integer: true });
      expect(parseDispatchSetting('007')).toBe(7);
      expect(parseDispatchSetting('0')).toBeNull();
      expect(parseDispatchSetting('2147483648')).toBeNull();
      expect(parseDispatchSetting('1.5')).toBeNull();
    });
  });

  describe('accès par rôle', () => {
    const item = NAVIGATION.find((entry) => entry.path === 'reglages-attribution');

    it('déclare une entrée de menu pour OPERATOR et ADMIN seulement', () => {
      expect(item?.roles).toEqual(['OPERATOR', 'ADMIN']);
      const route = (routes[0].children ?? []).find((child) => child.path === item?.path);
      expect(route?.data?.['roles']).toEqual(['OPERATOR', 'ADMIN']);
      expect(route?.canActivate).toContain(roleGuard);
      expect(route?.loadComponent).toBeDefined();
    });

    for (const role of BACKOFFICE_ROLES) {
      const allowed = role === 'OPERATOR' || role === 'ADMIN';
      it(`${allowed ? 'ouvre' : 'refuse'} la route au rôle ${role}`, () => {
        TestBed.configureTestingModule({
          providers: [provideRouter([]), provideFakeAuth(new FakeAuthService([role]))],
        });
        const route = { data: { roles: item?.roles } } as unknown as ActivatedRouteSnapshot;

        const result = TestBed.runInInjectionContext(() =>
          roleGuard(route, {} as RouterStateSnapshot),
        );

        if (allowed) {
          expect(result).toBe(true);
        } else {
          expect(result).toBeInstanceOf(UrlTree);
        }
      });
    }
  });
});
