import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { expectBackHome, expectNoBackHome } from '../../../../testing/back-home';
import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { problem } from '../../../../testing/fleet-fixtures';
import { anonymizedRide, ride } from '../../../../testing/ride-fixtures';
import { DriverSummary, Ride, RIDE_STATUSES, RideStatus } from '../../../api/ride.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { RIDE_CANCEL_ROLES, Rides } from '../rides';

const RIDES_URL = '/api/v1/rides';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Course saisie par l'opérateur, sans chauffeur : annulable. */
const TO_ASSIGN = ride({
  id: 'r-2',
  origin: 'OPERATEUR',
  status: 'DISPATCH_OPERATEUR',
  passenger: { id: null, displayName: 'Client DÉMO', phoneNumber: '+221770000001' },
  vehicle: null,
  driver: null,
  createdAt: '2026-10-31T09:40:00Z',
});

/** Course acceptée, chauffeur en approche ; la note du chauffeur ne doit jamais sortir. */
const ACCEPTED = ride({
  id: 'r-1',
  status: 'ACCEPTEE',
  driver: { id: 'd-1', firstName: 'Modou', lastName: 'DÉMO', averageRating: 4.8 } as DriverSummary,
  createdAt: '2026-10-31T09:10:00Z',
});

/** Course en cours : le client est pris en charge, plus d'annulation. */
const ONGOING = ride({ id: 'r-3', status: 'EN_COURSE', createdAt: '2026-10-31T10:12:00Z' });

const CANCELLED = { ...TO_ASSIGN, status: 'ANNULEE' as RideStatus, version: 4 };

/** Motif fictif, tel que l'opérateur le saisit. */
const REASON = 'Client injoignable (démo)';

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Courses : rôles de l’annulation', () => {
  it('reprend le rôle du contrat (x-roles de cancelRide) : l’opérateur seul au back-office', () => {
    expect(RIDE_CANCEL_ROLES).toEqual(['OPERATOR']);
  });
});

describe('Courses : annulation par l’opérateur', () => {
  let fixture: ComponentFixture<Rides>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;

  async function render(
    items: Ride[] = [ONGOING, TO_ASSIGN, ACCEPTED],
    roles: readonly BackofficeRole[] = ['OPERATOR'],
  ) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [Rides],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Rides);
    root = fixture.nativeElement as HTMLElement;
    await settle();
    expectRides().flush({ items, nextCursor: null });
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectRides(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === RIDES_URL);
  }

  function expectCancel(rideId = TO_ASSIGN.id): TestRequest {
    return http.expectOne((r) => r.method === 'POST' && r.url === `${RIDES_URL}/${rideId}/cancel`);
  }

  function expectGetRide(rideId = TO_ASSIGN.id): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === `${RIDES_URL}/${rideId}`);
  }

  function row(rideId: string): HTMLTableRowElement {
    const header = root.querySelector(`[data-ride-row="${rideId}"]`);
    const found = header?.closest('tr');
    if (!found) {
      throw new Error(`Ligne introuvable : ${rideId}`);
    }
    return found;
  }

  function cancelAction(rideId: string): HTMLButtonElement | null {
    return row(rideId).querySelector('[data-cancel-ride]');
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

  function drawer(): HTMLDialogElement {
    const dialog = root.querySelector('dialog');
    if (!dialog) {
      throw new Error('Volet fermé');
    }
    return dialog;
  }

  function reason(): HTMLTextAreaElement {
    return drawer().querySelector('#cancel-ride-reason') as HTMLTextAreaElement;
  }

  function drawerStatus(): string {
    return text(drawer().querySelector('[data-fj-drawer-status]'));
  }

  async function open(rideId = TO_ASSIGN.id) {
    const opener = cancelAction(rideId);
    if (!opener) {
      throw new Error(`Pas d’action d’annulation : ${rideId}`);
    }
    opener.focus();
    opener.click();
    await settle();
  }

  async function type(value: string) {
    reason().value = value;
    reason().dispatchEvent(new Event('input'));
    reason().dispatchEvent(new Event('blur'));
    await settle();
  }

  /** Clic sur le bouton de confirmation, qui garde le focus pendant l'envoi (`fjBusy`). */
  async function confirm() {
    const submit = drawer().querySelector<HTMLButtonElement>('button[type="submit"]');
    if (!submit) {
      throw new Error('Pas de bouton de confirmation');
    }
    submit.focus();
    submit.click();
    await settle();
  }

  async function openAndConfirm(value = REASON) {
    await open();
    await type(value);
    await confirm();
  }

  afterEach(() => {
    // Le bandeau du support lit ses alertes (`refund-alerts.spec.ts`).
    http.match((r) => r.url === '/api/v1/alerts');
    http.verify();
  });

  describe('action dans la liste', () => {
    it('propose l’action sur les seuls statuts annulables, avant la prise en charge', async () => {
      await render(RIDE_STATUSES.map((status) => ride({ id: `r-${status}`, status })));

      const withAction = RIDE_STATUSES.filter((status) => cancelAction(`r-${status}`) !== null);
      expect(withAction).toEqual([
        'DEMANDEE',
        'RECHERCHE',
        'DISPATCH_OPERATEUR',
        'ACCEPTEE',
        'SUR_PLACE',
      ]);
    });

    it('nomme l’action et la course concernée pour le lecteur d’écran', async () => {
      await render();

      const action = cancelAction(TO_ASSIGN.id);
      expect(text(action)).toBe('Annuler la course');
      expect(action?.getAttribute('aria-label')).toBe(
        'Annuler la course créée le 31/10/2026 · 09:40',
      );
      expect(action?.type).toBe('button');
      expect(action?.classList).toContain('btn');
      // Sous le statut de la course : pas de colonne de plus, le tableau garde sa largeur.
      expect(action?.closest('td')?.classList).toContain('status-cell');
      expect(root.querySelectorAll('thead th')).toHaveLength(7);
    });

    it.each<BackofficeRole>(['FLEET_MANAGER', 'SUPPORT'])(
      'n’affiche pas l’action au rôle %s',
      async (role) => {
        await render([TO_ASSIGN, ACCEPTED], [role]);

        expect(root.querySelector('[data-cancel-ride]')).toBeNull();
        expect(hasButton('Annuler la course')).toBe(false);
      },
    );
  });

  describe('volet de confirmation', () => {
    it('présente la course, la conséquence et le motif, focus sur le motif', async () => {
      await render();
      await open(ACCEPTED.id);

      expect(text(drawer().querySelector('.drawer-title'))).toBe('Annuler la course');
      expect(text(drawer().querySelector('.drawer-subtitle'))).toBe(
        "Possible jusqu'à la prise en charge du client",
      );
      const recap = text(drawer().querySelector('[data-testid="cancel-ride-recap"]'));
      expect(recap).toContain('31/10/2026 · 09:10');
      expect(recap).toContain('Acceptée');
      expect(recap).toContain('Gare routière (démo)');
      expect(recap).toContain('Modou DÉMO');
      expect(text(drawer().querySelector('.alert-info'))).toBe(
        "La course passera au statut « Annulée ». Rien à rembourser : le paiement se fait après la course. Les messages automatiques ne sont pas encore en place : prévenez vous-même le client, et le chauffeur s'il y en a un.",
      );
      // Aucune notification n'est encore envoyée (L1-NOT-01) : le volet n'en promet pas.
      expect(drawer().textContent).not.toMatch(/sera prévenu|notification|SMS/);
      expect(text(drawer().querySelector('label[for="cancel-ride-reason"]'))).toBe(
        "Motif de l'annulation",
      );
      expect(document.activeElement).toBe(reason());
      expect(reason().getAttribute('aria-required')).toBe('true');
      expect(reason().getAttribute('maxlength')).toBe('500');
      expect(reason().getAttribute('aria-describedby')).toBe(
        'cancel-ride-reason-help cancel-ride-reason-error',
      );
      // Aucune note du chauffeur (ADR 0033), aucune coordonnée.
      expect(drawer().textContent).not.toMatch(/4[,.]8|★|note/i);
      expect(drawer().textContent).not.toMatch(/12[.,]5\d|-?16[.,]2\d/);
      // Confirmation en bouton sombre (relecture design) : pas le jaune du principal, pas de rouge.
      const submit = drawer().querySelector('button[type="submit"]');
      expect(submit?.classList).toContain('btn-dark');
      expect(submit?.classList).not.toContain('btn-primary');
    });

    it('présente une course anonymisée sans départ ni destination, avec la mention', async () => {
      const anonymized = anonymizedRide({
        id: 'r-anon',
        origin: 'OPERATEUR',
        status: 'DEMANDEE',
        createdAt: '2026-10-01T09:15:00Z',
      });
      await render([anonymized]);
      await open(anonymized.id);

      const recap = text(drawer().querySelector('[data-testid="cancel-ride-recap"]'));
      expect(recap).toContain('Anonymisation 02/11/2027 · 03:00');
      expect(recap).not.toContain('Course anonymisée le');
      expect(recap).toContain('Effacé (course anonymisée)');
      expect(recap).not.toContain('undefined');
      expect(recap).not.toContain('Lieu sans libellé');
    });

    it('« Garder la course » ferme le volet sans requête et rend le focus à l’action', async () => {
      await render();
      await open();
      await type(REASON);

      button('Garder la course', drawer()).click();
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(document.activeElement).toBe(cancelAction(TO_ASSIGN.id));
      expect(text(row(TO_ASSIGN.id).querySelector('[data-testid="ride-status"]'))).toBe(
        'À attribuer',
      );
    });

    it('rouvre un volet vide', async () => {
      await render();
      await open();
      await type(REASON);
      button('Garder la course', drawer()).click();
      await settle();

      await open();
      expect(reason().value).toBe('');
      expect(reason().getAttribute('aria-invalid')).toBe('false');
    });
  });

  describe('motif obligatoire', () => {
    it('refuse un motif vide, sans requête, et le signale sous le champ', async () => {
      await render();
      await open();
      await confirm();

      expect(reason().getAttribute('aria-invalid')).toBe('true');
      expect(text(drawer().querySelector('#cancel-ride-reason-error'))).toBe(
        'Ce champ est obligatoire.',
      );
      expect(document.activeElement).toBe(reason());
      http.expectNone((r) => r.method === 'POST');
    });

    it('refuse un motif fait d’espaces', async () => {
      await render();
      await open();
      await type('   ');
      await confirm();

      expect(reason().getAttribute('aria-invalid')).toBe('true');
      http.expectNone((r) => r.method === 'POST');
    });

    it('refuse un motif de plus de 500 caractères', async () => {
      await render();
      await open();
      await type('x'.repeat(501));
      await confirm();

      expect(text(drawer().querySelector('#cancel-ride-reason-error'))).toBe(
        '500 caractères au plus.',
      );
      http.expectNone((r) => r.method === 'POST');
    });
  });

  describe('envoi', () => {
    it('envoie le motif nettoyé avec une Idempotency-Key, puis met la ligne à jour sans relire', async () => {
      await render();
      await openAndConfirm(`  ${REASON}  `);

      const request = expectCancel();
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      expect(request.request.body).toEqual({ reason: REASON });
      // Volet occupé : pas de fermeture, un seul libellé pour l'enregistrement en cours.
      expect(button('Fermer', drawer()).disabled).toBe(true);
      expect(drawerStatus()).toBe('Enregistrement en cours…');
      expect(text(drawer().querySelector('button[type="submit"]'))).toBe(
        'Enregistrement en cours…',
      );
      request.flush(CANCELLED);
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(text(row(TO_ASSIGN.id).querySelector('[data-testid="ride-status"]'))).toBe('Annulée');
      expect(cancelAction(TO_ASSIGN.id)).toBeNull();
      // Les autres lignes ne changent pas.
      expect(cancelAction(ACCEPTED.id)).not.toBeNull();
      expect(root.querySelectorAll('tbody tr')).toHaveLength(3);
      // Annonce de succès dans la zone d'état de la page ; le motif n'y est pas repris.
      const notice = root.querySelector('.notice-zone');
      expect(notice?.getAttribute('role')).toBe('status');
      expect(notice?.getAttribute('aria-live')).toBe('polite');
      expect(text(notice)).toBe(
        "Course annulée. Elle reste dans la liste avec le statut « Annulée ». Pensez à prévenir le client, et le chauffeur s'il y en avait un.",
      );
      expect(text(notice)).not.toContain('est prévenu');
      expect(root.textContent).not.toContain(REASON);
      // L'action a disparu : le focus va à la ligne de la course.
      expect(document.activeElement).toBe(root.querySelector(`[data-ride-row="${TO_ASSIGN.id}"]`));
      // Aucune relecture de la liste (vérifié par http.verify).
    });

    it('renvoie la même clé après une coupure puis une erreur serveur, une seule annonce d’échec', async () => {
      await render();
      await openAndConfirm();
      const first = expectCancel();
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      const alert = drawer().querySelector('[data-fj-error-alert]');
      expect(text(alert)).toBe('Le serveur ne répond pas. Vérifiez la connexion, puis réessayez.');
      expect(document.activeElement).toBe(alert);
      expect(drawerStatus()).toBe('');
      // Aucune zone d'alerte : le message qui prend le focus est la seule annonce (#128).
      expect(drawer().querySelectorAll('[role="alert"]')).toHaveLength(0);
      expect(drawer().querySelectorAll('[data-fj-error-alert]')).toHaveLength(1);
      expect(hasButton('Annuler la course', drawer())).toBe(true);

      await confirm();
      const second = expectCancel();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      expect(second.request.body).toEqual(first.request.body);
      second.flush(problem(503, 'SERVICE_UNAVAILABLE'), {
        status: 503,
        statusText: 'Service Unavailable',
      });
      await settle();
      expect(drawer().textContent).toContain('Le serveur a rencontré une erreur. Réessayez');
      expect(drawer().textContent).not.toContain('SERVICE_UNAVAILABLE');

      await confirm();
      const third = expectCancel();
      expect(third.request.headers.get('Idempotency-Key')).toBe(key);
      third.flush(CANCELLED);
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(text(row(TO_ASSIGN.id).querySelector('[data-testid="ride-status"]'))).toBe('Annulée');
    });

    it('garde la clé quand la demande précédente est encore en cours (409)', async () => {
      await render();
      await openAndConfirm();
      const first = expectCancel();
      const key = first.request.headers.get('Idempotency-Key');
      first.flush(problem(409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();
      expect(drawer().textContent).toContain('La demande précédente est encore en cours');

      await confirm();
      const second = expectCancel();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      second.flush(CANCELLED);
      await settle();
    });

    it('relit la liste à la fermeture après un échec d’issue inconnue', async () => {
      await render();
      await openAndConfirm();
      expectCancel().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      button('Fermer', drawer()).click();
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expectRides().flush({ items: [ONGOING, CANCELLED, ACCEPTED], nextCursor: null });
      await settle();
      expect(text(row(TO_ASSIGN.id).querySelector('[data-testid="ride-status"]'))).toBe('Annulée');
    });

    it('ne journalise ni ne stocke le motif', async () => {
      const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((name) =>
        vi.spyOn(console, name).mockImplementation(() => undefined),
      );
      try {
        await render();
        await openAndConfirm();
        expectCancel().error(new ProgressEvent('error'), { status: 0, statusText: '' });
        await settle();

        for (const spy of spies) {
          for (const call of spy.mock.calls) {
            expect(JSON.stringify(call)).not.toContain('injoignable');
          }
        }
        for (const storage of [localStorage, sessionStorage]) {
          for (let index = 0; index < storage.length; index++) {
            const name = storage.key(index) ?? '';
            expect(`${name}=${storage.getItem(name)}`).not.toContain('injoignable');
          }
        }
      } finally {
        spies.forEach((spy) => spy.mockRestore());
      }
    });
  });

  describe('refus', () => {
    it('course déjà prise en charge (409 RIDE_NOT_CANCELLABLE) : course relue par son identifiant, liste relue', async () => {
      await render();
      await openAndConfirm();
      expectCancel().flush(problem(409, 'RIDE_NOT_CANCELLABLE'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      // La liste et la course sont relues aussitôt ; l'envoi reste en cours jusqu'à la relecture
      // de la course, pour une seule annonce de l'échec.
      const list = expectRides();
      const single = expectGetRide();
      expect(single.request.body).toBeNull();
      expect(drawer().querySelector('[data-fj-error-alert]')).toBeNull();
      expect(button('Fermer', drawer()).disabled).toBe(true);
      single.flush({
        ...TO_ASSIGN,
        status: 'EN_COURSE',
        driver: { id: 'd-1', firstName: 'Modou', lastName: 'DÉMO', averageRating: 4.8 },
      });
      await settle();

      const alert = drawer().querySelector('[data-fj-error-alert]');
      expect(text(alert)).toBe(
        'Cette course ne peut plus être annulée : elle a déjà été prise en charge, terminée ou annulée. Son statut à jour est affiché ci-dessus.',
      );
      expect(document.activeElement).toBe(alert);
      expect(drawerStatus()).toBe('');
      // Aucune zone d'alerte : le message qui prend le focus est la seule annonce (#128).
      expect(drawer().querySelectorAll('[role="alert"]')).toHaveLength(0);
      expect(drawer().querySelectorAll('[data-fj-error-alert]')).toHaveLength(1);
      expect(root.textContent).not.toContain('RIDE_NOT_CANCELLABLE');
      // Le volet montre la course relue, sans la note du chauffeur (ADR 0033).
      const recap = text(drawer().querySelector('[data-testid="cancel-ride-recap"]'));
      expect(recap).toContain('En course');
      expect(recap).toContain('Modou DÉMO');
      expect(drawer().textContent).not.toMatch(/4[,.]8|★/);
      // Plus de confirmation possible : il ne reste qu'à fermer.
      expect(drawer().querySelector('button[type="submit"]')).toBeNull();
      expect(reason().readOnly).toBe(true);
      // Conséquence et aide retirées : message et « Fermer » restent visibles sans défiler.
      expect(drawer().querySelector('.alert-info')).toBeNull();
      expect(drawer().querySelector('#cancel-ride-reason-help')).toBeNull();
      expect(reason().getAttribute('aria-describedby')).toBe('cancel-ride-reason-error');

      // La liste relue arrive ensuite : le volet garde le statut relu.
      list.flush({
        items: [ONGOING, { ...TO_ASSIGN, status: 'EN_COURSE' }, ACCEPTED],
        nextCursor: null,
      });
      await settle();
      expect(text(drawer().querySelector('[data-testid="cancel-ride-recap"]'))).toContain(
        'En course',
      );
      expect(drawer().querySelector('[data-fj-error-alert]')).not.toBeNull();
      const close = Array.from(drawer().querySelectorAll('.form-actions button'));
      expect(close.map((item) => text(item))).toEqual(['Fermer']);
      (close[0] as HTMLButtonElement).click();
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(text(row(TO_ASSIGN.id).querySelector('[data-testid="ride-status"]'))).toBe(
        'En course',
      );
      expect(cancelAction(TO_ASSIGN.id)).toBeNull();
      expect(document.activeElement).toBe(root.querySelector(`[data-ride-row="${TO_ASSIGN.id}"]`));
    });

    it('refus 409 avec un filtre de statut : le volet montre la course relue, absente de la liste', async () => {
      await render();
      const select = root.querySelector<HTMLSelectElement>('#ride-status');
      if (!select) {
        throw new Error('Filtre de statut introuvable');
      }
      select.value = 'DISPATCH_OPERATEUR';
      select.dispatchEvent(new Event('change'));
      button('Filtrer').click();
      await settle();
      const filtered = expectRides();
      expect(filtered.request.params.getAll('status')).toEqual(['DISPATCH_OPERATEUR']);
      filtered.flush({ items: [TO_ASSIGN], nextCursor: null });
      await settle();

      await openAndConfirm();
      expectCancel().flush(problem(409, 'RIDE_NOT_CANCELLABLE'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      // La liste relue garde le filtre : la course, prise en charge entre-temps, n'y est plus.
      const list = expectRides();
      expect(list.request.params.getAll('status')).toEqual(['DISPATCH_OPERATEUR']);
      list.flush({ items: [], nextCursor: null });
      await settle();
      expectGetRide().flush({ ...TO_ASSIGN, status: 'EN_COURSE' });
      await settle();

      const recap = text(drawer().querySelector('[data-testid="cancel-ride-recap"]'));
      expect(recap).toContain('En course');
      expect(recap).not.toContain('À attribuer');
      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toContain(
        'Son statut à jour est affiché ci-dessus.',
      );
    });

    it('refus 409 puis échec de la relecture : le volet n’affirme pas que le statut est à jour', async () => {
      await render();
      await openAndConfirm();
      expectCancel().flush(problem(409, 'RIDE_NOT_CANCELLABLE'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      expectRides().flush({ items: [ONGOING, TO_ASSIGN, ACCEPTED], nextCursor: null });
      expectGetRide().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      const alert = drawer().querySelector('[data-fj-error-alert]');
      expect(text(alert)).toBe(
        'Cette course ne peut plus être annulée : elle a déjà été prise en charge, terminée ou annulée. Actualisez la liste pour voir son statut.',
      );
      expect(text(alert)).not.toContain('à jour');
      expect(document.activeElement).toBe(alert);
      // Aucune zone d'alerte : le message qui prend le focus est la seule annonce (#128).
      expect(drawer().querySelectorAll('[role="alert"]')).toHaveLength(0);
      expect(drawer().querySelectorAll('[data-fj-error-alert]')).toHaveLength(1);
      expect(drawer().querySelector('button[type="submit"]')).toBeNull();
      expect(reason().readOnly).toBe(true);
      expect(button('Fermer', drawer()).disabled).toBe(false);
    });

    it('motif refusé (400) : signalé sous le champ sans recopier le message, nouvelle clé ensuite', async () => {
      await render();
      await openAndConfirm();
      const first = expectCancel();
      const key = first.request.headers.get('Idempotency-Key');
      first.flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'reason', message: `« ${REASON} » refusé` }],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      expect(reason().getAttribute('aria-invalid')).toBe('true');
      expect(text(drawer().querySelector('#cancel-ride-reason-error'))).toBe(
        'Le serveur a refusé ce motif. Vérifiez-le, puis réessayez.',
      );
      const alert = drawer().querySelector('[data-fj-error-alert]');
      expect(text(alert)).toBe(
        'Le serveur a refusé un ou plusieurs champs. Corrigez-les, puis réessayez.',
      );
      expect(document.activeElement).toBe(alert);
      // Aucune zone d'alerte : le message qui prend le focus est la seule annonce (#128).
      expect(drawer().querySelectorAll('[role="alert"]')).toHaveLength(0);
      expect(drawer().querySelectorAll('[data-fj-error-alert]')).toHaveLength(1);
      expect(drawer().querySelector('.alert')?.textContent).not.toContain('refusé »');

      await type('Demande en double (démo)');
      expect(reason().getAttribute('aria-invalid')).toBe('false');
      await confirm();
      const second = expectCancel();
      expect(second.request.headers.get('Idempotency-Key')).not.toBe(key);
      expect(second.request.body).toEqual({ reason: 'Demande en double (démo)' });
      second.flush(CANCELLED);
      await settle();
    });

    it.each([401, 403])(
      'refus %i : le volet est fermé, la liste et les données du client effacées, motif non renvoyé',
      async (status) => {
        await render();
        await openAndConfirm();
        expectCancel().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();

        expect(root.querySelector('dialog')).toBeNull();
        expect(root.querySelector('fj-cancel-ride-form')).toBeNull();
        expect(root.querySelector('tbody')).toBeNull();
        expect(text(root)).not.toContain(REASON);
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
        expect(text(root.querySelector('.state-error p'))).toBe(
          status === 401
            ? "Votre session n'est plus valide. Reconnectez-vous pour continuer."
            : "Votre compte n'a pas le droit d'effectuer cette action ou de voir ces données.",
        );
        if (status === 401) {
          expectNoBackHome(root);
          button('Se reconnecter').click();
          expect(auth.login).toHaveBeenCalled();
        } else {
          expectBackHome(root);
          expect(hasButton('Se reconnecter')).toBe(false);
        }
        expect(hasButton('Réessayer')).toBe(false);
        http.expectNone((r) => r.method === 'POST' || r.url === RIDES_URL);
      },
    );

    it.each([401, 403])(
      'refus 409 puis refus %i de la relecture de la course : même état que pour l’envoi',
      async (status) => {
        await render();
        await openAndConfirm();
        expectCancel().flush(problem(409, 'RIDE_NOT_CANCELLABLE'), {
          status: 409,
          statusText: 'Conflict',
        });
        await settle();
        expectRides().flush({ items: [ONGOING, TO_ASSIGN, ACCEPTED], nextCursor: null });
        expectGetRide().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
          status,
          statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
        });
        await settle();

        expect(root.querySelector('dialog')).toBeNull();
        expect(root.querySelector('tbody')).toBeNull();
        expect(root.querySelectorAll('[role="alert"]')).toHaveLength(1);
      },
    );
  });
});
