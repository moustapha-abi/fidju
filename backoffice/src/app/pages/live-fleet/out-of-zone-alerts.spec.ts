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
import { problem } from '../../../testing/fleet-fixtures';
import { outOfZoneAlert, silentAlert } from '../../../testing/tracking-fixtures';
import { Alert } from '../../api/alert.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { OutOfZoneAlerts } from './out-of-zone-alerts';
import { FleetAlertsStore } from './fleet-alerts-store';

const ALERTS_URL = '/api/v1/alerts';
const NOW = new Date('2026-11-05T10:42:05Z');
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Sortie de zone à traiter. */
const OPEN = outOfZoneAlert({ id: 'a-1' });

/** Sortie de zone déjà prise en charge par le gestionnaire, avec un commentaire. */
const HANDLED = outOfZoneAlert({
  id: 'a-2',
  status: 'ACKNOWLEDGED',
  vehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: null },
  acknowledgedAt: '2026-11-05T10:40:00Z',
  acknowledgedBy: { userId: 'u-fm', role: 'FLEET_MANAGER', displayName: 'Nom à ne pas montrer' },
  acknowledgementComment: 'Chauffeur joint (démo)',
});

/** Réponse du serveur à la prise en charge de `OPEN`. */
function acknowledgedOpen(overrides: Partial<Alert> = {}): Alert {
  return outOfZoneAlert({
    id: 'a-1',
    status: 'ACKNOWLEDGED',
    acknowledgedAt: '2026-11-05T10:42:30Z',
    acknowledgedBy: { userId: 'u-op', role: 'OPERATOR', displayName: null },
    acknowledgementComment: null,
    ...overrides,
  });
}

@Component({
  imports: [OutOfZoneAlerts],
  providers: [FleetAlertsStore],
  template: `<fj-out-of-zone-alerts [now]="now" (located)="located.push($event)" />`,
})
class Host {
  readonly now = NOW;
  readonly located: Alert[] = [];
  readonly store = inject(FleetAlertsStore);
}

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Sorties de zone : prise en charge', () => {
  let fixture: ComponentFixture<Host>;
  let http: HttpTestingController;
  let realtime: FakeRealtimeService;
  let root: HTMLElement;

  afterEach(() => http.verify());

  async function settle() {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
  }

  async function render(roles: readonly BackofficeRole[], alerts: Alert[] = [OPEN, HANDLED]) {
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
    root = fixture.nativeElement as HTMLElement;
    fixture.componentInstance.store.load();
    await settle();
    expectList().flush({ items: alerts, nextCursor: null });
    await settle();
  }

  function expectList(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === ALERTS_URL);
  }

  function expectAcknowledge(alertId = 'a-1'): TestRequest {
    return http.expectOne(
      (r) => r.method === 'POST' && r.url === `${ALERTS_URL}/${alertId}/acknowledge`,
    );
  }

  function ackButtons(): HTMLButtonElement[] {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('[data-testid="alert-ack-open"]'));
  }

  function item(alertId: string): HTMLElement {
    const row = root.querySelector(`[data-alert="${alertId}"]`);
    const found = row?.closest<HTMLElement>('li');
    if (!found) {
      throw new Error(`Alerte absente : ${alertId}`);
    }
    return found;
  }

  function drawer(): HTMLElement | null {
    return root.querySelector<HTMLElement>('dialog.drawer');
  }

  /** Comme un clic dans le navigateur : le bouton prend le focus, puis s'active. */
  async function openFor(alertId: string) {
    const button = root.querySelector<HTMLButtonElement>(`[data-ack-alert="${alertId}"]`);
    button?.focus();
    button?.click();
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

  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    return text(root.querySelector('[data-testid="zone-alerts-announce"]'));
  }

  describe('affichage', () => {
    it('montre immatriculation, numéro, statut et heure de sortie à l’heure de Dakar', async () => {
      await render(['OPERATOR']);

      expect(text(root.querySelector('h2'))).toBe('Sorties de zone');
      const vehicle = text(item('a-1').querySelector('[data-testid="alert-vehicle"]'));
      expect(vehicle).toContain('DEMO-ZG-02');
      expect(vehicle).toContain('N° 02');
      expect(text(item('a-1').querySelector('[data-testid="alert-status"]'))).toBe('À traiter');
      expect(text(item('a-1').querySelector('[data-testid="alert-exit"]'))).toBe(
        'Sortie de la zone de service à 10:37:30 · il y a 4 min',
      );
      expect(text(root.querySelector('[data-testid="zone-alerts-summary"]'))).toContain(
        '2 alertes',
      );
    });

    it('prend l’heure d’ouverture quand le point n’a pas d’horodatage', async () => {
      await render(['OPERATOR'], [outOfZoneAlert({ id: 'a-1', positionRecordedAt: null })]);

      expect(text(item('a-1').querySelector('[data-testid="alert-exit"]'))).toContain('10:37:32');
    });

    it('n’affiche ni chauffeur, ni coordonnée, ni identifiant', async () => {
      await render(['OPERATOR']);

      const shown = text(root);
      for (const hidden of ['Fatou', 'DÉMO', '12.57', '-16.20', '12,57', '-16,20', 'u-fm']) {
        expect(shown).not.toContain(hidden);
      }
      expect(root.querySelector('[data-testid="alert-driver"]')).toBeNull();
    });

    it('écrit « Point de sortie inconnu » sans position, sans centrer la carte', async () => {
      await render(['OPERATOR'], [outOfZoneAlert({ id: 'a-1', position: null })]);

      expect(text(item('a-1').querySelector('[data-testid="alert-position"]'))).toBe(
        'Point de sortie inconnu',
      );
      const row = root.querySelector<HTMLButtonElement>('button[data-alert="a-1"]');
      expect(row?.getAttribute('aria-disabled')).toBe('true');
      row?.click();
      expect(fixture.componentInstance.located).toEqual([]);
    });

    it('« localiser » : choisir la ligne émet l’alerte, avec une description pour le lecteur d’écran', async () => {
      await render(['OPERATOR']);
      const row = root.querySelector<HTMLButtonElement>('button[data-alert="a-1"]');
      row?.click();

      expect(fixture.componentInstance.located.map((alert) => alert.id)).toEqual(['a-1']);
      expect(row?.getAttribute('aria-describedby')).toBe('zone-alerts-center-hint');
      expect(text(root.querySelector('#zone-alerts-center-hint'))).toBe(
        'Centre la carte sur le premier point hors zone.',
      );
    });

    it('affiche un état vide sobre sans sortie de zone', async () => {
      await render(['OPERATOR'], []);

      expect(text(root.querySelector('[data-testid="zone-alerts-empty"]'))).toBe(
        'Aucune sortie de zone en cours',
      );
      expect(await announced()).toBe('Aucune sortie de zone.');
    });

    it('ne montre que les sorties de zone : une tablette silencieuse reste hors du panneau', async () => {
      await render(['OPERATOR'], [OPEN, silentAlert({ id: 'autre' })]);

      const rows = Array.from(root.querySelectorAll('[data-alert]'));
      expect(rows.map((row) => row.getAttribute('data-alert'))).toEqual(['a-1']);
    });

    it('signale un refus de lecture, sans coordonnée et sans doublon des actions du panneau voisin', async () => {
      realtime = new FakeRealtimeService();
      TestBed.configureTestingModule({
        imports: [Host],
        providers: [
          provideHttpClient(),
          provideHttpClientTesting(),
          provideRouter([]),
          provideI18n(),
          provideFakeAuth(new FakeAuthService(['OPERATOR'])),
          provideFakeRealtime(realtime),
        ],
      });
      http = TestBed.inject(HttpTestingController);
      fixture = TestBed.createComponent(Host);
      root = fixture.nativeElement as HTMLElement;
      fixture.componentInstance.store.load();
      await settle();
      expectList().flush(problem(403, 'ACCESS_DENIED'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(text(root.querySelector('[data-testid="zone-alerts-error"]'))).toBe(
        "Les sorties de zone n'ont pas pu être lues.",
      );
      expect(root.querySelector('[data-testid="alert-ack-open"]')).toBeNull();
      expect(root.querySelector('[data-alert]')).toBeNull();
    });
  });

  describe('mises à jour poussées', () => {
    it('une nouvelle sortie de zone apparaît sans relecture, et s’annonce par immatriculation', async () => {
      await render(['OPERATOR'], [HANDLED]);
      realtime.pushAlert(
        outOfZoneAlert({
          id: 'a-9',
          vehicle: { id: 'v-9', plateNumber: 'DEMO-ZG-09', fleetNumber: null },
        }),
      );
      await settle();

      expect(root.querySelector('[data-alert="a-9"]')).not.toBeNull();
      http.expectNone((r) => r.method === 'GET' && r.url === ALERTS_URL);
      const said = await announced();
      expect(said).toBe('Sorties de zone mises à jour : DEMO-ZG-09 : sortie de zone.');
      for (const hidden of ['Fatou', 'DÉMO', '12.57', '-16.20', '12,57', '-16,20']) {
        expect(said).not.toContain(hidden);
      }
    });

    it('une alerte accusée ailleurs prend son statut et le rôle de son auteur', async () => {
      await render(['OPERATOR']);
      realtime.pushAlert(acknowledgedOpen(), 'ALERT_UPDATED');
      await settle();

      expect(text(item('a-1').querySelector('[data-testid="alert-status"]'))).toBe(
        'Prise en charge',
      );
      expect(text(item('a-1').querySelector('[data-testid="alert-ack"]'))).toContain(
        "Opérateur d'exploitation",
      );
    });

    it('une alerte RESOLVED disparaît ; une alerte accusée reste affichée (aucune fermeture au retour dans la zone)', async () => {
      await render(['OPERATOR']);
      realtime.pushAlert(outOfZoneAlert({ id: 'a-1', status: 'RESOLVED' }), 'ALERT_UPDATED');
      await settle();

      expect(root.querySelector('[data-alert="a-1"]')).toBeNull();
      expect(root.querySelector('[data-alert="a-2"]')).not.toBeNull();
      expect(await announced()).toBe('Sorties de zone mises à jour : DEMO-ZG-02 : alerte close.');
    });
  });

  describe('rôles', () => {
    for (const role of ['OPERATOR', 'FLEET_MANAGER', 'ADMIN'] as const) {
      it(`propose « Prendre en charge » sur une alerte à traiter (${role})`, async () => {
        await render([role]);

        expect(ackButtons().map((button) => button.dataset['ackAlert'])).toEqual(['a-1']);
        expect(text(ackButtons()[0])).toBe('Prendre en charge');
        expect(ackButtons()[0].getAttribute('aria-label')).toBe(
          'Prendre en charge la sortie de zone de DEMO-ZG-02',
        );
      });
    }

    it('ne propose pas le bouton au support, qui voit pourtant la prise en charge', async () => {
      await render(['SUPPORT']);

      expect(ackButtons()).toHaveLength(0);
      expect(text(item('a-2').querySelector('[data-testid="alert-ack"]'))).toBe(
        'Prise en charge à 10:40:00 · Gestionnaire de flotte',
      );
    });
  });

  it('montre l’auteur par son rôle seulement, l’heure de Dakar et le commentaire', async () => {
    await render(['OPERATOR']);

    expect(text(item('a-2').querySelector('[data-testid="alert-status"]'))).toBe('Prise en charge');
    expect(text(item('a-2').querySelector('[data-testid="alert-ack"]'))).toBe(
      'Prise en charge à 10:40:00 · Gestionnaire de flotte',
    );
    expect(text(item('a-2').querySelector('[data-testid="alert-ack-comment"]'))).toBe(
      'Chauffeur joint (démo)',
    );
    expect(text(item('a-2'))).not.toContain('Nom à ne pas montrer');
    expect(text(item('a-2'))).not.toContain('u-fm');
    // Le bouton de la ligne (centrer la carte) ne contient pas le commentaire.
    expect(text(root.querySelector('[data-alert="a-2"]'))).not.toContain('Chauffeur joint');
  });

  it('rend un commentaire hostile en texte, jamais en HTML', async () => {
    const hostile = '<img src=x onerror="alert(1)"><b>gras</b>';
    await render(['OPERATOR'], [outOfZoneAlert({ ...HANDLED, acknowledgementComment: hostile })]);

    const shown = item('a-2').querySelector('[data-testid="alert-ack-comment"]');
    expect(shown?.textContent).toBe(hostile);
    expect(shown?.querySelector('img, b')).toBeNull();
  });

  it('ouvre le volet sur le commentaire, puis enregistre la prise en charge', async () => {
    await render(['OPERATOR']);
    await openFor('a-1');

    expect(drawer()).not.toBeNull();
    expect(text(drawer()?.querySelector('.drawer-title'))).toBe("Prendre en charge l'alerte");
    expect(text(drawer()?.querySelector('.drawer-subtitle'))).toBe(
      'DEMO-ZG-02 · sortie de zone à 10:37:30',
    );
    expect(document.activeElement?.id).toBe('alert-ack-comment');
    // Introduction propre à la sortie de zone : aucune fermeture automatique (ADR 0063, décision 4).
    expect(text(drawer()?.querySelector('[data-testid="alert-ack-intro"]'))).toBe(
      "La prise en charge indique aux autres comptes du back-office que l'alerte est suivie. " +
        "Elle est enregistrée avec votre compte et l'heure ; les autres comptes voient " +
        "votre rôle et l'heure. L'alerte ne se ferme pas d'elle-même au retour du véhicule " +
        "dans la zone : une nouvelle alerte n'est ouverte qu'à une nouvelle sortie après cette " +
        'prise en charge.',
    );

    await typeComment('Chauffeur joint (démo)');
    await submit();
    const request = expectAcknowledge();
    expect(request.request.body).toEqual({ comment: 'Chauffeur joint (démo)' });
    expect(request.request.headers.get('Idempotency-Key')).toMatch(UUID);
    request.flush(acknowledgedOpen({ acknowledgementComment: 'Chauffeur joint (démo)' }));
    await settle();

    // Volet fermé, ligne à jour sans attendre la relecture, puis liste relue.
    expect(drawer()).toBeNull();
    expect(text(item('a-1').querySelector('[data-testid="alert-status"]'))).toBe('Prise en charge');
    expect(text(item('a-1').querySelector('[data-testid="alert-ack"]'))).toBe(
      "Prise en charge à 10:42:30 · Opérateur d'exploitation",
    );
    expect(text(item('a-1').querySelector('[data-testid="alert-ack-comment"]'))).toBe(
      'Chauffeur joint (démo)',
    );
    expect(ackButtons()).toHaveLength(0);
    expect(await announced()).toBe('Sortie de zone de DEMO-ZG-02 prise en charge.');
    expect((document.activeElement as HTMLElement | null)?.dataset['alert']).toBe('a-1');

    expectList().flush({ items: [acknowledgedOpen(), HANDLED], nextCursor: null });
    await settle();
  });

  it('sans commentaire, n’affiche aucun bloc de commentaire', async () => {
    await render(['OPERATOR']);
    await openFor('a-1');
    await submit();
    expectAcknowledge().flush(acknowledgedOpen());
    await settle();
    expectList().flush({ items: [acknowledgedOpen(), HANDLED], nextCursor: null });
    await settle();

    expect(item('a-1').querySelector('[data-testid="alert-ack-comment"]')).toBeNull();
  });

  it('409 : message dans le volet et liste relue aussitôt', async () => {
    await render(['OPERATOR']);
    await openFor('a-1');
    await submit();
    expectAcknowledge().flush(problem(409, 'ALERT_ALREADY_ACKNOWLEDGED'), {
      status: 409,
      statusText: 'Conflict',
    });
    await settle();

    expect(text(drawer()?.querySelector('fj-error-alert'))).toContain(
      "Cette alerte n'est plus à traiter",
    );
    // Relecture aussitôt : l'alerte a été prise en charge par un autre compte.
    expectList().flush({
      items: [acknowledgedOpen({ acknowledgedBy: { role: 'FLEET_MANAGER' } }), HANDLED],
      nextCursor: null,
    });
    await settle();
    expect(text(item('a-1').querySelector('[data-testid="alert-ack"]'))).toBe(
      'Prise en charge à 10:42:30 · Gestionnaire de flotte',
    );

    // Fermeture : le bouton qui a ouvert le volet a disparu, le focus va à la ligne de l'alerte.
    Array.from(drawer()?.querySelectorAll('button') ?? [])
      .find((button) => text(button) === 'Fermer')
      ?.click();
    await settle();
    expect(drawer()).toBeNull();
    expect((document.activeElement as HTMLElement | null)?.dataset['alert']).toBe('a-1');
  });

  it('404 : alerte disparue, liste relue ; le focus revient au titre du panneau', async () => {
    await render(['OPERATOR']);
    await openFor('a-1');
    await submit();
    expectAcknowledge().flush(problem(404, 'RESOURCE_NOT_FOUND'), {
      status: 404,
      statusText: 'Not Found',
    });
    await settle();

    expect(text(drawer()?.querySelector('fj-error-alert'))).toContain(
      'Cette alerte est introuvable',
    );
    expectList().flush({ items: [HANDLED], nextCursor: null });
    await settle();

    Array.from(drawer()?.querySelectorAll('button') ?? [])
      .find((button) => text(button) === 'Fermer')
      ?.click();
    await settle();
    expect(document.activeElement?.id).toBe('zone-alerts-title');
  });

  it('coupure : nouvel essai avec la même clé ; liste relue à la fermeture', async () => {
    await render(['OPERATOR']);
    await openFor('a-1');
    await submit();
    const first = expectAcknowledge();
    const key = first.request.headers.get('Idempotency-Key');
    first.error(new ProgressEvent('error'));
    await settle();

    expect(drawer()).not.toBeNull();
    await submit();
    const second = expectAcknowledge();
    expect(second.request.headers.get('Idempotency-Key')).toBe(key);
    second.error(new ProgressEvent('error'));
    await settle();

    // Aucune relecture tant que le volet est ouvert ; une relecture à la fermeture.
    http.expectNone((r) => r.method === 'GET' && r.url === ALERTS_URL);
    Array.from(drawer()?.querySelectorAll('button') ?? [])
      .find((button) => text(button) === 'Annuler')
      ?.click();
    await settle();
    expect(drawer()).toBeNull();
    expectList().flush({ items: [OPEN, HANDLED], nextCursor: null });
    await settle();
    expect(document.activeElement?.getAttribute('data-ack-alert')).toBe('a-1');
  });

  it('« Annuler » ferme le volet sans appel ni relecture, focus sur le bouton', async () => {
    await render(['ADMIN']);
    const button = ackButtons()[0];
    await openFor('a-1');

    Array.from(drawer()?.querySelectorAll('button') ?? [])
      .find((item) => text(item) === 'Annuler')
      ?.click();
    await settle();

    expect(drawer()).toBeNull();
    http.expectNone(`${ALERTS_URL}/a-1/acknowledge`);
    http.expectNone((r) => r.method === 'GET' && r.url === ALERTS_URL);
    expect(document.activeElement).toBe(button);
  });

  describe('focus quand un message change la liste', () => {
    it('va à la ligne de l’alerte quand « Prendre en charge » disparaît (prise en charge ailleurs)', async () => {
      await render(['OPERATOR']);
      const button = root.querySelector<HTMLButtonElement>('[data-ack-alert="a-1"]');
      button?.focus();
      expect(document.activeElement).toBe(button);

      realtime.pushAlert(acknowledgedOpen(), 'ALERT_UPDATED');
      await settle();

      expect(root.querySelector('[data-ack-alert="a-1"]')).toBeNull();
      expect(document.activeElement).toBe(root.querySelector('button[data-alert="a-1"]'));
    });

    it('va au titre du panneau quand la ligne qui avait le focus disparaît (alerte fermée)', async () => {
      await render(['OPERATOR']);
      root.querySelector<HTMLButtonElement>('button[data-alert="a-1"]')?.focus();

      realtime.pushAlert(outOfZoneAlert({ id: 'a-1', status: 'RESOLVED' }), 'ALERT_UPDATED');
      await settle();

      expect(root.querySelector('[data-alert="a-1"]')).toBeNull();
      expect(document.activeElement).toBe(root.querySelector('#zone-alerts-title'));
    });

    it('ne touche pas au focus quand l’élément qui l’a reste affiché', async () => {
      await render(['OPERATOR']);
      const row = root.querySelector<HTMLButtonElement>('button[data-alert="a-2"]');
      row?.focus();

      realtime.pushAlert(outOfZoneAlert({ id: 'a-1', status: 'RESOLVED' }), 'ALERT_UPDATED');
      await settle();

      expect(document.activeElement).toBe(row);
    });
  });
});
