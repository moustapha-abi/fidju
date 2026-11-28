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
import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem } from '../../../testing/fleet-fixtures';
import { PaymentSettings } from '../../api/payment.models';
import { routes } from '../../app.routes';
import { roleGuard } from '../../auth/auth.guards';
import { BACKOFFICE_ROLES, BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import { PaymentSettingsPage } from './payment-settings';
import { listingDaysValidator, parseBounded, timeoutValidator } from './payment-settings-format';

const URL = '/api/v1/admin/payment/settings';
const TIMEOUT = 'payment-timeout';
const DAYS = 'payment-listing-days';

/** Valeurs d'exemple des tests : aucune n'est une valeur recommandée. */
const SAMPLE: PaymentSettings = { mobilePaymentTimeoutSeconds: 321, unpaidRideListingDays: 90 };
const NOT_ENTERED: PaymentSettings = {
  mobilePaymentTimeoutSeconds: null,
  unpaidRideListingDays: 90,
};

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Paramètres de paiement', () => {
  let fixture: ComponentFixture<PaymentSettingsPage>;
  let http: HttpTestingController;
  let root: HTMLElement;

  async function render(roles: readonly BackofficeRole[]) {
    TestBed.configureTestingModule({
      imports: [PaymentSettingsPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(roles)),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(PaymentSettingsPage);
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

  function confirmButtons(): HTMLButtonElement[] {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('[data-testid="confirm"] button'));
  }

  async function loaded(roles: readonly BackofficeRole[], settings: PaymentSettings) {
    await render(roles);
    expectGet().flush(settings);
    await settle();
  }

  const loadedAdmin = (settings: PaymentSettings = SAMPLE) => loaded(['ADMIN'], settings);

  afterEach(() => http.verify());

  describe('états', () => {
    it('affiche le chargement tant que la réponse n’est pas arrivée', async () => {
      await render(['ADMIN']);

      expect(root.querySelector('.state-loading')).not.toBeNull();
      expectGet().flush(SAMPLE);
    });

    it('délai à null : affiché « Non saisi », sans valeur ni proposition, champ vide', async () => {
      await loadedAdmin(NOT_ENTERED);

      expect(text(root.querySelector('[data-testid="value-mobilePaymentTimeoutSeconds"]'))).toBe(
        'Non saisi',
      );
      expect(text(root.querySelector('[data-testid="not-set"]'))).toContain(
        "Délai d'attente jamais saisi",
      );
      expect(input(TIMEOUT).value).toBe('');
      expect(input(TIMEOUT).placeholder).toBe('');
      expect(text(root.querySelector('[data-testid="current-values"]'))).not.toMatch(/\d+\s*s\b/);
      expect(text(root.querySelector('[aria-labelledby="form-title"] h2'))).toBe(
        "Saisir le délai d'attente",
      );
      // La durée de séjour, elle, a toujours une valeur lue dans l'API.
      expect(text(root.querySelector('[data-testid="value-unpaidRideListingDays"]'))).toBe(
        '90 jours',
      );
      expect(input(DAYS).value).toBe('90');
      expect(root.querySelector('.state-error')).toBeNull();
    });

    it('délai saisi : valeurs affichées et préremplies', async () => {
      await loadedAdmin({ mobilePaymentTimeoutSeconds: 1234, unpaidRideListingDays: 120 });

      expect(text(root.querySelector('[data-testid="value-mobilePaymentTimeoutSeconds"]'))).toBe(
        '1 234 s',
      );
      expect(text(root.querySelector('[data-testid="value-unpaidRideListingDays"]'))).toBe(
        '120 jours',
      );
      expect(root.querySelector('[data-testid="not-set"]')).toBeNull();
      expect(input(TIMEOUT).value).toBe('1234');
      expect(input(DAYS).value).toBe('120');
    });

    it('une durée de 1 jour s’écrit au singulier', async () => {
      await loadedAdmin({ mobilePaymentTimeoutSeconds: 5, unpaidRideListingDays: 1 });

      expect(text(root.querySelector('[data-testid="value-unpaidRideListingDays"]'))).toBe(
        '1 jour',
      );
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
      expect(input(TIMEOUT).value).toBe('321');
    });

    it('erreur réseau : message en clair et « Réessayer »', async () => {
      await render(['OPERATOR']);
      expectGet().error(new ProgressEvent('error'));
      await settle();

      expect(text(root.querySelector('.state-error'))).toContain('Le serveur ne répond pas');
      expect(root.querySelector('.state-error button')).not.toBeNull();
    });

    it('403 : message d’accès refusé, sans « Réessayer »', async () => {
      await render(['SUPPORT']);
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

  describe('encadré de durée différente de la politique publiée', () => {
    const NOTICE = '[data-testid="differs-notice"]';

    for (const role of BACKOFFICE_ROLES) {
      it(`${role} : voit l’encadré quand la durée enregistrée est 120`, async () => {
        await loaded([role], { mobilePaymentTimeoutSeconds: 321, unpaidRideListingDays: 120 });

        expect(text(root.querySelector(NOTICE))).toBe(
          'Durée différente de celle annoncée par la politique de confidentialité publiée (90 jours).',
        );
      });
    }

    it('pas d’encadré quand la durée enregistrée est 90', async () => {
      await loaded(['SUPPORT'], SAMPLE);

      expect(root.querySelector(NOTICE)).toBeNull();
    });

    it('l’encadré disparaît quand la durée revient à 90', async () => {
      await loadedAdmin({ mobilePaymentTimeoutSeconds: 321, unpaidRideListingDays: 120 });
      await type(DAYS, '90');
      submit().click();
      await settle();
      expectPut().flush(SAMPLE);
      await settle();

      expect(root.querySelector(NOTICE)).toBeNull();
    });
  });

  describe('lecture seule hors administrateur', () => {
    for (const role of ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'] as const) {
      it(`${role} : voit les valeurs, sans formulaire ni bouton d’enregistrement`, async () => {
        await loaded([role], SAMPLE);

        expect(text(root.querySelector('[data-testid="value-mobilePaymentTimeoutSeconds"]'))).toBe(
          '321 s',
        );
        expect(root.querySelector('form')).toBeNull();
        expect(root.querySelector('input')).toBeNull();
        expect(root.querySelector('button[type="submit"]')).toBeNull();
        expect(text(root.querySelector('[data-testid="read-only"]'))).toContain('Lecture seule');
      });
    }

    it('délai non saisi : le dit, sans formulaire', async () => {
      await loaded(['SUPPORT'], NOT_ENTERED);

      expect(text(root.querySelector('[data-testid="value-mobilePaymentTimeoutSeconds"]'))).toBe(
        'Non saisi',
      );
      expect(root.querySelector('[data-testid="not-set"]')).not.toBeNull();
      expect(root.querySelector('form')).toBeNull();
    });
  });

  describe('formulaire de l’administrateur', () => {
    it('première saisie : bouton inactif tant que le délai n’est pas saisi, et le dit', async () => {
      await loadedAdmin(NOT_ENTERED);

      expect(submit().disabled).toBe(true);
      expect(text(root.querySelector('#payment-empty'))).toContain('Renseignez les deux valeurs');
      await type(TIMEOUT, '321');
      expect(submit().disabled).toBe(false);
    });

    it('désactive l’enregistrement quand rien n’a changé, et le dit', async () => {
      await loadedAdmin();

      expect(submit().disabled).toBe(true);
      expect(text(root)).toContain('Modifiez au moins une valeur');
      await type(TIMEOUT, '322');
      expect(submit().disabled).toBe(false);
      await type(TIMEOUT, '321');
      expect(submit().disabled).toBe(true);
    });

    for (const [field, label, value, message] of [
      [TIMEOUT, 'délai', '0', 'au moins 1'],
      [TIMEOUT, 'délai', '-3', 'au moins 1'],
      [TIMEOUT, 'délai', '1,5', 'nombre entier'],
      [TIMEOUT, 'délai', '5e2', 'nombre entier'],
      [TIMEOUT, 'délai', 'abc', 'nombre entier'],
      [TIMEOUT, 'délai', '2147483648', 'trop grand'],
      [DAYS, 'durée', '0', 'au moins 1'],
      [DAYS, 'durée', '365', 'trop grand'],
      [DAYS, 'durée', '12,5', 'nombre entier'],
    ] as const) {
      it(`refuse pour le champ ${label} la valeur « ${value} »`, async () => {
        await loadedAdmin();

        await type(field, value);

        expect(submit().disabled).toBe(true);
        expect(input(field).getAttribute('aria-invalid')).toBe('true');
        expect(text(root.querySelector(`#${field}-error`))).toContain(message);
        submit().click();
        await settle();
        http.expectNone(URL);
      });
    }

    it('refuse un délai vide', async () => {
      await loadedAdmin();

      await type(TIMEOUT, '');

      expect(submit().disabled).toBe(true);
      expect(text(root.querySelector(`#${TIMEOUT}-error`))).toContain('obligatoire');
    });

    it('accepte les bornes du contrat (délai : 1 et 2 147 483 647 ; durée : 1 et 364)', async () => {
      await loadedAdmin(NOT_ENTERED);
      await type(DAYS, '364');
      await type(TIMEOUT, '2147483647');
      expect(submit().disabled).toBe(false);
      await type(TIMEOUT, '1');
      await type(DAYS, '90');
      expect(submit().disabled).toBe(false);

      submit().click();
      await settle();
      // Durée de séjour inchangée : facultative dans le contrat, elle n'est pas envoyée.
      expect(expectPut().request.body).toEqual({ mobilePaymentTimeoutSeconds: 1 });
    });
  });

  describe('confirmation de la durée de séjour', () => {
    it('durée de 90 jours : aucune confirmation, envoi direct avec la clé d’idempotence', async () => {
      await loadedAdmin(NOT_ENTERED);
      await type(TIMEOUT, '321');

      submit().click();
      await settle();

      expect(root.querySelector('[data-testid="confirm"]')).toBeNull();
      const request = expectPut();
      expect(request.request.body).toEqual({ mobilePaymentTimeoutSeconds: 321 });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
      expect(submit().getAttribute('aria-disabled')).toBe('true');
      request.flush({ mobilePaymentTimeoutSeconds: 321, unpaidRideListingDays: 90 });
      await settle();

      expect(text(root.querySelector('[data-testid="notice"]'))).toContain(
        'Paramètres enregistrés',
      );
      expect(text(root.querySelector('[data-testid="value-mobilePaymentTimeoutSeconds"]'))).toBe(
        '321 s',
      );
      expect(root.querySelector('[data-testid="not-set"]')).toBeNull();
    });

    it('durée supérieure à 90 : demande une confirmation avant tout envoi', async () => {
      await loadedAdmin();
      await type(DAYS, '120');

      submit().click();
      await settle();

      http.expectNone(URL);
      const confirm = root.querySelector('[data-testid="confirm"]');
      expect(confirm).not.toBeNull();
      expect(text(confirm)).toContain('Confirmer une durée de séjour de 120 jours');
      expect(text(root.querySelector('[data-testid="confirm-text"]'))).toContain(
        'annonce 90 jours',
      );
      expect(text(root.querySelector('[data-testid="confirm-text"]'))).toContain('réapparaissent');
      expect(text(confirm)).toContain('registre des traitements');
      expect(document.activeElement).toBe(root.querySelector('#confirm-title'));
      expect(root.querySelector('form')).toBeNull();
    });

    it('durée inférieure à 90 : confirmation avec le texte de la sortie de liste', async () => {
      await loadedAdmin();
      await type(DAYS, '30');

      submit().click();
      await settle();

      http.expectNone(URL);
      expect(text(root.querySelector('[data-testid="confirm-text"]'))).toContain('en sortent');
    });

    it('confirmer envoie les deux valeurs, puis annonce l’enregistrement', async () => {
      await loadedAdmin();
      await type(DAYS, '120');
      submit().click();
      await settle();

      const [, yes] = confirmButtons();
      expect(text(yes)).toBe('Confirmer et enregistrer');
      yes.click();
      await settle();

      const request = expectPut();
      expect(request.request.body).toEqual({
        mobilePaymentTimeoutSeconds: 321,
        unpaidRideListingDays: 120,
      });
      request.flush({ ...SAMPLE, unpaidRideListingDays: 120 });
      await settle();

      expect(root.querySelector('[data-testid="confirm"]')).toBeNull();
      expect(text(root.querySelector('[data-testid="notice"]'))).toContain(
        'Paramètres enregistrés',
      );
      expect(text(root.querySelector('[data-testid="value-unpaidRideListingDays"]'))).toBe(
        '120 jours',
      );
    });

    it('« Revenir à la saisie » n’envoie rien et garde la saisie', async () => {
      await loadedAdmin();
      await type(DAYS, '120');
      submit().click();
      await settle();

      const [back] = confirmButtons();
      expect(text(back)).toBe('Revenir à la saisie');
      back.click();
      await settle();

      http.expectNone(URL);
      expect(root.querySelector('[data-testid="confirm"]')).toBeNull();
      expect(input(DAYS).value).toBe('120');
    });

    it('durée déjà enregistrée (120) laissée telle quelle : ni confirmation, ni envoi de la durée', async () => {
      await loadedAdmin({ mobilePaymentTimeoutSeconds: 321, unpaidRideListingDays: 120 });
      await type(TIMEOUT, '400');

      submit().click();
      await settle();

      expect(root.querySelector('[data-testid="confirm"]')).toBeNull();
      const request = expectPut();
      expect(request.request.body).toEqual({ mobilePaymentTimeoutSeconds: 400 });
      request.flush({ mobilePaymentTimeoutSeconds: 400, unpaidRideListingDays: 120 });
    });

    it('durée déjà enregistrée (120) changée pour une autre valeur différente de 90 : confirmation', async () => {
      await loadedAdmin({ mobilePaymentTimeoutSeconds: 321, unpaidRideListingDays: 120 });
      await type(DAYS, '150');

      submit().click();
      await settle();

      http.expectNone(URL);
      expect(text(root.querySelector('#confirm-title'))).toContain('150 jours');
    });

    it('retour de la durée à 90 depuis 120 : aucune confirmation, 90 envoyé', async () => {
      await loadedAdmin({ mobilePaymentTimeoutSeconds: 321, unpaidRideListingDays: 120 });
      await type(DAYS, '90');

      submit().click();
      await settle();

      expect(root.querySelector('[data-testid="confirm"]')).toBeNull();
      const request = expectPut();
      expect(request.request.body).toEqual({
        mobilePaymentTimeoutSeconds: 321,
        unpaidRideListingDays: 90,
      });
      request.flush(SAMPLE);
    });

    it('une durée de 1 jour s’écrit au singulier dans toute la confirmation', async () => {
      await loadedAdmin();
      await type(DAYS, '1');

      submit().click();
      await settle();

      expect(text(root.querySelector('#confirm-title'))).toBe(
        'Confirmer une durée de séjour de 1 jour',
      );
      expect(text(root.querySelector('[data-testid="confirm-text"]'))).toContain(
        'passe de 90 à 1 jour',
      );
      expect(text(root.querySelector('[data-testid="confirm-policy"]'))).toBe(
        'Ne confirmez que si la politique de confidentialité et le registre des traitements ont déjà été mis à jour pour 1 jour.',
      );
    });

    it('la confirmation pose la condition de la mise à jour de la politique et du registre', async () => {
      await loadedAdmin();
      await type(DAYS, '120');

      submit().click();
      await settle();

      expect(text(root.querySelector('[data-testid="confirm-policy"]'))).toBe(
        'Ne confirmez que si la politique de confidentialité et le registre des traitements ont déjà été mis à jour pour 120 jours.',
      );
    });

    it('plus de 90 jours : dit que départ, arrivée et numéro du client redeviennent visibles', async () => {
      await loadedAdmin();
      await type(DAYS, '120');

      submit().click();
      await settle();

      expect(text(root.querySelector('[data-testid="confirm-text"]'))).toContain(
        "Leurs points de départ et d'arrivée précis et le numéro du client redeviennent visibles de l'opérateur, du gestionnaire de flotte, du support et de l'administrateur.",
      );
    });

    it('moins de 90 jours : pas de phrase sur la visibilité des données', async () => {
      await loadedAdmin();
      await type(DAYS, '30');

      submit().click();
      await settle();

      expect(text(root.querySelector('[data-testid="confirm-text"]'))).not.toContain(
        'redeviennent visibles',
      );
    });

    describe('effet annoncé : comparé à la durée en vigueur, pas à 90', () => {
      const VISIBLE = 'redeviennent visibles';
      async function confirmFor(current: number, entered: string) {
        await loadedAdmin({ mobilePaymentTimeoutSeconds: 321, unpaidRideListingDays: current });
        await type(DAYS, entered);
        submit().click();
        await settle();
        http.expectNone(URL);
        return text(root.querySelector('[data-testid="confirm-text"]'));
      }

      it('30 → 60 : des courses réapparaissent, avec la visibilité des données', async () => {
        const t = await confirmFor(30, '60');
        expect(t).toContain('annonce 90 jours');
        expect(t).toContain('passe de 30 à 60 jours');
        expect(t).toContain('réapparaissent');
        expect(t).toContain(VISIBLE);
        expect(t).not.toContain('en sortent');
      });

      it('150 → 120 : des courses sortent de la liste', async () => {
        const t = await confirmFor(150, '120');
        expect(t).toContain('passe de 150 à 120 jours');
        expect(t).toContain('en sortent');
        expect(t).not.toContain('réapparaissent');
        expect(t).not.toContain(VISIBLE);
      });

      it('90 → 120 : réapparition, inchangé', async () => {
        const t = await confirmFor(90, '120');
        expect(t).toContain('réapparaissent');
        expect(t).toContain(VISIBLE);
      });

      it('90 → 60 : sortie, inchangé', async () => {
        const t = await confirmFor(90, '60');
        expect(t).toContain('en sortent');
        expect(t).not.toContain(VISIBLE);
      });

      it('120 → 90 : aucune confirmation', async () => {
        await loadedAdmin({ mobilePaymentTimeoutSeconds: 321, unpaidRideListingDays: 120 });
        await type(DAYS, '90');
        submit().click();
        await settle();
        expect(root.querySelector('[data-testid="confirm"]')).toBeNull();
        expectPut().flush(SAMPLE);
      });
    });

    it('ne laisse pas partir deux envois pendant l’enregistrement', async () => {
      await loadedAdmin();
      await type(DAYS, '120');
      submit().click();
      await settle();

      const [, yes] = confirmButtons();
      yes.click();
      await settle();
      yes.click();
      await settle();

      expectPut().flush({ ...SAMPLE, unpaidRideListingDays: 120 });
    });
  });

  describe('erreurs et rejeu', () => {
    async function send(days: string) {
      await type(TIMEOUT, '400');
      await type(DAYS, days);
      submit().click();
      await settle();
    }

    it('reprend la même clé pour un renvoi après une coupure, une nouvelle si les valeurs changent', async () => {
      await loadedAdmin();
      await send('90');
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

      await type(TIMEOUT, '401');
      submit().click();
      await settle();
      const third = expectPut();
      expect(third.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
      third.flush({ mobilePaymentTimeoutSeconds: 401, unpaidRideListingDays: 90 });
    });

    it('400 : message en clair, champs refusés signalés, messages du serveur non recopiés', async () => {
      await loadedAdmin();
      await send('90');

      expectPut().flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'mobilePaymentTimeoutSeconds', message: 'Texte brut du serveur' }],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      expect(text(root.querySelector('fj-error-alert'))).toContain('refusé un ou plusieurs champs');
      expect(text(root)).not.toContain('Texte brut du serveur');
      expect(input(TIMEOUT).getAttribute('aria-invalid')).toBe('true');
      expect(text(root.querySelector(`#${TIMEOUT}-error`))).toContain('Le serveur a refusé');
      expect(document.activeElement).toBe(root.querySelector('fj-error-alert .alert'));
    });

    it('400 depuis la confirmation : retour à la saisie avec le champ refusé signalé', async () => {
      await loadedAdmin();
      await send('120');
      confirmButtons()[1].click();
      await settle();

      expectPut().flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'unpaidRideListingDays', message: 'x' }],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      expect(root.querySelector('[data-testid="confirm"]')).toBeNull();
      expect(input(DAYS).getAttribute('aria-invalid')).toBe('true');
      expect(text(root.querySelector('fj-error-alert'))).toContain('refusé un ou plusieurs champs');
    });

    it('403 à l’enregistrement : message en clair', async () => {
      await loadedAdmin();
      await send('90');
      expectPut().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(root.querySelector('fj-error-alert'))).toContain("n'a pas le droit");
    });

    it('401 à l’enregistrement : message de session expirée', async () => {
      await loadedAdmin();
      await send('90');
      expectPut().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      await settle();

      expect(text(root.querySelector('fj-error-alert'))).toContain("session n'est plus valide");
    });

    it('422 IDEMPOTENCY_KEY_REUSED : message en français, nouvelle clé au renvoi', async () => {
      await loadedAdmin();
      await send('90');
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
      second.flush({ mobilePaymentTimeoutSeconds: 400, unpaidRideListingDays: 90 });
    });

    it('après une réponse rejouée, relit les paramètres et n’affiche pas les valeurs rejouées', async () => {
      await loadedAdmin();
      await send('90');
      expectPut().flush(
        { mobilePaymentTimeoutSeconds: 777, unpaidRideListingDays: 90 },
        { headers: { 'Idempotent-Replayed': 'true' } },
      );
      await settle();

      expect(
        text(root.querySelector('[data-testid="value-mobilePaymentTimeoutSeconds"]')),
      ).not.toContain('777');
      expect(submit().disabled).toBe(true);
      expectGet().flush({ mobilePaymentTimeoutSeconds: 500, unpaidRideListingDays: 90 });
      await settle();

      expect(text(root.querySelector('[data-testid="notice"]'))).toContain('déjà été enregistrée');
      expect(text(root.querySelector('[data-testid="value-mobilePaymentTimeoutSeconds"]'))).toBe(
        '500 s',
      );
      expect(input(TIMEOUT).value).toBe('500');
    });
  });

  describe('validation d’une valeur', () => {
    const check = (validator: typeof timeoutValidator, value: string) =>
      validator({ value } as Parameters<typeof timeoutValidator>[0]);

    it('applique les bornes du contrat, sans plafond inventé', () => {
      expect(check(timeoutValidator, '1')).toBeNull();
      expect(check(timeoutValidator, ' 12 ')).toBeNull();
      expect(check(timeoutValidator, '2147483647')).toBeNull();
      expect(check(timeoutValidator, '')).toEqual({ required: true });
      expect(check(timeoutValidator, '0')).toEqual({ min: { min: 1, actual: 0 } });
      expect(check(timeoutValidator, '2147483648')).toEqual({ tooLarge: true });
      expect(check(timeoutValidator, '1.5')).toEqual({ integer: true });
      expect(check(listingDaysValidator, '364')).toBeNull();
      expect(check(listingDaysValidator, '365')).toEqual({ tooLarge: true });
      expect(parseBounded('007', { min: 1, max: 364 })).toBe(7);
      expect(parseBounded('0', { min: 1, max: 364 })).toBeNull();
      expect(parseBounded('365', { min: 1, max: 364 })).toBeNull();
      expect(parseBounded('1.5', { min: 1, max: 364 })).toBeNull();
    });
  });

  describe('accès par rôle', () => {
    const item = NAVIGATION.find((entry) => entry.path === 'parametres-paiement');

    it('déclare une entrée de menu pour les quatre rôles du back-office (lecture)', () => {
      expect(item?.roles).toEqual(BACKOFFICE_ROLES);
      const route = (routes[0].children ?? []).find((child) => child.path === item?.path);
      expect(route?.data?.['roles']).toEqual(BACKOFFICE_ROLES);
      expect(route?.canActivate).toContain(roleGuard);
      expect(route?.loadComponent).toBeDefined();
    });

    for (const role of BACKOFFICE_ROLES) {
      it(`ouvre la route au rôle ${role}`, () => {
        TestBed.configureTestingModule({
          providers: [provideRouter([]), provideFakeAuth(new FakeAuthService([role]))],
        });
        const route = { data: { roles: item?.roles } } as unknown as ActivatedRouteSnapshot;

        const result = TestBed.runInInjectionContext(() =>
          roleGuard(route, {} as RouterStateSnapshot),
        );

        expect(result).toBe(true);
        expect(result).not.toBeInstanceOf(UrlTree);
      });
    }

    it('refuse la route sans rôle du back-office', () => {
      TestBed.configureTestingModule({
        providers: [provideRouter([]), provideFakeAuth(new FakeAuthService([]))],
      });
      const route = { data: { roles: item?.roles } } as unknown as ActivatedRouteSnapshot;

      const result = TestBed.runInInjectionContext(() =>
        roleGuard(route, {} as RouterStateSnapshot),
      );

      expect(result).toBeInstanceOf(UrlTree);
    });
  });
});
