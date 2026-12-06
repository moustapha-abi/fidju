import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { expectBackHome, expectNoBackHome } from '../../../testing/back-home';
import { odometerReading, problem, vehicle } from '../../../testing/fleet-fixtures';
import { OdometerReading, OdometerReadingCorrection, Vehicle } from '../../api/fleet.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { OdometerReadings } from './odometer-readings';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

const V1 = vehicle({ id: 'v1', plateNumber: 'DEMO-ZG-01', fleetNumber: '01', odometerKm: 12480 });
const V2 = vehicle({ id: 'v2', plateNumber: 'DEMO-ZG-02', fleetNumber: null, odometerKm: 9870 });

/** Historique servi par le contrat : date de relevé décroissante. */
const O_END = odometerReading({
  id: 'o-end',
  vehicleId: 'v1',
  odometerKm: 12480,
  source: 'SHIFT_END',
  recordedAt: '2026-11-05T18:40:00Z',
});
/** Relevé de remplacement, à la même heure que le relevé invalidé. */
const O_REPLACEMENT = odometerReading({
  id: 'o-repl',
  vehicleId: 'v1',
  odometerKm: 12460,
  source: 'CORRECTION',
  correctsReadingId: 'o-bad',
  recordedBy: { userId: 'u-fm', role: 'FLEET_MANAGER', displayName: 'Fatou DÉMO' },
  recordedAt: '2026-11-05T07:30:00Z',
});
/** Relevé de prise de service trop élevé (un chiffre en trop), invalidé par une correction. */
const O_BAD = odometerReading({
  id: 'o-bad',
  vehicleId: 'v1',
  odometerKm: 124600,
  source: 'SHIFT_START',
  status: 'INVALIDATED',
  invalidation: {
    reason: 'Chiffre en trop saisi à la prise de service (démo)',
    invalidatedBy: {
      userId: '0193f0c2-0000-7000-8000-0000000000f1',
      role: 'FLEET_MANAGER',
      displayName: 'Fatou DÉMO',
    },
    invalidatedAt: '2026-11-05T09:12:00Z',
    replacementReadingId: 'o-repl',
  },
  recordedAt: '2026-11-05T07:30:00Z',
});
const O_MANUAL = odometerReading({
  id: 'o-manual',
  vehicleId: 'v1',
  odometerKm: 12300,
  source: 'MANUAL',
  shiftId: null,
  note: 'Contrôle au dépôt (démo)',
  recordedAt: '2026-11-04T16:00:00Z',
});
const O_MAINTENANCE = odometerReading({
  id: 'o-maint',
  vehicleId: 'v1',
  odometerKm: 12100,
  source: 'MAINTENANCE',
  shiftId: null,
  maintenanceRecordId: 'r1',
  recordedAt: '2026-11-01T10:00:00Z',
});

const HISTORY = [O_END, O_REPLACEMENT, O_BAD, O_MANUAL, O_MAINTENANCE];

/** Texte visible, espaces (dont insécables) ramenées à une espace simple. */
function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Relevés de kilométrage', () => {
  let fixture: ComponentFixture<OdometerReadings>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;
  let staleVehicles: number;
  let changes: number;

  async function render(roles: readonly BackofficeRole[], vehicles: Vehicle[] = [V1, V2]) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [OdometerReadings],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(OdometerReadings);
    fixture.componentRef.setInput('vehicles', vehicles);
    staleVehicles = 0;
    changes = 0;
    fixture.componentInstance.vehiclesStale.subscribe(() => staleVehicles++);
    fixture.componentInstance.changed.subscribe(() => changes++);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectReadings(vehicleId = 'v1'): TestRequest {
    return http.expectOne(
      (r) => r.method === 'GET' && r.url === `/api/v1/vehicles/${vehicleId}/odometer-readings`,
    );
  }

  async function load(
    roles: readonly BackofficeRole[] = ['FLEET_MANAGER'],
    items: OdometerReading[] = HISTORY,
    nextCursor: string | null = null,
  ) {
    await render(roles);
    expectReadings().flush({ items, nextCursor });
    await settle();
  }

  function el<T extends HTMLElement = HTMLElement>(selector: string, scope: ParentNode = root): T {
    const found = scope.querySelector<T>(selector);
    if (!found) {
      throw new Error(`Élément introuvable : ${selector}`);
    }
    return found;
  }

  function row(readingId: string): HTMLTableRowElement {
    return el<HTMLTableRowElement>(`[data-odometer-reading="${readingId}"]`);
  }

  function rowIds(): string[] {
    return Array.from(root.querySelectorAll<HTMLElement>('[data-odometer-reading]')).map(
      (item) => item.dataset['odometerReading'] ?? '',
    );
  }

  function drawer(): HTMLDialogElement {
    return el<HTMLDialogElement>('dialog');
  }

  async function type(selector: string, value: string) {
    const input = el<HTMLInputElement | HTMLTextAreaElement>(selector, drawer());
    input.value = value;
    input.dispatchEvent(new Event('input'));
    await settle();
  }

  async function click(target: HTMLElement) {
    target.click();
    await settle();
  }

  afterEach(() => http.verify());

  describe('rôles', () => {
    it('réserve les relevés au gestionnaire de flotte et à l’administrateur', async () => {
      for (const role of ['OPERATOR', 'SUPPORT'] as const) {
        TestBed.resetTestingModule();
        await render([role]);
        http.expectNone((r) => r.url.endsWith('/odometer-readings'));
        expect(text(root)).toContain(
          'Les relevés de kilométrage sont réservés au gestionnaire de flotte et à l’administrateur.'.replace(
            '’',
            "'",
          ),
        );
        expect(root.querySelectorAll('button')).toHaveLength(0);
      }
    });

    it('propose « Corriger » au gestionnaire de flotte, sur les relevés valides seulement', async () => {
      await load(['FLEET_MANAGER']);

      const correctable = Array.from(
        root.querySelectorAll<HTMLElement>('[data-testid="odometer-correct"]'),
      ).map((button) => button.closest('tr')?.dataset['odometerReading']);
      expect(correctable).toEqual(['o-end', 'o-repl', 'o-manual', 'o-maint']);
      expect(row('o-bad').querySelector('[data-testid="odometer-correct"]')).toBeNull();
      expect(root.querySelector('[data-testid="odometer-correct-restricted"]')).toBeNull();
      expect(
        row('o-manual')
          .querySelector('[data-testid="odometer-correct"]')
          ?.getAttribute('aria-label')
          ?.replace(/\s+/g, ' '),
      ).toBe('Corriger le relevé de 12 300 km du 04/11/2026 · 16:00');
    });

    it('ne propose aucune correction à l’administrateur, mais la saisie d’un relevé', async () => {
      await load(['ADMIN']);

      expect(root.querySelector('[data-testid="odometer-correct"]')).toBeNull();
      expect(root.querySelector('th.actions')).toBeNull();
      expect(text(el('[data-testid="odometer-correct-restricted"]'))).toBe(
        'Seul le gestionnaire de flotte peut corriger un relevé.',
      );
      expect(text(el('[data-testid="odometer-add"]'))).toBe('Saisir un relevé');
    });
  });

  describe('liste', () => {
    it('lit la première page du premier véhicule et l’affiche dans l’ordre du serveur', async () => {
      await render(['FLEET_MANAGER']);
      const request = expectReadings('v1');
      expect(request.request.params.get('limit')).toBe('20');
      expect(request.request.params.has('cursor')).toBe(false);
      request.flush({ items: HISTORY, nextCursor: null });
      await settle();

      expect(rowIds()).toEqual(['o-end', 'o-repl', 'o-bad', 'o-manual', 'o-maint']);
      expect(text(el('[data-testid="odometer-current"]'))).toBe(
        'Kilométrage actuel du véhicule : 12 480 km',
      );
      expect(text(row('o-end').querySelector('th'))).toBe('05/11/2026 · 18:40');
      expect(text(row('o-end'))).toContain('12 480 km');
      expect(text(row('o-end'))).toContain('Fin de service');
      expect(text(row('o-end'))).toContain('Valide');
      expect(text(row('o-repl'))).toContain('Correction');
      expect(text(row('o-bad'))).toContain('Prise de service');
      expect(text(row('o-manual'))).toContain('Saisie manuelle');
      expect(text(row('o-manual'))).toContain('Contrôle au dépôt (démo)');
      expect(text(row('o-maint'))).toContain('Entretien');
      expect(root.textContent).not.toMatch(/\b(odometer|maintenance|roles|errors)\.[a-zA-Z]/);
    });

    it('affiche la date dans le fuseau Africa/Dakar, quel que soit celui du poste', async () => {
      await load(
        ['FLEET_MANAGER'],
        [odometerReading({ id: 'o-night', recordedAt: '2026-11-05T23:50:00Z' })],
      );

      expect(text(row('o-night').querySelector('th'))).toBe('05/11/2026 · 23:50');
    });

    it('montre un relevé invalidé barré, avec motif, auteur, heure et relevé de remplacement', async () => {
      await load();
      const invalidated = row('o-bad');

      expect(invalidated.classList.contains('reading-invalidated')).toBe(true);
      expect(text(invalidated.querySelector('s'))).toBe('124 600 km');
      expect(text(invalidated.querySelector('.invalidated-badge'))).toBe('Invalidé');
      const detail = text(el('[data-testid="odometer-invalidation"]', invalidated));
      expect(detail).toContain('Corrigé le 05/11/2026 · 09:12');
      expect(detail).toContain('Par : Fatou DÉMO, gestionnaire de flotte');
      expect(detail).toContain('Motif : Chiffre en trop saisi à la prise de service (démo)');
      // Aucun identifiant de compte à l'écran : seul le libellé et le rôle du contrat.
      expect(root.textContent).not.toContain('0193f0c2-0000-7000-8000-0000000000f1');

      // Les relevés valides ne sont ni barrés ni marqués invalidés.
      expect(row('o-repl').classList.contains('reading-invalidated')).toBe(false);
      expect(row('o-repl').querySelector('s')).toBeNull();
    });

    it('relie le relevé invalidé et son remplacement, dans les deux sens, au clavier', async () => {
      await load();

      const toReplacement = el<HTMLButtonElement>(
        '[data-testid="odometer-show-replacement"]',
        row('o-bad'),
      );
      expect(text(toReplacement)).toBe('Voir le relevé de remplacement (12 460 km)');
      await click(toReplacement);
      expect(document.activeElement).toBe(row('o-repl'));

      expect(text(row('o-repl'))).toContain('Remplace un relevé invalidé de 124 600 km');
      await click(el('[data-testid="odometer-show-corrected"]', row('o-repl')));
      expect(document.activeElement).toBe(row('o-bad'));
    });

    it('dit seulement le rôle quand l’auteur n’a pas de libellé, et rend le motif en texte brut', async () => {
      const invalidation = {
        ...O_BAD.invalidation!,
        reason: 'Erreur <b>(démo)</b>',
        invalidatedBy: { userId: null, role: 'FLEET_MANAGER' as const, displayName: null },
      };
      await load(['FLEET_MANAGER'], [{ ...O_BAD, invalidation }]);

      const detail = text(el('[data-testid="odometer-invalidation"]'));
      expect(detail).toContain('Par : gestionnaire de flotte');
      expect(detail).toContain('Motif : Erreur <b>(démo)</b>');
      expect(row('o-bad').querySelector('b')).toBeNull();
      // Remplacement absent de la page : pas de lien, une indication.
      expect(row('o-bad').querySelector('[data-testid="odometer-show-replacement"]')).toBeNull();
      expect(detail).toContain('Relevé de remplacement plus loin dans la liste.');
    });

    it.each([
      [403, false, true],
      [401, true, false],
      [500, true, false],
    ])(
      'un refus de la page suivante des relevés (%i) : « Afficher plus » visible = %s, « Retour à l’accueil » = %s',
      async (status, moreVisible, backHome) => {
        await load(['FLEET_MANAGER'], [O_END], 'page-2');
        await click(el('[data-testid="odometer-more"]'));
        await settle();
        expectReadings('v1').flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'X'), {
          status,
          statusText: 'Refus',
        });
        await settle();

        expect(rowIds()).toHaveLength(1);
        expect(root.querySelector('[data-testid="odometer-more"]') !== null).toBe(moreVisible);
        if (backHome) {
          expectBackHome(root);
          expect(root.textContent).not.toContain('Réessayer');
        } else {
          expectNoBackHome(root);
        }
      },
    );

    it('change de véhicule et suit le curseur de la page suivante', async () => {
      await load(['FLEET_MANAGER'], [O_END], 'page-2');

      await click(el('[data-testid="odometer-more"]'));
      const next = expectReadings('v1');
      expect(next.request.params.get('cursor')).toBe('page-2');
      expect(next.request.params.get('limit')).toBe('20');
      next.flush({ items: [O_MANUAL], nextCursor: null });
      await settle();
      expect(rowIds()).toEqual(['o-end', 'o-manual']);
      expect(root.querySelector('[data-testid="odometer-more"]')).toBeNull();

      const select = el<HTMLSelectElement>('#odometer-vehicle');
      select.value = 'v2';
      select.dispatchEvent(new Event('change'));
      await settle();
      expectReadings('v2').flush({ items: [], nextCursor: null });
      await settle();
      expect(text(root)).toContain('Aucun relevé de kilométrage pour ce véhicule.');
      expect(text(el('[data-testid="odometer-current"]'))).toBe(
        'Kilométrage actuel du véhicule : 9 870 km',
      );
    });

    it('relit la liste sur demande et quand « Relevés » vise le véhicule déjà affiché', async () => {
      await load(['FLEET_MANAGER'], [O_END]);

      fixture.componentInstance.refresh();
      await settle();
      expectReadings('v1').flush({ items: [O_MANUAL, O_END], nextCursor: null });
      await settle();
      expect(rowIds()).toEqual(['o-manual', 'o-end']);

      fixture.componentInstance.show('v1');
      await settle();
      expectReadings('v1').flush({ items: [O_END], nextCursor: null });
      await settle();
      expect(rowIds()).toEqual(['o-end']);
    });

    it('signale un échec de lecture et réessaie', async () => {
      await render(['FLEET_MANAGER']);
      expectReadings().flush(problem(503, 'SERVICE_UNAVAILABLE'), {
        status: 503,
        statusText: 'Service Unavailable',
      });
      await settle();

      const state = el('.state-error');
      expect(state.getAttribute('role')).toBe('alert');
      await click(
        Array.from(state.querySelectorAll('button')).find((b) => text(b) === 'Réessayer')!,
      );
      expectReadings().flush({ items: [O_END], nextCursor: null });
      await settle();
      expect(rowIds()).toEqual(['o-end']);
    });
  });

  describe('correction d’un relevé', () => {
    const REASON = 'Erreur de lecture du compteur (démo)';

    function correction(): OdometerReadingCorrection {
      return {
        invalidatedReading: {
          ...O_MANUAL,
          status: 'INVALIDATED',
          invalidation: {
            reason: REASON,
            invalidatedBy: { userId: 'u-fm', role: 'FLEET_MANAGER', displayName: 'Fatou DÉMO' },
            invalidatedAt: '2026-11-06T10:00:00Z',
            replacementReadingId: 'o-new',
          },
        },
        replacementReading: odometerReading({
          id: 'o-new',
          vehicleId: 'v1',
          odometerKm: 12350,
          source: 'CORRECTION',
          correctsReadingId: 'o-manual',
          recordedAt: O_MANUAL.recordedAt,
        }),
        vehicleOdometerKm: 12480,
      };
    }

    async function openCorrection() {
      await load(['FLEET_MANAGER']);
      await click(el('[data-testid="odometer-correct"]', row('o-manual')));
    }

    async function fillAndReview(km = '12350', reason = `  ${REASON}  `) {
      await type('#odometer-correction-km', km);
      await type('#odometer-correction-reason', reason);
      await click(el('[data-testid="odometer-correction-review"]', drawer()));
    }

    function expectCorrection(): TestRequest {
      return http.expectOne(
        (r) =>
          r.method === 'POST' &&
          r.url === '/api/v1/vehicles/v1/odometer-readings/o-manual/correction',
      );
    }

    it('rappelle le relevé visé, sans valeur proposée', async () => {
      await openCorrection();

      expect(text(drawer().querySelector('.drawer-title'))).toBe(
        'Corriger un relevé de kilométrage',
      );
      expect(text(drawer().querySelector('.drawer-subtitle'))).toBe('DEMO-ZG-01');
      const recap = Array.from(
        el('[data-testid="odometer-correction-recap"]', drawer()).querySelectorAll('.recap-item'),
      ).map((item) => `${text(item.querySelector('dt'))} = ${text(item.querySelector('dd'))}`);
      expect(recap).toEqual([
        'Relevé du = 04/11/2026 · 16:00',
        'Origine = Saisie manuelle',
        'Valeur enregistrée = 12 300 km',
      ]);
      expect(el<HTMLInputElement>('#odometer-correction-km', drawer()).value).toBe('');
      expect(el<HTMLTextAreaElement>('#odometer-correction-reason', drawer()).value).toBe('');
    });

    it('exige le kilométrage et un motif de 1 à 500 caractères, sans appeler l’API', async () => {
      await openCorrection();

      await click(el('[data-testid="odometer-correction-review"]', drawer()));
      expect(text(el('#odometer-correction-km-error', drawer()))).toBe('Ce champ est obligatoire.');
      expect(text(el('#odometer-correction-reason-error', drawer()))).toBe(
        'Ce champ est obligatoire.',
      );
      expect(el('#odometer-correction-reason', drawer()).getAttribute('aria-invalid')).toBe('true');

      // Un motif fait d'espaces seulement ne compte pas.
      await fillAndReview('12350', '     ');
      expect(text(el('#odometer-correction-reason-error', drawer()))).toBe(
        'Ce champ est obligatoire.',
      );

      await fillAndReview('12350', 'x'.repeat(501));
      expect(text(el('#odometer-correction-reason-error', drawer()))).toBe(
        '500 caractères au plus.',
      );
      expect(el('#odometer-correction-reason', drawer()).getAttribute('maxlength')).toBe('500');

      await fillAndReview('12350.5', REASON);
      expect(text(el('#odometer-correction-km-error', drawer()))).toBe(
        'Saisissez un nombre entier.',
      );
      await fillAndReview('-1', REASON);
      expect(text(el('#odometer-correction-km-error', drawer()))).toBe(
        'La valeur doit être au moins 0.',
      );

      // Toujours à la saisie : aucune confirmation, aucune requête.
      expect(drawer().querySelector('[data-testid="odometer-correction-confirm"]')).toBeNull();
      http.expectNone((r) => r.url.endsWith('/correction'));
    });

    it('accepte un motif d’exactement 500 caractères', async () => {
      await openCorrection();
      await fillAndReview('12350', 'x'.repeat(500));

      expect(drawer().querySelector('[data-testid="odometer-correction-confirm"]')).not.toBeNull();
    });

    it('confirme puis corrige : motif nettoyé, clé d’idempotence, liste et véhicule relus', async () => {
      await openCorrection();
      await fillAndReview();

      const confirm = text(el('[data-testid="odometer-correction-confirm"]', drawer()));
      expect(confirm).toContain('Ancienne valeur 12 300 km');
      expect(confirm).toContain('Nouvelle valeur 12 350 km');
      expect(text(el('[data-testid="odometer-correction-confirm-reason"]', drawer()))).toBe(REASON);
      expect(text(el('#odometer-correction-effect', drawer()))).toContain(
        'Le relevé de 12 300 km sera invalidé et remplacé par un relevé de 12 350 km.',
      );
      http.expectNone((r) => r.url.endsWith('/correction'));

      await click(el('[data-testid="odometer-correction-confirm-button"]', drawer()));
      const request = expectCorrection();
      expect(request.request.body).toEqual({ odometerKm: 12350, reason: REASON });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      request.flush(correction(), { status: 201, statusText: 'Created' });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(text(el('[data-testid="odometer-notice"]'))).toBe(
        'Relevé du 04/11/2026 · 16:00 corrigé pour DEMO-ZG-01 : 12 300 km remplacé par 12 350 km. Kilométrage du véhicule : 12 480 km.',
      );
      expect(changes).toBe(1);
      const result = correction();
      expectReadings().flush({
        items: [
          O_END,
          O_REPLACEMENT,
          O_BAD,
          result.replacementReading,
          result.invalidatedReading,
          O_MAINTENANCE,
        ],
        nextCursor: null,
      });
      await settle();
      expect(row('o-manual').classList.contains('reading-invalidated')).toBe(true);
      expect(document.activeElement).toBe(row('o-new'));
    });

    it('garde la même clé pour renvoyer la même saisie après une erreur du serveur', async () => {
      await openCorrection();
      await fillAndReview();
      await click(el('[data-testid="odometer-correction-confirm-button"]', drawer()));
      const first = expectCorrection();
      const key = first.request.headers.get('Idempotency-Key');
      first.flush(problem(503, 'SERVICE_UNAVAILABLE'), {
        status: 503,
        statusText: 'Service Unavailable',
      });
      await settle();
      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toContain(
        'Le serveur a rencontré une erreur.',
      );

      await click(el('[data-testid="odometer-correction-confirm-button"]', drawer()));
      const second = expectCorrection();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      second.flush(problem(503, 'SERVICE_UNAVAILABLE'), {
        status: 503,
        statusText: 'Service Unavailable',
      });
      await settle();

      // Issue inconnue : à la fermeture, la liste et le véhicule sont relus.
      await click(
        Array.from(drawer().querySelectorAll('button')).find((b) => text(b) === 'Fermer')!,
      );
      expect(root.querySelector('dialog')).toBeNull();
      expectReadings().flush({ items: HISTORY, nextCursor: null });
      await settle();
      expect(changes).toBe(1);
    });

    it('explique un refus 422 ODOMETER_INVALID au champ, revient à la saisie et relit la liste', async () => {
      await openCorrection();
      await fillAndReview('125000');
      await click(el('[data-testid="odometer-correction-confirm-button"]', drawer()));
      expectCorrection().flush(problem(422, 'ODOMETER_INVALID'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      const km = el<HTMLInputElement>('#odometer-correction-km', drawer());
      expect(km.value).toBe('125000');
      expect(km.getAttribute('aria-invalid')).toBe('true');
      expect(text(el('#odometer-correction-km-error', drawer()))).toBe(
        'Valeur refusée : elle doit rester comprise entre le relevé valide qui précède et celui qui suit le relevé corrigé.',
      );
      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toContain(
        'Le serveur a refusé ce kilométrage : il sort de l’intervalle des relevés valides voisins.'.replace(
          '’',
          "'",
        ),
      );
      expect(el<HTMLTextAreaElement>('#odometer-correction-reason', drawer()).value).toBe(
        `  ${REASON}  `,
      );
      expect(staleVehicles).toBe(1);
      expect(changes).toBe(0);
      // La liste derrière le volet est relue ; le volet reste ouvert.
      expectReadings().flush({ items: HISTORY, nextCursor: null });
      await settle();
      expect(root.querySelector('dialog')).not.toBeNull();

      // Nouvelle saisie : nouvelle clé, puisque le refus a été mémorisé par le serveur.
      await fillAndReview('12350', REASON);
      await click(el('[data-testid="odometer-correction-confirm-button"]', drawer()));
      expectCorrection().flush(correction(), { status: 201, statusText: 'Created' });
      await settle();
      expectReadings().flush({ items: HISTORY, nextCursor: null });
      await settle();
    });

    it('explique un refus 409 : relevé déjà corrigé, plus de confirmation, liste relue', async () => {
      await openCorrection();
      await fillAndReview();
      await click(el('[data-testid="odometer-correction-confirm-button"]', drawer()));
      expectCorrection().flush(problem(409, 'ODOMETER_READING_ALREADY_INVALIDATED'), {
        status: 409,
        statusText: 'Conflict',
      });
      await settle();

      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toContain(
        'Ce relevé a déjà été corrigé, depuis un autre poste ou par un envoi précédent : il ne peut plus l’être.'.replace(
          '’',
          "'",
        ),
      );
      expect(
        drawer().querySelector('[data-testid="odometer-correction-confirm-button"]'),
      ).toBeNull();
      expect(drawer().querySelector('[data-testid="odometer-correction-review"]')).toBeNull();
      expectReadings().flush({
        items: [O_END, O_REPLACEMENT, O_BAD, { ...O_MANUAL, status: 'INVALIDATED' }],
        nextCursor: null,
      });
      await settle();

      const close = Array.from(drawer().querySelectorAll('form, .form'))
        .flatMap((form) => Array.from(form.querySelectorAll('button')))
        .find((b) => text(b) === 'Fermer')!;
      await click(close);
      expect(root.querySelector('dialog')).toBeNull();
      expect(row('o-manual').querySelector('[data-testid="odometer-correct"]')).toBeNull();
    });

    it('affiche sous le champ un motif refusé par le serveur (422 de validation)', async () => {
      await openCorrection();
      await fillAndReview();
      await click(el('[data-testid="odometer-correction-confirm-button"]', drawer()));
      expectCorrection().flush(
        problem(422, 'VALIDATION_ERROR', {
          errors: [{ field: 'reason', message: 'texte du serveur non affiché' }],
        }),
        { status: 422, statusText: 'Unprocessable Entity' },
      );
      await settle();

      expect(text(el('#odometer-correction-reason-error', drawer()))).toBe(
        'Le serveur a refusé ce champ. Corrigez-le, puis réessayez.',
      );
      expect(drawer().textContent).not.toContain('texte du serveur non affiché');
    });

    it('refuse sans relire la liste une correction interdite au compte (403)', async () => {
      await openCorrection();
      await fillAndReview();
      await click(el('[data-testid="odometer-correction-confirm-button"]', drawer()));
      expectCorrection().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(drawer().querySelector('[data-fj-error-alert]'))).toContain(
        'Seul le gestionnaire de flotte peut corriger un relevé de kilométrage.',
      );
      expect(
        drawer().querySelector('[data-testid="odometer-correction-confirm-button"]'),
      ).toBeNull();
    });
  });

  describe('saisie d’un relevé', () => {
    async function openRecord(roles: readonly BackofficeRole[] = ['ADMIN']) {
      await load(roles);
      await click(el('[data-testid="odometer-add"]'));
    }

    function expectRecord(): TestRequest {
      return http.expectOne(
        (r) => r.method === 'POST' && r.url === '/api/v1/vehicles/v1/odometer-readings',
      );
    }

    it('explique un kilométrage inférieur au dernier relevé valide (422 ODOMETER_INVALID)', async () => {
      await openRecord();
      expect(text(el('#odometer-record-km-help', drawer()))).toContain(
        'Dernier kilométrage connu : 12 480 km.',
      );
      await type('#odometer-record-km', '12000');
      drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      expectRecord().flush(problem(422, 'ODOMETER_INVALID'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      expect(el('#odometer-record-km', drawer()).getAttribute('aria-invalid')).toBe('true');
      expect(text(el('#odometer-record-km-error', drawer()))).toBe(
        'Ce kilométrage est inférieur au dernier relevé valide du véhicule. Vérifiez le compteur. Si c’est le dernier relevé qui est faux (trop élevé), une saisie ne le rattrape pas : le gestionnaire de flotte le corrige avec « Corriger » dans la liste des relevés.'.replace(
          '’',
          "'",
        ),
      );
      expect(staleVehicles).toBe(1);
      expectReadings().flush({ items: HISTORY, nextCursor: null });
      await settle();
    });

    it('signale sous la date une date antérieure à la création du véhicule (422), pas sous le kilométrage', async () => {
      await openRecord();
      await type('#odometer-record-km', '12500');
      await type('#odometer-record-at', '2026-10-01T09:15');
      drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();
      expectRecord().flush(problem(422, 'ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      expect(el('#odometer-record-at', drawer()).getAttribute('aria-invalid')).toBe('true');
      expect(text(el('#odometer-record-at-error', drawer()))).toBe(
        'Cette date est antérieure à l’enregistrement du véhicule dans FIDJU. Choisissez une date à partir du 20/10/2026 · 08:00.'.replace(
          '’',
          "'",
        ),
      );
      expect(el('#odometer-record-km', drawer()).getAttribute('aria-invalid')).not.toBe('true');
      expect(drawer().querySelector('#odometer-record-km-error')).toBeNull();
      expect(drawer().querySelector('[data-fj-error-alert]')).toBeNull();
      expect(staleVehicles).toBe(0);
    });

    it('enregistre le relevé avec sa note et son heure de Dakar, puis relit la liste', async () => {
      await openRecord(['FLEET_MANAGER']);
      await type('#odometer-record-km', '12500');
      await type('#odometer-record-at', '2026-11-06T09:15');
      await type('#odometer-record-note', '  Contrôle au dépôt (démo)  ');
      drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();

      const request = expectRecord();
      expect(request.request.body).toEqual({
        odometerKm: 12500,
        note: 'Contrôle au dépôt (démo)',
        recordedAt: '2026-11-06T09:15:00.000Z',
      });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      request.flush(odometerReading({ id: 'o-new', odometerKm: 12500, source: 'MANUAL' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();

      expect(root.querySelector('dialog')).toBeNull();
      expect(text(el('[data-testid="odometer-notice"]'))).toBe(
        'Relevé de 12 500 km enregistré pour DEMO-ZG-01.',
      );
      expect(changes).toBe(1);
      expectReadings().flush({ items: HISTORY, nextCursor: null });
      await settle();
    });

    it('n’envoie que le kilométrage quand l’heure et la note sont vides', async () => {
      await openRecord();
      await type('#odometer-record-km', '12500');
      drawer().querySelector('form')?.dispatchEvent(new Event('submit'));
      await settle();

      const request = expectRecord();
      expect(request.request.body).toEqual({ odometerKm: 12500 });
      request.flush(odometerReading({ id: 'o-new', odometerKm: 12500, source: 'MANUAL' }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();
      expectReadings().flush({ items: HISTORY, nextCursor: null });
      await settle();
    });
  });
});
