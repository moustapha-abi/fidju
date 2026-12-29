import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../../testing/fake-realtime';
import { problem } from '../../../../testing/fleet-fixtures';
import { licenseAlert, offScheduleAlert } from '../../../../testing/tracking-fixtures';
import { Alert } from '../../../api/alert.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { projectAlert } from '../../../realtime/alert-feed';
import {
  DRIVER_ACTIVITY_TOPIC,
  DRIVER_RECORDS_TOPIC,
  REALTIME_DESTINATION_ROLES,
} from '../../../realtime/realtime.service';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import { DriverAlerts } from './driver-alerts';

const LICENSE = licenseAlert();
const OFF = offScheduleAlert();
const LICENSE_TYPE = 'DRIVER_LICENSE_EXPIRING';
const OFF_TYPE = 'OFF_SCHEDULE_SHIFT';

describe('Alertes chauffeurs', () => {
  let fixture: ComponentFixture<DriverAlerts>;
  let http: HttpTestingController;
  let realtime: FakeRealtimeService;
  let root: HTMLElement;
  let sequence = 0;

  async function render(roles: readonly BackofficeRole[]) {
    realtime = new FakeRealtimeService();
    TestBed.configureTestingModule({
      imports: [DriverAlerts],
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
    fixture = TestBed.createComponent(DriverAlerts);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function expectRead(type: string) {
    return http.expectOne((r) => r.url === '/api/v1/alerts' && r.params.get('type') === type);
  }

  /** Bouchon de `listAlerts` pour le gestionnaire de flotte : les deux types. */
  async function load(licenses: Alert[] = [LICENSE], offs: Alert[] = [OFF]) {
    expectRead(LICENSE_TYPE).flush({ items: licenses, nextCursor: null });
    expectRead(OFF_TYPE).flush({ items: offs, nextCursor: null });
    await settle();
  }

  async function push(destination: string, alert: Alert, type = 'ALERT_RAISED') {
    sequence += 1;
    realtime.push(
      {
        type,
        messageId: `message-chauffeur-${sequence}`,
        sentAt: '2026-12-29T07:00:00Z',
        data: { alert: { ...alert } },
      },
      destination,
    );
    await settle();
  }

  function cards(): HTMLElement[] {
    return Array.from(root.querySelectorAll<HTMLElement>('li[data-alert]'));
  }

  function text(node: Element | null | undefined): string {
    return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
  }

  function card(type: string): HTMLElement {
    const found = cards().find((item) => item.dataset['type'] === type);
    if (!found) {
      throw new Error(`Carte introuvable : ${type}`);
    }
    return found;
  }

  function element<T extends HTMLElement>(within: ParentNode, testId: string): T | null {
    return within.querySelector<T>(`[data-testid="${testId}"]`);
  }

  afterEach(() => http.verify());

  it('gestionnaire : lit le permis ouvert ou pris en charge et le hors planning ouvert seul', async () => {
    await render(['FLEET_MANAGER']);
    const license = expectRead(LICENSE_TYPE);
    const off = expectRead(OFF_TYPE);
    expect(license.request.params.getAll('status')).toEqual(['OPEN', 'ACKNOWLEDGED']);
    expect(off.request.params.getAll('status')).toEqual(['OPEN']);
    license.flush({ items: [LICENSE], nextCursor: null });
    off.flush({ items: [OFF], nextCursor: null });
    await settle();

    // La plus récente d'abord.
    expect(cards().map((item) => item.dataset['type'])).toEqual([OFF_TYPE, LICENSE_TYPE]);
    expect(text(card(LICENSE_TYPE))).toContain('Moussa DÉMO');
    expect(text(card(LICENSE_TYPE))).toContain('Permis : expiration le 15/01/2027');
    expect(text(card(OFF_TYPE))).toContain('Prise de service hors planning');
    expect(text(card(OFF_TYPE))).toContain('Tricycle DEMO-ZG-02 · n° 02');
    expect(element(card(LICENSE_TYPE), 'driver-alert-file')?.getAttribute('href')).toBe(
      '/chauffeurs-services/chauffeur-demo-1/dossier',
    );
    expect(element(card(OFF_TYPE), 'driver-alert-file')).toBeNull();
    expect(realtime.watched).toEqual([DRIVER_RECORDS_TOPIC, DRIVER_ACTIVITY_TOPIC]);
  });

  it('administrateur : permis seul, ni lecture, ni abonnement, ni message hors planning', async () => {
    await render(['ADMIN']);
    expectRead(LICENSE_TYPE).flush({ items: [LICENSE, OFF], nextCursor: null });
    await settle();

    expect(cards().map((item) => item.dataset['type'])).toEqual([LICENSE_TYPE]);
    expect(realtime.watched).toEqual([DRIVER_RECORDS_TOPIC]);
    await push(DRIVER_RECORDS_TOPIC, offScheduleAlert({ id: 'autre' }));
    expect(cards()).toHaveLength(1);
    expect(text(element(root, 'driver-alerts-intro'))).not.toContain('créneau');
  });

  it.each<BackofficeRole>(['OPERATOR', 'SUPPORT'])(
    '%s : aucune section, aucune requête, aucun abonnement',
    async (role) => {
      await render([role]);

      expect(element(root, 'driver-alerts')).toBeNull();
      expect(realtime.watched).toEqual([]);
      http.expectNone((r) => r.url === '/api/v1/alerts');
    },
  );

  it.each<BackofficeRole>(['FLEET_MANAGER', 'ADMIN'])(
    '%s : avertit que les alertes ne sont pas encore créées, y compris liste vide',
    async (role) => {
      await render([role]);
      for (const request of http.match((r) => r.url === '/api/v1/alerts')) {
        request.flush({ items: [], nextCursor: null });
      }
      await settle();

      expect(element(root, 'driver-alerts-empty')).not.toBeNull();
      expect(text(element(root, 'driver-alerts-not-yet-created'))).toBe(
        'Les alertes chauffeurs ne sont pas encore créées : une liste vide ne veut pas dire que tout est en règle. Vérifiez les permis dans le dossier de chaque chauffeur.',
      );
    },
  );

  it('réserve les destinations aux rôles du contrat', () => {
    expect(REALTIME_DESTINATION_ROLES[DRIVER_RECORDS_TOPIC]).toEqual(['FLEET_MANAGER', 'ADMIN']);
    expect(REALTIME_DESTINATION_ROLES[DRIVER_ACTIVITY_TOPIC]).toEqual(['FLEET_MANAGER']);
  });

  it('affiche les alertes reçues et retire celles qui sont fermées', async () => {
    await render(['FLEET_MANAGER']);
    await load([], []);
    expect(element(root, 'driver-alerts-empty')).not.toBeNull();

    await push(DRIVER_RECORDS_TOPIC, LICENSE);
    await push(DRIVER_ACTIVITY_TOPIC, OFF);
    expect(cards()).toHaveLength(2);

    await push(DRIVER_RECORDS_TOPIC, { ...LICENSE, status: 'RESOLVED' }, 'ALERT_UPDATED');
    expect(cards().map((item) => item.dataset['type'])).toEqual([OFF_TYPE]);
    // Prise en charge sur un autre poste : le hors planning quitte la liste.
    await push(DRIVER_ACTIVITY_TOPIC, { ...OFF, status: 'ACKNOWLEDGED' }, 'ALERT_UPDATED');
    expect(cards()).toHaveLength(0);
  });

  async function acknowledge(type: string, comment: string) {
    element<HTMLButtonElement>(card(type), 'driver-alert-acknowledge')?.click();
    await settle();
    const field = root.querySelector<HTMLTextAreaElement>('#alert-ack-comment')!;
    field.value = comment;
    field.dispatchEvent(new Event('input'));
    element<HTMLButtonElement>(root, 'alert-ack-submit')?.click();
    await settle();
  }

  it('prise en charge du permis : la carte reste, avec le rôle et le commentaire', async () => {
    await render(['FLEET_MANAGER']);
    await load();
    await acknowledge(LICENSE_TYPE, 'Renouvellement demandé (démo)');

    const post = http.expectOne(`/api/v1/alerts/${LICENSE.id}/acknowledge`);
    expect(post.request.body).toEqual({ comment: 'Renouvellement demandé (démo)' });
    const done: Alert = {
      ...LICENSE,
      status: 'ACKNOWLEDGED',
      acknowledgedAt: '2026-12-29T09:00:00Z',
      acknowledgedBy: { role: 'FLEET_MANAGER' },
      acknowledgementComment: 'Renouvellement demandé (démo)',
    };
    post.flush(done);
    await settle();
    await load([done]);

    const license = card(LICENSE_TYPE);
    expect(text(element(license, 'driver-alert-status'))).toBe('Prise en charge');
    expect(text(element(license, 'driver-alert-ack'))).toContain('Gestionnaire de flotte');
    expect(text(element(license, 'driver-alert-comment'))).toBe('Renouvellement demandé (démo)');
    expect(element(license, 'driver-alert-acknowledge')).toBeNull();
  });

  it('prise en charge du hors planning : la carte quitte la liste, sans nom dans l’annonce', async () => {
    await render(['FLEET_MANAGER']);
    await load();
    await acknowledge(OFF_TYPE, '');

    const post = http.expectOne(`/api/v1/alerts/${OFF.id}/acknowledge`);
    expect(post.request.body).toEqual({});
    post.flush({ ...OFF, status: 'ACKNOWLEDGED', acknowledgedAt: '2026-12-29T09:00:00Z' });
    await settle();
    await load([LICENSE], []);
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS + 20));
    await settle();

    expect(cards().map((item) => item.dataset['type'])).toEqual([LICENSE_TYPE]);
    expect(text(element(root, 'driver-alerts-announce'))).not.toContain('Fatou');
  });

  it('relit la liste à l’abonnement et sur « Actualiser »', async () => {
    await render(['ADMIN']);
    expectRead(LICENSE_TYPE).flush({ items: [], nextCursor: null });
    await settle();

    realtime.open();
    expectRead(LICENSE_TYPE).flush({ items: [LICENSE], nextCursor: null });
    await settle();
    expect(cards()).toHaveLength(1);

    element<HTMLButtonElement>(root, 'driver-alerts-refresh')?.click();
    expectRead(LICENSE_TYPE).flush({ items: [], nextCursor: null });
    await settle();
    expect(cards()).toHaveLength(0);
  });

  it('refus 403 : message, liste effacée et désabonnement', async () => {
    await render(['ADMIN']);
    expectRead(LICENSE_TYPE).flush(problem(403, 'FORBIDDEN'), {
      status: 403,
      statusText: 'Forbidden',
    });
    await settle();

    expect(element(root, 'driver-alerts-error')).not.toBeNull();
    expect(realtime.listeners).toBe(0);
  });

  it('ne garde de l’alerte que les champs affichés', () => {
    const license = projectAlert(LICENSE, [LICENSE_TYPE]);
    expect(license?.dueDate).toBe('2027-01-15');
    expect(license?.driverDocumentId).toBeUndefined();
    expect(projectAlert(OFF, [OFF_TYPE])?.shiftId).toBeUndefined();
  });
});
