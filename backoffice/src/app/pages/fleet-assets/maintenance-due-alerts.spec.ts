import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Observable } from 'rxjs';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../testing/fake-realtime';
import { problem } from '../../../testing/fleet-fixtures';
import { maintenanceDueAlert } from '../../../testing/tracking-fixtures';
import { Alert } from '../../api/alert.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { MaintenanceDueAlerts, MaintenancePlanTarget } from './maintenance-due-alerts';
import { expectBackHome } from '../../../testing/back-home';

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
  let realtime: FakeRealtimeService;
  /** Écouteurs encore actifs sur le suivi des sessions de `/topic/alerts`. */
  let sessionListeners = 0;

  async function render(roles: readonly BackofficeRole[]) {
    auth = new FakeAuthService(roles);
    realtime = new FakeRealtimeService();
    sessionListeners = 0;
    const connectedTo = realtime.connectedTo.bind(realtime);
    realtime.connectedTo = (destination) =>
      new Observable<void>((subscriber) => {
        sessionListeners += 1;
        const subscription = connectedTo(destination).subscribe(subscriber);
        return () => {
          sessionListeners -= 1;
          subscription.unsubscribe();
        };
      });
    TestBed.configureTestingModule({
      imports: [MaintenanceDueAlerts],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(auth),
        provideFakeRealtime(realtime),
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
      expectBackHome(root);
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

    it('relit à la demande de la page sans annoncer de résultat, et abandonne une lecture en cours', async () => {
      await render(['FLEET_MANAGER']);
      await load();
      expect(await announced()).toBe('2 entretiens dus.');

      fixture.componentInstance.refresh();
      const first = expectAlerts();
      fixture.componentInstance.refresh();
      expect(first.cancelled).toBe(true);
      await load([A1, A2]);

      expect(cards()).toHaveLength(2);
      // Rien n'a changé : aucune nouvelle annonce, la zone n'est ni vidée ni réécrite.
      expect(text(root.querySelector('[data-testid="maintenance-due-announce"]'))).toBe(
        '2 entretiens dus.',
      );
      expect(await announced()).toBe('2 entretiens dus.');
    });

    it('annonce à la relecture de repli les entretiens dus fermés ou apparus, par immatriculation', async () => {
      const NBSP = ' ';
      await render(['FLEET_MANAGER']);
      await load();
      expect(await announced()).toBe('2 entretiens dus.');

      fixture.componentInstance.refresh();
      await load([]);

      expect(root.querySelector('[data-testid="maintenance-due-empty"]')).not.toBeNull();
      expect(await announced()).toBe(
        `Entretiens dus mis à jour${NBSP}: DEMO-ZG-01${NBSP}: entretien dû fermé${NBSP}; DEMO-ZG-02${NBSP}: entretien dû fermé.`,
      );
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

  describe('mises à jour poussées (/topic/alerts)', () => {
    const NBSP = ' ';
    /** Nouvel entretien dû, ouvert après A1. */
    const A5 = maintenanceDueAlert({
      id: 'a5',
      vehicle: { id: 'v3', plateNumber: 'DEMO-ZG-03', fleetNumber: '03' },
      maintenancePlanId: 'p3',
      maintenancePlanLabel: 'Pneus (démo)',
      createdAt: '2026-11-07T08:00:00Z',
    });

    function intro(): string {
      return text(root.querySelector('[data-testid="maintenance-due-intro"]'));
    }

    /** Session ouverte : la section se resynchronise par REST. */
    async function goLive(alerts: Alert[] = [A1, A2]) {
      realtime.open();
      await settle();
      expectAlerts().flush({ items: alerts, nextCursor: null });
      await settle();
    }

    function ids(): (string | undefined)[] {
      return cards().map((card) => card.dataset['alert']);
    }

    it('s’abonne à /topic/alerts et dit dans l’introduction quand la liste se met à jour', async () => {
      await render(['FLEET_MANAGER']);
      await load();
      expect(realtime.watched).toEqual(['/topic/alerts']);
      expect(intro()).toBe(
        `Alertes «${NBSP}entretien dû${NBSP}» ouvertes automatiquement quand l'échéance d'un plan d'entretien est atteinte ou entre dans son préavis. Elles se ferment d'elles-mêmes à l'enregistrement de l'entretien ou à la désactivation du plan. La liste est lue à l'ouverture de la page, après un changement d'entretien ou de kilométrage, et à la demande avec «${NBSP}Actualiser${NBSP}». Les heures sont celles de Dakar.`,
      );

      await goLive();
      expect(intro()).toContain(
        `Chaque alerte ouverte, prise en charge ou fermée s'affiche dès qu'elle change, et «${NBSP}Actualiser${NBSP}» relit la liste à tout moment.`,
      );
      expect(intro()).not.toContain('La liste est lue à l');
      expect(intro()).toMatch(/Les heures sont celles de Dakar\.$/);

      fixture.destroy();
      expect(realtime.listeners).toBe(0);
    });

    it('ne s’abonne pas pour un compte sans rôle de lecture des alertes', async () => {
      await render([]);
      realtime.open();
      await settle();
      expect(realtime.watched).toEqual([]);
      http.expectNone((r) => r.url === '/api/v1/alerts');
    });

    it('ALERT_RAISED : le nouvel entretien dû apparaît à sa place, sans relecture', async () => {
      await render(['FLEET_MANAGER']);
      await load();
      await goLive();

      realtime.pushAlert(A5);
      await settle();

      expect(ids()).toEqual(['a5', A1.id, 'a2']);
      expect(field(cards()[0], 'due-nature')).toContain('Pneus (démo)');
      expect(text(root.querySelector('[data-testid="maintenance-due-count"]'))).toBe('3');
      expect(fixture.componentInstance.dueVehicleIds().has('v3')).toBe(true);
      http.expectNone((r) => r.url === '/api/v1/alerts');
    });

    it('ALERT_UPDATED : prise en charge depuis un autre poste affichée sans relecture (rôle et heure)', async () => {
      await render(['OPERATOR']);
      await load();
      await goLive();
      expect(cards()[0].querySelector('[data-testid="due-ack-open"]')).not.toBeNull();

      realtime.pushAlert(
        {
          ...A1,
          status: 'ACKNOWLEDGED',
          acknowledgedAt: '2026-11-07T09:42:00Z',
          acknowledgedBy: { userId: 'u-fm', role: 'FLEET_MANAGER', displayName: 'Nom' },
          acknowledgementComment: 'Garage prévenu (démo)',
        },
        'ALERT_UPDATED',
      );
      await settle();

      expect(field(cards()[0], 'due-status')).toBe('Prise en charge');
      expect(field(cards()[0], 'due-ack')).toBe(
        'Prise en charge le 07/11/2026 · 09:42 · Gestionnaire de flotte',
      );
      expect(field(cards()[0], 'due-ack-comment')).toBe('Garage prévenu (démo)');
      expect(cards()[0].querySelector('[data-testid="due-ack-open"]')).toBeNull();
      expect(text(root)).not.toContain('Nom');
      http.expectNone((r) => r.url === '/api/v1/alerts');
    });

    it('RESOLVED : l’entretien enregistré disparaît, et le badge du véhicule avec lui', async () => {
      await render(['FLEET_MANAGER']);
      await load();
      await goLive();

      realtime.pushAlert({ ...A1, status: 'RESOLVED' }, 'ALERT_UPDATED');
      await settle();

      expect(ids()).toEqual(['a2']);
      expect(fixture.componentInstance.dueVehicleIds().has('v1')).toBe(false);
    });

    describe('annonces (#263)', () => {
      function region(): HTMLElement | null {
        return root.querySelector('[data-testid="maintenance-due-announce"]');
      }

      it('annonce une fois, par immatriculation seule, un entretien dû ajouté par un message', async () => {
        await render(['FLEET_MANAGER']);
        await load();
        await goLive();
        expect(await announced()).toBe('2 entretiens dus.');

        realtime.pushAlert({
          ...A5,
          driver: { id: 'd9', firstName: 'Awa', lastName: 'Démo' },
          position: { lat: 12.5655, lng: -16.2701 },
          acknowledgementComment: 'Commentaire (démo)',
        });
        await settle();

        expect(region()?.getAttribute('aria-live')).toBe('polite');
        const said = await announced();
        expect(said).toBe(`Entretiens dus mis à jour${NBSP}: DEMO-ZG-03${NBSP}: entretien dû.`);
        for (const hidden of ['Awa', 'Démo', '12.5655', '-16.2701', 'Commentaire', 'Pneus']) {
          expect(said).not.toContain(hidden);
        }

        // Le même message rejoué n'est pas annoncé de nouveau : la zone n'est même pas vidée (une
        // nouvelle annonce la viderait d'abord, `LiveMessage`).
        realtime.pushAlert(A5);
        await settle();
        expect(text(region())).toBe(said);
        expect(await announced()).toBe(said);
      });

      it('annonce un entretien dû fermé par un message', async () => {
        await render(['FLEET_MANAGER']);
        await load();
        await goLive();

        realtime.pushAlert({ ...A1, status: 'RESOLVED' }, 'ALERT_UPDATED');
        await settle();

        expect(await announced()).toBe(
          `Entretiens dus mis à jour${NBSP}: DEMO-ZG-01${NBSP}: entretien dû fermé.`,
        );
      });

      it('réunit dans une annonce deux messages poussés à moins de 100 ms', async () => {
        await render(['FLEET_MANAGER']);
        await load();
        await goLive();
        expect(await announced()).toBe('2 entretiens dus.');

        realtime.pushAlert({
          ...A5,
          driver: { id: 'd9', firstName: 'Awa', lastName: 'Démo' },
          position: { lat: 12.5655, lng: -16.2701 },
        });
        realtime.pushAlert({ ...A1, status: 'RESOLVED' }, 'ALERT_UPDATED');
        await settle();

        const said = await announced();
        expect(said).toBe(
          `Entretiens dus mis à jour${NBSP}: DEMO-ZG-01${NBSP}: entretien dû fermé${NBSP}; DEMO-ZG-03${NBSP}: entretien dû.`,
        );
        for (const hidden of ['Awa', 'Démo', '12.5655', '-16.2701', 'Vidange', 'Pneus']) {
          expect(said).not.toContain(hidden);
        }

        // Annonce écrite : le changement suivant ne reprend pas les précédents.
        realtime.pushAlert({ ...A5, status: 'RESOLVED' }, 'ALERT_UPDATED');
        await settle();
        expect(await announced()).toBe(
          `Entretiens dus mis à jour${NBSP}: DEMO-ZG-03${NBSP}: entretien dû fermé.`,
        );
      });

      it('annonce dans l’ordre un plan remplacé : fermeture puis ouverture du même véhicule', async () => {
        await render(['FLEET_MANAGER']);
        await load();
        await goLive();
        expect(await announced()).toBe('2 entretiens dus.');

        // `Action.REPLACE` côté cœur : l'alerte de l'ancienne échéance est fermée et une nouvelle
        // est ouverte pour le même véhicule, coup sur coup ; le message rejoué n'ajoute rien.
        const replacement = { ...A1, id: 'a6', createdAt: '2026-11-07T08:00:00Z' };
        realtime.pushAlert({ ...A1, status: 'RESOLVED' }, 'ALERT_UPDATED');
        realtime.pushAlert(replacement);
        realtime.pushAlert(replacement);
        await settle();

        expect(ids()).toEqual(['a6', 'a2']);
        expect(await announced()).toBe(
          `Entretiens dus mis à jour${NBSP}: DEMO-ZG-01${NBSP}: entretien dû fermé${NBSP}; DEMO-ZG-01${NBSP}: entretien dû.`,
        );
      });

      it('n’annonce rien quand des messages rapprochés se compensent', async () => {
        await render(['FLEET_MANAGER']);
        await load();
        await goLive();
        expect(await announced()).toBe('2 entretiens dus.');

        realtime.pushAlert(A5);
        realtime.pushAlert({ ...A5, status: 'RESOLVED' }, 'ALERT_UPDATED');
        await settle();

        expect(ids()).toEqual([A1.id, 'a2']);
        expect(await announced()).toBe('');
      });

      it('n’annonce ni une prise en charge faite ailleurs, ni un message ignoré', async () => {
        await render(['FLEET_MANAGER']);
        await load();
        await goLive();
        expect(await announced()).toBe('2 entretiens dus.');

        realtime.pushAlert(
          { ...A1, status: 'ACKNOWLEDGED', acknowledgedAt: '2026-11-07T09:42:00Z' },
          'ALERT_UPDATED',
        );
        realtime.pushAlert({ ...A2, status: 'OPEN', acknowledgedAt: null });
        realtime.pushAlert(maintenanceDueAlert({ id: 'autre', type: 'TABLET_SILENT' }));
        await settle();

        // Zone ni vidée ni réécrite.
        expect(text(region())).toBe('2 entretiens dus.');
        expect(await announced()).toBe('2 entretiens dus.');
      });

      it('n’annonce rien de plus à la resynchronisation quand la liste n’a pas changé', async () => {
        await render(['FLEET_MANAGER']);
        await load();
        expect(await announced()).toBe('2 entretiens dus.');

        // Resynchronisation : même liste relue, aucune annonce de changement.
        await goLive([A1, A2]);
        expect(text(region())).toBe('2 entretiens dus.');
        expect(await announced()).toBe('2 entretiens dus.');

        // Reconnexion : un entretien fermé pendant la coupure est annoncé à la relecture.
        realtime.drop();
        await settle();
        realtime.open();
        await settle();
        expectAlerts().flush({ items: [A2], nextCursor: null });
        await settle();
        expect(await announced()).toBe(
          `Entretiens dus mis à jour${NBSP}: DEMO-ZG-01${NBSP}: entretien dû fermé.`,
        );
      });

      it('n’annonce aucun changement à la première lecture, seulement son résultat', async () => {
        await render(['FLEET_MANAGER']);
        await load([A1, A2, A5]);

        expect(await announced()).toBe('3 entretiens dus.');
      });
    });

    it('ignore un message plus ancien et les autres types d’alerte', async () => {
      await render(['FLEET_MANAGER']);
      await load();
      await goLive();

      // A2 est déjà prise en charge : un ALERT_RAISED en retard ne la rouvre pas.
      realtime.pushAlert({ ...A2, status: 'OPEN', acknowledgedAt: null });
      await settle();

      expect(ids()).toEqual([A1.id, 'a2']);
      expect(field(cards()[1], 'due-status')).toBe('Prise en charge');
    });

    it.each([
      'TABLET_SILENT',
      'OUT_OF_ZONE',
      'SAFETY',
      'DRIVER_LICENSE_EXPIRING',
      'OFF_DUTY_MOVEMENT',
      'OFF_SCHEDULE_SHIFT',
    ] as const)('ignore une alerte %s, sans l’afficher ni la retenir', async (type) => {
      await render(['FLEET_MANAGER']);
      await load();
      await goLive();

      // ALERT_RAISED complet : chauffeur et position (fictifs) compris.
      realtime.pushAlert(
        maintenanceDueAlert({
          id: `autre-${type}`,
          type,
          vehicle: { id: 'v9', plateNumber: 'DEMO-ZG-09', fleetNumber: '09' },
          driver: { id: 'd9', firstName: 'Awa', lastName: 'Démo' },
          position: { lat: 12.5655, lng: -16.2701 },
          positionRecordedAt: '2026-11-07T09:40:00Z',
        }),
      );
      await settle();

      expect(ids()).toEqual([A1.id, 'a2']);
      expect(text(root)).not.toContain('DEMO-ZG-09');
      expect(text(root)).not.toContain('Awa');
      expect(fixture.componentInstance.dueVehicleIds().has('v9')).toBe(false);
      // Pas retenue pour la relecture suivante non plus.
      button('Actualiser la liste des entretiens dus').click();
      await settle();
      expectAlerts().flush({ items: [A1, A2], nextCursor: null });
      await settle();
      expect(ids()).toEqual([A1.id, 'a2']);
    });

    it('met le focus sur la carte quand « Prendre en charge » disparaît (prise en charge ailleurs)', async () => {
      await render(['OPERATOR']);
      await load();
      await goLive();
      const button = cards()[0].querySelector<HTMLButtonElement>('[data-testid="due-ack-open"]');
      button?.focus();
      expect(document.activeElement).toBe(button);

      realtime.pushAlert(
        { ...A1, status: 'ACKNOWLEDGED', acknowledgedAt: '2026-11-07T09:42:00Z' },
        'ALERT_UPDATED',
      );
      await settle();

      expect(cards()[0].querySelector('[data-testid="due-ack-open"]')).toBeNull();
      expect(document.activeElement).toBe(cards()[0]);
    });

    it('met le focus sur le titre de la section quand la carte qui l’avait disparaît', async () => {
      await render(['OPERATOR']);
      await load();
      await goLive();
      cards()[0].querySelector<HTMLButtonElement>('[data-testid="due-ack-open"]')?.focus();

      realtime.pushAlert({ ...A1, status: 'RESOLVED' }, 'ALERT_UPDATED');
      await settle();

      expect(ids()).toEqual(['a2']);
      expect(document.activeElement).toBe(root.querySelector('#maintenance-due-title'));
    });

    it('ne touche pas au focus quand l’élément qui l’a reste affiché', async () => {
      await render(['FLEET_MANAGER']);
      await load();
      await goLive();
      const refresh = root.querySelector<HTMLButtonElement>(
        '[data-testid="maintenance-due-refresh"]',
      );
      refresh?.focus();

      realtime.pushAlert({ ...A1, status: 'RESOLVED' }, 'ALERT_UPDATED');
      await settle();

      expect(document.activeElement).toBe(refresh);
    });

    it('dit « Liste à jour en direct » près d’« Actualiser » en direct, « Liste lue le » sinon', async () => {
      await render(['FLEET_MANAGER']);
      await load();
      expect(text(root.querySelector('[data-testid="maintenance-due-read-at"]'))).toMatch(
        /^Liste lue le \d{2}\/\d{2}\/\d{4}/,
      );

      await goLive();
      expect(text(root.querySelector('[data-testid="maintenance-due-read-at"]'))).toMatch(
        /^Liste à jour en direct · relue le \d{2}\/\d{2}\/\d{4}/,
      );

      realtime.drop();
      await settle();
      expect(text(root.querySelector('[data-testid="maintenance-due-read-at"]'))).toMatch(
        /^Liste lue le /,
      );
    });

    it('se resynchronise à la reconnexion et garde un message reçu pendant la lecture', async () => {
      await render(['FLEET_MANAGER']);
      await load();
      await goLive();
      realtime.drop();
      await settle();
      expect(intro()).toContain('La liste est lue à l');

      realtime.open();
      await settle();
      const resync = expectAlerts();
      realtime.pushAlert(A5);
      await settle();
      // Réponse construite avant le message, sans A1 close pendant la coupure.
      resync.flush({ items: [A2], nextCursor: null });
      await settle();

      expect(ids()).toEqual(['a5', 'a2']);
    });

    it('annonce une seule fois le résultat du chargement quand la session s’ouvre pendant celui-ci', async () => {
      await render(['FLEET_MANAGER']);
      realtime.open();
      await settle();
      // Le chargement de l'ouverture est abandonné au profit de la resynchronisation.
      const requests = http.match((r) => r.url === '/api/v1/alerts');
      expect(requests).toHaveLength(2);
      expect(requests[0].cancelled).toBe(true);
      requests[1].flush({ items: [A1, A2], nextCursor: null });
      await settle();

      expect(cards()).toHaveLength(2);
      expect(await announced()).toBe('2 entretiens dus.');
    });
  });

  describe('prise en charge', () => {
    const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
    const NBSP = ' ';

    /** Déjà prise en charge par le gestionnaire de flotte, avec un commentaire. */
    const HANDLED = maintenanceDueAlert({
      ...A2,
      acknowledgedBy: {
        userId: 'u-fm',
        role: 'FLEET_MANAGER',
        displayName: 'Nom à ne pas montrer',
      },
      acknowledgementComment: 'Garage prévenu (démo)',
    });

    /** Réponse du serveur à la prise en charge de `A1`. */
    function acknowledgedA1(overrides: Partial<Alert> = {}): Alert {
      return maintenanceDueAlert({
        status: 'ACKNOWLEDGED',
        acknowledgedAt: '2026-11-07T10:42:30Z',
        acknowledgedBy: { userId: 'u-op', role: 'OPERATOR', displayName: null },
        acknowledgementComment: null,
        ...overrides,
      });
    }

    function expectAcknowledge(alertId = A1.id): TestRequest {
      return http.expectOne(
        (r) => r.method === 'POST' && r.url === `/api/v1/alerts/${alertId}/acknowledge`,
      );
    }

    function ackButtons(): HTMLButtonElement[] {
      return Array.from(root.querySelectorAll<HTMLButtonElement>('[data-testid="due-ack-open"]'));
    }

    function card(alertId: string): HTMLElement {
      const found = root.querySelector<HTMLElement>(`li[data-alert="${alertId}"]`);
      if (!found) {
        throw new Error(`Alerte absente : ${alertId}`);
      }
      return found;
    }

    function drawer(): HTMLElement | null {
      return root.querySelector<HTMLElement>('dialog.drawer');
    }

    function drawerButton(label: string): HTMLButtonElement | undefined {
      return Array.from(drawer()?.querySelectorAll('button') ?? []).find(
        (item) => text(item) === label,
      );
    }

    /** Comme un clic dans le navigateur : le bouton prend le focus, puis s'active. */
    async function openFor(alertId: string) {
      const opener = root.querySelector<HTMLButtonElement>(`[data-ack-alert="${alertId}"]`);
      opener?.focus();
      opener?.click();
      await settle();
      await settle();
    }

    async function typeComment(value: string) {
      const input = root.querySelector<HTMLTextAreaElement>('#alert-ack-comment');
      if (!input) {
        throw new Error('Champ du commentaire absent');
      }
      input.value = value;
      input.dispatchEvent(new Event('input'));
      await settle();
    }

    async function submit() {
      root.querySelector<HTMLButtonElement>('[data-testid="alert-ack-submit"]')?.click();
      await settle();
    }

    describe('rôles', () => {
      for (const role of ['OPERATOR', 'FLEET_MANAGER', 'ADMIN'] as const) {
        it(`propose « Prendre en charge » sur un entretien dû à traiter seulement (${role})`, async () => {
          await render([role]);
          await load([A1, HANDLED]);

          expect(ackButtons().map((item) => item.dataset['ackAlert'])).toEqual([A1.id]);
          expect(text(ackButtons()[0])).toBe('Prendre en charge');
          // Nom accessible : texte visible en tête (WCAG 2.5.3), véhicule et nature.
          expect(ackButtons()[0].getAttribute('aria-label')).toBe(
            `Prendre en charge l'entretien dû de DEMO-ZG-01${NBSP}: Vidange (démo)`,
          );
          expect(card(HANDLED.id).querySelector('[data-testid="due-ack-open"]')).toBeNull();
        });
      }

      it('ne propose pas le bouton au support, qui voit pourtant la prise en charge', async () => {
        await render(['SUPPORT']);
        await load([A1, HANDLED]);

        expect(ackButtons()).toHaveLength(0);
        expect(field(card(HANDLED.id), 'due-ack')).toBe(
          'Prise en charge le 04/11/2026 · 08:00 · Gestionnaire de flotte',
        );
      });

      it('ne propose rien à un compte sans rôle du back-office, sans aucun appel', async () => {
        await render([]);
        http.expectNone((r) => r.url === '/api/v1/alerts');
        expect(ackButtons()).toHaveLength(0);
      });
    });

    it('nomme le bouton par le véhicule seul quand la nature manque', async () => {
      await render(['OPERATOR']);
      await load([NO_LABEL]);

      expect(ackButtons()[0].getAttribute('aria-label')).toBe(
        "Prendre en charge l'entretien dû de DEMO-ZG-01",
      );
    });

    it('montre l’auteur par son rôle seulement, la date et l’heure de Dakar et le commentaire', async () => {
      await render(['OPERATOR']);
      await load([A1, HANDLED]);

      const handled = card(HANDLED.id);
      expect(field(handled, 'due-status')).toBe('Prise en charge');
      expect(field(handled, 'due-ack')).toBe(
        'Prise en charge le 04/11/2026 · 08:00 · Gestionnaire de flotte',
      );
      expect(field(handled, 'due-ack-comment')).toBe('Garage prévenu (démo)');
      expect(text(handled)).not.toContain('Nom à ne pas montrer');
      expect(text(handled)).not.toContain('u-fm');
      // Aucune ligne de prise en charge sur une alerte à traiter.
      expect(card(A1.id).querySelector('[data-testid="due-ack"]')).toBeNull();
    });

    it('écrit l’heure seule, le rôle seul ou « heure non indiquée », selon la réponse', async () => {
      await render(['OPERATOR']);
      await load([
        maintenanceDueAlert({ ...A2, id: 'h1' }),
        maintenanceDueAlert({ ...A2, id: 'h2', acknowledgedAt: null }),
        maintenanceDueAlert({
          ...A2,
          id: 'h3',
          acknowledgedAt: null,
          acknowledgedBy: { userId: 'u', role: 'ADMIN', displayName: null },
        }),
      ]);

      expect(field(card('h1'), 'due-ack')).toBe('Prise en charge le 04/11/2026 · 08:00');
      expect(field(card('h2'), 'due-ack')).toBe('Prise en charge, heure non indiquée');
      expect(field(card('h3'), 'due-ack')).toBe('Prise en charge · Administrateur');
    });

    it('rend un commentaire hostile en texte, jamais en HTML', async () => {
      const hostile = '<img src=x onerror="alert(1)"><b>gras</b>';
      await render(['OPERATOR']);
      await load([maintenanceDueAlert({ ...HANDLED, acknowledgementComment: hostile })]);

      const shown = card(HANDLED.id).querySelector('[data-testid="due-ack-comment"]');
      expect(shown?.textContent).toBe(hostile);
      expect(shown?.querySelector('img, b')).toBeNull();
    });

    it('ouvre le volet propre à l’entretien dû, puis enregistre la prise en charge', async () => {
      await render(['OPERATOR']);
      await load([A1, HANDLED]);
      await openFor(A1.id);

      expect(drawer()).not.toBeNull();
      expect(text(drawer()?.querySelector('.drawer-title'))).toBe("Prendre en charge l'alerte");
      expect(text(drawer()?.querySelector('.drawer-subtitle'))).toBe(
        'DEMO-ZG-01 · Vidange (démo) · entretien dû depuis le 06/11/2026 · 09:15',
      );
      expect(text(drawer()?.querySelector('[data-testid="alert-ack-intro"]'))).toBe(
        "La prise en charge indique aux autres comptes du back-office que l'alerte est suivie. " +
          `Elle est enregistrée avec votre compte et l'heure${NBSP}; les autres comptes voient ` +
          "votre rôle et l'heure. L'alerte reste affichée jusqu'à sa fermeture automatique, " +
          "à l'enregistrement de l'entretien ou à la désactivation du plan d'entretien.",
      );
      expect(document.activeElement?.id).toBe('alert-ack-comment');

      await typeComment('Garage prévenu (démo)');
      await submit();
      const request = expectAcknowledge();
      expect(request.request.body).toEqual({ comment: 'Garage prévenu (démo)' });
      expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
      request.flush(acknowledgedA1({ acknowledgementComment: 'Garage prévenu (démo)' }));
      await settle();

      // Volet fermé, carte à jour sans attendre la relecture, liste gardée pendant la relecture.
      expect(drawer()).toBeNull();
      expect(cards()).toHaveLength(2);
      expect(field(card(A1.id), 'due-status')).toBe('Prise en charge');
      expect(field(card(A1.id), 'due-ack')).toBe(
        "Prise en charge le 07/11/2026 · 10:42 · Opérateur d'exploitation",
      );
      expect(field(card(A1.id), 'due-ack-comment')).toBe('Garage prévenu (démo)');
      expect(ackButtons()).toHaveLength(0);
      expect(await announced()).toBe('Entretien dû de DEMO-ZG-01 pris en charge.');
      expect(document.activeElement).toBe(card(A1.id));

      // Puis la liste est relue, sans résumé annoncé à la place de la prise en charge.
      await load([acknowledgedA1({ acknowledgementComment: 'Garage prévenu (démo)' }), HANDLED]);
      expect(field(card(A1.id), 'due-ack-comment')).toBe('Garage prévenu (démo)');
      expect(await announced()).toBe('Entretien dû de DEMO-ZG-01 pris en charge.');
    });

    it('un double clic n’envoie qu’une prise en charge', async () => {
      await render(['FLEET_MANAGER']);
      await load([A1]);
      await openFor(A1.id);

      const send = root.querySelector<HTMLButtonElement>('[data-testid="alert-ack-submit"]');
      send?.click();
      send?.click();
      await settle();

      // `expectOne` échouerait sur deux requêtes.
      expectAcknowledge().flush(acknowledgedA1());
      await settle();
      await load([acknowledgedA1()]);
    });

    it('409 : message dans le volet, liste relue aussitôt ; focus sur la carte à la fermeture', async () => {
      await render(['OPERATOR']);
      await load([A1]);
      await openFor(A1.id);
      await submit();
      expectAcknowledge().flush(
        problem(409, 'ALERT_ALREADY_ACKNOWLEDGED', { detail: 'Texte serveur' }),
        { status: 409, statusText: 'Conflict' },
      );
      await settle();

      const message = text(drawer()?.querySelector('fj-error-alert'));
      expect(message).toContain("Cette alerte n'est plus à traiter");
      expect(message).not.toContain('Texte serveur');
      expect(root.querySelector('[data-testid="alert-ack-submit"]')).toBeNull();
      // Relecture aussitôt : l'alerte a été prise en charge depuis un autre poste.
      await load([acknowledgedA1({ acknowledgedBy: { role: 'FLEET_MANAGER' } })]);
      expect(field(card(A1.id), 'due-ack')).toBe(
        'Prise en charge le 07/11/2026 · 10:42 · Gestionnaire de flotte',
      );

      drawerButton('Fermer')?.click();
      await settle();
      expect(drawer()).toBeNull();
      expect(document.activeElement).toBe(card(A1.id));
    });

    it('404 : alerte disparue, liste relue ; le focus revient au titre de la section', async () => {
      await render(['OPERATOR']);
      await load([A1]);
      await openFor(A1.id);
      await submit();
      expectAcknowledge().flush(problem(404, 'RESOURCE_NOT_FOUND'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();

      expect(text(drawer()?.querySelector('fj-error-alert'))).toContain(
        'Cette alerte est introuvable',
      );
      await load([]);

      drawerButton('Fermer')?.click();
      await settle();
      expect(document.activeElement?.id).toBe('maintenance-due-title');
    });

    it('403 : message de droits, plus d’envoi, aucune relecture', async () => {
      await render(['ADMIN']);
      await load([A1]);
      await openFor(A1.id);
      await submit();
      expectAcknowledge().flush(problem(403, 'FORBIDDEN'), {
        status: 403,
        statusText: 'Forbidden',
      });
      await settle();

      expect(text(drawer()?.querySelector('fj-error-alert'))).toContain(
        "Votre compte n'a pas le droit",
      );
      expect(root.querySelector('[data-testid="alert-ack-submit"]')).toBeNull();
      drawerButton('Fermer')?.click();
      await settle();
      http.expectNone((r) => r.method === 'GET' && r.url === '/api/v1/alerts');
      expect(field(card(A1.id), 'due-status')).toBe('À traiter');
    });

    it('coupure : nouvel essai avec la même clé ; liste relue à la fermeture du volet', async () => {
      await render(['OPERATOR']);
      await load([A1]);
      await openFor(A1.id);
      await submit();
      const first = expectAcknowledge();
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'));
      await settle();

      expect(text(drawer()?.querySelector('fj-error-alert'))).toContain(
        "La prise en charge n'est peut-être pas enregistrée",
      );
      await submit();
      const second = expectAcknowledge();
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      second.error(new ProgressEvent('error'));
      await settle();

      // Aucune relecture tant que le volet est ouvert ; une relecture à la fermeture.
      http.expectNone((r) => r.method === 'GET' && r.url === '/api/v1/alerts');
      drawerButton('Annuler')?.click();
      await settle();
      expect(drawer()).toBeNull();
      await load([A1]);
      expect(document.activeElement?.getAttribute('data-ack-alert')).toBe(A1.id);
    });

    it('« Annuler » ferme le volet sans appel ni relecture, focus sur le bouton', async () => {
      await render(['FLEET_MANAGER']);
      await load([A1]);
      const opener = ackButtons()[0];
      await openFor(A1.id);

      drawerButton('Annuler')?.click();
      await settle();

      expect(drawer()).toBeNull();
      http.expectNone(`/api/v1/alerts/${A1.id}/acknowledge`);
      http.expectNone((r) => r.method === 'GET' && r.url === '/api/v1/alerts');
      expect(document.activeElement).toBe(opener);
    });

    it('garde « Voir le plan d’entretien » à côté du bouton pour le gestionnaire de flotte', async () => {
      await render(['FLEET_MANAGER']);
      await load([A1]);

      const actions = card(A1.id).querySelector('.due-actions');
      expect(
        Array.from(actions?.querySelectorAll('button') ?? []).map((item) => text(item)),
      ).toEqual(['Prendre en charge', "Voir le plan d'entretien"]);
    });
  });

  describe('direct fermé à tout refus 401 ou 403 (#465)', () => {
    const OTHER = maintenanceDueAlert({
      id: 'a5',
      vehicle: { id: 'v3', plateNumber: 'DEMO-ZG-03', fleetNumber: '03' },
      createdAt: '2026-11-07T08:00:00Z',
    });

    function refuse(status: number): void {
      expectAlerts().flush(problem(status, status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
        status,
        statusText: status === 401 ? 'Unauthorized' : 'Forbidden',
      });
    }

    /** Alertes reçues gardées par la section (identifiants et rangs de `AlertFeed`). */
    function remembered(): number {
      return (fixture.componentInstance as unknown as { feed: { ranks: Map<string, number> } }).feed
        .ranks.size;
    }

    function expectLiveClosed(): void {
      expect(realtime.listeners).toBe(0);
      expect(sessionListeners).toBe(0);
      expect(remembered()).toBe(0);
    }

    /** Rien ne revient : ni alerte poussée, ni session rouverte, ni requête. */
    async function expectNothingComesBack(): Promise<void> {
      realtime.pushAlert(A1);
      realtime.pushAlert(OTHER);
      realtime.open();
      await settle();
      http.expectNone((r) => r.url === '/api/v1/alerts');
      expect(cards()).toHaveLength(0);
      expect(root.querySelectorAll('[data-testid="maintenance-due-error"]')).toHaveLength(1);
      expect(remembered()).toBe(0);
    }

    function reload(): void {
      (fixture.componentInstance as unknown as { reload(): void }).reload();
    }

    it.each([401, 403])('lecture initiale refusée (%i) : abonnement fermé', async (status) => {
      await render(['FLEET_MANAGER']);
      expect(realtime.listeners).toBe(1);
      expect(sessionListeners).toBe(1);
      realtime.pushAlert(A1);
      expect(remembered()).toBe(1);
      refuse(status);
      await settle();

      expectLiveClosed();
      await expectNothingComesBack();
    });

    it.each([401, 403])(
      'relecture demandée par la page refusée (%i) : abonnement fermé',
      async (status) => {
        await render(['FLEET_MANAGER']);
        await load();
        realtime.pushAlert(OTHER);
        expect(remembered()).toBeGreaterThan(0);
        fixture.componentInstance.refresh();
        refuse(status);
        await settle();

        expectLiveClosed();
        await expectNothingComesBack();
      },
    );

    it.each([401, 403])('resynchronisation refusée (%i) : abonnement fermé', async (status) => {
      await render(['FLEET_MANAGER']);
      await load();
      realtime.open();
      await settle();
      refuse(status);
      await settle();

      expectLiveClosed();
      await expectNothingComesBack();
    });

    it.each([401, 403])(
      'lecture complète réussie après un refus %i : abonnement rouvert une seule fois',
      async (status) => {
        await render(['FLEET_MANAGER']);
        await load();
        fixture.componentInstance.refresh();
        refuse(status);
        await settle();
        expectLiveClosed();

        reload();
        await settle();
        await load([A1, A2]);
        expect(realtime.listeners).toBe(1);
        expect(sessionListeners).toBe(1);
        expect(cards()).toHaveLength(2);

        // Une lecture réussie de plus ne double pas l'abonnement.
        reload();
        await settle();
        await load([A1, A2]);
        expect(realtime.listeners).toBe(1);
        expect(sessionListeners).toBe(1);

        // Le direct fonctionne de nouveau.
        realtime.pushAlert(OTHER);
        await settle();
        expect(cards()).toHaveLength(3);
      },
    );

    it.each([500, 0])('erreur %i sans refus : abonnement conservé', async (status) => {
      await render(['FLEET_MANAGER']);
      await load();
      fixture.componentInstance.refresh();
      expectAlerts().flush(null, { status, statusText: 'Erreur' });
      await settle();

      expect(realtime.listeners).toBe(1);
      expect(sessionListeners).toBe(1);
      expect(remembered()).toBeGreaterThan(0);

      // Le direct reste ouvert : une relecture réussie rend la liste, sans second abonnement.
      reload();
      await settle();
      await load([A1, A2]);
      expect(cards()).toHaveLength(2);
      expect(realtime.listeners).toBe(1);
      expect(sessionListeners).toBe(1);
      realtime.pushAlert(OTHER);
      await settle();
      expect(cards()).toHaveLength(3);
    });

    it('compte sans rôle de lecture : aucun abonnement, jamais rouvert', async () => {
      await render([]);
      expect(realtime.listeners).toBe(0);
      expect(sessionListeners).toBe(0);
    });
  });
});
