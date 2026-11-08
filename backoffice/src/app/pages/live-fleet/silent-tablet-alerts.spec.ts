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
import { silentAlert } from '../../../testing/tracking-fixtures';
import { Alert } from '../../api/alert.models';
import { BackofficeRole } from '../../auth/roles';
import { provideI18n } from '../../i18n/i18n';
import { ANNOUNCE_DELAY_MS } from '../../shared/live-message';
import { SilentTabletAlerts } from './silent-tablet-alerts';
import { SilentTabletAlertsStore } from './silent-tablet-alerts-store';

const ALERTS_URL = '/api/v1/alerts';
const NOW = new Date('2026-11-05T10:42:05Z');
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Tablette silencieuse à traiter. */
const OPEN = silentAlert({ id: 'a-1' });

/** Tablette silencieuse déjà prise en charge par le gestionnaire, avec un commentaire. */
const HANDLED = silentAlert({
  id: 'a-2',
  status: 'ACKNOWLEDGED',
  vehicle: { id: 'v-3', plateNumber: 'DEMO-ZG-03', fleetNumber: null },
  acknowledgedAt: '2026-11-05T10:40:00Z',
  acknowledgedBy: { userId: 'u-fm', role: 'FLEET_MANAGER', displayName: 'Nom à ne pas montrer' },
  acknowledgementComment: 'Chauffeur joint (démo)',
});

/** Réponse du serveur à la prise en charge de `OPEN`. */
function acknowledgedOpen(overrides: Partial<Alert> = {}): Alert {
  return silentAlert({
    id: 'a-1',
    status: 'ACKNOWLEDGED',
    acknowledgedAt: '2026-11-05T10:42:30Z',
    acknowledgedBy: { userId: 'u-op', role: 'OPERATOR', displayName: null },
    acknowledgementComment: null,
    ...overrides,
  });
}

@Component({
  imports: [SilentTabletAlerts],
  providers: [SilentTabletAlertsStore],
  template: `<fj-silent-tablet-alerts [now]="now" />`,
})
class Host {
  readonly now = NOW;
  readonly store = inject(SilentTabletAlertsStore);
}

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Tablettes silencieuses : prise en charge', () => {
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
    return text(root.querySelector('[data-testid="silent-alerts-announce"]'));
  }

  describe('rôles', () => {
    for (const role of ['OPERATOR', 'FLEET_MANAGER', 'ADMIN'] as const) {
      it(`propose « Prendre en charge » sur une alerte à traiter (${role})`, async () => {
        await render([role]);

        expect(ackButtons().map((button) => button.dataset['ackAlert'])).toEqual(['a-1']);
        expect(text(ackButtons()[0])).toBe('Prendre en charge');
        expect(ackButtons()[0].getAttribute('aria-label')).toBe(
          "Prendre en charge l'alerte de DEMO-ZG-02",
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
    await render(['OPERATOR'], [silentAlert({ ...HANDLED, acknowledgementComment: hostile })]);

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
      'DEMO-ZG-02 · tablette silencieuse depuis 10:38:12',
    );
    expect(document.activeElement?.id).toBe('alert-ack-comment');
    // Texte d'introduction propre à la tablette silencieuse (non-régression du texte par type).
    expect(text(drawer()?.querySelector('[data-testid="alert-ack-intro"]'))).toBe(
      "La prise en charge indique aux autres comptes du back-office que l'alerte est suivie. " +
        "Elle est enregistrée avec votre compte et l'heure ; les autres comptes voient " +
        "votre rôle et l'heure. L'alerte reste affichée jusqu'à sa fermeture automatique, " +
        'au retour des positions de la tablette.',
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
    expect(await announced()).toBe('Alerte de DEMO-ZG-02 prise en charge.');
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
    expect(document.activeElement?.id).toBe('silent-alerts-title');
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

      realtime.pushAlert(silentAlert({ id: 'a-1', status: 'RESOLVED' }), 'ALERT_UPDATED');
      await settle();

      expect(root.querySelector('[data-alert="a-1"]')).toBeNull();
      expect(document.activeElement).toBe(root.querySelector('#silent-alerts-title'));
    });

    it('ne touche pas au focus quand l’élément qui l’a reste affiché', async () => {
      await render(['OPERATOR']);
      const row = root.querySelector<HTMLButtonElement>('button[data-alert="a-2"]');
      row?.focus();

      realtime.pushAlert(silentAlert({ id: 'a-1', status: 'RESOLVED' }), 'ALERT_UPDATED');
      await settle();

      expect(document.activeElement).toBe(row);
    });
  });
});
