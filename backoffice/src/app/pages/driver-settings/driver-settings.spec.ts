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
import { DriverSettings } from '../../api/driver.models';
import { roleGuard } from '../../auth/auth.guards';
import { BACKOFFICE_ROLES, BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import { routes } from '../../app.routes';
import { DriverSettingsPage } from './driver-settings';
import { driverSettingValidator, parseDriverSetting } from './driver-settings-format';
import { expectBackHome, expectNoBackHome } from '../../../testing/back-home';

const URL = '/api/v1/admin/driver/settings';

/** Valeurs d'exemple des tests : aucune n'est une valeur décidée ni recommandée. */
const SAMPLE: DriverSettings = { licenseExpiryNoticeDays: 1234, plannedShiftToleranceMinutes: 56 };

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Paramètres des chauffeurs', () => {
  let fixture: ComponentFixture<DriverSettingsPage>;
  let http: HttpTestingController;
  let root: HTMLElement;

  async function render(roles: readonly BackofficeRole[]) {
    TestBed.configureTestingModule({
      imports: [DriverSettingsPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(roles)),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(DriverSettingsPage);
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

  const NOTICE = 'driver-license-notice';
  const TOLERANCE = 'driver-shift-tolerance';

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

  function refuse(request: TestRequest, status: number, code: string, extra = {}) {
    request.flush(problem(status, code, extra), { status, statusText: 'Erreur' });
  }

  async function notSet(role: BackofficeRole = 'ADMIN') {
    await render([role]);
    refuse(expectGet(), 404, 'DRIVER_SETTINGS_NOT_SET');
    await settle();
  }

  async function loaded(role: BackofficeRole = 'ADMIN', settings: DriverSettings = SAMPLE) {
    await render([role]);
    expectGet().flush(settings);
    await settle();
  }

  async function fillAll(notice: string, tolerance: string) {
    await type(NOTICE, notice);
    await type(TOLERANCE, tolerance);
  }

  async function send() {
    submit().click();
    await settle();
    return expectPut();
  }

  const value = (name: keyof DriverSettings) =>
    text(root.querySelector(`[data-testid="value-${name}"]`));

  afterEach(() => http.verify());

  describe('états', () => {
    for (const role of ['ADMIN', 'FLEET_MANAGER'] as const) {
      it(`dit au rôle ${role} que les paramètres ne sont pas encore appliqués`, async () => {
        await loaded(role);

        expect(text(root.querySelector('[data-testid="not-yet-applied"]'))).toContain(
          'pas encore appliqués',
        );
      });
    }

    it('affiche le chargement tant que la réponse n’est pas arrivée', async () => {
      await render(['ADMIN']);

      expect(root.querySelector('.state-loading')).not.toBeNull();
      expectGet().flush(SAMPLE);
    });

    it('jamais saisi : le dit en clair, champs vides, sans valeur proposée ni effet annoncé', async () => {
      await notSet();

      const zone = text(root.querySelector('[data-testid="not-set"]'));
      expect(zone).toContain("n'ont encore été saisis");
      expect(zone).toContain('aucune valeur par défaut');
      expect(root.querySelector('[data-testid="current-values"]')).toBeNull();
      for (const id of [NOTICE, TOLERANCE]) {
        expect(input(id).value).toBe('');
        expect(input(id).placeholder).toBe('');
      }
      expect(submit().disabled).toBe(true);
      expect(root.querySelector('.state-error')).toBeNull();
    });

    it('valeurs en vigueur : affichées avec leur unité et préremplies', async () => {
      await loaded();

      expect(value('licenseExpiryNoticeDays')).toBe('1 234 j');
      expect(value('plannedShiftToleranceMinutes')).toBe('56 min');
      expect(input(NOTICE).value).toBe('1234');
      expect(input(TOLERANCE).value).toBe('56');
    });

    it('tolérance de 0 minute : une valeur saisie, pas un champ vide', async () => {
      await loaded('ADMIN', { ...SAMPLE, plannedShiftToleranceMinutes: 0 });

      expect(value('plannedShiftToleranceMinutes')).toBe('0 min');
      expect(input(TOLERANCE).value).toBe('0');
    });

    it('404 d’un autre code : erreur, pas « jamais saisi »', async () => {
      await render(['ADMIN']);
      refuse(expectGet(), 404, 'RESOURCE_NOT_FOUND');
      await settle();

      expect(root.querySelector('[data-testid="not-set"]')).toBeNull();
      expect(root.querySelector('.state-error')).not.toBeNull();
    });

    it('erreur serveur : « Réessayer » relit les paramètres', async () => {
      await render(['ADMIN']);
      refuse(expectGet(), 500, 'INTERNAL_ERROR');
      await settle();
      expectNoBackHome(root);

      root.querySelector<HTMLButtonElement>('.state-error button')?.click();
      await settle();
      expectGet().flush(SAMPLE);
      await settle();

      expect(input(NOTICE).value).toBe('1234');
    });

    it('403 à la lecture : accès refusé avec « Retour à l’accueil », sans « Réessayer »', async () => {
      await render(['FLEET_MANAGER']);
      refuse(expectGet(), 403, 'FORBIDDEN');
      await settle();

      expect(text(root.querySelector('.state-error'))).toContain("n'a pas le droit");
      expect(root.querySelector('.state-error button')).toBeNull();
      expectBackHome(root);
    });

    it('401 à la lecture : propose de se reconnecter', async () => {
      await render(['ADMIN']);
      refuse(expectGet(), 401, 'UNAUTHENTICATED');
      await settle();

      expect(text(root.querySelector('.state-error button'))).toBe('Se reconnecter');
      expectNoBackHome(root);
    });
  });

  describe('gestionnaire de flotte (lecture seule)', () => {
    it('montre les valeurs sans formulaire', async () => {
      await loaded('FLEET_MANAGER');

      expect(value('licenseExpiryNoticeDays')).toBe('1 234 j');
      expect(root.querySelector('form')).toBeNull();
      expect(root.querySelector('input')).toBeNull();
      expect(text(root)).toContain('Lecture seule');
    });

    it('jamais saisi : le dit, sans formulaire', async () => {
      await notSet('FLEET_MANAGER');

      expect(root.querySelector('[data-testid="not-set"]')).not.toBeNull();
      expect(root.querySelector('form')).toBeNull();
      expect(text(root)).toContain("Seul l'administrateur saisit ces paramètres");
    });

    it('un rôle sans lecture ne provoque aucun appel', async () => {
      await render(['OPERATOR']);

      http.expectNone(URL);
    });
  });

  describe('saisie de l’administrateur', () => {
    for (const [label, id, entered, message] of [
      ['un préavis de 0 jour', NOTICE, '0', 'au moins 1'],
      ['un préavis négatif', NOTICE, '-3', 'au moins 1'],
      ['une tolérance négative', TOLERANCE, '-1', 'au moins 0'],
      ['une décimale', NOTICE, '1,5', 'nombre entier'],
      ['une notation scientifique', TOLERANCE, '5e2', 'nombre entier'],
      ['du texte', TOLERANCE, 'abc', 'nombre entier'],
      ['un nombre au-delà de int32', NOTICE, '2147483648', 'trop grand'],
      ['un champ vide', TOLERANCE, '', 'obligatoire'],
    ] as const) {
      it(`refuse ${label} (« ${entered} »)`, async () => {
        await notSet();
        await fillAll('10', '20');

        await type(id, entered);

        expect(submit().disabled).toBe(true);
        expect(input(id).getAttribute('aria-invalid')).toBe('true');
        expect(text(root.querySelector(`#${id}-error`))).toContain(message);
        root.querySelector('form')?.dispatchEvent(new Event('submit'));
        await settle();
        http.expectNone((r) => r.method === 'PUT');
      });
    }

    it('accepte les bornes du contrat : préavis 1, tolérance 0', async () => {
      await notSet();
      await fillAll('1', '0');

      const request = await send();

      expect(request.request.body).toEqual({
        licenseExpiryNoticeDays: 1,
        plannedShiftToleranceMinutes: 0,
      });
      request.flush(request.request.body);
    });

    it('exige les deux valeurs et explique le bouton grisé', async () => {
      await notSet();
      await type(NOTICE, '10');

      expect(submit().disabled).toBe(true);
      expect(submit().getAttribute('aria-describedby')).toBe('driver-empty');
      await type(TOLERANCE, '20');
      expect(submit().disabled).toBe(false);
    });

    it('n’envoie rien quand rien n’a changé, et le dit', async () => {
      await loaded();

      expect(submit().disabled).toBe(true);
      expect(text(root)).toContain('Modifiez au moins une valeur');
    });

    it('enregistre avec une clé d’idempotence, verrouille la saisie puis annonce le succès', async () => {
      await notSet();
      await fillAll('1234', '56');

      const request = await send();
      expect(request.request.body).toEqual(SAMPLE);
      expect(request.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
      expect(input(NOTICE).disabled).toBe(true);
      expect(submit().getAttribute('aria-disabled')).toBe('true');
      submit().click();
      await settle();
      request.flush(SAMPLE);
      await settle();

      expect(text(root.querySelector('[data-testid="notice"]'))).toBe('Paramètres enregistrés.');
      expect(value('plannedShiftToleranceMinutes')).toBe('56 min');
      expect(root.querySelector('[data-testid="not-set"]')).toBeNull();
      expect(input(NOTICE).disabled).toBe(false);
    });

    it('même clé après une coupure, nouvelle clé si les valeurs changent', async () => {
      await loaded();
      await type(NOTICE, '9');
      const first = await send();
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'));
      await settle();
      expect(text(root.querySelector('fj-error-alert'))).toContain('Le serveur ne répond pas');

      const second = await send();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      second.error(new ProgressEvent('error'));
      await settle();

      await type(NOTICE, '8');
      const third = await send();
      expect(third.request.headers.get('Idempotency-Key')).not.toBe(key);
      third.flush({ ...SAMPLE, licenseExpiryNoticeDays: 8 });
    });

    it('réponse rejouée : relit les paramètres, saisie verrouillée jusqu’à la fin de la relecture', async () => {
      await loaded();
      await type(NOTICE, '9');
      (await send()).flush(
        { ...SAMPLE, licenseExpiryNoticeDays: 4321 },
        { headers: { 'Idempotent-Replayed': 'true' } },
      );
      await settle();

      expect(value('licenseExpiryNoticeDays')).toBe('1 234 j');
      expect(input(NOTICE).disabled).toBe(true);
      expectGet().flush({ ...SAMPLE, licenseExpiryNoticeDays: 2000 });
      await settle();

      expect(text(root.querySelector('[data-testid="notice"]'))).toContain('déjà été enregistrée');
      expect(value('licenseExpiryNoticeDays')).toBe('2 000 j');
      expect(input(NOTICE).value).toBe('2000');
      expect(input(NOTICE).disabled).toBe(false);
    });

    it('400 : champ refusé signalé, message du serveur non recopié', async () => {
      await loaded();
      await type(NOTICE, '9');

      refuse(await send(), 400, 'VALIDATION_ERROR', {
        errors: [{ field: 'licenseExpiryNoticeDays', message: 'Texte brut du serveur' }],
      });
      await settle();

      expect(text(root.querySelector('fj-error-alert'))).toContain('refusé un ou plusieurs champs');
      expect(text(root)).not.toContain('Texte brut du serveur');
      expect(input(NOTICE).getAttribute('aria-invalid')).toBe('true');
      expect(input(TOLERANCE).getAttribute('aria-invalid')).toBe('false');
      expect(text(root.querySelector(`#${NOTICE}-error`))).toContain('Le serveur a refusé');
      expect(document.activeElement).toBe(root.querySelector('fj-error-alert .alert'));
    });

    it('409 : demande encore en cours, même clé au renvoi', async () => {
      await loaded();
      await type(NOTICE, '9');
      const first = await send();
      refuse(first, 409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS');
      await settle();
      expect(text(root.querySelector('fj-error-alert'))).toContain('encore en cours');

      const second = await send();
      expect(second.request.headers.get('Idempotency-Key')).toBe(
        first.request.headers.get('Idempotency-Key'),
      );
      second.flush({ ...SAMPLE, licenseExpiryNoticeDays: 9 });
    });

    it('422 IDEMPOTENCY_KEY_REUSED : message propre, nouvelle clé au renvoi', async () => {
      await loaded();
      await type(NOTICE, '9');
      const first = await send();
      refuse(first, 422, 'IDEMPOTENCY_KEY_REUSED');
      await settle();
      expect(text(root.querySelector('fj-error-alert'))).toContain(
        'ne correspond plus à la première demande',
      );

      const second = await send();
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(
        first.request.headers.get('Idempotency-Key'),
      );
      second.flush({ ...SAMPLE, licenseExpiryNoticeDays: 9 });
    });

    it('403 à l’enregistrement : formulaire retiré, « Retour à l’accueil »', async () => {
      await loaded();
      await type(NOTICE, '9');

      refuse(await send(), 403, 'FORBIDDEN');
      await settle();

      expect(root.querySelector('form')).toBeNull();
      expect(text(root.querySelector('.state-error'))).toContain("n'a pas le droit");
      expectBackHome(root);
    });

    it('401 à l’enregistrement : formulaire retiré, reconnexion proposée', async () => {
      await loaded();
      await type(NOTICE, '9');

      refuse(await send(), 401, 'UNAUTHENTICATED');
      await settle();

      expect(root.querySelector('form')).toBeNull();
      expect(text(root.querySelector('.state-error button'))).toBe('Se reconnecter');
    });
  });

  describe('validation d’une valeur', () => {
    const check = (value: string, min: number) =>
      driverSettingValidator(min)({ value } as Parameters<
        ReturnType<typeof driverSettingValidator>
      >[0]);

    it('applique les seules bornes du contrat', () => {
      expect(check('1', 1)).toBeNull();
      expect(check('0', 0)).toBeNull();
      expect(check(' 2147483647 ', 0)).toBeNull();
      expect(check('0', 1)).toEqual({ min: { min: 1, actual: 0 } });
      expect(parseDriverSetting('0', 0)).toBe(0);
      expect(parseDriverSetting('0', 1)).toBeNull();
      expect(parseDriverSetting('2147483648', 0)).toBeNull();
      expect(parseDriverSetting('1.5', 0)).toBeNull();
    });
  });

  describe('accès par rôle', () => {
    const item = NAVIGATION.find((entry) => entry.path === 'parametres-chauffeurs');

    it('déclare une entrée de menu et une route pour FLEET_MANAGER et ADMIN seulement', () => {
      expect(item?.roles).toEqual(['FLEET_MANAGER', 'ADMIN']);
      const route = (routes[0].children ?? []).find((child) => child.path === item?.path);
      expect(route?.data?.['roles']).toEqual(['FLEET_MANAGER', 'ADMIN']);
      expect(route?.canActivate).toContain(roleGuard);
      expect(route?.loadComponent).toBeDefined();
    });

    for (const role of BACKOFFICE_ROLES) {
      const allowed = role === 'FLEET_MANAGER' || role === 'ADMIN';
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
