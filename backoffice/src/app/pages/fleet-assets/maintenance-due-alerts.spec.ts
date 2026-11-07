import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { problem } from '../../../testing/fleet-fixtures';
import { maintenanceDueAlert } from '../../../testing/tracking-fixtures';
import { Alert } from '../../api/alert.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { MaintenanceDueAlerts, MaintenancePlanTarget } from './maintenance-due-alerts';

/** « Vidange (démo) », échéance par kilométrage et par date, ouverte le 6 novembre à 09:15. */
const A1 = maintenanceDueAlert();
/** Échéance par date seule, prise en charge, véhicule sans numéro. */
const A2 = maintenanceDueAlert({
  id: 'a2',
  status: 'ACKNOWLEDGED',
  vehicle: { id: 'v2', plateNumber: 'DEMO-ZG-02', fleetNumber: null },
  maintenancePlanId: 'p2',
  maintenancePlanLabel: 'Freins (démo)',
  dueOdometerKm: null,
  dueDate: '2026-11-10',
  createdAt: '2026-11-03T23:30:00Z',
  acknowledgedAt: '2026-11-04T08:00:00Z',
});
/** Close entre-temps : jamais affichée. */
const RESOLVED = maintenanceDueAlert({ id: 'a3', status: 'RESOLVED' });

/** Libellé absent (hors contrat pour ce type) : repli sobre. */
const NO_LABEL = maintenanceDueAlert({ id: 'a4', maintenancePlanLabel: null });

describe('Entretiens dus', () => {
  let fixture: ComponentFixture<MaintenanceDueAlerts>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let auth: FakeAuthService;
  let requested: MaintenancePlanTarget[];

  async function render(roles: readonly BackofficeRole[]) {
    auth = new FakeAuthService(roles);
    TestBed.configureTestingModule({
      imports: [MaintenanceDueAlerts],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(MaintenanceDueAlerts);
    requested = [];
    fixture.componentInstance.planRequested.subscribe((target) => requested.push(target));
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectAlerts(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === '/api/v1/alerts');
  }

  async function load(alerts: Alert[] = [A1, A2]): Promise<void> {
    expectAlerts().flush({ items: alerts, nextCursor: null });
    // La nature vient de l'alerte : aucune lecture des plans, quel que soit le rôle.
    http.expectNone((r) => r.url === '/api/v1/maintenance-plans');
    await settle();
  }

  function cards(): HTMLElement[] {
    return Array.from(
      root.querySelectorAll<HTMLElement>('[data-testid="maintenance-due-list"] li'),
    );
  }

  function text(element: Element | null | undefined): string {
    return (element?.textContent ?? '').replace(/[ \t\n\r]+/g, ' ').trim();
  }

  function field(card: Element, testId: string): string {
    return text(card.querySelector(`[data-testid="${testId}"]`));
  }

  /** Immatriculation, puis numéro du tricycle s'il en a un. */
  function vehicleOf(card: Element): string[] {
    return Array.from(card.querySelectorAll('[data-testid="due-vehicle"] > span')).map((span) =>
      text(span),
    );
  }

  function button(label: string, scope: ParentNode = root): HTMLButtonElement {
    const found = Array.from(scope.querySelectorAll('button')).find(
      (item) => item.textContent?.trim() === label || item.getAttribute('aria-label') === label,
    );
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS + 20));
    await settle();
    return text(root.querySelector('[data-testid="maintenance-due-announce"]'));
  }

  afterEach(() => http.verify());

  describe('gestionnaire de flotte', () => {
    it('lit les alertes MAINTENANCE_DUE ouvertes ou prises en charge, sans lire les plans', async () => {
      await render(['FLEET_MANAGER']);
      expect(root.textContent).toContain('Chargement des entretiens dus…');

      const request = expectAlerts();
      expect(request.request.params.getAll('status')).toEqual(['OPEN', 'ACKNOWLEDGED']);
      expect(request.request.params.getAll('type')).toEqual(['MAINTENANCE_DUE']);
      expect(request.request.params.get('limit')).toBe('100');
      expect(request.request.params.has('vehicleId')).toBe(false);
      request.flush({ items: [A1, A2, RESOLVED], nextCursor: null });
      // La nature est portée par l'alerte (contrat 3.6.0) : aucune lecture des plans.
      http.expectNone((r) => r.url === '/api/v1/maintenance-plans');
      await settle();

      expect(cards()).toHaveLength(2);
      expect(text(root.querySelector('[data-testid="maintenance-due-count"]'))).toBe('2');
      expect(await announced()).toBe('2 entretiens dus.');
    });

    it('affiche véhicule, nature, échéances au format français et heure de Dakar', async () => {
      await render(['FLEET_MANAGER']);
      await load();

      const [first, second] = cards();
      expect(vehicleOf(first)).toEqual(['DEMO-ZG-01', 'n° 01']);
      expect(field(first, 'due-status')).toBe('À traiter');
      expect(field(first, 'due-nature')).toBe("Nature de l'entretien\u00a0: Vidange (démo)");
      // Une ligne par échéance : kilométrage, puis date.
      expect(
        Array.from(first.querySelectorAll('[data-testid="due-deadline"] .line')).map((line) =>
          text(line),
        ),
      ).toEqual([
        'Échéance au compteur\u00a0: 12\u202f500\u00a0km',
        'Échéance à la date du 20/11/2026',
      ]);
      expect(field(first, 'due-since')).toBe('Alerte depuis le 06/11/2026 · 09:15');

      expect(vehicleOf(second)).toEqual(['DEMO-ZG-02']);
      expect(field(second, 'due-status')).toBe('Prise en charge');
      expect(field(second, 'due-nature')).toBe("Nature de l'entretien\u00a0: Freins (démo)");
      expect(field(second, 'due-deadline')).toBe('Échéance à la date du 10/11/2026');
      // 23:30 UTC = 23:30 à Dakar, quel que soit le fuseau du poste.
      expect(field(second, 'due-since')).toBe('Alerte depuis le 03/11/2026 · 23:30');
    });

    it('« Voir le plan d’entretien » demande le plan du véhicule à la page', async () => {
      await render(['FLEET_MANAGER']);
      await load();

      const link = button("Voir le plan d'entretien de DEMO-ZG-02");
      expect(link.textContent?.trim()).toBe("Voir le plan d'entretien");
      link.click();
      expect(requested).toEqual([{ vehicleId: 'v2', planId: 'p2' }]);
    });

    it('n’offre pas l’accès au plan sans plan ni véhicule', async () => {
      await render(['FLEET_MANAGER']);
      await load([
        maintenanceDueAlert({ id: 'x1', maintenancePlanId: null }),
        maintenanceDueAlert({ id: 'x2', vehicle: null }),
      ]);

      expect(cards()).toHaveLength(2);
      expect(root.querySelector('[data-testid="due-show-plan"]')).toBeNull();
      expect(field(cards()[1], 'due-vehicle')).toBe('Véhicule inconnu');
      // La nature reste lue dans l'alerte, même sans plan rattaché.
      expect(field(cards()[0], 'due-nature')).toBe("Nature de l'entretien\u00a0: Vidange (démo)");
    });

    it('affiche « nature non indiquée » quand l’alerte n’a pas de libellé, sans masquer l’alerte', async () => {
      await render(['FLEET_MANAGER']);
      await load([
        NO_LABEL,
        maintenanceDueAlert({ id: 'a5', maintenancePlanLabel: '   ' }),
        maintenanceDueAlert({ id: 'a6', maintenancePlanLabel: undefined }),
      ]);

      expect(cards()).toHaveLength(3);
      for (const card of cards()) {
        // Pas de préfixe « Nature de l'entretien : » répété devant le repli.
        expect(field(card, 'due-nature')).toBe("Nature de l'entretien non indiquée");
        expect(card.querySelector('[data-testid="due-nature"] .muted')).not.toBeNull();
        expect(field(card, 'due-deadline')).toContain('12\u202f500\u00a0km');
      }
      // L'accès au plan ne dépend que de l'identifiant du plan et du véhicule.
      expect(root.querySelectorAll('[data-testid="due-show-plan"]')).toHaveLength(3);
    });

    it('donne au tableau des véhicules ceux qui ont un entretien dû', async () => {
      await render(['FLEET_MANAGER']);
      await load([A1, A2, maintenanceDueAlert({ id: 'x', vehicle: null })]);

      expect([...fixture.componentInstance.dueVehicleIds()]).toEqual(['v1', 'v2']);
    });
  });

  describe('rôles', () => {
    for (const role of ['OPERATOR', 'SUPPORT'] as const) {
      it(`montre à ${role} les alertes avec la nature de l'entretien, sans accès aux plans (réservés)`, async () => {
        await render([role]);
        await load([A1, A2]);

        expect(cards()).toHaveLength(2);
        expect(vehicleOf(cards()[0])).toEqual(['DEMO-ZG-01', 'n° 01']);
        expect(field(cards()[0], 'due-nature')).toBe("Nature de l'entretien\u00a0: Vidange (démo)");
        expect(field(cards()[1], 'due-nature')).toBe("Nature de l'entretien\u00a0: Freins (démo)");
        expect(field(cards()[0], 'due-deadline')).toContain('12\u202f500\u00a0km');
        expect(root.querySelector('[data-testid="due-show-plan"]')).toBeNull();
      });

      it(`montre à ${role} le repli quand le libellé manque`, async () => {
        await render([role]);
        await load([NO_LABEL]);

        expect(field(cards()[0], 'due-nature')).toBe("Nature de l'entretien non indiquée");
        expect(root.querySelector('[data-testid="due-show-plan"]')).toBeNull();
      });

      it(`ne lit jamais les plans pour ${role}, même à la relecture`, async () => {
        await render([role]);
        await load([A1]);
        fixture.componentInstance.refresh();
        await load([A1]);
        button('Actualiser la liste des entretiens dus').click();
        await settle();
        await load([A1]);
        http.expectNone((r) => r.url === '/api/v1/maintenance-plans');
      });
    }

    it('montre la nature et l’accès au plan à l’administrateur', async () => {
      await render(['ADMIN']);
      await load([A1]);

      expect(field(cards()[0], 'due-nature')).toContain('Vidange (démo)');
      expect(root.querySelector('[data-testid="due-show-plan"]')).not.toBeNull();
    });

    it('n’affiche rien et n’appelle pas l’API pour un compte sans rôle de lecture des alertes', async () => {
      await render([]);
      http.expectNone((r) => r.url === '/api/v1/alerts');
      http.expectNone((r) => r.url === '/api/v1/maintenance-plans');

      expect(root.querySelector('[data-testid="maintenance-due"]')).toBeNull();
      expect(text(root)).toBe('');
      fixture.componentInstance.refresh();
      http.expectNone((r) => r.url === '/api/v1/alerts');
    });
  });

  describe('états', () => {
    it('affiche l’état vide', async () => {
      await render(['FLEET_MANAGER']);
      await load([]);

      expect(text(root.querySelector('[data-testid="maintenance-due-empty"]'))).toBe(
        "Aucun entretien dû pour l'instant.",
      );
      expect(text(root.querySelector('[data-testid="maintenance-due-count"]'))).toBe('0');
      expect(await announced()).toBe('Aucun entretien dû.');
    });

    it('signale une erreur réseau et relit avec « Réessayer »', async () => {
      await render(['OPERATOR']);
      expectAlerts().error(new ProgressEvent('error'), { status: 0, statusText: '' });
      await settle();

      const error = root.querySelector('[data-testid="maintenance-due-error"]');
      expect(error?.getAttribute('role')).toBe('alert');
      expect(text(error)).toContain("Les entretiens dus n'ont pas pu être lus.");
      button('Réessayer').click();
      await settle();
      await load([A1]);
      expect(cards()).toHaveLength(1);
    });

    it('propose de se reconnecter sur un 401', async () => {
      await render(['FLEET_MANAGER']);
      expectAlerts().flush(problem(401, 'UNAUTHENTICATED'), {
        status: 401,
        statusText: 'Unauthorized',
      });
      http.expectNone((r) => r.url === '/api/v1/maintenance-plans');
      await settle();

      expect(root.querySelector('[data-testid="maintenance-due-error"]')).not.toBeNull();
      expect(() => button('Réessayer')).toThrow();
      button('Se reconnecter').click();
      expect(auth.login).toHaveBeenCalledOnce();
    });

    it('n’offre ni « Réessayer » ni relecture après un refus 403', async () => {
      await render(['SUPPORT']);
      expectAlerts().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(root.querySelector('[data-testid="maintenance-due-error"]')).not.toBeNull();
      expect(root.querySelectorAll('button')).toHaveLength(0);
      fixture.componentInstance.refresh();
      http.expectNone((r) => r.url === '/api/v1/alerts');
    });
  });

  describe('relecture', () => {
    it('« Actualiser » relit sans effacer la liste, puis annonce le résultat', async () => {
      await render(['FLEET_MANAGER']);
      await load();
      expect(text(root.querySelector('[data-testid="maintenance-due-read-at"]'))).toMatch(
        /^Liste lue le \d{2}\/\d{2}\/\d{4} · \d{2}:\d{2}$/,
      );

      button('Actualiser la liste des entretiens dus').click();
      await settle();
      expect(cards()).toHaveLength(2);
      const refresh = root.querySelector('[data-testid="maintenance-due-refresh"]');
      expect(refresh?.getAttribute('aria-disabled')).toBe('true');
      expect(text(refresh)).toBe('Lecture…');
      // WCAG 2.5.3 : pas de nom accessible différent du texte visible pendant la lecture.
      expect(refresh?.hasAttribute('aria-label')).toBe(false);
      // Un second clic pendant la lecture ne relance rien.
      (refresh as HTMLButtonElement).click();
      await settle();

      await load([A2]);
      expect(cards()).toHaveLength(1);
      expect(refresh?.hasAttribute('aria-disabled')).toBe(false);
      expect(refresh?.getAttribute('aria-label')).toBe('Actualiser la liste des entretiens dus');
      expect(await announced()).toBe('1 entretien dû.');
    });

    it('relit à la demande de la page sans annonce, et abandonne une lecture en cours', async () => {
      await render(['FLEET_MANAGER']);
      await load();
      expect(await announced()).toBe('2 entretiens dus.');

      fixture.componentInstance.refresh();
      const first = expectAlerts();
      fixture.componentInstance.refresh();
      expect(first.cancelled).toBe(true);
      await load([]);

      expect(cards()).toHaveLength(0);
      expect(root.querySelector('[data-testid="maintenance-due-empty"]')).not.toBeNull();
      expect(await announced()).toBe('2 entretiens dus.');
    });

    it('ne lance aucune relecture d’elle-même (aucun minuteur)', async () => {
      vi.useFakeTimers();
      try {
        await render(['FLEET_MANAGER']);
        await load();
        vi.advanceTimersByTime(60 * 60 * 1000);
        http.expectNone((r) => r.url === '/api/v1/alerts');
      } finally {
        vi.useRealTimers();
      }
    });
  });
});
