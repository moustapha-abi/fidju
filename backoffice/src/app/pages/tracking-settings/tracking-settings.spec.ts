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
import { TrackingSettings } from '../../api/tracking-settings.models';
import { routes } from '../../app.routes';
import { roleGuard } from '../../auth/auth.guards';
import { BACKOFFICE_ROLES, BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { NAVIGATION } from '../../layout/navigation';
import { TrackingSettingsPage } from './tracking-settings';
import {
  canonicalSettings,
  hasDuplicateDays,
  isValidTrackingSettings,
  parseLocalTime,
  parsePositiveInteger,
  positiveIntegerValidator,
  localTimeValidator,
} from './tracking-settings-format';

const URL = '/api/v1/admin/tracking/settings';

/**
 * Valeurs d'exemple des tests : aucune n'est une valeur décidée ni recommandée (le contrat n'en
 * fixe aucune).
 */
const SAMPLE: TrackingSettings = {
  reportingIntervals: { idleSeconds: 1111, onRideSeconds: 2222, offDutySeconds: 3333 },
  operatingHours: {
    timeZone: 'Africa/Dakar',
    slots: [
      { daysOfWeek: ['MONDAY', 'TUESDAY'], opensAt: '01:11', closesAt: '02:22' },
      { daysOfWeek: ['SUNDAY'], opensAt: '03:33', closesAt: '00:44' },
    ],
  },
  offDutyMovementThresholdMeters: 4444,
  silentTabletThresholdSeconds: 5555,
  maxBatchSize: 666,
};

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Paramètres de suivi', () => {
  let fixture: ComponentFixture<TrackingSettingsPage>;
  let http: HttpTestingController;
  let root: HTMLElement;

  async function render(roles: readonly BackofficeRole[]) {
    TestBed.configureTestingModule({
      imports: [TrackingSettingsPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(roles)),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(TrackingSettingsPage);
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

  async function setDay(slot: number, day: number, checked: boolean) {
    const box = input(`tracking-slot-${slot}-day-${day}`);
    box.checked = checked;
    box.dispatchEvent(new Event('change'));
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

  function slotRows(): HTMLElement[] {
    return Array.from(root.querySelectorAll<HTMLElement>('[data-testid="slot-row"]'));
  }

  const NUMBER_IDS = {
    idle: 'tracking-idleSeconds',
    onRide: 'tracking-onRideSeconds',
    offDuty: 'tracking-offDutySeconds',
    silent: 'tracking-silentTabletThresholdSeconds',
    batch: 'tracking-maxBatchSize',
    movement: 'tracking-offDutyMovementThresholdMeters',
  } as const;

  async function notSetAdmin() {
    await render(['ADMIN']);
    expectGet().flush(problem(404, 'TRACKING_SETTINGS_NOT_SET'), {
      status: 404,
      statusText: 'Not Found',
    });
    await settle();
  }

  async function loadedAdmin(settings: TrackingSettings = SAMPLE) {
    await render(['ADMIN']);
    expectGet().flush(settings);
    await settle();
  }

  /** Remplit un formulaire vide avec un seul créneau, jours lundi et mardi. */
  async function fillAll() {
    await type(NUMBER_IDS.idle, '1111');
    await type(NUMBER_IDS.onRide, '2222');
    await type(NUMBER_IDS.offDuty, '3333');
    await type(NUMBER_IDS.silent, '5555');
    await type(NUMBER_IDS.batch, '666');
    await type(NUMBER_IDS.movement, '4444');
    await setDay(0, 0, true);
    await setDay(0, 1, true);
    await type('tracking-slot-0-opens', '01:11');
    await type('tracking-slot-0-closes', '02:22');
  }

  const ONE_SLOT_BODY: TrackingSettings = {
    ...SAMPLE,
    operatingHours: {
      timeZone: 'Africa/Dakar',
      slots: [{ daysOfWeek: ['MONDAY', 'TUESDAY'], opensAt: '01:11', closesAt: '02:22' }],
    },
  };

  afterEach(() => http.verify());

  describe('états', () => {
    it('affiche le chargement tant que la réponse n’est pas arrivée', async () => {
      await render(['ADMIN']);

      expect(root.querySelector('.state-loading')).not.toBeNull();
      expectGet().flush(SAMPLE);
    });

    it('rappelle partout que heures d’ouverture, cadence et seuil hors service sont sans effet pendant le pilote', async () => {
      await loadedAdmin();

      const note = text(root.querySelector('[data-testid="pilot-note"]'));
      expect(note).toContain("heures d'ouverture");
      expect(note).toContain('cadence hors service');
      expect(note).toContain('seuil de déplacement hors service');
      expect(note).toContain('obligatoires, mais sans effet pendant le pilote');
      expect(note).toContain("n'envoient aucune position hors service");
    });

    it('jamais saisi (404 TRACKING_SETTINGS_NOT_SET) : état explicite, formulaire vide, aucune valeur préremplie', async () => {
      await notSetAdmin();

      const notSet = text(root.querySelector('[data-testid="not-set"]'));
      expect(notSet).toContain("Aucun paramètre de suivi n'a encore été saisi");
      expect(text(root.querySelector('[data-testid="not-set-effects"]'))).toContain(
        "ne mesure ni n'envoie aucune position",
      );
      expect(root.querySelector('[data-testid="current-values"]')).toBeNull();
      expect(text(root.querySelector('#form-title'))).toBe('Saisir les paramètres');
      for (const id of Object.values(NUMBER_IDS)) {
        expect(input(id).value).toBe('');
        expect(input(id).getAttribute('placeholder')).toBeNull();
      }
      expect(slotRows().length).toBe(1);
      expect(input('tracking-slot-0-opens').value).toBe('');
      expect(input('tracking-slot-0-opens').getAttribute('placeholder')).toBeNull();
      expect(input('tracking-slot-0-closes').value).toBe('');
      for (let day = 0; day < 7; day++) {
        expect(input(`tracking-slot-0-day-${day}`).checked).toBe(false);
      }
      expect(submit().disabled).toBe(true);
      expect(root.querySelector('.state-error')).toBeNull();
    });

    it('valeurs en vigueur : affichées avec leurs unités et préremplies dans le formulaire', async () => {
      await loadedAdmin();

      expect(text(root.querySelector('[data-testid="value-idle"]'))).toBe('1 111 s');
      expect(text(root.querySelector('[data-testid="value-onRide"]'))).toBe('2 222 s');
      expect(text(root.querySelector('[data-testid="value-offDuty"]'))).toBe('3 333 s');
      expect(text(root.querySelector('[data-testid="value-silent"]'))).toBe('5 555 s');
      expect(text(root.querySelector('[data-testid="value-batch"]'))).toBe('666 points');
      expect(text(root.querySelector('[data-testid="value-movement"]'))).toBe('4 444 m');
      const hours = Array.from(root.querySelectorAll('[data-testid="value-hours"] li')).map((li) =>
        text(li),
      );
      expect(hours).toEqual(['Lun. Mar. 01:11 – 02:22', 'Dim. 03:33 – 00:44']);
      expect(input(NUMBER_IDS.idle).value).toBe('1111');
      expect(input(NUMBER_IDS.movement).value).toBe('4444');
      expect(slotRows().length).toBe(2);
      expect(input('tracking-slot-0-day-0').checked).toBe(true);
      expect(input('tracking-slot-0-day-1').checked).toBe(true);
      expect(input('tracking-slot-0-day-2').checked).toBe(false);
      expect(input('tracking-slot-1-day-6').checked).toBe(true);
      expect(input('tracking-slot-1-closes').value).toBe('00:44');
      expect(text(root.querySelector('[data-testid="time-zone"]'))).toContain('Africa/Dakar');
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
      expect(input(NUMBER_IDS.idle).value).toBe('1111');
    });

    it('erreur réseau : message en clair et « Réessayer »', async () => {
      await render(['ADMIN']);
      expectGet().error(new ProgressEvent('error'));
      await settle();

      expect(text(root.querySelector('.state-error'))).toContain('Le serveur ne répond pas');
      expect(text(root.querySelector('.state-error button'))).toBe('Réessayer');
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

      expect(text(root.querySelector('.state-error button'))).toContain('Se reconnecter');
    });

    it('403 au chargement : message d’accès refusé et « Retour à l’accueil », sans « Réessayer »', async () => {
      await render(['ADMIN']);
      expectGet().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(root.querySelector('.state-error'))).toContain("n'a pas le droit");
      expect(text(root.querySelector('.state-error'))).toContain("Retour à l'accueil");
      expect(text(root.querySelector('.state-error button'))).not.toBe('Réessayer');
      expect(root.querySelector('form')).toBeNull();
    });

    it('sans rôle de lecture (route déjà refusée) : aucun appel, aucun formulaire', async () => {
      await render(['SUPPORT']);

      http.expectNone(URL);
      expect(root.querySelector('form')).toBeNull();
    });
  });

  describe('vue du gestionnaire de flotte (lecture seule)', () => {
    async function loadedManager(settings: TrackingSettings = SAMPLE) {
      await render(['FLEET_MANAGER']);
      expectGet().flush(settings);
      await settle();
    }

    it('affiche les valeurs et la mention de lecture seule, sans aucun contrôle de modification', async () => {
      await loadedManager();

      expect(text(root.querySelector('[data-testid="value-idle"]'))).toBe('1 111 s');
      expect(text(root.querySelector('[data-testid="value-batch"]'))).toBe('666 points');
      expect(text(root.querySelector('[data-testid="read-only"]'))).toContain('Lecture seule');
      expect(root.querySelector('form')).toBeNull();
      expect(root.querySelector('input')).toBeNull();
      expect(root.querySelector('button[type="submit"]')).toBeNull();
    });

    it('jamais saisi : le dit, sans formulaire de première saisie', async () => {
      await render(['FLEET_MANAGER']);
      expectGet().flush(problem(404, 'TRACKING_SETTINGS_NOT_SET'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();

      expect(root.querySelector('[data-testid="not-set"]')).not.toBeNull();
      expect(root.querySelector('[data-testid="read-only"]')).not.toBeNull();
      expect(root.querySelector('form')).toBeNull();
    });

    it('n’envoie jamais updateTrackingSettings, même en appelant save()', async () => {
      await loadedManager();

      (fixture.componentInstance as unknown as { save(): void }).save();
      await settle();

      http.expectNone((r) => r.method === 'PUT');
    });

    it('l’administrateur garde le formulaire et n’a pas la mention de lecture seule', async () => {
      await loadedAdmin();

      expect(root.querySelector('form')).not.toBeNull();
      expect(root.querySelector('[data-testid="read-only"]')).toBeNull();
    });
  });

  describe('formulaire', () => {
    it('désactive l’enregistrement tant que le formulaire est incomplet, et explique pourquoi', async () => {
      await notSetAdmin();

      expect(submit().disabled).toBe(true);
      expect(text(root.querySelector('#tracking-empty'))).toContain(
        'Renseignez toutes les valeurs',
      );
    });

    it('désactive l’enregistrement quand rien n’a changé, et le dit', async () => {
      await loadedAdmin();

      expect(submit().disabled).toBe(true);
      expect(text(root.querySelector('#tracking-unchanged'))).toContain('Modifiez une valeur');
      await type(NUMBER_IDS.batch, '667');
      expect(submit().disabled).toBe(false);
      await type(NUMBER_IDS.batch, '666');
      expect(submit().disabled).toBe(true);
    });

    it('considère inchangés des jours cochés dans un autre ordre', async () => {
      await loadedAdmin({
        ...SAMPLE,
        operatingHours: {
          timeZone: 'Africa/Dakar',
          slots: [{ daysOfWeek: ['TUESDAY', 'MONDAY'], opensAt: '01:11', closesAt: '02:22' }],
        },
      });

      expect(submit().disabled).toBe(true);
      expect(input('tracking-slot-0-day-0').checked).toBe(true);
    });

    const numberCases: [string, string, string][] = [
      ['vide', '', 'Ce champ est obligatoire.'],
      ['à zéro', '0', 'La valeur doit être au moins 1.'],
      ['négatif', '-5', 'La valeur doit être au moins 1.'],
      ['décimal', '1,5', 'Saisissez un nombre entier.'],
      ['décimal à point', '1.5', 'Saisissez un nombre entier.'],
      ['en notation scientifique', '5e2', 'Saisissez un nombre entier.'],
      ['textuel', 'abc', 'Saisissez un nombre entier.'],
      ['au-delà de int32', '2147483648', 'Ce nombre est trop grand.'],
    ];
    for (const [name, id] of Object.entries(NUMBER_IDS)) {
      for (const [label, value, message] of numberCases) {
        it(`refuse ${name} ${label} (« ${value} »)`, async () => {
          await notSetAdmin();
          await type(id, value);
          // « vide » ne devient visible qu'une fois le champ touché.
          input(id).dispatchEvent(new Event('blur'));
          await settle();

          expect(text(root.querySelector(`#${id}-error`))).toBe(message);
          expect(input(id).getAttribute('aria-invalid')).toBe('true');
          expect(submit().disabled).toBe(true);
        });
      }
    }

    it('accepte les bornes du contrat : 1 et 2 147 483 647, sans plafond ni ordre entre les cadences', async () => {
      await notSetAdmin();
      await fillAll();
      await type(NUMBER_IDS.idle, '2147483647');
      await type(NUMBER_IDS.onRide, '2147483647');
      await type(NUMBER_IDS.offDuty, '1');
      await type(NUMBER_IDS.batch, '1');

      expect(submit().disabled).toBe(false);
      submit().click();
      await settle();
      const body = expectPut().request.body as TrackingSettings;
      expect(body.reportingIntervals).toEqual({
        idleSeconds: 2147483647,
        onRideSeconds: 2147483647,
        offDutySeconds: 1,
      });
      expect(body.maxBatchSize).toBe(1);
    });

    it('refuse un créneau sans jour coché et le signale', async () => {
      await notSetAdmin();
      await fillAll();
      await setDay(0, 0, false);
      await setDay(0, 1, false);

      expect(text(root.querySelector('#tracking-slot-0-error'))).toBe('Cochez au moins un jour.');
      expect(submit().disabled).toBe(true);
    });

    const timeCases: [string, string][] = [
      ['24:00', 'heure hors plage'],
      ['12:60', 'minutes hors plage'],
      ['1:30', 'heure sur un chiffre'],
      ['0130', 'sans deux-points'],
      ['12h30', 'avec un h'],
      ['12:3', 'minutes sur un chiffre'],
      ['abc', 'texte'],
    ];
    for (const [value, label] of timeCases) {
      for (const [field, id] of [
        ['d’ouverture', 'tracking-slot-0-opens'],
        ['de fermeture', 'tracking-slot-0-closes'],
      ] as const) {
        it(`refuse une heure ${field} ${label} (« ${value} »)`, async () => {
          await notSetAdmin();
          await fillAll();
          await type(id, value);

          expect(text(root.querySelector(`#${id}-error`))).toBe(
            'Saisissez une heure valide entre 00:00 et 23:59, avec deux chiffres pour les heures et pour les minutes.',
          );
          expect(input(id).getAttribute('aria-invalid')).toBe('true');
          expect(submit().disabled).toBe(true);
        });
      }
    }

    it('refuse une heure vide', async () => {
      await notSetAdmin();
      await fillAll();
      await type('tracking-slot-0-closes', '');

      expect(text(root.querySelector('#tracking-slot-0-closes-error'))).toBe(
        'Ce champ est obligatoire.',
      );
      expect(submit().disabled).toBe(true);
    });

    it('accepte une fermeture antérieure à l’ouverture (plage qui passe minuit) et 00:00 / 23:59', async () => {
      await notSetAdmin();
      await fillAll();
      await type('tracking-slot-0-opens', '23:59');
      await type('tracking-slot-0-closes', '00:00');

      expect(submit().disabled).toBe(false);
    });

    it('ajoute et retire des créneaux, 1 au moins', async () => {
      await notSetAdmin();

      expect(button('Retirer').disabled).toBe(true);
      await click('Ajouter un créneau');
      expect(slotRows().length).toBe(2);
      const removeButtons = Array.from(root.querySelectorAll<HTMLButtonElement>('.remove-slot'));
      expect(removeButtons.every((b) => !b.disabled)).toBe(true);
      removeButtons[1].click();
      await settle();
      expect(slotRows().length).toBe(1);
      expect(root.querySelector<HTMLButtonElement>('.remove-slot')?.disabled).toBe(true);
    });

    it('envoie les cinq valeurs ensemble avec une clé d’idempotence, jours dans l’ordre de la semaine', async () => {
      await loadedAdmin();
      // Coche le mercredi sur le créneau 1 avant le lundi décoché puis recoché : l'ordre reste celui de la semaine.
      await setDay(0, 0, false);
      await setDay(0, 2, true);
      await setDay(0, 0, true);

      submit().click();
      await settle();

      const request = expectPut();
      expect(request.request.body).toEqual({
        ...SAMPLE,
        operatingHours: {
          timeZone: 'Africa/Dakar',
          slots: [
            { daysOfWeek: ['MONDAY', 'TUESDAY', 'WEDNESDAY'], opensAt: '01:11', closesAt: '02:22' },
            SAMPLE.operatingHours.slots[1],
          ],
        },
      });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
      expect(submit().getAttribute('aria-disabled')).toBe('true');
      request.flush({
        ...SAMPLE,
        operatingHours: {
          timeZone: 'Africa/Dakar',
          slots: [
            { daysOfWeek: ['MONDAY', 'TUESDAY', 'WEDNESDAY'], opensAt: '01:11', closesAt: '02:22' },
            SAMPLE.operatingHours.slots[1],
          ],
        },
      });
      await settle();

      expect(text(root.querySelector('[data-testid="notice"]'))).toContain(
        'Paramètres enregistrés',
      );
      expect(text(root.querySelector('[data-testid="value-idle"]'))).toBe('1 111 s');
      expect(submit().disabled).toBe(true);
    });

    it('première saisie : envoie un corps complet (jamais de mise à jour partielle)', async () => {
      await notSetAdmin();
      await fillAll();

      submit().click();
      await settle();

      const request = expectPut();
      expect(request.request.body).toEqual(ONE_SLOT_BODY);
      expect(Object.keys(request.request.body as object).sort()).toEqual([
        'maxBatchSize',
        'offDutyMovementThresholdMeters',
        'operatingHours',
        'reportingIntervals',
        'silentTabletThresholdSeconds',
      ]);
      request.flush(ONE_SLOT_BODY);
      await settle();

      expect(root.querySelector('[data-testid="not-set"]')).toBeNull();
      expect(text(root.querySelector('[data-testid="value-batch"]'))).toBe('666 points');
    });

    it('ne laisse pas partir deux envois pendant l’enregistrement', async () => {
      await notSetAdmin();
      await fillAll();

      submit().click();
      await settle();
      const request = expectPut();
      (fixture.componentInstance as unknown as { save(): void }).save();
      await settle();

      http.expectNone((r) => r.method === 'PUT');
      request.flush(ONE_SLOT_BODY);
    });

    describe('pendant l’enregistrement', () => {
      function controls(): (HTMLInputElement | HTMLButtonElement)[] {
        return Array.from(
          root.querySelectorAll<HTMLInputElement | HTMLButtonElement>(
            '.settings-form input, .add-slot, .remove-slot',
          ),
        );
      }

      async function sending(): Promise<TestRequest> {
        await loadedAdmin();
        await setDay(0, 0, true);
        await type(NUMBER_IDS.idle, '1234');
        submit().click();
        await settle();
        return expectPut();
      }

      it('désactive tous les contrôles (champs, jours, créneaux) et refuse toute modification', async () => {
        const request = await sending();

        expect(controls().length).toBeGreaterThan(10);
        expect(controls().every((control) => control.disabled)).toBe(true);

        // Un champ désactivé ne reçoit aucune frappe : l'état du formulaire reste celui de l'envoi.
        const page = fixture.componentInstance as unknown as {
          addSlot(): void;
          removeSlot(index: number): void;
          toggleDay(slot: unknown, day: string, checked: boolean): void;
          slots: { controls: unknown[] };
        };
        const rows = slotRows().length;
        const days = input('tracking-slot-0-day-1').checked;
        page.addSlot();
        page.removeSlot(0);
        page.toggleDay(page.slots.controls[0], 'TUESDAY', !days);
        await settle();

        expect(slotRows().length).toBe(rows);
        expect(input('tracking-slot-0-day-1').checked).toBe(days);
        expect(input(NUMBER_IDS.idle).value).toBe('1234');
        request.flush(ONE_SLOT_BODY);
      });

      it('réactive les contrôles après un succès', async () => {
        const request = await sending();
        request.flush(ONE_SLOT_BODY);
        await settle();

        expect(
          controls().every((control) => !control.disabled || control.matches('.remove-slot')),
        ).toBe(true);
        expect(input(NUMBER_IDS.idle).disabled).toBe(false);
        expect(root.querySelector<HTMLButtonElement>('.add-slot')?.disabled).toBe(false);
      });

      it('réactive les contrôles après une erreur, saisie conservée', async () => {
        const request = await sending();
        request.error(new ProgressEvent('error'));
        await settle();

        expect(
          controls().every((control) => !control.disabled || control.matches('.remove-slot')),
        ).toBe(true);
        expect(input(NUMBER_IDS.idle).value).toBe('1234');
        await type(NUMBER_IDS.idle, '4321');
        expect(input(NUMBER_IDS.idle).value).toBe('4321');
      });
    });

    it('reprend la même clé pour un renvoi après une coupure, une nouvelle si les valeurs changent', async () => {
      await notSetAdmin();
      await fillAll();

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

      await type(NUMBER_IDS.batch, '667');
      submit().click();
      await settle();
      const third = expectPut();
      expect(third.request.headers.get('Idempotency-Key')).not.toBe(firstKey);
      third.flush({ ...ONE_SLOT_BODY, maxBatchSize: 667 });
    });

    it('après une réponse rejouée, relit les paramètres et n’affiche pas les valeurs rejouées', async () => {
      await loadedAdmin();
      await type(NUMBER_IDS.idle, '1112');

      submit().click();
      await settle();
      expectPut().flush(SAMPLE, { headers: { 'Idempotent-Replayed': 'true' } });
      await settle();

      expect(text(root.querySelector('[data-testid="notice"]'))).toContain('déjà été enregistrée');
      expectGet().flush({
        ...SAMPLE,
        reportingIntervals: { ...SAMPLE.reportingIntervals, idleSeconds: 1500 },
      });
      await settle();
      expect(text(root.querySelector('[data-testid="value-idle"]'))).toBe('1 500 s');
      expect(input(NUMBER_IDS.idle).value).toBe('1500');
    });

    describe('verrouillage pendant la relecture après un rejeu', () => {
      async function replayedPut() {
        await loadedAdmin();
        await type(NUMBER_IDS.idle, '1112');
        submit().click();
        await settle();
        expectPut().flush(SAMPLE, { headers: { 'Idempotent-Replayed': 'true' } });
        await settle();
      }

      it('garde le formulaire verrouillé et sans effet tant que la relecture n’a pas répondu', async () => {
        await replayedPut();
        const get = expectGet();

        expect(input(NUMBER_IDS.idle).disabled).toBe(true);
        expect(input('tracking-slot-0-day-0').disabled).toBe(true);
        const rows = slotRows().length;
        const checked = input('tracking-slot-0-day-0').checked;
        await click('Ajouter un créneau');
        await setDay(0, 0, !checked);
        expect(slotRows().length).toBe(rows);
        expect(input('tracking-slot-0-day-0').disabled).toBe(true);
        expect(text(root.querySelector('[data-testid="notice"]'))).toContain(
          'déjà été enregistrée',
        );
        get.flush(SAMPLE);
      });

      it('réactive le formulaire après la réponse de la relecture', async () => {
        await replayedPut();
        expectGet().flush(SAMPLE);
        await settle();

        expect(input(NUMBER_IDS.idle).disabled).toBe(false);
        expect(input('tracking-slot-0-day-0').disabled).toBe(false);
        expect(text(root.querySelector('[data-testid="notice"]'))).toContain(
          'déjà été enregistrée',
        );
        const rows = slotRows().length;
        await click('Ajouter un créneau');
        expect(slotRows().length).toBe(rows + 1);
      });

      it('réactive le formulaire si la relecture échoue', async () => {
        await replayedPut();
        expectGet().flush(problem(500, 'INTERNAL_ERROR'), {
          status: 500,
          statusText: 'Server Error',
        });
        await settle();

        // L'échec affiche l'état d'erreur, sans formulaire : on relit pour vérifier le déverrouillage.
        expect(text(root.querySelector('[data-testid="notice"]'))).toContain(
          'déjà été enregistrée',
        );
        const retry = root.querySelector<HTMLButtonElement>('.state-error button');
        expect(text(retry)).toBe('Réessayer');
        retry?.click();
        await settle();
        expectGet().flush(SAMPLE);
        await settle();

        expect(input(NUMBER_IDS.idle).disabled).toBe(false);
        expect(input('tracking-slot-0-day-0').disabled).toBe(false);
        const rows = slotRows().length;
        await click('Ajouter un créneau');
        expect(slotRows().length).toBe(rows + 1);
      });
    });

    it('400 : message en clair et champs refusés signalés', async () => {
      await notSetAdmin();
      await fillAll();

      submit().click();
      await settle();
      expectPut().flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [
            { field: 'reportingIntervals.idleSeconds', message: 'doit être supérieur ou égal à 1' },
            { field: 'operatingHours.slots[0].opensAt', message: 'format HH:MM attendu' },
          ],
        }),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      const alert = text(root.querySelector('fj-error-alert'));
      expect(alert).toContain('Le serveur a refusé un ou plusieurs champs');
      expect(alert).toContain('Cadence en service, au repos');
      expect(alert).toContain('doit être supérieur ou égal à 1');
      expect(text(root.querySelector(`#${NUMBER_IDS.idle}-error`))).toContain(
        'Le serveur a refusé',
      );
      expect(input(NUMBER_IDS.idle).getAttribute('aria-invalid')).toBe('true');
      expect(input(NUMBER_IDS.onRide).getAttribute('aria-invalid')).not.toBe('true');
      expect(text(root.querySelector('#tracking-hours-error'))).toContain("heures d'ouverture");
      // Le formulaire reste rempli : la correction se fait sur place.
      expect(input(NUMBER_IDS.idle).value).toBe('1111');
    });

    it('422 IDEMPOTENCY_KEY_REUSED : message en français, nouvelle clé au renvoi', async () => {
      await notSetAdmin();
      await fillAll();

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
      second.flush(ONE_SLOT_BODY);
    });

    it('422 d’un autre code : message de refus du serveur', async () => {
      await notSetAdmin();
      await fillAll();

      submit().click();
      await settle();
      expectPut().flush(problem(422, 'BUSINESS_RULE'), {
        status: 422,
        statusText: 'Unprocessable Entity',
      });
      await settle();

      expect(text(root.querySelector('fj-error-alert'))).toContain('refusé');
    });

    for (const [status, label] of [
      [403, 'Forbidden'],
      [401, 'Unauthorized'],
    ] as const) {
      it(`${status} à l’enregistrement : message en clair, formulaire vidé`, async () => {
        await loadedAdmin();
        await type(NUMBER_IDS.batch, '667');

        submit().click();
        await settle();
        expectPut().flush(problem(status, status === 403 ? 'FORBIDDEN' : 'UNAUTHENTICATED'), {
          status,
          statusText: label,
        });
        await settle();

        const alert = text(root.querySelector('.state-error'));
        expect(alert).toContain(status === 403 ? "n'a pas le droit" : "session n'est plus valide");
        if (status === 403) {
          expect(alert).toContain("Retour à l'accueil");
        }
        expect(root.querySelector('form')).toBeNull();
        expect(input(NUMBER_IDS.batch)).toBeNull();
        expect(fixture.componentInstance['form'].getRawValue().maxBatchSize).toBe('');
      });
    }

    it('erreur réseau à l’enregistrement : message en clair, saisie conservée', async () => {
      await notSetAdmin();
      await fillAll();

      submit().click();
      await settle();
      expectPut().error(new ProgressEvent('error'));
      await settle();

      expect(text(root.querySelector('fj-error-alert'))).toContain('Le serveur ne répond pas');
      expect(input(NUMBER_IDS.idle).value).toBe('1111');
    });
  });

  describe('validations isolées', () => {
    it('entier : bornes du contrat, aucune borne haute au-delà de int32', () => {
      expect(parsePositiveInteger('1')).toBe(1);
      expect(parsePositiveInteger(' 2147483647 ')).toBe(2147483647);
      expect(parsePositiveInteger('0')).toBeNull();
      expect(parsePositiveInteger('2147483648')).toBeNull();
      expect(parsePositiveInteger('1,5')).toBeNull();
      expect(positiveIntegerValidator({ value: '' } as never)).toEqual({ required: true });
    });

    it('heure : HH:MM sur 24 heures', () => {
      expect(parseLocalTime('00:00')).toBe('00:00');
      expect(parseLocalTime(' 23:59 ')).toBe('23:59');
      expect(parseLocalTime('24:00')).toBeNull();
      expect(parseLocalTime('9:00')).toBeNull();
      expect(localTimeValidator({ value: '25:00' } as never)).toEqual({ time: true });
    });

    it('jours : repère un jour en double', () => {
      expect(hasDuplicateDays(['MONDAY', 'TUESDAY'])).toBe(false);
      expect(hasDuplicateDays(['MONDAY', 'MONDAY'])).toBe(true);
    });

    it('ensemble : mêmes contrôles que le schéma TrackingSettings', () => {
      expect(isValidTrackingSettings(SAMPLE)).toBe(true);
      const withSlot = (slot: Partial<TrackingSettings['operatingHours']['slots'][0]>) => ({
        ...SAMPLE,
        operatingHours: {
          ...SAMPLE.operatingHours,
          slots: [{ ...SAMPLE.operatingHours.slots[0], ...slot }],
        },
      });
      expect(isValidTrackingSettings(withSlot({ daysOfWeek: [] }))).toBe(false);
      expect(isValidTrackingSettings(withSlot({ daysOfWeek: ['MONDAY', 'MONDAY'] }))).toBe(false);
      expect(isValidTrackingSettings(withSlot({ opensAt: '24:00' }))).toBe(false);
      expect(isValidTrackingSettings(withSlot({ closesAt: '9:00' }))).toBe(false);
      expect(
        isValidTrackingSettings({
          ...SAMPLE,
          operatingHours: { ...SAMPLE.operatingHours, slots: [] },
        }),
      ).toBe(false);
      expect(isValidTrackingSettings({ ...SAMPLE, maxBatchSize: 0 })).toBe(false);
      expect(isValidTrackingSettings({ ...SAMPLE, silentTabletThresholdSeconds: 1.5 })).toBe(false);
      expect(
        isValidTrackingSettings({
          ...SAMPLE,
          operatingHours: { ...SAMPLE.operatingHours, timeZone: 'UTC' as never },
        }),
      ).toBe(false);
    });

    it('forme canonique : jours dans l’ordre de la semaine', () => {
      const canonical = canonicalSettings({
        ...SAMPLE,
        operatingHours: {
          timeZone: 'Africa/Dakar',
          slots: [{ daysOfWeek: ['SUNDAY', 'MONDAY'], opensAt: '01:00', closesAt: '02:00' }],
        },
      });
      expect(canonical.operatingHours.slots[0].daysOfWeek).toEqual(['MONDAY', 'SUNDAY']);
    });
  });

  describe('accès par rôle', () => {
    const item = NAVIGATION.find((entry) => entry.path === 'parametres-suivi');

    it('déclare une entrée de menu et une route pour FLEET_MANAGER et ADMIN', () => {
      expect(item?.labelKey).toBe('nav.trackingSettings');
      expect(item?.roles).toEqual(['FLEET_MANAGER', 'ADMIN']);
      const route = (routes[0].children ?? []).find((child) => child.path === item?.path);
      expect(route?.data?.['roles']).toEqual(['FLEET_MANAGER', 'ADMIN']);
      expect(route?.canActivate).toContain(roleGuard);
      expect(route?.loadComponent).toBeDefined();
    });

    for (const role of BACKOFFICE_ROLES) {
      const allowed = role === 'ADMIN' || role === 'FLEET_MANAGER';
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
