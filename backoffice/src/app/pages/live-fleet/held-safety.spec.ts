import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { Component, inject } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../testing/fake-realtime';
import { heldSafetyAlert, safetyAlert } from '../../../testing/tracking-fixtures';
import { Alert } from '../../api/alert.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { FleetAlertsStore } from './fleet-alerts-store';
import { SafetyAlerts } from './safety-alerts';

const ALERTS_URL = '/api/v1/alerts';
const ALERTS_TOPIC = '/topic/alerts';
const NOW = new Date('2026-12-27T10:24:00Z');

const HELD = heldSafetyAlert({ id: 'h-1' });
const RECEIVED_OPEN = safetyAlert({ id: 's-1', createdAt: '2026-12-27T10:23:00Z' });
const RECEIVED_HANDLED = safetyAlert({
  id: 's-2',
  status: 'ACKNOWLEDGED',
  createdAt: '2026-12-27T10:20:00Z',
});
const HANDLED_PATCH: Partial<Alert> = {
  status: 'ACKNOWLEDGED',
  acknowledgedAt: '2026-12-27T10:22:00Z',
  acknowledgedBy: { userId: 'u-1', role: 'OPERATOR', displayName: 'Nom à ne pas montrer' },
};

@Component({
  imports: [SafetyAlerts],
  providers: [FleetAlertsStore],
  template: `<h1 id="live-fleet-title" tabindex="-1">Flotte en direct</h1>
    <fj-safety-alerts [now]="now" />`,
})
class Host {
  readonly now = NOW;
  readonly store = inject(FleetAlertsStore);
}

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Alerte de sécurité gardée sur le téléphone', () => {
  let fixture: ComponentFixture<Host>;
  let host: Host;
  let http: HttpTestingController;
  let realtime: FakeRealtimeService;
  let root: HTMLElement;
  let messages = 0;

  afterEach(() => http.verify());

  async function settle() {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
  }

  async function render(alerts: Alert[], roles: readonly BackofficeRole[] = ['OPERATOR']) {
    realtime = new FakeRealtimeService();
    TestBed.configureTestingModule({
      imports: [Host],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(roles)),
        provideFakeRealtime(realtime),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Host);
    host = fixture.componentInstance;
    root = fixture.nativeElement as HTMLElement;
    host.store.load();
    await settle();
    expectList().flush({ items: alerts, nextCursor: null });
    await settle();
  }

  function expectList(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === ALERTS_URL);
  }

  async function push(alert: unknown, type: 'ALERT_RAISED' | 'ALERT_UPDATED' = 'ALERT_UPDATED') {
    messages += 1;
    realtime.push(
      { type, messageId: `m-${messages}`, sentAt: '2026-12-27T10:24:00Z', data: { alert } },
      ALERTS_TOPIC,
    );
    await settle();
  }

  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    return text(root.querySelector('[data-testid="safety-alerts-announce"]'));
  }

  function row(id: string): HTMLElement {
    const found = root.querySelector<HTMLElement>(`[data-safety-alert="${id}"]`);
    if (!found) {
      throw new Error(`Ligne absente : ${id}`);
    }
    return found;
  }

  function field(id: string, testId: string): string {
    return text(row(id).querySelector(`[data-testid="${testId}"]`));
  }

  function ids(): string[] {
    return Array.from(root.querySelectorAll<HTMLElement>('[data-safety-alert]')).map(
      (item) => item.dataset['safetyAlert'] ?? '',
    );
  }

  function action(id: string): HTMLButtonElement | null {
    return row(id).querySelector<HTMLButtonElement>('[data-testid="safety-held-ack"]');
  }

  const summary = () => text(root.querySelector('[data-testid="safety-alerts-summary"]'));
  const receivedLine = () => text(root.querySelector('[data-testid="safety-held-received"]'));
  const drawer = () => root.querySelector<HTMLElement>('dialog.drawer');

  it('en cours : titre, badge, chauffeur, véhicule, nombre, heures de Dakar, sans rien d’autre', async () => {
    await render([HELD]);

    expect(text(row('h-1'))).toContain('Alerte de sécurité gardée sur le téléphone');
    expect(field('h-1', 'safety-held-status')).toBe('À prendre en charge');
    expect(field('h-1', 'safety-held-who')).toBe(
      'Modou DÉMO · DEMO-ZG-02 · N° 02 · 1 alerte gardée',
    );
    expect(field('h-1', 'safety-held-dates')).toBe(
      'Plus ancienne : 27/12/2026 · 09:12 · Suppression à 72 h : 30/12/2026 · 09:12',
    );
    expect(summary()).toBe('1 alerte gardée à traiter');
    expect(text(action('h-1'))).toBe('Prendre en charge');
    expect(action('h-1')?.getAttribute('aria-label')?.replace(/\s/g, ' ')).toBe(
      "Prendre en charge l'alerte de sécurité gardée de DEMO-ZG-02, plus ancienne : 27/12/2026 · 09:12",
    );
    expect(root.querySelectorAll('[data-testid="safety-held-alert"] button')).toHaveLength(1);
  });

  it('prise en charge : badge, heure et rôle de l’auteur, plus de bouton', async () => {
    await render([{ ...HELD, ...HANDLED_PATCH }]);

    expect(field('h-1', 'safety-held-status')).toBe('Prise en charge');
    expect(field('h-1', 'safety-held-ack-line')).toBe(
      "Prise en charge à 10:22:00 Opérateur d'exploitation",
    );
    expect(action('h-1')).toBeNull();
    expect(root.textContent).not.toContain('Nom à ne pas montrer');
  });

  it.each([
    ['EXPIRED_ON_PHONE', 'Supprimée sur le téléphone'],
    ['NO_LONGER_HELD', 'Renvoi refusé ou plus gardée'],
    ['VALEUR_FUTURE', 'Renvoi refusé ou plus gardée'],
  ])('perdue (%s) : issue dans le badge, « Accuser réception »', async (outcome, badge) => {
    await render([{ ...HELD, heldSafetyOutcome: outcome as Alert['heldSafetyOutcome'] }]);

    expect(field('h-1', 'safety-held-status')).toBe(badge);
    expect(field('h-1', 'safety-held-dates')).toContain('Échéance de 72 h : 30/12/2026 · 09:12');
    expect(text(action('h-1'))).toBe('Accuser réception');
  });

  it('passe à « perdue » par un message au même statut, sans revenir en arrière', async () => {
    await render([HELD]);

    await push({ ...HELD, heldSafetyOutcome: 'EXPIRED_ON_PHONE' });
    expect(field('h-1', 'safety-held-status')).toBe('Supprimée sur le téléphone');

    await push(HELD);
    expect(field('h-1', 'safety-held-status')).toBe('Supprimée sur le téléphone');
  });

  it('met à jour le nombre au même statut', async () => {
    await render([HELD]);

    await push({ ...HELD, heldActions: [{ type: 'SAFETY_ALERT', count: 2 }] });

    expect(field('h-1', 'safety-held-who')).toContain('2 alertes gardées');
  });

  it('écrit « Véhicule inconnu » et « heure inconnue » quand rien n’est servi', async () => {
    await render([{ ...HELD, vehicle: null, heldSince: null, heldExpiresAt: null }]);

    expect(field('h-1', 'safety-held-who')).toBe('Modou DÉMO · Véhicule inconnu · 1 alerte gardée');
    expect(field('h-1', 'safety-held-dates')).toBe(
      'Plus ancienne : heure inconnue · Suppression à 72 h : heure inconnue',
    );
  });

  it('échéance passée sans signalement : « dépassée », sans affirmer la suppression', async () => {
    await render([{ ...HELD, heldExpiresAt: '2026-12-27T09:00:00Z' }]);

    expect(field('h-1', 'safety-held-dates')).toContain(
      'Échéance de 72 h dépassée : 27/12/2026 · 09:00',
    );
    expect(field('h-1', 'safety-held-status')).toBe('À prendre en charge');
  });

  it('vient après les alertes reçues et compte à part', async () => {
    await render([HELD, RECEIVED_OPEN, RECEIVED_HANDLED]);

    expect(ids()).toEqual(['s-1', 's-2', 'h-1']);
    expect(summary()).toBe('1 alerte à accuser · 1 alerte gardée à traiter');
  });

  describe('résumé quand plus rien n’attend un geste (proposition 70)', () => {
    const NONE = "Toutes les alertes de sécurité ont fait l'objet d'un accusé de réception.";
    const HANDLED = heldSafetyAlert({ id: 'h-1', ...HANDLED_PATCH });
    const OTHER_HANDLED = heldSafetyAlert({ id: 'h-2', ...HANDLED_PATCH });
    const OTHER_RECEIVED = safetyAlert({ id: 's-3', status: 'ACKNOWLEDGED' });

    it.each([
      ['alertes accusées seules', [RECEIVED_HANDLED], NONE],
      ['une gardée prise en charge', [HANDLED], '1 alerte gardée prise en charge'],
      [
        'deux gardées prises en charge',
        [HANDLED, OTHER_HANDLED],
        '2 alertes gardées prises en charge',
      ],
      [
        'une de chaque',
        [RECEIVED_HANDLED, HANDLED],
        '1 réception accusée · 1 alerte gardée prise en charge',
      ],
      [
        'deux de chaque',
        [RECEIVED_HANDLED, OTHER_RECEIVED, HANDLED, OTHER_HANDLED],
        '2 réceptions accusées · 2 alertes gardées prises en charge',
      ],
    ])('%s', async (_case, alerts, expected) => {
      await render(alerts);

      expect(summary()).toBe(expected);
    });

    it('un geste encore attendu : les accusées et prises en charge ne sont pas comptées', async () => {
      await render([RECEIVED_OPEN, RECEIVED_HANDLED, HANDLED]);

      expect(summary()).toBe('1 alerte à accuser');
    });
  });

  it('au-delà de trois lignes : à traiter affichées (reçues puis gardées), les autres défilent', async () => {
    await render([{ ...HELD, id: 'h-2', ...HANDLED_PATCH }, HELD, RECEIVED_HANDLED, RECEIVED_OPEN]);

    expect(ids()).toEqual(['s-1', 'h-1', 's-2', 'h-2']);
    const scrollable = root.querySelector('[data-testid="safety-alerts-scrollable"]');
    expect(scrollable?.querySelectorAll('[data-safety-alert]')).toHaveLength(2);
  });

  it.each(['OPERATOR', 'FLEET_MANAGER', 'ADMIN'] as const)('%s peut agir', async (role) => {
    await render([HELD], [role]);

    expect(action('h-1')).not.toBeNull();
  });

  it('SUPPORT lit la ligne, sans bouton ni mention', async () => {
    await render([HELD], ['SUPPORT']);

    expect(field('h-1', 'safety-held-status')).toBe('À prendre en charge');
    expect(row('h-1').querySelector('button')).toBeNull();
    expect(text(row('h-1'))).not.toContain('Lecture seule');
  });

  it('annonce une alerte apparue par la plaque seule, jamais le nom', async () => {
    await render([]);

    await push(HELD, 'ALERT_RAISED');

    const said = await announced();
    expect(said).toBe('DEMO-ZG-02 : alerte de sécurité gardée sur le téléphone');
    expect(said).not.toContain('Modou');
  });

  it('annonce les comptes à l’ouverture, sans nom', async () => {
    await render([HELD, RECEIVED_OPEN]);

    expect(await announced()).toBe(
      'Alertes de sécurité : 1 alerte à accuser ; 1 alerte gardée à traiter.',
    );
  });

  describe('alerte devenue perdue', () => {
    const LOST_SAID = 'DEMO-ZG-02 : alerte gardée perdue, réception à accuser';

    it.each(['EXPIRED_ON_PHONE', 'NO_LONGER_HELD'] as const)(
      'annonce l’issue %s reçue sous le même identifiant, sans nom',
      async (outcome) => {
        await render([HELD]);

        await push({ ...HELD, heldSafetyOutcome: outcome });

        const said = await announced();
        expect(said).toBe(LOST_SAID);
        expect(said).not.toContain('Modou');
      },
    );

    it('l’annonce aussi quand une relecture la découvre', async () => {
      await render([HELD]);

      host.store.refresh(true);
      expectList().flush({
        items: [{ ...HELD, heldSafetyOutcome: 'EXPIRED_ON_PHONE' }],
        nextCursor: null,
      });
      await settle();

      expect(await announced()).toBe(LOST_SAID);
    });

    it('nouvelle alerte après une prise en charge : une seule annonce, sans « close »', async () => {
      const handled: Alert = { ...HELD, ...HANDLED_PATCH };
      await render([handled]);

      await push({ ...handled, status: 'RESOLVED', heldSafetyOutcome: 'NO_LONGER_HELD' });
      await push({ ...HELD, id: 'h-9', heldSafetyOutcome: 'NO_LONGER_HELD' }, 'ALERT_RAISED');

      const said = await announced();
      expect(said).toBe(LOST_SAID);
      expect(said).not.toContain('Modou');
    });

    it('n’est pas répétée par un message qui ne change pas l’issue', async () => {
      await render([HELD]);
      const lost: Alert = { ...HELD, heldSafetyOutcome: 'EXPIRED_ON_PHONE' };
      await push(lost);
      expect(await announced()).toBe(LOST_SAID);
      const set = vi.spyOn(host.store.urgent, 'set');

      await push({ ...lost, heldActions: [{ type: 'SAFETY_ALERT', count: 2 }] });

      expect(field('h-1', 'safety-held-who')).toContain('2 alertes gardées');
      expect(set).not.toHaveBeenCalled();
    });

    it('dit « Véhicule inconnu » sans véhicule', async () => {
      const unknown: Alert = { ...HELD, vehicle: null };
      await render([unknown]);

      await push({ ...unknown, heldSafetyOutcome: 'EXPIRED_ON_PHONE' });

      const said = await announced();
      expect(said).toBe('Véhicule inconnu : alerte gardée perdue, réception à accuser');
      expect(said).not.toContain('Modou');
    });
  });

  describe('arrivée de l’alerte réelle', () => {
    const CLOSED: Alert = {
      ...HELD,
      status: 'RESOLVED',
      heldSafetyOutcome: 'SAFETY_ALERT_RECEIVED',
    };

    it.each(['OPEN', 'ACKNOWLEDGED'] as const)(
      'ferme la ligne %s et dit où la trouver, jusqu’au changement suivant',
      async (status) => {
        await render([status === 'OPEN' ? HELD : { ...HELD, ...HANDLED_PATCH }]);

        await push(RECEIVED_OPEN, 'ALERT_RAISED');
        await push(CLOSED);

        expect(ids()).toEqual(['s-1']);
        expect(receivedLine()).toBe(
          'Alerte gardée reçue par FIDJU · DEMO-ZG-02 : elle figure dans les alertes de sécurité.',
        );
        const line = root.querySelector('[data-testid="safety-held-received"]');
        expect(line?.closest('[aria-live], [role="status"]')).toBeNull();
        expect(await announced()).not.toContain('Modou');

        await push({ ...RECEIVED_OPEN, status: 'ACKNOWLEDGED' });
        expect(receivedLine()).toBe('');
      },
    );

    it('garde la ligne après une relecture qui ne change rien', async () => {
      await render([HELD, RECEIVED_OPEN]);
      await push(CLOSED);

      host.store.refresh(true);
      expectList().flush({ items: [RECEIVED_OPEN], nextCursor: null });
      await settle();

      expect(receivedLine()).not.toBe('');
    });

    it('une fermeture après accusé d’une alerte perdue ne dit pas « reçue »', async () => {
      await render([{ ...HELD, heldSafetyOutcome: 'EXPIRED_ON_PHONE' }]);

      await push({ ...HELD, status: 'RESOLVED', heldSafetyOutcome: 'EXPIRED_ON_PHONE' });

      expect(root.querySelector('[data-testid="safety-alerts"]')).toBeNull();
      expect(await announced()).toBe('DEMO-ZG-02 : alerte close');
    });
  });

  describe('volet', () => {
    it('prise en charge : textes propres, consigne médicale, sans SMS ; ligne mise à jour', async () => {
      await render([HELD]);
      action('h-1')?.click();
      await settle();

      expect(text(drawer())).toContain("Prendre en charge l'alerte gardée");
      expect(text(drawer())).toContain(
        'DEMO-ZG-02 · Modou DÉMO · alerte de sécurité gardée sur le téléphone',
      );
      expect(text(drawer())).toContain("Aucun SMS n'est envoyé pour cette alerte gardée.");
      expect(text(drawer())).toContain('Ne notez aucun détail médical.');
      const submit = drawer()?.querySelector<HTMLButtonElement>('[data-testid="alert-ack-submit"]');
      expect(text(submit)).toBe('Prendre en charge');

      submit?.click();
      await settle();
      http
        .expectOne((r) => r.method === 'POST' && r.url === `${ALERTS_URL}/h-1/acknowledge`)
        .flush({ ...HELD, ...HANDLED_PATCH });
      await settle();
      expectList().flush({ items: [{ ...HELD, ...HANDLED_PATCH }], nextCursor: null });
      await settle();

      expect(field('h-1', 'safety-held-status')).toBe('Prise en charge');
      expect(drawer()).toBeNull();
    });

    it('perdue pendant la saisie : le volet passe à l’accusé de réception', async () => {
      await render([HELD]);
      action('h-1')?.click();
      await settle();

      await push({ ...HELD, heldSafetyOutcome: 'NO_LONGER_HELD' });

      expect(text(drawer())).toContain("Accuser réception de l'alerte gardée");
      expect(text(drawer())).toContain('la retire du bandeau');
      expect(text(drawer()?.querySelector('[data-testid="alert-ack-submit"]'))).toBe(
        'Accuser réception',
      );
    });
  });
});
