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
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { Accounts } from '../accounts';
import { CREATABLE_ROLES } from './account-form';

const USERS_URL = '/api/v1/admin/users';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Compte déjà présent dans la liste. */
const EXISTING = user();

/** Opératrice créée par le volet (données fictives, courriel en `example.invalid`). */
const CREATED_OPERATOR = user({
  id: '0193f0c2-0000-7000-8000-0000000000d1',
  phoneNumber: '+221770000021',
  email: 'awa.demo@example.invalid',
  firstName: 'Awa',
  lastName: 'Démo',
  roles: ['OPERATOR', 'SUPPORT'],
  driverProfile: null,
  createdAt: '2026-11-05T09:00:00Z',
});

/** Chauffeur créé par le volet. */
const CREATED_DRIVER = user({
  id: '0193f0c2-0000-7000-8000-0000000000d2',
  phoneNumber: '+221770000022',
  firstName: 'Ousmane',
  lastName: 'Démo',
  roles: ['DRIVER'],
  driverProfile: { employeeNumber: 'CH-DEMO-04', licenseNumber: 'PERMIS-DEMO-04' },
  createdAt: '2026-11-05T09:05:00Z',
});

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Comptes : création d’un compte', () => {
  let fixture: ComponentFixture<Accounts>;
  let http: HttpTestingController;
  let root: HTMLElement;

  async function render(roles: readonly BackofficeRole[] = ['ADMIN']) {
    TestBed.configureTestingModule({
      imports: [Accounts],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(roles)),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Accounts);
    root = fixture.nativeElement as HTMLElement;
    await settle();
    expectList().flush({ items: [EXISTING], nextCursor: null });
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectList(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === USERS_URL);
  }

  function expectCreate(): TestRequest {
    return http.expectOne((r) => r.method === 'POST' && r.url === USERS_URL);
  }

  function button(label: string, scope: ParentNode = root): HTMLButtonElement {
    const found = Array.from(scope.querySelectorAll('button')).find((item) => text(item) === label);
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  function opener(): HTMLButtonElement | null {
    return root.querySelector('[data-testid="accounts-create"]');
  }

  function drawer(): HTMLDialogElement {
    const dialog = root.querySelector('dialog');
    if (!dialog) {
      throw new Error('Volet fermé');
    }
    return dialog;
  }

  function field(id: string): HTMLInputElement {
    return drawer().querySelector(`#${id}`) as HTMLInputElement;
  }

  function roleBox(role: string): HTMLInputElement | null {
    return drawer().querySelector(`#account-role-${role}`);
  }

  async function open() {
    const target = opener();
    if (!target) {
      throw new Error('Bouton « Créer un compte » absent');
    }
    target.focus();
    target.click();
    await settle();
  }

  async function type(id: string, value: string) {
    const input = field(id);
    input.value = value;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('blur'));
    await settle();
  }

  async function check(role: string, checked = true) {
    const box = roleBox(role);
    if (!box) {
      throw new Error(`Case absente : ${role}`);
    }
    if (box.checked !== checked) {
      box.click();
    }
    await settle();
  }

  async function submit() {
    drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
    await settle();
  }

  /** Opératrice et support client, avec courriel. */
  async function fillOperator() {
    await open();
    await type('account-first-name', ' Awa ');
    await type('account-last-name', 'Démo');
    await type('account-phone', '77 000 00 21');
    await type('account-email', 'awa.demo@example.invalid');
    await check('OPERATOR');
    await check('SUPPORT');
  }

  /** Chauffeur, sans courriel. */
  async function fillDriver() {
    await open();
    await type('account-first-name', 'Ousmane');
    await type('account-last-name', 'Démo');
    await type('account-phone', '+221 77 000 00 22');
    await check('DRIVER');
    await type('account-employee-number', 'CH-DEMO-04');
    await type('account-license-number', 'PERMIS-DEMO-04');
  }

  afterEach(() => http.verify());

  describe('accès', () => {
    it('propose « Créer un compte » à l’administrateur (x-roles de createUser)', async () => {
      await render(['ADMIN']);
      expect(text(opener())).toBe('Créer un compte');
    });

    it.each<BackofficeRole>(['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'])(
      'ne le propose pas à %s',
      async (role) => {
        await render([role]);
        expect(opener()).toBeNull();
      },
    );
  });

  describe('formulaire', () => {
    it('ouvre un volet vide, le focus sur le prénom, sans clé de traduction brute', async () => {
      await render();
      await open();

      expect(text(drawer().querySelector('.drawer-title'))).toBe('Nouveau compte');
      expect(document.activeElement).toBe(field('account-first-name'));
      for (const id of [
        'account-first-name',
        'account-last-name',
        'account-phone',
        'account-email',
      ]) {
        expect(field(id).value).toBe('');
      }
      expect(drawer().textContent).not.toMatch(/accounts\.|form\.|common\./);
      // Français seul (ADR 0057) : aucun choix de langue, ni « Wolof » nulle part.
      expect(drawer().querySelector('#account-language')).toBeNull();
      expect(drawer().querySelector('option')).toBeNull();
      expect(drawer().textContent).not.toMatch(/Wolof|Langue/);
      // Libellés reliés aux champs.
      for (const id of [
        'account-first-name',
        'account-last-name',
        'account-phone',
        'account-email',
      ]) {
        expect(drawer().querySelector(`label[for="${id}"]`)).not.toBeNull();
      }
    });

    it('propose les rôles Chauffeur, Opérateur, Gestionnaire et Support, jamais Administrateur', async () => {
      await render();
      await open();

      const boxes = Array.from(
        drawer().querySelectorAll<HTMLInputElement>(
          '[data-testid="account-roles"] input[type="checkbox"]',
        ),
      );
      expect(boxes.map((box) => box.id)).toEqual(
        ['DRIVER', 'OPERATOR', 'FLEET_MANAGER', 'SUPPORT'].map((role) => `account-role-${role}`),
      );
      expect(CREATABLE_ROLES).not.toContain('ADMIN');
      expect(roleBox('ADMIN')).toBeNull();
      // Le rôle n'est cité que par l'aide, qui dit qu'il ne s'attribue pas ici.
      expect(text(drawer().querySelector('#account-roles-help'))).toBe(
        "Cochez au moins un rôle. Le rôle Administrateur ne s'attribue pas depuis cet écran.",
      );
      const labels = boxes.map((box) => text(box.closest('label')));
      expect(labels).toEqual([
        'Chauffeur',
        "Opérateur d'exploitation",
        'Gestionnaire de flotte',
        'Support client',
      ]);
    });

    it('ne demande aucun mot de passe et dit où il se définit', async () => {
      await render();
      await open();

      expect(drawer().querySelector('input[type="password"]')).toBeNull();
      // Texte brut : l'espace insécable devant « : » est vérifiée (typographie française).
      expect(
        drawer().querySelector('[data-testid="account-password-help"]')?.textContent?.trim(),
      ).toBe(
        "Aucun mot de passe n'est saisi ici\u00a0: le mot de passe initial se définit dans Keycloak, en dehors du back-office.",
      );
    });

    it('demande matricule et permis seulement avec le rôle Chauffeur coché', async () => {
      await render();
      await open();
      expect(drawer().querySelector('[data-testid="account-driver-profile"]')).toBeNull();

      await check('DRIVER');
      const profile = drawer().querySelector('[data-testid="account-driver-profile"]');
      expect(text(profile?.querySelector('legend'))).toBe('Profil chauffeur');
      expect(field('account-employee-number')).not.toBeNull();
      expect(field('account-license-number')).not.toBeNull();
      expect(field('account-employee-number').getAttribute('aria-describedby')).toContain(
        'account-employee-number-help',
      );

      await check('DRIVER', false);
      expect(drawer().querySelector('[data-testid="account-driver-profile"]')).toBeNull();
    });

    it('refuse un envoi incomplet sans appeler le serveur, focus sur le premier champ', async () => {
      await render();
      await open();
      await submit();

      expect(field('account-first-name').getAttribute('aria-invalid')).toBe('true');
      expect(document.activeElement).toBe(field('account-first-name'));
      expect(text(drawer().querySelector('#account-roles-error'))).toBe('Cochez au moins un rôle.');
      expect(roleBox('DRIVER')?.getAttribute('aria-invalid')).toBe('true');
      http.expectNone((r) => r.method === 'POST');
    });

    it('exige matricule et permis avec le rôle Chauffeur', async () => {
      await render();
      await open();
      await type('account-first-name', 'Ousmane');
      await type('account-last-name', 'Démo');
      await type('account-phone', '770000022');
      await check('DRIVER');
      await submit();

      expect(document.activeElement).toBe(field('account-employee-number'));
      expect(text(drawer().querySelector('#account-employee-number-error'))).toBe(
        'Ce champ est obligatoire.',
      );
      expect(text(drawer().querySelector('#account-license-number-error'))).toBe(
        'Ce champ est obligatoire.',
      );
      http.expectNone((r) => r.method === 'POST');
    });

    it('contrôle seulement les formes du contrat et du cœur', async () => {
      await render();
      await open();

      // Numéro : 9 chiffres après +221 (espaces et indicatif tolérés).
      await type('account-phone', '77 000 00');
      expect(text(drawer().querySelector('#account-phone-error'))).toBe(
        "Saisissez les 9 chiffres du numéro, sans l'indicatif +221.",
      );
      await type('account-phone', '+221 77 000 00 21');
      expect(drawer().querySelector('#account-phone-error')).toBeNull();

      // Courriel facultatif : une arobase, sans espace.
      await type('account-email', 'awa demo@example');
      expect(text(drawer().querySelector('#account-email-error'))).toContain('arobase');
      await type('account-email', '');
      expect(drawer().querySelector('#account-email-error')).toBeNull();

      // Longueurs du contrat.
      expect(field('account-first-name').getAttribute('maxlength')).toBe('100');
      expect(field('account-last-name').getAttribute('maxlength')).toBe('100');
      expect(field('account-email').getAttribute('maxlength')).toBe('254');

      // Matricule : identifiant de connexion, sans espace au début ni à la fin.
      await check('DRIVER');
      expect(field('account-employee-number').getAttribute('maxlength')).toBe('50');
      expect(field('account-license-number').getAttribute('maxlength')).toBe('50');
      await type('account-employee-number', ' CH-DEMO-04');
      expect(text(drawer().querySelector('#account-employee-number-error'))).toBe(
        'Retirez les espaces au début et à la fin.',
      );
      await type('account-employee-number', '   ');
      expect(text(drawer().querySelector('#account-employee-number-error'))).toBe(
        'Ce champ est obligatoire.',
      );
    });

    it('se ferme par Échap, le focus revenant à « Créer un compte », et se rouvre vide', async () => {
      await render();
      await open();
      await type('account-first-name', 'Awa');

      const escape = new Event('cancel', { cancelable: true });
      drawer().dispatchEvent(escape);
      await settle();
      expect(escape.defaultPrevented).toBe(true);
      expect(root.querySelector('dialog')).toBeNull();
      expect(document.activeElement).toBe(opener());

      await open();
      expect(field('account-first-name').value).toBe('');
      button('Annuler', drawer()).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
    });
  });

  describe('envoi', () => {
    it('envoie un compte back-office sans profil chauffeur, puis relit la liste', async () => {
      await render();
      // Un filtre appliqué : il est effacé après la création.
      const role = root.querySelector('#account-role') as HTMLSelectElement;
      role.value = 'DRIVER';
      role.dispatchEvent(new Event('change'));
      root.querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      expectList().flush({ items: [EXISTING], nextCursor: null });
      await settle();

      await fillOperator();
      await submit();

      const request = expectCreate();
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      expect(request.request.body).toEqual({
        phoneNumber: '+221770000021',
        email: 'awa.demo@example.invalid',
        firstName: 'Awa',
        lastName: 'Démo',
        language: 'fr',
        roles: ['OPERATOR', 'SUPPORT'],
      });
      // Enregistrement : volet bloqué, bouton occupé, même libellé que l'annonce du volet.
      expect(button('Fermer', drawer()).disabled).toBe(true);
      expect(button('Annuler', drawer()).disabled).toBe(true);
      const submitButton = drawer().querySelector('button[type="submit"]');
      expect(submitButton?.getAttribute('aria-disabled')).toBe('true');
      expect(text(submitButton)).toBe('Enregistrement en cours…');
      expect(text(drawer().querySelector('[data-fj-drawer-status]'))).toBe(
        'Enregistrement en cours…',
      );
      // Un second envoi pendant l'enregistrement ne part pas.
      await submit();
      http.expectNone((r) => r.method === 'POST');

      request.flush(CREATED_OPERATOR, { status: 201, statusText: 'Created' });
      await settle();

      // Volet fermé, annonce de la page, focus rendu au bouton, liste relue sans filtre.
      expect(root.querySelector('dialog')).toBeNull();
      expect(document.activeElement).toBe(opener());
      const notice = root.querySelector('[data-testid="accounts-notice"]');
      expect(notice?.getAttribute('role')).toBe('status');
      expect(notice?.getAttribute('aria-live')).toBe('polite');
      expect(text(notice)).toBe('Compte créé. Il apparaît en tête de la liste, sans filtre.');
      expect((root.querySelector('#account-role') as HTMLSelectElement).value).toBe('');
      const reload = expectList();
      expect(reload.request.params.has('role')).toBe(false);
      expect(reload.request.params.has('enabled')).toBe(false);
      reload.flush({ items: [CREATED_OPERATOR, EXISTING], nextCursor: null });
      await settle();

      const names = Array.from(root.querySelectorAll('[data-testid="account-name"]')).map(text);
      expect(names).toEqual(['Awa Démo', 'Aliou Démo']);
    });

    it('envoie le profil chauffeur avec le rôle Chauffeur, sans courriel vide, la langue étant `fr`', async () => {
      await render();
      await fillDriver();
      await submit();

      const request = expectCreate();
      expect(request.request.body).toEqual({
        phoneNumber: '+221770000022',
        firstName: 'Ousmane',
        lastName: 'Démo',
        language: 'fr',
        roles: ['DRIVER'],
        driverProfile: { employeeNumber: 'CH-DEMO-04', licenseNumber: 'PERMIS-DEMO-04' },
      });
      request.flush(CREATED_DRIVER, { status: 201, statusText: 'Created' });
      await settle();
      expectList().flush({ items: [CREATED_DRIVER, EXISTING], nextCursor: null });
      await settle();
      expect(text(root.querySelector('[data-testid="account-employee-number"]'))).toBe(
        'CH-DEMO-04',
      );
    });

    it('n’envoie pas le profil chauffeur saisi puis décoché', async () => {
      await render();
      await fillDriver();
      await check('OPERATOR');
      await check('DRIVER', false);
      await submit();

      const request = expectCreate();
      expect(request.request.body.roles).toEqual(['OPERATOR']);
      expect('driverProfile' in request.request.body).toBe(false);
      request.flush(CREATED_OPERATOR, { status: 201, statusText: 'Created' });
      await settle();
      expectList().flush({ items: [], nextCursor: null });
    });

    it('renvoie la même clé après une coupure, et relit la liste à la fermeture', async () => {
      await render();
      await fillOperator();
      await submit();
      const first = expectCreate();
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      const alert = drawer().querySelector('[data-fj-error-alert]');
      expect(text(alert)).toBe('Le serveur ne répond pas. Vérifiez la connexion, puis réessayez.');
      expect(document.activeElement).toBe(alert);
      // Une seule annonce de l'échec : le message qui prend le focus.
      expect(text(drawer().querySelector('[data-fj-drawer-status]'))).toBe('');
      expect(drawer().querySelectorAll('[data-fj-error-alert]')).toHaveLength(1);

      await submit();
      const second = expectCreate();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      expect(second.request.body).toEqual(first.request.body);
      second.flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Server Error' });
      await settle();

      // Le compte a pu être créé : la liste est relue à la fermeture du volet.
      button('Fermer', drawer()).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      expectList().flush({ items: [CREATED_OPERATOR, EXISTING], nextCursor: null });
    });

    it('change de clé quand la saisie change après une coupure', async () => {
      await render();
      await fillOperator();
      await submit();
      const first = expectCreate();
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      await type('account-last-name', 'Démo-Diallo');
      await submit();
      const second = expectCreate();
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(key);
      second.flush(CREATED_OPERATOR, { status: 201, statusText: 'Created' });
      await settle();
      expectList().flush({ items: [CREATED_OPERATOR], nextCursor: null });
    });
  });

  describe('refus', () => {
    it('400 : signale les champs refusés sans recopier les messages du serveur', async () => {
      await render();
      await fillDriver();
      await submit();
      const first = expectCreate();
      const key = first.request.headers.get('Idempotency-Key');
      first.flush(
        problem(400, 'VALIDATION_ERROR', {
          detail: 'Champ +221770000022 invalide',
          errors: [
            { field: 'lastName', message: 'Démo refusé (+221770000022)' },
            { field: 'driverProfile.licenseNumber', message: 'PERMIS-DEMO-04 refusé' },
          ],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      const alert = drawer().querySelector('[data-fj-error-alert]');
      expect(text(alert)).toBe(
        'Le serveur a refusé un ou plusieurs champs. Corrigez-les, puis réessayez.',
      );
      expect(document.activeElement).toBe(alert);
      expect(field('account-last-name').getAttribute('aria-invalid')).toBe('true');
      expect(field('account-license-number').getAttribute('aria-invalid')).toBe('true');
      expect(field('account-first-name').getAttribute('aria-invalid')).toBe('false');
      expect(text(drawer().querySelector('#account-last-name-error'))).toBe(
        'Le serveur a refusé ce champ. Vérifiez-le, puis réessayez.',
      );
      for (const node of Array.from(drawer().querySelectorAll('.alert, .field-error'))) {
        expect(node.textContent).not.toContain('770000022');
        expect(node.textContent).not.toContain('refusé (');
        expect(node.textContent).not.toContain('PERMIS-DEMO-04');
      }

      // La correction efface la marque ; un refus mémorisé fait partir une nouvelle clé.
      await type('account-last-name', 'Diallo');
      expect(field('account-last-name').getAttribute('aria-invalid')).toBe('false');
      await submit();
      const second = expectCreate();
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(key);
      second.flush(CREATED_DRIVER, { status: 201, statusText: 'Created' });
      await settle();
      expectList().flush({ items: [CREATED_DRIVER], nextCursor: null });
    });

    it('409 : un matricule déjà utilisé est signalé sous son champ, qui prend le focus', async () => {
      await render();
      await fillDriver();
      await submit();
      expectCreate().flush(
        problem(409, 'EMPLOYEE_NUMBER_ALREADY_EXISTS', { detail: 'CH-DEMO-04 existe' }),
        { status: 409, statusText: 'Conflict' },
      );
      await settle();

      const input = field('account-employee-number');
      expect(input.getAttribute('aria-invalid')).toBe('true');
      expect(document.activeElement).toBe(input);
      expect(text(drawer().querySelector('#account-employee-number-error'))).toBe(
        "Ce matricule est déjà l'identifiant d'un autre chauffeur. Saisissez-en un autre.",
      );
      // Une seule annonce : pas de message général en plus du message du champ.
      expect(drawer().querySelector('[data-fj-error-alert]')).toBeNull();
      expect(text(drawer().querySelector('[data-fj-drawer-status]'))).toBe('');
      expect(drawer().textContent).not.toContain('existe');
    });

    it('409 : un numéro ou un courriel déjà utilisé est expliqué en clair', async () => {
      await render();
      await fillOperator();
      await submit();
      expectCreate().flush(problem(409, 'USER_ALREADY_EXISTS'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      const alert = drawer().querySelector('[data-fj-error-alert]');
      expect(text(alert)).toBe(
        "Un autre compte utilise déjà ce numéro de téléphone ou ce courriel. Vérifiez-les dans la liste des comptes, ou saisissez-en d'autres.",
      );
      expect(document.activeElement).toBe(alert);
      expect(field('account-phone').getAttribute('aria-invalid')).toBe('true');
      expect(field('account-email').getAttribute('aria-invalid')).toBe('true');
      expect(text(drawer().querySelector('#account-phone-error'))).toBe(
        'Ce numéro ou ce courriel est déjà utilisé par un autre compte.',
      );
    });

    it('422 : le profil chauffeur exigé est expliqué', async () => {
      await render();
      await fillDriver();
      await submit();
      expectCreate().flush(problem(422, 'DRIVER_PROFILE_REQUIRED'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toBe(
        'Le rôle Chauffeur exige un matricule et un numéro de permis. Complétez le profil chauffeur, puis réessayez.',
      );
      expect(field('account-employee-number').getAttribute('aria-invalid')).toBe('true');
    });

    it('422 : un numéro refusé par le serveur est signalé sous son champ', async () => {
      await render();
      await fillOperator();
      await submit();
      expectCreate().flush(
        problem(422, 'INVALID_PHONE_NUMBER', { detail: '+221770000021 invalide' }),
        { status: 422, statusText: 'Unprocessable Entity' },
      );
      await settle();

      expect(field('account-phone').getAttribute('aria-invalid')).toBe('true');
      expect(drawer().querySelector('#account-phone-error')?.textContent?.trim()).toBe(
        "Le serveur a refusé ce numéro\u00a0: ce n'est pas un numéro sénégalais valide.",
      );
      expect(drawer().textContent).not.toContain('770000021');
    });

    it('403 : le refus de droit est dit en clair, sans réessai ni relecture', async () => {
      await render();
      await fillOperator();
      await submit();
      expectCreate().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toBe(
        "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
      );
      button('Fermer', drawer()).click();
      await settle();
      expect(root.querySelector('dialog')).toBeNull();
      // Refus certain : aucune relecture de la liste.
      http.expectNone((r) => r.method === 'GET' && r.url === USERS_URL);
    });
  });
});
