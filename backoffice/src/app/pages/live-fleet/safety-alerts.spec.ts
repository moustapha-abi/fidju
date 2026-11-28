import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { Component, inject, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../testing/fake-realtime';
import { problem } from '../../../testing/fleet-fixtures';
import { ride } from '../../../testing/ride-fixtures';
import { safetyAlert, silentAlert } from '../../../testing/tracking-fixtures';
import { Alert } from '../../api/alert.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { FleetAlertsStore } from './fleet-alerts-store';
import { SafetyAlerts } from './safety-alerts';

const ALERTS_URL = '/api/v1/alerts';
const NOW = new Date('2026-11-05T10:42:05Z');

/** Alerte de sécurité à accuser, déclenchée par une passagère. */
const OPEN = safetyAlert({ id: 's-1' });

/** Alerte déjà accusée par l'opérateur, avec le SMS d'escalade envoyé avant l'accusé. */
const HANDLED = safetyAlert({
  id: 's-2',
  status: 'ACKNOWLEDGED',
  vehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: null },
  raisedBy: { role: 'DRIVER', displayName: 'Ibrahima' },
  createdAt: '2026-11-05T10:30:00Z',
  escalatedBySmsAt: '2026-11-05T10:33:00Z',
  acknowledgedAt: '2026-11-05T10:35:00Z',
  acknowledgedBy: { userId: 'u-op', role: 'OPERATOR', displayName: 'Nom à ne pas montrer' },
  acknowledgementComment: 'Chauffeur joint (démo)',
});

@Component({
  imports: [SafetyAlerts],
  providers: [FleetAlertsStore],
  template: `<h1 id="live-fleet-title" tabindex="-1">Flotte en direct</h1>
    <fj-safety-alerts [now]="now" [selectedId]="selectedId()" (located)="located.push($event)" />`,
})
class Host {
  readonly now = NOW;
  readonly selectedId = signal<string | null>(null);
  readonly located: Alert[] = [];
  readonly store = inject(FleetAlertsStore);
}

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Alertes de sécurité', () => {
  let fixture: ComponentFixture<Host>;
  let host: Host;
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

  async function render(
    roles: readonly BackofficeRole[] = ['OPERATOR'],
    alerts: Alert[] = [OPEN, HANDLED],
  ) {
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

  function card(alertId: string): HTMLElement {
    const found = root.querySelector<HTMLElement>(`[data-safety-alert="${alertId}"]`);
    if (!found) {
      throw new Error(`Alerte absente : ${alertId}`);
    }
    return found;
  }

  function field(alertId: string, testId: string): string {
    return text(card(alertId).querySelector(`[data-testid="${testId}"]`));
  }

  function cardIds(): string[] {
    return Array.from(root.querySelectorAll<HTMLElement>('[data-safety-alert]')).map(
      (item) => item.dataset['safetyAlert'] ?? '',
    );
  }

  function button(alertId: string, testId: string): HTMLButtonElement | null {
    return card(alertId).querySelector<HTMLButtonElement>(`[data-testid="${testId}"]`);
  }

  function drawer(): HTMLElement | null {
    return root.querySelector<HTMLElement>('dialog.drawer');
  }

  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    return text(root.querySelector('[data-testid="safety-alerts-announce"]'));
  }

  describe('affichage', () => {
    it('montre qui a déclenché, le passager, le chauffeur, le véhicule et l’heure de Dakar', async () => {
      await render();

      expect(field('s-1', 'safety-vehicle')).toBe('DEMO-ZG-02');
      expect(text(card('s-1'))).toContain('N° 02');
      expect(field('s-1', 'safety-raised-by')).toBe('Déclenchée par Passager · Aminata');
      expect(field('s-1', 'safety-passenger')).toBe('Passager Aminata');
      expect(field('s-1', 'safety-driver')).toBe('Chauffeur Fatou DÉMO');
      expect(field('s-1', 'safety-since')).toBe('Déclenchée à 10:42:00 · il y a 5 s');
      expect(field('s-1', 'safety-status')).toBe('À accuser');
    });

    it('écrit l’auteur chauffeur par son rôle et son prénom', async () => {
      await render();

      expect(field('s-2', 'safety-raised-by')).toBe('Déclenchée par Chauffeur · Ibrahima');
    });

    it('donne la position et son heure, sans coordonnée brute', async () => {
      await render();

      expect(field('s-1', 'safety-position')).toBe('Position relevée à 10:41:50');
      expect(text(root)).not.toContain('12.5598');
      expect(text(root)).not.toContain('16.2801');
    });

    it('dit une position inconnue quand le serveur n’en sert pas', async () => {
      await render(['OPERATOR'], [safetyAlert({ id: 's-1', position: null })]);

      expect(field('s-1', 'safety-position')).toBe('Position inconnue');
      expect(button('s-1', 'safety-locate')).toBeNull();
    });

    it('écrit « SMS d’escalade envoyé à HH:MM:SS » seulement si le serveur le sert', async () => {
      await render();

      expect(field('s-2', 'safety-escalated')).toBe("SMS d'escalade envoyé à 10:33:00");
      expect(card('s-1').querySelector('[data-testid="safety-escalated"]')).toBeNull();
    });

    it('n’affiche jamais de numéro de téléphone, même servi par erreur', async () => {
      await render(
        ['OPERATOR'],
        [
          {
            ...OPEN,
            passenger: { id: 'p-1', displayName: 'Aminata', phoneNumber: '+221770000000' },
          } as unknown as Alert,
        ],
      );

      expect(root.textContent).not.toContain('221770000000');
      expect(root.textContent).not.toContain('770000000');
    });

    it('écrit « Non indiqué » pour un passager ou un auteur absent, sans casser la carte', async () => {
      await render(
        ['OPERATOR'],
        [safetyAlert({ id: 's-1', passenger: null, raisedBy: null, driver: null })],
      );

      expect(field('s-1', 'safety-raised-by')).toBe('Déclenchée par Non indiqué');
      expect(field('s-1', 'safety-passenger')).toBe('Passager Non indiqué');
      expect(field('s-1', 'safety-driver')).toBe('Chauffeur Non indiqué');
    });

    it('rend les noms reçus en texte, jamais en HTML', async () => {
      const hostile = '<img src=x onerror="alert(1)">';
      await render(
        ['OPERATOR'],
        [safetyAlert({ id: 's-1', passenger: { id: 'p-1', displayName: hostile } })],
      );

      expect(card('s-1').querySelector('img')).toBeNull();
      expect(field('s-1', 'safety-passenger')).toContain(hostile);
    });

    it('garde l’ordre de la liste (la plus récente d’abord) et résume les alertes à accuser', async () => {
      await render();

      expect(cardIds()).toEqual(['s-1', 's-2']);
      expect(text(root.querySelector('[data-testid="safety-alerts-summary"]'))).toBe(
        '1 alerte à accuser',
      );
      expect(text(root.querySelector('#safety-alerts-title'))).toBe('Alertes de sécurité');
    });

    it('n’affiche rien sans alerte de sécurité ; les tablettes silencieuses ne s’y mêlent pas', async () => {
      await render(['OPERATOR'], [silentAlert({ id: 'a-1' })]);

      expect(root.querySelector('[data-testid="safety-alerts"]')).toBeNull();
      expect(cardIds()).toEqual([]);
    });

    it('n’affiche rien après un refus d’accès à la liste', async () => {
      realtime = new FakeRealtimeService();
      TestBed.configureTestingModule({
        imports: [Host],
        providers: [
          provideHttpClient(),
          provideHttpClientTesting(),
          provideRouter([]),
          provideI18n(),
          provideFakeAuth(new FakeAuthService(['SUPPORT'])),
          provideFakeRealtime(realtime),
        ],
      });
      http = TestBed.inject(HttpTestingController);
      fixture = TestBed.createComponent(Host);
      root = fixture.nativeElement as HTMLElement;
      fixture.componentInstance.store.load();
      await settle();
      expectList().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(root.querySelector('[data-testid="safety-alerts"]')).toBeNull();
    });

    it('une alerte accusée garde son statut, l’auteur par son rôle, l’heure et le commentaire', async () => {
      await render();

      expect(field('s-2', 'safety-status')).toBe('Réception accusée');
      expect(field('s-2', 'safety-ack')).toBe(
        "Réception accusée à 10:35:00 · Opérateur d'exploitation",
      );
      expect(field('s-2', 'safety-ack-comment')).toBe('Chauffeur joint (démo)');
      expect(card('s-2').textContent).not.toContain('Nom à ne pas montrer');
      expect(card('s-2').textContent).not.toContain('u-op');
    });
  });

  describe('temps réel et annonce', () => {
    it('ALERT_RAISED : la carte apparaît aussitôt, annoncée dans la zone assertive', async () => {
      await render(['OPERATOR'], []);
      expect(root.querySelector('[data-testid="safety-alerts"]')).toBeNull();
      const zone = root.querySelector('[data-testid="safety-alerts-announce"]');
      expect(zone?.getAttribute('aria-live')).toBe('assertive');

      realtime.pushAlert(OPEN);
      await settle();

      expect(cardIds()).toEqual(['s-1']);
      expect(await announced()).toBe(
        'Alertes de sécurité : alerte de sécurité de DEMO-ZG-02, déclenchée par le passager.',
      );
      // Ni nom ni position dans l'annonce.
      expect(await announced()).not.toContain('Aminata');
      http.expectNone((r) => r.url === ALERTS_URL);
    });

    it('ALERT_UPDATED d’un accusé venu d’un autre poste : la carte passe en « Réception accusée »', async () => {
      await render(['OPERATOR'], [OPEN]);

      realtime.pushAlert(
        safetyAlert({
          id: 's-1',
          status: 'ACKNOWLEDGED',
          acknowledgedAt: '2026-11-05T10:43:00Z',
          acknowledgedBy: { userId: 'u-fm', role: 'FLEET_MANAGER', displayName: null },
        }),
        'ALERT_UPDATED',
      );
      await settle();

      expect(field('s-1', 'safety-status')).toBe('Réception accusée');
      expect(field('s-1', 'safety-ack')).toBe(
        'Réception accusée à 10:43:00 · Gestionnaire de flotte',
      );
      expect(button('s-1', 'safety-ack-open')).toBeNull();
    });

    it('une alerte close disparaît du bandeau', async () => {
      await render(['OPERATOR'], [OPEN, HANDLED]);

      realtime.pushAlert({ ...HANDLED, status: 'RESOLVED' }, 'ALERT_UPDATED');
      await settle();

      expect(cardIds()).toEqual(['s-1']);
    });

    it('le focus reste sur le bouton de la dernière alerte tant que le bandeau la garde', async () => {
      await render(['OPERATOR'], [OPEN, HANDLED]);
      button('s-1', 'safety-ack-open')?.focus();
      await settle();

      realtime.pushAlert({ ...HANDLED, status: 'RESOLVED' }, 'ALERT_UPDATED');
      await settle();

      expect(document.activeElement).toBe(button('s-1', 'safety-ack-open'));
    });

    it('la dernière alerte se ferme avec le focus sur son bouton : le focus va au titre de la page', async () => {
      await render(['OPERATOR'], [OPEN]);
      button('s-1', 'safety-ack-open')?.focus();
      await settle();
      expect(document.activeElement).toBe(button('s-1', 'safety-ack-open'));

      realtime.pushAlert({ ...OPEN, status: 'RESOLVED' }, 'ALERT_UPDATED');
      await settle();

      expect(root.querySelector('[data-testid="safety-alerts"]')).toBeNull();
      expect(document.activeElement).toBe(root.querySelector('#live-fleet-title'));
      expect(document.activeElement).not.toBe(document.body);
    });
  });

  describe('rôles', () => {
    for (const role of ['OPERATOR', 'FLEET_MANAGER', 'ADMIN'] as const) {
      it(`propose « Accuser réception » sur une alerte à accuser (${role})`, async () => {
        await render([role]);

        expect(text(button('s-1', 'safety-ack-open'))).toBe('Accuser réception');
        expect(button('s-1', 'safety-ack-open')?.getAttribute('aria-label')).toBe(
          "Accuser réception de l'alerte de sécurité de DEMO-ZG-02",
        );
        // Déjà accusée : plus de bouton.
        expect(button('s-2', 'safety-ack-open')).toBeNull();
      });
    }

    it('ne propose pas l’accusé au support, qui voit pourtant l’alerte', async () => {
      await render(['SUPPORT']);

      expect(button('s-1', 'safety-ack-open')).toBeNull();
      expect(field('s-1', 'safety-status')).toBe('À accuser');
    });

    for (const role of ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'] as const) {
      it(`propose « Voir la course » à ceux qui lisent getRide (${role})`, async () => {
        await render([role]);

        expect(text(button('s-1', 'safety-ride'))).toBe('Voir la course');
      });
    }

    it('ne propose pas « Voir la course » à l’administrateur, ni sans course', async () => {
      await render(['ADMIN']);
      expect(button('s-1', 'safety-ride')).toBeNull();

      TestBed.resetTestingModule();
      await render(['OPERATOR'], [safetyAlert({ id: 's-1', rideId: null })]);
      expect(button('s-1', 'safety-ride')).toBeNull();
    });
  });

  describe('position', () => {
    it('« Voir sur la carte » demande à l’écran de centrer la carte sur l’alerte', async () => {
      await render();

      button('s-1', 'safety-locate')?.click();
      await settle();

      expect(host.located.map((alert) => alert.id)).toEqual(['s-1']);
      expect(host.located[0].position).toEqual({ lat: 12.5598, lng: -16.2801 });
    });

    it('met en avant l’alerte choisie', async () => {
      await render();

      host.selectedId.set('s-1');
      await settle();

      expect(card('s-1').classList).toContain('safety-card-selected');
      expect(button('s-1', 'safety-locate')?.getAttribute('aria-pressed')).toBe('true');
      expect(card('s-2').classList).not.toContain('safety-card-selected');
    });
  });

  describe('course', () => {
    it('« Voir la course » ouvre le détail de la course de l’alerte', async () => {
      await render();

      button('s-1', 'safety-ride')?.click();
      await settle();
      const request = http.expectOne(
        (r) => r.method === 'GET' && r.url === `/api/v1/rides/${OPEN.rideId}`,
      );
      request.flush(ride({ id: OPEN.rideId ?? '' }));
      await settle();
      http.match((r) => r.url.endsWith('/events') || r.url.endsWith('/payments'));

      expect(drawer()).not.toBeNull();
      expect(text(drawer()?.querySelector('h2, h1, [role="heading"]'))).toBe('Détail de la course');
    });
  });

  describe('accusé de réception', () => {
    async function openAcknowledgement(alertId = 's-1') {
      const opener = button(alertId, 'safety-ack-open');
      opener?.focus();
      opener?.click();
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

    function expectAcknowledge(alertId = 's-1'): TestRequest {
      return http.expectOne(
        (r) => r.method === 'POST' && r.url === `${ALERTS_URL}/${alertId}/acknowledge`,
      );
    }

    it('ouvre le volet avec la consigne médicale et « Accuser réception »', async () => {
      await render();

      await openAcknowledgement();

      expect(text(drawer()?.querySelector('h2, h1, [role="heading"]'))).toBe(
        "Accuser réception de l'alerte de sécurité",
      );
      expect(text(drawer())).toContain('DEMO-ZG-02 · alerte de sécurité depuis 10:42:00');
      expect(text(drawer()?.querySelector('[data-testid="alert-ack-medical"]'))).toBe(
        'Ne notez aucun détail médical.',
      );
      expect(text(drawer()?.querySelector('[data-testid="alert-ack-submit"]'))).toBe(
        'Accuser réception',
      );
      // Pas de compte rendu structuré : un seul champ libre.
      expect(drawer()?.querySelectorAll('textarea')).toHaveLength(1);
    });

    it('envoie l’accusé, puis la carte prend le statut, le rôle et l’heure ; annonce et focus', async () => {
      await render();
      await openAcknowledgement();
      await typeComment('Passagère rappelée (démo)');

      await submit();
      const request = expectAcknowledge();
      expect(request.request.body).toEqual({ comment: 'Passagère rappelée (démo)' });
      request.flush(
        safetyAlert({
          id: 's-1',
          status: 'ACKNOWLEDGED',
          acknowledgedAt: '2026-11-05T10:42:30Z',
          acknowledgedBy: { userId: 'u-op', role: 'OPERATOR', displayName: null },
          acknowledgementComment: 'Passagère rappelée (démo)',
        }),
      );
      await settle();
      // La liste est relue après l'accusé.
      expectList().flush({
        items: [
          safetyAlert({
            id: 's-1',
            status: 'ACKNOWLEDGED',
            acknowledgedAt: '2026-11-05T10:42:30Z',
            acknowledgedBy: { userId: 'u-op', role: 'OPERATOR', displayName: null },
            acknowledgementComment: 'Passagère rappelée (démo)',
          }),
          HANDLED,
        ],
        nextCursor: null,
      });
      await settle();

      expect(drawer()).toBeNull();
      expect(field('s-1', 'safety-status')).toBe('Réception accusée');
      expect(field('s-1', 'safety-ack')).toBe(
        "Réception accusée à 10:42:30 · Opérateur d'exploitation",
      );
      expect(field('s-1', 'safety-ack-comment')).toBe('Passagère rappelée (démo)');
      expect(button('s-1', 'safety-ack-open')).toBeNull();
      expect(text(root.querySelector('[data-testid="safety-alerts-summary"]'))).toBe(
        "Toutes les alertes de sécurité ont fait l'objet d'un accusé de réception.",
      );
      expect(document.activeElement).toBe(card('s-1'));
    });

    it('un refus 409 est dit en clair, sans texte du serveur', async () => {
      await render();
      await openAcknowledgement();

      await submit();
      expectAcknowledge().flush(
        problem(409, 'ALERT_ALREADY_ACKNOWLEDGED', { detail: 'Texte du serveur' }),
        {
          status: 409,
          statusText: 'Conflict',
        },
      );
      await settle();
      expectList().flush({ items: [OPEN], nextCursor: null });
      await settle();

      expect(text(drawer())).toContain("Cette alerte n'est plus à traiter");
      expect(text(drawer())).not.toContain('Texte du serveur');
    });
  });
});
