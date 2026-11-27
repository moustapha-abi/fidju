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
import { formatPhoneNumber } from '../../shared/phone';
import { SafetySettings } from '../../api/safety-api.service';
import { roleGuard } from '../../auth/auth.guards';
import { BACKOFFICE_ROLES, BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import { routes } from '../../app.routes';
import { SafetySettingsPage } from './safety-settings';
import {
  duplicateIndexes,
  escalationPhoneValidator,
  parseEscalationPhone,
  parseTimeout,
  timeoutValidator,
} from './safety-settings-format';

const URL = '/api/v1/admin/safety/settings';

/** Valeurs d'exemple des tests : aucune n'est une valeur recommandée, aucun numéro n'est réel. */
const SAMPLE: SafetySettings = {
  acknowledgementTimeoutSeconds: 1234,
  escalationPhoneNumbers: ['+221700000001', '+221700000002'],
};

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Paramètres d’escalade des alertes', () => {
  let fixture: ComponentFixture<SafetySettingsPage>;
  let http: HttpTestingController;
  let root: HTMLElement;

  async function render(roles: readonly BackofficeRole[]) {
    TestBed.configureTestingModule({
      imports: [SafetySettingsPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(roles)),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(SafetySettingsPage);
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

  const TIMEOUT = 'safety-timeout';
  const phone = (index: number) => `safety-phone-${index}`;

  function phoneRows(): HTMLElement[] {
    return Array.from(root.querySelectorAll<HTMLElement>('[data-testid="phone-row"]'));
  }

  async function type(id: string, value: string) {
    const field = input(id);
    field.value = value;
    field.dispatchEvent(new Event('input'));
    field.dispatchEvent(new Event('blur'));
    await settle();
  }

  function button(label: string): HTMLButtonElement {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (candidate) => text(candidate) === label,
    ) as HTMLButtonElement;
  }

  async function click(label: string) {
    button(label).click();
    await settle();
  }

  function submit(): HTMLButtonElement {
    return root.querySelector<HTMLButtonElement>('button[type="submit"]') as HTMLButtonElement;
  }

  async function notSetAdmin() {
    await render(['ADMIN']);
    expectGet().flush(problem(404, 'SAFETY_SETTINGS_NOT_SET'), {
      status: 404,
      statusText: 'Not Found',
    });
    await settle();
  }

  async function loadedAdmin(settings: SafetySettings = SAMPLE) {
    await render(['ADMIN']);
    expectGet().flush(settings);
    await settle();
  }

  async function fillFirstEntry(timeout = '45', phone0 = '700000010') {
    await type(TIMEOUT, timeout);
    await type(phone(0), phone0);
  }

  afterEach(() => http.verify());

  describe('états', () => {
    it('affiche le chargement tant que la réponse n’est pas arrivée', async () => {
      await render(['ADMIN']);

      expect(root.querySelector('.state-loading')).not.toBeNull();
      expectGet().flush(SAMPLE);
    });

    it('jamais saisi (404 SAFETY_SETTINGS_NOT_SET) : dit qu’aucun SMS n’est envoyé, formulaire de première saisie', async () => {
      await notSetAdmin();

      const notSet = text(root.querySelector('[data-testid="not-set"]'));
      expect(notSet).toContain("Aucun paramètre d'escalade n'a encore été saisi");
      expect(notSet).toContain("aucun SMS d'escalade n'est envoyé");
      expect(root.querySelector('[data-testid="current-values"]')).toBeNull();
      expect(text(root.querySelector('#form-title'))).toBe('Saisir les paramètres');
      expect(input(TIMEOUT).value).toBe('');
      expect(phoneRows().length).toBe(1);
      expect(input(phone(0)).value).toBe('');
      expect(root.querySelector('.state-error')).toBeNull();
    });

    it('valeurs en vigueur : affichées et préremplies dans le formulaire', async () => {
      await loadedAdmin();

      expect(text(root.querySelector('[data-testid="value-timeout"]'))).toBe('1 234 s');
      const listed = Array.from(root.querySelectorAll('[data-testid="value-phones"] li')).map(
        (item) => text(item),
      );
      expect(listed).toEqual(['+221 70 000 00 01', '+221 70 000 00 02']);
      expect(input(TIMEOUT).value).toBe('1234');
      expect(phoneRows().length).toBe(2);
      expect(input(phone(0)).value).toBe('700000001');
      expect(input(phone(1)).value).toBe('700000002');
      expect(text(root.querySelector('#form-title'))).toBe('Modifier les paramètres');
    });

    it('erreur serveur : message en clair et « Réessayer » qui relit les paramètres', async () => {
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
      expect(input(TIMEOUT).value).toBe('1234');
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

    it('401 : propose de se reconnecter', async () => {
      await render(['ADMIN']);
      expectGet().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      const reconnect = root.querySelector<HTMLButtonElement>('.state-error button');
      expect(text(reconnect)).toContain('Se reconnecter');
    });

    it('403 : message d’accès refusé, sans « Réessayer »', async () => {
      await render(['ADMIN']);
      expectGet().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(root.querySelector('.state-error'))).toContain("n'a pas le droit");
      expect(text(root.querySelector('.state-error button'))).not.toBe('Réessayer');
    });

    it('sans rôle de lecture (route déjà refusée) : aucun appel, aucun formulaire', async () => {
      await render(['SUPPORT']);

      http.expectNone(URL);
      expect(root.querySelector('form')).toBeNull();
    });
  });

  describe('vue de l’opérateur (lecture seule)', () => {
    const FORM_CONTROLS =
      'form, input, textarea, select, button[type="submit"], [data-testid="phone-row"], .add-phone';

    async function loadedOperator() {
      await render(['OPERATOR']);
      expectGet().flush(SAMPLE);
      await settle();
    }

    it('affiche le délai et les numéros en clair, sans aucun contrôle de modification', async () => {
      await loadedOperator();

      expect(text(root.querySelector('[data-testid="value-timeout"]'))).toBe('1 234 s');
      const phones = Array.from(root.querySelectorAll('[data-testid="value-phones"] li')).map(
        (li) => li.textContent,
      );
      expect(phones).toEqual(
        SAMPLE.escalationPhoneNumbers.map((p) => formatPhoneNumber(p).replaceAll(' ', '\u00a0')),
      );
      expect(root.querySelectorAll(FORM_CONTROLS).length).toBe(0);
      expect(root.querySelector('button')).toBeNull();
      expect(root.querySelector('#form-title')).toBeNull();
      expect(text(root.querySelector('[data-testid="read-only"]'))).toBe(
        "Lecture seule\u00a0: seul l'administrateur modifie ces paramètres.".replace(/\s+/g, ' '),
      );
      expect(root.querySelector('[data-testid="notice"]')).toBeNull();
    });

    it('jamais saisi : le dit, sans formulaire de première saisie', async () => {
      await render(['OPERATOR']);
      expectGet().flush(problem(404, 'SAFETY_SETTINGS_NOT_SET'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();

      expect(text(root.querySelector('[data-testid="not-set"]'))).toContain(
        "aucun SMS d'escalade n'est envoyé",
      );
      expect(root.querySelectorAll(FORM_CONTROLS).length).toBe(0);
      expect(root.querySelector('[data-testid="read-only"]')).not.toBeNull();
    });

    it('n’envoie jamais updateSafetySettings, même en appelant save()', async () => {
      await loadedOperator();

      (fixture.componentInstance as unknown as { save(): void }).save();
      await settle();

      http.expectNone((r) => r.method === 'PUT');
    });

    it('ne remplit jamais le formulaire avec les numéros', async () => {
      await loadedOperator();

      const component = fixture.componentInstance as unknown as {
        phones: { getRawValue(): string[] };
        timeout: { value: string };
      };
      expect(component.phones.getRawValue()).toEqual(['']);
      expect(component.timeout.value).toBe('');
    });

    it('l’administrateur garde le formulaire et n’a pas la mention de lecture seule', async () => {
      await loadedAdmin();

      expect(root.querySelector('form')).not.toBeNull();
      expect(root.querySelector('[data-testid="read-only"]')).toBeNull();
    });
  });

  describe('refus d’accès au chargement', () => {
    it('403 au rechargement : formulaire vidé, aucun numéro conservé', async () => {
      await loadedAdmin();
      expect(input(phone(0)).value).toBe('700000001');
      const component = fixture.componentInstance as unknown as { load(): void };

      component.load();
      expectGet().flush(problem(403, 'ACCESS_DENIED'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(root.querySelector('form')).toBeNull();
      const values = fixture.componentInstance as unknown as {
        phones: { getRawValue(): string[] };
        timeout: { value: string };
      };
      expect(values.phones.getRawValue()).toEqual(['']);
      expect(values.timeout.value).toBe('');
      expect(root.textContent).not.toContain('70 000 00 01');
    });
  });

  describe('formulaire', () => {
    it('désactive l’enregistrement tant que le formulaire est invalide, et explique pourquoi', async () => {
      await notSetAdmin();

      expect(submit().disabled).toBe(true);
      expect(text(root.querySelector('.action-hint'))).toContain('Renseignez le délai');
      await type(TIMEOUT, '45');
      expect(submit().disabled).toBe(true);
      await type(phone(0), '700000010');
      expect(submit().disabled).toBe(false);
      expect(root.querySelector('.action-hint')).toBeNull();
    });

    it('désactive l’enregistrement quand rien n’a changé, et le dit', async () => {
      await loadedAdmin();

      expect(submit().disabled).toBe(true);
      expect(text(root.querySelector('.action-hint'))).toContain('Modifiez le délai');
      await type(TIMEOUT, '1235');
      expect(submit().disabled).toBe(false);
    });

    for (const [label, value, message] of [
      ['0', '0', 'au moins 1'],
      ['un nombre négatif', '-3', 'au moins 1'],
      ['une décimale avec virgule', '1,5', 'nombre entier'],
      ['une notation scientifique', '5e2', 'nombre entier'],
      ['du texte', 'abc', 'nombre entier'],
      ['un nombre au-delà de int32', '2147483648', 'trop grand'],
      ['un champ vide', '', 'obligatoire'],
    ] as const) {
      it(`refuse un délai ${label} (« ${value} »)`, async () => {
        await notSetAdmin();
        await fillFirstEntry();

        await type(TIMEOUT, value);

        expect(submit().disabled).toBe(true);
        expect(input(TIMEOUT).getAttribute('aria-invalid')).toBe('true');
        expect(text(root.querySelector(`#${TIMEOUT}-error`))).toContain(message);
        submit().click();
        await settle();
        http.expectNone(URL);
      });
    }

    it('accepte les bornes du délai : 1 et 2 147 483 647', async () => {
      await notSetAdmin();
      await fillFirstEntry('1');
      expect(submit().disabled).toBe(false);

      await type(TIMEOUT, '2147483647');
      expect(submit().disabled).toBe(false);
      submit().click();
      await settle();

      expect(expectPut().request.body).toEqual({
        acknowledgementTimeoutSeconds: 2147483647,
        escalationPhoneNumbers: ['+221700000010'],
      });
    });

    for (const [label, value] of [
      ['8 chiffres', '70000001'],
      ['10 chiffres', '7000000011'],
      ['des lettres', '70000000a'],
      ['un indicatif étranger', '+33612345678'],
      ['un champ vide', ''],
    ] as const) {
      it(`refuse un numéro de ${label}`, async () => {
        await notSetAdmin();
        await fillFirstEntry();

        await type(phone(0), value);

        expect(submit().disabled).toBe(true);
        expect(input(phone(0)).getAttribute('aria-invalid')).toBe('true');
        expect(text(root.querySelector(`#${phone(0)}-error`))).not.toBe('');
        submit().click();
        await settle();
        http.expectNone(URL);
      });
    }

    it('accepte l’indicatif +221 collé en tête et les espaces, et envoie le format du contrat', async () => {
      await notSetAdmin();
      await fillFirstEntry('45', '+221 70 000 00 10');

      submit().click();
      await settle();

      expect(expectPut().request.body).toEqual({
        acknowledgementTimeoutSeconds: 45,
        escalationPhoneNumbers: ['+221700000010'],
      });
    });

    it('ajoute et retire des lignes de numéro, 3 au plus et 1 au moins', async () => {
      await notSetAdmin();
      expect(button('Retirer').disabled).toBe(true);

      await click('Ajouter un numéro');
      await click('Ajouter un numéro');
      expect(phoneRows().length).toBe(3);
      expect(button('Ajouter un numéro').disabled).toBe(true);
      expect(text(root.querySelector('.phone-set'))).toContain('3 numéros au plus');

      await type(phone(0), '700000010');
      await type(phone(1), '700000011');
      await type(phone(2), '700000012');
      await type(TIMEOUT, '45');
      root.querySelectorAll<HTMLButtonElement>('.phone-row .btn')[1].click();
      await settle();

      expect(phoneRows().length).toBe(2);
      expect(button('Ajouter un numéro').disabled).toBe(false);
      expect(input(phone(0)).value).toBe('700000010');
      expect(input(phone(1)).value).toBe('700000012');
    });

    it('refuse un numéro en double, signale la ligne et ne laisse rien partir', async () => {
      await notSetAdmin();
      await click('Ajouter un numéro');
      await fillFirstEntry('45', '700000010');
      await type(phone(1), '+221700000010');

      expect(submit().disabled).toBe(true);
      expect(input(phone(1)).getAttribute('aria-invalid')).toBe('true');
      expect(text(root.querySelector(`#${phone(1)}-error`))).toContain('figure déjà');
      expect(root.querySelector(`#${phone(0)}-error`)?.textContent ?? '').not.toContain('figure');
      submit().click();
      await settle();
      http.expectNone(URL);

      await type(phone(1), '700000011');
      expect(submit().disabled).toBe(false);
    });

    it('envoie le délai et les numéros ensemble avec une clé d’idempotence, puis rappelle la portée', async () => {
      await notSetAdmin();
      await click('Ajouter un numéro');
      await fillFirstEntry('1234', '700000001');
      await type(phone(1), '700000002');

      submit().click();
      await settle();

      const request = expectPut();
      expect(request.request.body).toEqual(SAMPLE);
      expect(request.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
      expect(submit().getAttribute('aria-disabled')).toBe('true');
      request.flush(SAMPLE);
      await settle();

      const notice = text(root.querySelector('[data-testid="notice"]'));
      expect(notice).toContain('Paramètres enregistrés');
      expect(notice).toContain('alertes créées à partir de maintenant');
      expect(notice).toContain("numéros en vigueur au moment de l'envoi");
      expect(text(root.querySelector('[data-testid="value-timeout"]'))).toBe('1 234 s');
      expect(root.querySelector('[data-testid="not-set"]')).toBeNull();
      expect(submit().disabled).toBe(true);
    });

    it('rappelle près du bouton que l’échéance est fixée à la création de l’alerte', async () => {
      await notSetAdmin();

      const effect = text(root.querySelector('form'));
      expect(effect).toContain("l'échéance d'une alerte est fixée à sa création");
      expect(effect).toContain("numéros en vigueur au moment de l'envoi");
    });

    it('ne laisse pas partir deux envois pendant l’enregistrement', async () => {
      await notSetAdmin();
      await fillFirstEntry();

      submit().click();
      await settle();
      submit().click();
      await settle();

      expectPut().flush({ acknowledgementTimeoutSeconds: 45, escalationPhoneNumbers: [] });
    });

    it('reprend la même clé pour un renvoi après une coupure, une nouvelle si les valeurs changent', async () => {
      await notSetAdmin();
      await fillFirstEntry();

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

      await type(TIMEOUT, '46');
      submit().click();
      await settle();
      const third = expectPut();
      expect(third.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
      third.flush({ acknowledgementTimeoutSeconds: 46, escalationPhoneNumbers: ['+221700000010'] });
    });

    it('après une réponse rejouée, relit les paramètres et n’affiche pas les valeurs rejouées', async () => {
      await loadedAdmin();
      await type(TIMEOUT, '9999');
      submit().click();
      await settle();
      expectPut().flush(
        { ...SAMPLE, acknowledgementTimeoutSeconds: 4321 },
        { headers: { 'Idempotent-Replayed': 'true' } },
      );
      await settle();

      expect(text(root.querySelector('[data-testid="value-timeout"]'))).not.toContain('4 321');
      expectGet().flush({ ...SAMPLE, acknowledgementTimeoutSeconds: 2000 });
      await settle();

      expect(text(root.querySelector('[data-testid="notice"]'))).toContain('déjà été enregistrée');
      expect(text(root.querySelector('[data-testid="value-timeout"]'))).toBe('2 000 s');
      expect(input(TIMEOUT).value).toBe('2000');
    });

    it('400 : message en clair, champs refusés signalés, ni message du serveur ni numéro recopiés', async () => {
      await notSetAdmin();
      await fillFirstEntry('45', '700000010');
      const spy = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      const log = vi.spyOn(console, 'log').mockImplementation(() => undefined);

      submit().click();
      await settle();
      expectPut().flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [
            { field: 'acknowledgementTimeoutSeconds', message: 'message-serveur-delai' },
            { field: 'escalationPhoneNumbers[0]', message: 'refus du +221700000010' },
          ],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      const alert = text(root.querySelector('fj-error-alert'));
      expect(alert).toContain('Le serveur a refusé un ou plusieurs champs');
      expect(alert).not.toContain('message-serveur-delai');
      expect(text(root.querySelector(`#${TIMEOUT}-error`))).toContain('Le serveur a refusé');
      expect(input(TIMEOUT).getAttribute('aria-invalid')).toBe('true');
      expect(text(root.querySelector('.phone-set'))).toContain('refusé la liste de numéros');
      expect(root.textContent).not.toContain('700000010 refus');
      expect(root.textContent).not.toContain('+221700000010');
      expect(spy).not.toHaveBeenCalled();
      expect(log).not.toHaveBeenCalled();
    });

    it('422 IDEMPOTENCY_KEY_REUSED : message en français, nouvelle clé au renvoi', async () => {
      await notSetAdmin();
      await fillFirstEntry();

      submit().click();
      await settle();
      const first = expectPut();
      const firstKey = first.request.headers.get('Idempotency-Key');
      first.flush(problem(422, 'IDEMPOTENCY_KEY_REUSED'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      expect(text(root.querySelector('fj-error-alert'))).toContain('ne correspond plus');
      submit().click();
      await settle();
      const second = expectPut();
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
      second.flush({ acknowledgementTimeoutSeconds: 45, escalationPhoneNumbers: [] });
    });

    for (const [status, label] of [
      [403, 'Forbidden'],
      [401, 'Unauthorized'],
    ] as const) {
      it(`${status} à l’enregistrement : message en clair, formulaire vidé, aucun numéro affiché`, async () => {
        await loadedAdmin();
        await type(TIMEOUT, '1235');

        submit().click();
        await settle();
        expectPut().flush(problem(status, status === 403 ? 'FORBIDDEN' : 'UNAUTHENTICATED'), {
          status,
          statusText: label,
        });
        await settle();

        const alert = text(root.querySelector('.state-error'));
        expect(alert).toContain(status === 403 ? "n'a pas le droit" : "session n'est plus valide");
        expect(root.querySelector('form')).toBeNull();
        expect(root.textContent).not.toMatch(/\+?221|70000000|0 00 00/);
        expect(input(TIMEOUT)).toBeNull();
        expect(fixture.componentInstance['form'].getRawValue()).toEqual({
          acknowledgementTimeoutSeconds: '',
          escalationPhoneNumbers: [''],
        });
      });
    }
  });

  describe('affichage des numéros', () => {
    it('formate +221 77 000 00 01 et laisse tout autre texte tel quel', () => {
      expect(formatPhoneNumber('+221770000001')).toBe('+221 77 000 00 01');
      expect(formatPhoneNumber('0770000001')).toBe('0770000001');
    });

    it('les numéros en vigueur s’affichent avec des espaces insécables', async () => {
      await loadedAdmin();

      const item = root.querySelector('[data-testid="value-phones"] li') as HTMLElement;
      expect(item.textContent).toBe('+221\u00a070\u00a0000\u00a000\u00a001');
    });
  });

  describe('validations isolées', () => {
    const control = (value: string) => ({ value }) as Parameters<typeof timeoutValidator>[0];

    it('délai : bornes du contrat, aucune borne haute au-delà de int32', () => {
      expect(timeoutValidator(control('1'))).toBeNull();
      expect(timeoutValidator(control(' 12 '))).toBeNull();
      expect(timeoutValidator(control('2147483647'))).toBeNull();
      expect(timeoutValidator(control(''))).toEqual({ required: true });
      expect(timeoutValidator(control('0'))).toEqual({ min: { min: 1, actual: 0 } });
      expect(timeoutValidator(control('2147483648'))).toEqual({ tooLarge: true });
      expect(timeoutValidator(control('1.5'))).toEqual({ integer: true });
      expect(parseTimeout('007')).toBe(7);
      expect(parseTimeout('0')).toBeNull();
      expect(parseTimeout('1.5')).toBeNull();
    });

    it('numéro : 9 chiffres, indicatif +221 facultatif', () => {
      expect(escalationPhoneValidator(control('700000001'))).toBeNull();
      expect(escalationPhoneValidator(control('+221700000001'))).toBeNull();
      expect(escalationPhoneValidator(control(''))).toEqual({ required: true });
      expect(escalationPhoneValidator(control('70000001'))).toEqual({ phone: true });
      expect(parseEscalationPhone('70 000 00 01')).toBe('+221700000001');
      expect(parseEscalationPhone('12')).toBeNull();
    });

    it('doublons : repère la seconde occurrence, quelle que soit la saisie', () => {
      expect(duplicateIndexes(['700000001', '700000002', '+221700000001', 'abc', 'abc'])).toEqual(
        new Set([2]),
      );
    });
  });

  describe('accès par rôle', () => {
    const item = NAVIGATION.find((entry) => entry.path === 'parametres-escalade');

    it('déclare une entrée de menu et une route pour OPERATOR et ADMIN', () => {
      expect(item?.roles).toEqual(['OPERATOR', 'ADMIN']);
      const route = (routes[0].children ?? []).find((child) => child.path === item?.path);
      expect(route?.data?.['roles']).toEqual(['OPERATOR', 'ADMIN']);
      expect(route?.canActivate).toContain(roleGuard);
      expect(route?.loadComponent).toBeDefined();
    });

    for (const role of BACKOFFICE_ROLES) {
      const allowed = role === 'ADMIN' || role === 'OPERATOR';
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
