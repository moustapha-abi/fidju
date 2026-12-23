import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { driver, shift, shiftSummary } from '../../../../testing/driver-fixtures';
import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { problem, vehicle } from '../../../../testing/fleet-fixtures';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import { DriversShifts } from '../drivers-shifts';

const SHIFTS_URL = '/api/v1/shifts';
const VEHICLES_URL = '/api/v1/vehicles';
const DRIVERS_URL = '/api/v1/drivers';
const CLOSE_URL = '/api/v1/shifts/s-open/close';
const PHONE = '+221770000003';

const OPEN = shift({
  id: 's-open',
  status: 'OPEN',
  startedAt: '2026-12-18T07:04:00Z',
  endedAt: null,
  startOdometerKm: 12480,
  endOdometerKm: null,
  closedByRole: null,
});
const BY_DRIVER = shift({ id: 's-driver', closedByRole: 'DRIVER' });
const BY_MANAGER = shift({ id: 's-manager', closedByRole: 'FLEET_MANAGER' });
const CLOSED_NOW = shift({
  ...OPEN,
  status: 'CLOSED',
  endedAt: '2026-12-18T18:43:00Z',
  endOdometerKm: 12540,
  closedByRole: 'FLEET_MANAGER',
});

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe("Chauffeurs et services : fermeture d'un service oublié", () => {
  let fixture: ComponentFixture<DriversShifts>;
  let http: HttpTestingController;
  let root: HTMLElement;
  /** Lectures de `/drivers` faites à l'ouverture de la page. */
  let driverReadsAtLoad = 0;

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function load(
    roles: readonly BackofficeRole[] = ['FLEET_MANAGER'],
    { vehiclesFail = false } = {},
  ) {
    TestBed.configureTestingModule({
      imports: [DriversShifts],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(roles)),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(DriversShifts);
    root = fixture.nativeElement as HTMLElement;
    await settle();
    const vehicles = http.expectOne((r) => r.url === VEHICLES_URL);
    if (vehiclesFail) {
      vehicles.flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'Error' });
    } else {
      vehicles.flush({
        items: [vehicle({ id: OPEN.vehicle.id, odometerKm: 12486 })],
        nextCursor: null,
      });
    }
    http
      .expectOne((r) => r.url === SHIFTS_URL)
      .flush({ items: [OPEN, BY_DRIVER, BY_MANAGER], nextCursor: null });
    // Noms de la liste des services, puis bloc « Chauffeurs ».
    const driverReads = http.match((r) => r.url === DRIVERS_URL);
    driverReadsAtLoad = driverReads.length;
    for (const request of driverReads) {
      request.flush({ items: [driver({ phoneNumber: PHONE } as never)], nextCursor: null });
    }
    await settle();
  }

  const links = () => Array.from(root.querySelectorAll<HTMLButtonElement>('[data-shift-close]'));
  const drawer = () => root.querySelector('dialog');
  const field = () => root.querySelector<HTMLInputElement>('#shift-close-km')!;
  const content = () => text(drawer());

  function button(label: string): HTMLElement {
    const found = Array.from(drawer()!.querySelectorAll<HTMLElement>('button, a')).find(
      (item) => text(item) === label,
    );
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  async function click(label: string) {
    button(label).click();
    await settle();
  }

  async function type(value: string) {
    field().value = value;
    field().dispatchEvent(new Event('input'));
    await settle();
  }

  /** Ouvre le volet et répond à la lecture du numéro. */
  async function open(phone: string | undefined = PHONE) {
    links()[0].click();
    await settle();
    http
      .expectOne((r) => r.url === DRIVERS_URL)
      .flush({ items: [driver({ phoneNumber: phone } as never)], nextCursor: null });
    await settle();
  }

  /** Saisie, vérification et envoi. */
  async function submit(value = '12540'): Promise<TestRequest> {
    await type(value);
    await click('Vérifier la fermeture');
    await click('Fermer le service');
    return http.expectOne(CLOSE_URL);
  }

  async function refuse(request: TestRequest, status: number, code: string, extra: object = {}) {
    request.flush({ ...problem(status, code), ...extra }, { status, statusText: 'Refus' });
    await settle();
  }

  it('gestionnaire de flotte : « Fermer le service » sous chaque service ouvert seulement', async () => {
    await load();

    expect(links().map(text)).toEqual(['Fermer le service']);
    expect(links()[0].getAttribute('aria-label')).toBe(
      'Fermer le service de Modou Démo, ouvert le 18/12/2026 à 07:04',
    );
    expect(text(root)).toContain(
      'Services ouverts par les chauffeurs, fermés par eux ou par un gestionnaire de flotte, du plus récent au plus ancien.',
    );
  });

  it.each<[string, readonly BackofficeRole[], number]>([
    ['administrateur', ['ADMIN'], 3],
    ['opérateur', ['OPERATOR'], 2],
  ])('%s : aucun geste de fermeture', async (_name, roles, pageReads) => {
    await load(roles);

    expect(links()).toHaveLength(0);
    expect(drawer()).toBeNull();
    expect(text(root)).not.toContain('Fermer le service');
    // Seules lectures de `/drivers`, propres à la page : les noms des services, le bloc
    // « Chauffeurs » et, pour l'administrateur, le planning. Aucune lecture pour un numéro.
    expect(driverReadsAtLoad).toBe(pageReads);
    http.expectNone((r) => r.url === DRIVERS_URL);
  });

  it('marque seulement la ligne fermée par un gestionnaire', async () => {
    await load(['ADMIN']);
    const [, byDriver, byManager] = Array.from(root.querySelectorAll('tbody tr')).map(text);

    for (const mark of [
      'par un gestionnaire de flotte',
      'heure de la fermeture',
      "jusqu'à la fermeture",
    ]) {
      expect(byManager).toContain(mark);
      expect(byDriver).not.toContain(mark);
    }
    expect(byManager).toContain('8 h 05');
  });

  it('ne montre le numéro que dans le volet, jamais dans la page ni le stockage', async () => {
    await load();
    expect(root.innerHTML).not.toContain('770000003');
    expect(root.innerHTML).not.toContain('77 000 00 03');

    await open();

    expect(text(root.querySelector('[data-testid="shift-close-phone"]'))).toBe('+221 77 000 00 03');
    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('770000003');
    await click('Annuler');
    expect(root.innerHTML).not.toContain('77 000 00 03');
  });

  it('dit « numéro non renseigné » sans numéro', async () => {
    await load();
    await open('');

    expect(text(root.querySelector('[data-testid="shift-close-phone"]'))).toBe(
      'numéro non renseigné',
    );
  });

  it('dit « non lu » pour un chauffeur absent de la liste', async () => {
    await load();
    links()[0].click();
    await settle();
    http.expectOne((r) => r.url === DRIVERS_URL).flush({ items: [], nextCursor: null });
    await settle();

    expect(text(root.querySelector('[data-testid="shift-close-phone"]'))).toBe('non lu');
  });

  it('volet fermé avant la réponse : la lecture du numéro est abandonnée', async () => {
    await load();
    links()[0].click();
    await settle();
    const read = http.expectOne((r) => r.url === DRIVERS_URL);

    await click('Annuler');

    expect(drawer()).toBeNull();
    expect(read.cancelled).toBe(true);
    http.expectNone((r) => r.url === DRIVERS_URL);
  });

  it('refuse un champ vide ou non numérique sans rien envoyer', async () => {
    await load();
    await open();

    await click('Vérifier la fermeture');
    expect(content()).toContain('Saisissez le kilométrage de fin pour continuer.');
    expect(field().getAttribute('aria-invalid')).toBe('true');

    await type('12 540');
    await click('Vérifier la fermeture');
    expect(content()).toContain('Le kilométrage est un nombre entier, sans espace ni lettre.');
    http.expectNone(CLOSE_URL);
  });

  it('aide avec le dernier relevé lu', async () => {
    await load();
    await open();

    expect(content()).toContain('Au moins 12 486 km, le dernier relevé lu');
  });

  it('dit que le dernier relevé n’est pas lu', async () => {
    await load(['FLEET_MANAGER'], { vehiclesFail: true });
    await open();

    expect(content()).toContain("La liste des véhicules n'a pas pu être lue.");
    expect(content()).toContain('Le serveur refuse un kilométrage inférieur');
  });

  it('confirme en deux temps, envoie, puis montre la réussite et la ligne fermée', async () => {
    await load();
    await open();
    await type('12540');
    await click('Vérifier la fermeture');

    http.expectNone(CLOSE_URL);
    expect(content()).toContain('Un service fermé ne se rouvre pas.');
    expect(content()).toContain('60 km depuis la prise de service');

    await click('Fermer le service');
    const request = http.expectOne(CLOSE_URL);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ endOdometerKm: 12540 });
    expect(request.request.headers.get('Idempotency-Key')).toBeTruthy();
    expect(content()).toContain('Fermeture en cours…');
    expect((button('Revenir à la liste') as HTMLButtonElement).disabled).toBe(true);

    request.flush(shiftSummary({ shift: CLOSED_NOW, cashCollectedXof: 2000 }));
    await settle();

    expect(content()).toContain('Service fermé à 18:43.');
    expect(content()).toContain('Le montant des espèces à remettre peut encore changer');
    expect(text(root.querySelector('[data-testid="shift-close-cash"]'))).toContain('2 000 FCFA');
    expect(button('Voir la remise de caisse').getAttribute('href')).toBe('/caisse');
    expect(links()).toHaveLength(0);

    await click('Revenir à la liste');
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS * 2));
    await settle();
    expect(drawer()).toBeNull();
    expect(text(root.querySelector('.closed-notice'))).toContain(
      'Service fermé : Modou Démo, DEMO-ZG-01.',
    );
    http.expectNone((r) => r.url === SHIFTS_URL);
  });

  it('kilométrage refusé (422) : retour à la saisie, valeur gardée, nouvelle clé', async () => {
    await load();
    await open();
    const first = await submit('12400');
    await refuse(first, 422, 'ODOMETER_INVALID');

    expect(content()).toContain("Kilométrage refusé : rien n'a été enregistré");
    expect(content()).toContain('Dernier relevé lu : 12 486 km');
    expect(field().value).toBe('12400');
    expect(field().getAttribute('aria-invalid')).toBe('true');

    await click('Vérifier la fermeture');
    await click('Fermer le service');
    const second = http.expectOne(CLOSE_URL);
    expect(second.request.headers.get('Idempotency-Key')).not.toBe(
      first.request.headers.get('Idempotency-Key'),
    );
  });

  it('service déjà fermé (409) : « Actualiser la liste » relit les services', async () => {
    await load();
    await open();
    await refuse(await submit(), 409, 'NO_OPEN_SHIFT');

    expect(content()).toContain('Ce service est déjà fermé');
    await click('Actualiser la liste');
    expect(drawer()).toBeNull();
    http.expectOne((r) => r.url === SHIFTS_URL);
  });

  it('course en cours (409) : les deux cas, puis retour à la confirmation', async () => {
    await load();
    await open();
    await refuse(await submit(), 409, 'RIDE_IN_PROGRESS');

    expect(content()).toContain('Fermeture refusée : une course est en cours');
    expect(content()).toContain("Le passager n'est pas encore monté");
    expect(content()).toContain('Le passager est à bord');
    expect(button('Ouvrir « Courses »').getAttribute('href')).toBe('/courses');

    await click('Réessayer la fermeture');
    expect(content()).toContain('Un service fermé ne se rouvre pas.');
  });

  it('paiements Wave en attente (409) : toutes les courses, référence courte', async () => {
    await load();
    await open();
    await refuse(await submit(), 409, 'WAVE_PAYMENT_PENDING', {
      pendingWaveRides: [
        {
          rideId: 'b04e5d18-0000-7000-8000-000000000000',
          amountDueXof: 500,
          mobilePaymentDeadlineAt: '2026-12-18T18:58:00Z',
        },
        {
          rideId: '7f3a91c2-0000-7000-8000-000000000000',
          amountDueXof: 500,
          mobilePaymentDeadlineAt: '2026-12-18T18:50:00Z',
        },
      ],
    });

    expect(Array.from(root.querySelectorAll('.rides tbody tr')).map(text)).toEqual([
      'Terminée réf. 7f3a91c2500 FCFA 18:50',
      'Terminée réf. b04e5d18500 FCFA 18:58',
    ]);
    expect(content()).toContain("à l'échéance de chaque course, ici 18:58.");
  });

  it('réponse non reçue : « Réessayer » renvoie la même demande avec la même clé', async () => {
    await load();
    await open();
    const first = await submit();
    first.error(new ProgressEvent('error'));
    await settle();

    expect(content()).toContain('Fermeture non confirmée');
    await click('Réessayer la fermeture');
    const second = http.expectOne(CLOSE_URL);
    expect(second.request.body).toEqual(first.request.body);
    expect(second.request.headers.get('Idempotency-Key')).toBe(
      first.request.headers.get('Idempotency-Key'),
    );
    second.flush(shiftSummary({ shift: CLOSED_NOW }));
    await settle();
    expect(content()).toContain('Service fermé à 18:43.');
  });

  it('accès refusé (403) : message, accueil, et plus de numéro', async () => {
    await load();
    await open();
    await refuse(await submit(), 403, 'FORBIDDEN');

    expect(content()).toContain('Seul le gestionnaire de flotte ferme le service');
    expect(button("Retour à l'accueil")).toBeTruthy();
    expect(content()).not.toContain('77 000 00 03');
  });

  it.each<[number, string, string]>([
    [400, 'VALIDATION_ERROR', 'Le serveur a refusé un ou plusieurs champs.'],
    [401, 'UNAUTHENTICATED', "Votre session n'est plus valide."],
    [404, 'RESOURCE_NOT_FOUND', "Cet élément n'existe plus."],
    [409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS', 'La demande précédente est encore en cours'],
    [500, 'INTERNAL_ERROR', 'Le serveur a rencontré une erreur.'],
  ])('%i %s : message commun', async (status, code, message) => {
    await load();
    await open();
    await refuse(await submit(), status, code);

    expect(content()).toContain(message);
    expect(content()).toContain('Un service fermé ne se rouvre pas.');
  });

  it('5xx puis nouvel envoi : même clé', async () => {
    await load();
    await open();
    const first = await submit();
    await refuse(first, 500, 'INTERNAL_ERROR');
    await click('Fermer le service');

    expect(http.expectOne(CLOSE_URL).request.headers.get('Idempotency-Key')).toBe(
      first.request.headers.get('Idempotency-Key'),
    );
  });
});
