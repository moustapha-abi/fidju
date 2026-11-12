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
import { accountUpdateBody } from '../account-form/account-form';
import { Accounts } from '../accounts';

const USERS_URL = '/api/v1/admin/users';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Chauffeur actif, avec son profil et un courriel fictif. */
const DRIVER = user({ email: 'aliou.demo@example.invalid' });

/** Opératrice sans profil chauffeur ni courriel. */
const OPERATOR = user({
  id: '0193f0c2-0000-7000-8000-0000000000c3',
  phoneNumber: '+221770000013',
  firstName: 'Awa',
  lastName: 'Démo',
  roles: ['OPERATOR'],
  driverProfile: null,
  createdAt: '2026-11-01T09:00:00Z',
});

/** Gestionnaire de flotte et administratrice : le rôle Administrateur est gardé. */
const ADMIN = user({
  id: '0193f0c2-0000-7000-8000-0000000000c4',
  phoneNumber: '+221770000014',
  firstName: 'Fatou',
  lastName: 'Démo',
  roles: ['FLEET_MANAGER', 'ADMIN'],
  driverProfile: null,
  createdAt: '2026-10-30T09:00:00Z',
});

/** Texte affiché, espaces insécables de la typographie française ramenées à des espaces. */
function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Comptes : modification d’un compte', () => {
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

  function expectPatch(userId: string): TestRequest {
    return http.expectOne((r) => r.method === 'PATCH' && r.url === `${USERS_URL}/${userId}`);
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

  function input(id: string): HTMLInputElement {
    const found = drawer().querySelector<HTMLInputElement>(`#${id}`);
    if (!found) {
      throw new Error(`Champ introuvable : ${id}`);
    }
    return found;
  }

  function errorAlert(): HTMLElement | null {
    return drawer().querySelector<HTMLElement>('[data-fj-error-alert]');
  }

  function drawerStatus(): string {
    return text(drawer().querySelector('[data-fj-drawer-status]'));
  }

  async function type(id: string, value: string) {
    const field = input(id);
    field.value = value;
    field.dispatchEvent(new Event('input'));
    field.dispatchEvent(new Event('blur'));
    await settle();
  }

  async function toggle(role: string) {
    input(`account-role-${role}`).click();
    await settle();
  }

  async function click(target: HTMLButtonElement) {
    target.focus();
    target.click();
    await settle();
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

  async function openEdit(served: User) {
    await openDetail(served);
    await click(button('Modifier le compte', drawer()));
  }

  async function submit() {
    await click(byTestId('account-form-submit', drawer()) as HTMLButtonElement);
  }

  async function fail(request: TestRequest, status: number, code: string, extra = {}) {
    request.flush(problem(status, code, extra), { status, statusText: 'Erreur' });
    await settle();
  }

  afterEach(() => {
    http.verify();
    root.remove();
  });

  describe('ouverture', () => {
    it('préremplit le formulaire avec le compte, focus sur le prénom', async () => {
      await render();
      await openEdit(DRIVER);

      const edit = byTestId('account-edit', drawer()) as HTMLElement;
      expect(text(edit.querySelector('h3'))).toBe('Modifier le compte');
      expect(byTestId('account-detail-first-name', drawer())).toBeNull();
      expect(input('account-first-name').value).toBe('Aliou');
      expect(document.activeElement).toBe(input('account-first-name'));
      expect(input('account-last-name').value).toBe('Démo');
      expect(input('account-phone').value).toBe('77 000 00 11');
      expect(input('account-email').value).toBe('aliou.demo@example.invalid');
      expect(input('account-role-DRIVER').checked).toBe(true);
      expect(input('account-role-OPERATOR').checked).toBe(false);
      expect(input('account-employee-number').value).toBe('CH-DEMO-01');
      expect(input('account-license-number').value).toBe('PERMIS-DEMO-01');
      // Ni langue (absente de `UserUpdate`), ni mot de passe, ni rôle Administrateur proposé.
      expect(drawer().querySelector('#account-language')).toBeNull();
      expect(byTestId('account-password-help', drawer())).toBeNull();
      expect(drawer().querySelector('#account-role-ADMIN')).toBeNull();
      // Sans changement de rôles, aucun rappel sur les sessions.
      expect(byTestId('account-roles-sessions', drawer())).toBeNull();
      expect(
        byTestId('account-roles', drawer())?.getAttribute('aria-describedby')?.split(' '),
      ).not.toContain('account-roles-sessions');
    });

    it('« Annuler » revient au détail sans requête, focus sur « Modifier le compte »', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-first-name', 'Alioune');

      await click(button('Annuler', drawer()));

      expect(byTestId('account-edit', drawer())).toBeNull();
      expect(text(byTestId('account-detail-first-name', drawer()))).toBe('Aliou');
      expect(document.activeElement).toBe(byTestId('account-edit-open', drawer()));
    });

    it('n’affiche pas « Modifier le compte » à un compte sans le rôle administrateur', async () => {
      await render([DRIVER, OPERATOR], ['SUPPORT']);
      await openDetail(DRIVER);

      expect(byTestId('account-edit-actions', drawer())).toBeNull();
      expect(hasButton('Modifier le compte', drawer())).toBe(false);
    });
  });

  describe('envoi', () => {
    it('envoie les seuls champs modifiés avec une Idempotency-Key, puis met à jour le détail', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-first-name', '  Alioune ');
      await type('account-phone', '77 000 00 21');

      await submit();
      const request = expectPatch(DRIVER.id);
      expect(request.request.body).toEqual({ firstName: 'Alioune', phoneNumber: '+221770000021' });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);

      // Pendant l'envoi : bouton occupé, volet impossible à fermer.
      const submitButton = byTestId('account-form-submit', drawer()) as HTMLButtonElement;
      expect(text(submitButton)).toBe('Enregistrement en cours…');
      expect(button('Fermer', drawer()).disabled).toBe(true);

      const updated = { ...DRIVER, firstName: 'Alioune', phoneNumber: '+221770000021' };
      request.flush(updated);
      await settle();

      expect(byTestId('account-edit', drawer())).toBeNull();
      expect(text(byTestId('account-detail-first-name', drawer()))).toBe('Alioune');
      expect(text(byTestId('account-detail-phone', drawer()))).toContain('77 000 00 21');
      const notice = byTestId('account-edit-notice', drawer());
      expect(text(notice)).toBe('Compte modifié.');
      // Une seule annonce, polie : celle du volet ; le message affiché n'est pas une zone live.
      expect(notice?.closest('[aria-live]')).toBeNull();
      expect(drawerStatus()).toBe('Compte modifié.');
      expect(document.activeElement).toBe(byTestId('account-edit-open', drawer()));
      expect(button('Fermer', drawer()).disabled).toBe(false);
      // La ligne et le sous-titre du volet prennent le compte renvoyé.
      expect(text(root.querySelector(`[data-account-detail="${DRIVER.id}"]`))).toBe('Alioune Démo');
      expect(text(drawer().querySelector('.drawer-subtitle'))).toBe('Alioune Démo');

      // Sans filtre, aucune relecture de la liste à la fermeture.
      await click(button('Fermer', drawer()));
      expect(root.querySelector('dialog')).toBeNull();
    });

    it('courriel vidé : envoie email: null', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-email', '   ');

      await submit();
      const request = expectPatch(DRIVER.id);
      expect(request.request.body).toEqual({ email: null });
      request.flush({ ...DRIVER, email: null });
      await settle();
      expect(text(byTestId('account-detail-email', drawer()))).toBe('Non renseigné');
    });

    it('sans changement : rien n’est envoyé, message clair', async () => {
      await render();
      await openEdit(DRIVER);
      // Espaces autour seulement : même valeur une fois nettoyée.
      await type('account-last-name', ' Démo ');

      await submit();

      http.expectNone((r) => r.method === 'PATCH');
      const unchanged = byTestId('account-unchanged', drawer());
      expect(text(unchanged)).toBe('Aucune modification à enregistrer.');
      expect(unchanged?.getAttribute('role')).toBe('status');
      expect(byTestId('account-edit', drawer())).not.toBeNull();
    });

    it('rôles : remplace les rôles, garde le rôle Administrateur hors des cases', async () => {
      await render();
      await openEdit(ADMIN);

      expect(input('account-role-FLEET_MANAGER').checked).toBe(true);
      expect(text(byTestId('account-roles-help', drawer()))).toBe(
        'Ce compte garde son rôle Administrateur, qui ne se modifie pas depuis cet écran.',
      );
      await toggle('FLEET_MANAGER');
      await toggle('SUPPORT');

      await submit();
      const request = expectPatch(ADMIN.id);
      expect(request.request.body).toEqual({ roles: ['SUPPORT', 'ADMIN'] });
      request.flush({ ...ADMIN, roles: ['SUPPORT', 'ADMIN'] });
      await settle();
      const roles = Array.from(
        byTestId('account-detail-roles', drawer())?.querySelectorAll('.recap-line') ?? [],
      ).map(text);
      expect(roles).toEqual(['Support client', 'Administrateur']);
    });

    it('rappel des sessions : absent sans changement, présent à l’ajout, retiré au retour', async () => {
      await render();
      await openEdit(DRIVER);
      const note = () => byTestId('account-roles-sessions', drawer());
      const describedBy = () =>
        byTestId('account-roles', drawer())?.getAttribute('aria-describedby')?.split(' ');

      expect(note()).toBeNull();
      // Autre champ modifié : les rôles ne changent pas, pas de rappel.
      await type('account-first-name', 'Alioune');
      expect(note()).toBeNull();

      await toggle('SUPPORT');
      expect(text(note())).toBe(
        "Ajouter ou retirer un rôle ferme les sessions de ce compte à l'enregistrement : " +
          "ses connexions en cours s'arrêtent au plus tard 5 minutes après, et un rôle retiré " +
          'reste actif jusque-là. Un chauffeur est déconnecté de sa tablette dans ce délai : ' +
          "changez ses rôles hors service. Si c'est votre compte, vous serez déconnecté de la " +
          'même façon et vous vous reconnecterez avec le double facteur.',
      );
      expect(note()?.getAttribute('role')).toBe('status');
      expect(describedBy()).toContain('account-roles-sessions');

      // Retour à la sélection initiale : le rappel disparaît.
      await toggle('SUPPORT');
      expect(note()).toBeNull();
      expect(describedBy()).not.toContain('account-roles-sessions');
    });

    it('rappel des sessions : phrase sur la tablette seulement si le compte a le rôle Chauffeur', async () => {
      await render();
      await openEdit(OPERATOR);
      await toggle('SUPPORT');
      expect(byTestId('account-roles-sessions', drawer())).not.toBeNull();
      expect(byTestId('account-roles-sessions-driver', drawer())).toBeNull();
      // Rôle Chauffeur coché : la phrase apparaît ; décoché, elle repart.
      await toggle('DRIVER');
      expect(byTestId('account-roles-sessions-driver', drawer())).not.toBeNull();
      await toggle('DRIVER');
      expect(byTestId('account-roles-sessions-driver', drawer())).toBeNull();
    });

    it('rappel des sessions : présent au retrait d’un rôle, retiré au retour', async () => {
      await render();
      await openEdit(ADMIN);
      expect(byTestId('account-roles-sessions', drawer())).toBeNull();
      await toggle('FLEET_MANAGER');
      expect(byTestId('account-roles-sessions', drawer())).not.toBeNull();
      await toggle('FLEET_MANAGER');
      expect(byTestId('account-roles-sessions', drawer())).toBeNull();
    });

    it('succès avec rôles changés : le message dit que les sessions sont fermées', async () => {
      await render();
      await openEdit(DRIVER);
      await toggle('SUPPORT');
      await submit();
      expectPatch(DRIVER.id).flush({ ...DRIVER, roles: ['DRIVER', 'SUPPORT'] });
      await settle();

      const expected =
        'Compte modifié. Les rôles ont changé : les sessions de ce compte ont été fermées ; ' +
        "les connexions en cours s'arrêtent au plus tard dans 5 minutes.";
      expect(text(byTestId('account-edit-notice', drawer()))).toBe(expected);
      expect(drawerStatus()).toBe(expected);
    });

    it('succès sans changement de rôles : « Compte modifié. » seul', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-first-name', 'Alioune');
      await submit();
      expectPatch(DRIVER.id).flush({ ...DRIVER, firstName: 'Alioune' });
      await settle();

      expect(text(byTestId('account-edit-notice', drawer()))).toBe('Compte modifié.');
    });

    it('administrateur seul, toutes les cases décochées : garde ADMIN, aucun rôle exigé', async () => {
      await render();
      await openEdit(ADMIN);
      await toggle('FLEET_MANAGER');

      await submit();
      const request = expectPatch(ADMIN.id);
      expect(request.request.body).toEqual({ roles: ['ADMIN'] });
      request.flush({ ...ADMIN, roles: ['ADMIN'] });
      await settle();
    });

    it('aucun rôle coché : refusé avant l’envoi', async () => {
      await render();
      await openEdit(OPERATOR);
      await toggle('OPERATOR');

      await submit();

      http.expectNone((r) => r.method === 'PATCH');
      expect(text(drawer().querySelector('#account-roles-error'))).toBe('Cochez au moins un rôle.');
    });

    it('rôle Chauffeur ajouté sans profil : matricule et permis exigés avant l’envoi', async () => {
      await render();
      await openEdit(OPERATOR);
      await toggle('DRIVER');

      expect(byTestId('account-driver-profile', drawer())).not.toBeNull();
      expect(input('account-employee-number').value).toBe('');
      await submit();

      http.expectNone((r) => r.method === 'PATCH');
      expect(document.activeElement).toBe(input('account-employee-number'));
      expect(input('account-employee-number').getAttribute('aria-invalid')).toBe('true');

      await type('account-employee-number', 'CH-DEMO-09');
      await type('account-license-number', ' PERMIS-DEMO-09 ');
      await submit();
      const request = expectPatch(OPERATOR.id);
      expect(request.request.body).toEqual({
        roles: ['DRIVER', 'OPERATOR'],
        driverProfile: { employeeNumber: 'CH-DEMO-09', licenseNumber: 'PERMIS-DEMO-09' },
      });
      request.flush({
        ...OPERATOR,
        roles: ['DRIVER', 'OPERATOR'],
        driverProfile: { employeeNumber: 'CH-DEMO-09', licenseNumber: 'PERMIS-DEMO-09' },
      });
      await settle();
    });

    it('rôle Chauffeur retiré : le profil n’est pas envoyé', async () => {
      await render();
      await openEdit(DRIVER);
      await toggle('DRIVER');
      await toggle('SUPPORT');

      expect(byTestId('account-driver-profile', drawer())).toBeNull();
      await submit();
      const request = expectPatch(DRIVER.id);
      expect(request.request.body).toEqual({ roles: ['SUPPORT'] });
      request.flush({ ...DRIVER, roles: ['SUPPORT'] });
      await settle();
    });

    it('matricule modifié : profil envoyé entier, matricule tel que saisi', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-employee-number', 'ch-demo-01');

      await submit();
      const request = expectPatch(DRIVER.id);
      expect(request.request.body).toEqual({
        driverProfile: { employeeNumber: 'ch-demo-01', licenseNumber: 'PERMIS-DEMO-01' },
      });
      request.flush(DRIVER);
      await settle();
    });
  });

  describe('refus et échecs', () => {
    it('409 EMPLOYEE_NUMBER_ALREADY_EXISTS : message sous le matricule, focus dessus', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-employee-number', 'CH-DEMO-02');
      await submit();
      await fail(expectPatch(DRIVER.id), 409, 'EMPLOYEE_NUMBER_ALREADY_EXISTS', {
        detail: 'Employee number CH-DEMO-02 taken',
      });

      const field = input('account-employee-number');
      expect(field.getAttribute('aria-invalid')).toBe('true');
      expect(text(drawer().querySelector('#account-employee-number-error'))).toBe(
        "Ce matricule est déjà l'identifiant d'un autre chauffeur. Saisissez-en un autre.",
      );
      expect(document.activeElement).toBe(field);
      expect(errorAlert()).toBeNull();
      expect(drawer().textContent).not.toContain('taken');
    });

    it('409 USER_ALREADY_EXISTS : message générique, seuls les champs changés désignés', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-phone', '770000013');
      await submit();
      await fail(expectPatch(DRIVER.id), 409, 'USER_ALREADY_EXISTS');

      expect(text(errorAlert())).toBe(
        "Un autre compte utilise déjà ce numéro de téléphone ou ce courriel. Vérifiez-les dans la liste des comptes, ou saisissez-en d'autres.",
      );
      expect(document.activeElement).toBe(errorAlert());
      expect(input('account-phone').getAttribute('aria-invalid')).toBe('true');
      expect(input('account-email').getAttribute('aria-invalid')).toBe('false');
    });

    it('409 USER_ALREADY_EXISTS : nouvel essai avec une clé neuve (refus mémorisé)', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-email', 'awa.demo@example.invalid');
      await submit();
      const first = expectPatch(DRIVER.id);
      const firstKey = first.request.headers.get('Idempotency-Key');
      await fail(first, 409, 'USER_ALREADY_EXISTS');
      expect(input('account-email').getAttribute('aria-invalid')).toBe('true');
      expect(input('account-phone').getAttribute('aria-invalid')).toBe('false');

      await submit();
      const second = expectPatch(DRIVER.id);
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
      second.flush(DRIVER);
      await settle();
    });

    it('422 DRIVER_PROFILE_REQUIRED : message du profil chauffeur', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-first-name', 'Alioune');
      await submit();
      await fail(expectPatch(DRIVER.id), 422, 'DRIVER_PROFILE_REQUIRED');

      expect(text(errorAlert())).toBe(
        'Le rôle Chauffeur exige un matricule et un numéro de permis. Complétez le profil chauffeur, puis réessayez.',
      );
      expect(input('account-employee-number').getAttribute('aria-invalid')).toBe('true');
    });

    it('400 VALIDATION_ERROR : champ désigné, message du serveur jamais affiché', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-last-name', 'Diatta');
      await submit();
      await fail(expectPatch(DRIVER.id), 400, 'VALIDATION_ERROR', {
        errors: [{ field: 'lastName', message: 'must not be Diatta' }],
      });

      expect(text(errorAlert())).toBe(
        'Le serveur a refusé un ou plusieurs champs. Corrigez-les, puis réessayez.',
      );
      expect(input('account-last-name').getAttribute('aria-invalid')).toBe('true');
      expect(text(drawer().querySelector('#account-last-name-error'))).toBe(
        'Le serveur a refusé ce champ. Vérifiez-le, puis réessayez.',
      );
      expect(drawer().textContent).not.toContain('must not');
    });

    it('erreur du serveur (5xx) : invite à réessayer, renvoi avec la même clé, liste relue', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-first-name', 'Alioune');
      await submit();
      const first = expectPatch(DRIVER.id);
      const firstKey = first.request.headers.get('Idempotency-Key');
      await fail(first, 502, 'BAD_GATEWAY', { detail: 'Keycloak timeout' });

      expect(text(errorAlert())).toBe(
        "La modification n'est peut-être pas enregistrée. Réessayez ; un nouvel essai ne l'enregistre pas deux fois.",
      );
      expect(document.activeElement).toBe(errorAlert());
      expect(drawer().textContent).not.toContain('Keycloak');

      await submit();
      const second = expectPatch(DRIVER.id);
      expect(second.request.headers.get('Idempotency-Key')).toBe(firstKey);
      expect(second.request.body).toEqual({ firstName: 'Alioune' });
      second.flush({ ...DRIVER, firstName: 'Alioune' });
      await settle();
      expect(text(byTestId('account-edit-notice', drawer()))).toBe('Compte modifié.');

      // Issue restée un temps inconnue : la liste est relue à la fermeture.
      await click(button('Fermer', drawer()));
      expectList().flush({ items: [{ ...DRIVER, firstName: 'Alioune' }], nextCursor: null });
      await settle();
    });

    it('coupure réseau : message propre, renvoi avec la même clé', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-first-name', 'Alioune');
      await submit();
      const first = expectPatch(DRIVER.id);
      const firstKey = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      expect(text(errorAlert())).toBe(
        "La modification n'est peut-être pas enregistrée : vérifiez la connexion, puis réessayez. Un nouvel essai ne l'enregistre pas deux fois.",
      );

      await submit();
      const second = expectPatch(DRIVER.id);
      expect(second.request.headers.get('Idempotency-Key')).toBe(firstKey);
      second.flush({ ...DRIVER, firstName: 'Alioune' });
      await settle();

      await click(button('Fermer', drawer()));
      expectList().flush({ items: [DRIVER], nextCursor: null });
      await settle();
    });

    it('saisie changée après une erreur du serveur : clé neuve', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-first-name', 'Alioune');
      await submit();
      const first = expectPatch(DRIVER.id);
      const firstKey = first.request.headers.get('Idempotency-Key');
      await fail(first, 500, 'INTERNAL_ERROR');

      await type('account-first-name', 'Aliou-Badara');
      await submit();
      const second = expectPatch(DRIVER.id);
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
      second.flush({ ...DRIVER, firstName: 'Aliou-Badara' });
      await settle();

      await click(button('Fermer', drawer()));
      expectList().flush({ items: [DRIVER], nextCursor: null });
      await settle();
    });

    it('compte introuvable (404) : message, plus d’envoi, retour au détail, liste relue', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-first-name', 'Alioune');
      await submit();
      await fail(expectPatch(DRIVER.id), 404, 'RESOURCE_NOT_FOUND');

      expect(text(errorAlert())).toBe(
        'Ce compte est introuvable. Fermez le volet : la liste des comptes sera relue.',
      );
      expect(byTestId('account-form-submit', drawer())).toBeNull();
      await click(button('Retour au détail', drawer()));
      expect(byTestId('account-edit', drawer())).toBeNull();

      await click(button('Fermer', drawer()));
      expectList().flush({ items: [OPERATOR], nextCursor: null });
      await settle();
    });

    it('droit refusé (403 FORBIDDEN) : message de l’action, liste effacée derrière le volet', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-first-name', 'Alioune');
      await submit();
      await fail(expectPatch(DRIVER.id), 403, 'FORBIDDEN', { detail: 'Access denied' });

      expect(text(errorAlert())).toBe(
        "Votre compte n'a pas le droit de modifier un compte : seul l'administrateur le peut.",
      );
      expect(byTestId('account-form-submit', drawer())).toBeNull();
      expect(root.querySelector('table')).toBeNull();
      expect(drawer().textContent).not.toContain('Access denied');
    });

    it('session expirée (401) : propose de se reconnecter', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-first-name', 'Alioune');
      await submit();
      await fail(expectPatch(DRIVER.id), 401, 'UNAUTHENTICATED');

      expect(text(errorAlert())).toBe(
        "Votre session n'est plus valide. Reconnectez-vous pour continuer.",
      );
      button('Se reconnecter', drawer()).click();
      expect(auth.login).toHaveBeenCalledTimes(1);
    });
  });

  describe('changement d’état en cours', () => {
    function expectDeactivate(userId: string): TestRequest {
      return http.expectOne(
        (r) => r.method === 'POST' && r.url === `${USERS_URL}/${userId}/deactivate`,
      );
    }

    async function confirmDeactivation() {
      await openDetail(DRIVER);
      await click(button('Désactiver le compte', drawer()));
      await click(byTestId('account-status-submit', drawer()) as HTMLButtonElement);
      return expectDeactivate(DRIVER.id);
    }

    it('« Modifier le compte » est désactivé jusqu’à la réponse, puis de nouveau actif', async () => {
      await render();
      const request = await confirmDeactivation();

      const edit = byTestId('account-edit-open', drawer()) as HTMLButtonElement;
      expect(edit.disabled).toBe(true);
      expect(button('Fermer', drawer()).disabled).toBe(true);

      request.flush({ ...DRIVER, enabled: false });
      await settle();

      expect(text(byTestId('account-detail-state', drawer()))).toBe('Désactivé');
      expect((byTestId('account-edit-open', drawer()) as HTMLButtonElement).disabled).toBe(false);
      expect(button('Fermer', drawer()).disabled).toBe(false);
    });

    it('un clic forcé sur « Modifier le compte » ne détruit pas la confirmation en cours', async () => {
      await render();
      const request = await confirmDeactivation();

      // Défense en profondeur : même sans l'attribut `disabled`, `openEdit()` reste sans effet.
      const edit = byTestId('account-edit-open', drawer()) as HTMLButtonElement;
      edit.disabled = false;
      edit.click();
      await settle();

      expect(byTestId('account-edit', drawer())).toBeNull();
      expect(byTestId('account-status-confirm', drawer())).not.toBeNull();

      request.flush({ ...DRIVER, enabled: false });
      await settle();

      // Sorties reçues : compte à jour, message affiché, volet de nouveau libre.
      expect(text(byTestId('account-detail-state', drawer()))).toBe('Désactivé');
      expect(byTestId('account-status-notice', drawer())).not.toBeNull();
      expect(button('Fermer', drawer()).disabled).toBe(false);
      await click(button('Fermer', drawer()));
      expect(root.querySelector('dialog')).toBeNull();
    });

    it('après un échec du changement d’état, « Modifier le compte » redevient actif', async () => {
      await render();
      const request = await confirmDeactivation();
      await fail(request, 409, 'RIDE_IN_PROGRESS');

      expect((byTestId('account-edit-open', drawer()) as HTMLButtonElement).disabled).toBe(false);
      expect(button('Fermer', drawer()).disabled).toBe(false);
    });

    it('pendant l’enregistrement d’une modification, aucune action d’état n’est offerte', async () => {
      await render();
      await openEdit(DRIVER);
      await type('account-first-name', 'Alioune');
      await submit();
      const request = expectPatch(DRIVER.id);

      expect(byTestId('account-detail-access', drawer())).toBeNull();
      expect(hasButton('Désactiver le compte', drawer())).toBe(false);

      request.flush({ ...DRIVER, firstName: 'Alioune' });
      await settle();
      expect(hasButton('Désactiver le compte', drawer())).toBe(true);
      expect(button('Fermer', drawer()).disabled).toBe(false);
    });
  });

  describe('liste filtrée', () => {
    it('avec un filtre de rôle, relit la liste à la fermeture du volet', async () => {
      await render();
      const form = root.querySelector('form') as HTMLFormElement;
      const role = form.querySelector<HTMLSelectElement>('#account-role') as HTMLSelectElement;
      role.value = 'DRIVER';
      role.dispatchEvent(new Event('change'));
      form.dispatchEvent(new Event('submit'));
      await settle();
      expectList().flush({ items: [DRIVER], nextCursor: null });
      await settle();

      await openEdit(DRIVER);
      await toggle('DRIVER');
      await toggle('SUPPORT');
      await submit();
      expectPatch(DRIVER.id).flush({ ...DRIVER, roles: ['SUPPORT'] });
      await settle();

      await click(button('Fermer', drawer()));
      const reload = expectList();
      expect(reload.request.params.get('role')).toBe('DRIVER');
      reload.flush({ items: [], nextCursor: null });
      await settle();
    });
  });
});

describe('accountUpdateBody', () => {
  const base = {
    firstName: 'Aliou',
    lastName: 'Démo',
    phoneNumber: '770000011',
    email: '',
    roles: ['DRIVER'] as const,
    employeeNumber: 'CH-DEMO-01',
    licenseNumber: 'PERMIS-DEMO-01',
  };

  it('rend un objet vide sans changement, rôles comparés sans tenir compte de l’ordre', () => {
    const served = user({ roles: ['OPERATOR', 'DRIVER'] });
    expect(accountUpdateBody(served, { ...base, roles: ['DRIVER', 'OPERATOR'] })).toEqual({});
  });

  it('n’envoie pas email: null pour un compte déjà sans courriel', () => {
    expect(accountUpdateBody(user({ email: undefined }), base)).toEqual({});
  });

  it('envoie le profil chauffeur entier pour un chauffeur sans profil', () => {
    expect(accountUpdateBody(user({ driverProfile: null }), base)).toEqual({
      driverProfile: { employeeNumber: 'CH-DEMO-01', licenseNumber: 'PERMIS-DEMO-01' },
    });
  });
});
