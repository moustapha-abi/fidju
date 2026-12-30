import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { Type } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../../testing/fake-realtime';
import { problem } from '../../../../testing/fleet-fixtures';
import { ride } from '../../../../testing/ride-fixtures';
import { Alert } from '../../../api/alert.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import fr from '../../../i18n/fr.json';
import { REFUND_ALERTS_TOPIC } from '../../../realtime/realtime.service';
import { Rides } from '../rides';
import { RefundAlertRide, RefundAlerts } from './refund-alerts';

const KEYS = fr.rides.detail.refunds.alerts;

function alert(overrides: Partial<Alert> = {}): Alert {
  return {
    id: 'al-1',
    type: 'REFUND_UNCONFIRMED',
    status: 'OPEN',
    rideId: 'ride-1',
    refundId: 'rf-1',
    createdAt: '2026-11-08T11:37:00Z',
    ...overrides,
  };
}

const text = (node: Element | null | undefined): string =>
  (node?.textContent ?? '').replace(/[ \t\n]+/g, ' ').trim();

describe('Bandeau des remboursements à vérifier (L1-PAY-03)', () => {
  let http: HttpTestingController;
  let realtime: FakeRealtimeService;
  let fixture: ComponentFixture<unknown>;
  let root: HTMLElement;

  const byId = (id: string): HTMLElement | null => root.querySelector(`[data-testid="${id}"]`);
  const rows = () => Array.from(root.querySelectorAll('[data-testid="refund-alert"]'));
  const alertsRead = (): TestRequest => http.expectOne((r) => r.url === '/api/v1/alerts');
  const page = (items: Alert[]) => ({ items, nextCursor: null });
  const rideRead = (id: string): TestRequest => http.expectOne(`/api/v1/rides/${id}`);

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  function configure(roles: readonly BackofficeRole[]): void {
    realtime = new FakeRealtimeService();
    TestBed.configureTestingModule({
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
  }

  async function create<T>(component: Type<T>): Promise<T> {
    const created = TestBed.createComponent(component);
    fixture = created as ComponentFixture<unknown>;
    root = created.nativeElement as HTMLElement;
    await settle();
    return created.componentInstance;
  }

  async function render(items: Alert[] = [alert()]): Promise<RefundAlertRide[]> {
    configure(['SUPPORT']);
    const component = await create(RefundAlerts);
    const opened: RefundAlertRide[] = [];
    component.openRide.subscribe((value) => opened.push(value));
    alertsRead().flush(page(items));
    await settle();
    return opened;
  }

  async function push(value: Alert, type: string): Promise<void> {
    realtime.push(
      { type, messageId: `m-${type}-${value.id}`, sentAt: value.createdAt, data: { alert: value } },
      REFUND_ALERTS_TOPIC,
    );
    await settle();
  }

  afterEach(() => http.verify());

  it('lit les alertes ouvertes de ce type et ouvre la course, sans montant ni acquittement', async () => {
    configure(['SUPPORT']);
    const component = await create(RefundAlerts);
    const opened: RefundAlertRide[] = [];
    component.openRide.subscribe((value) => opened.push(value));
    const read = alertsRead();
    expect(read.request.params.getAll('type')).toEqual(['REFUND_UNCONFIRMED']);
    expect(read.request.params.getAll('status')).toEqual(['OPEN']);
    expect(byId('refund-alerts')).toBeNull();
    read.flush(page([alert()]));
    await settle();
    rideRead('ride-1').flush(ride({ id: 'ride-1', createdAt: '2026-11-08T10:24:00Z' }));
    await settle();

    expect(text(byId('refund-alerts'))).toContain(KEYS.one);
    expect(text(rows()[0])).toContain('10:24');
    expect(text(rows()[0])).toContain('11:37');
    expect(text(byId('refund-alerts'))).not.toContain('FCFA');
    expect(root.querySelectorAll('button')).toHaveLength(1);
    expect(root.querySelector('button')!.getAttribute('aria-label')).toContain('10:24');
    (byId('refund-alert-open') as HTMLButtonElement).click();
    expect(opened).toEqual([{ id: 'ride-1', createdAt: '2026-11-08T10:24:00Z' }]);
  });

  it('ajoute une alerte poussée, puis disparaît quand les alertes se ferment', async () => {
    await render();
    rideRead('ride-1').flush(ride({ id: 'ride-1' }));
    await settle();

    await push(alert({ id: 'al-2', rideId: 'ride-2' }), 'ALERT_RAISED');
    rideRead('ride-2').flush(ride({ id: 'ride-2' }));
    await settle();
    expect(rows()).toHaveLength(2);
    expect(text(byId('refund-alerts-announce'))).toContain('2');

    await push(alert({ id: 'al-2', rideId: 'ride-2', status: 'RESOLVED' }), 'ALERT_UPDATED');
    expect(rows()).toHaveLength(1);
    await push(alert({ status: 'RESOLVED' }), 'ALERT_UPDATED');
    expect(byId('refund-alerts')).toBeNull();
    expect(text(byId('refund-alerts-announce'))).toBe('');
  });

  it('garde la ligne sans l’heure de la course quand elle ne se lit pas', async () => {
    await render();
    rideRead('ride-1').flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'x' });
    await settle();

    expect(text(rows()[0])).toContain('Remboursement signalé le');
  });

  it('dit la liste illisible et la relit avec « Réessayer »', async () => {
    configure(['SUPPORT']);
    await create(RefundAlerts);
    alertsRead().flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'x' });
    await settle();

    expect(text(byId('refund-alerts-error'))).toContain(KEYS.readFailed);
    byId('refund-alerts-error')!.querySelector('button')!.click();
    alertsRead().flush(page([]));
    await settle();
    expect(byId('refund-alerts-error')).toBeNull();
    expect(byId('refund-alerts')).toBeNull();
  });

  it('se relit à chaque abonnement, et ne montre rien après un refus d’accès', async () => {
    await render();
    rideRead('ride-1').flush(ride({ id: 'ride-1' }));
    realtime.open();
    alertsRead().flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'x' });
    await settle();

    expect(byId('refund-alerts')).toBeNull();
    expect(byId('refund-alerts-error')).toBeNull();
    expect(realtime.listeners).toBe(0);
  });

  for (const role of ['OPERATOR', 'FLEET_MANAGER'] as const) {
    it(`« Courses » ne montre ni ne lit le bandeau au rôle ${role}`, async () => {
      configure([role]);
      await create(Rides);

      http.expectNone((r) => r.url === '/api/v1/alerts');
      expect(root.querySelector('fj-refund-alerts')).toBeNull();
      expect(realtime.watched).not.toContain(REFUND_ALERTS_TOPIC);
      http.expectOne((r) => r.url === '/api/v1/rides');
    });
  }

  it('« Courses » : ouvre la course depuis le bandeau et relit les alertes à la fermeture', async () => {
    configure(['SUPPORT']);
    await create(Rides);
    http.expectOne((r) => r.url === '/api/v1/rides').flush({ items: [], nextCursor: null });
    alertsRead().flush(page([alert()]));
    await settle();
    rideRead('ride-1').flush(ride({ id: 'ride-1' }));
    await settle();

    (byId('refund-alert-open') as HTMLButtonElement).click();
    await settle();
    expect(root.querySelector('fj-ride-detail')).not.toBeNull();
    rideRead('ride-1').flush(ride({ id: 'ride-1' }));
    await settle();
    root.querySelector<HTMLButtonElement>('.drawer-head button')!.click();
    await settle();

    alertsRead().flush(page([]));
    await settle();
    expect(byId('refund-alerts')).toBeNull();
    http.match(() => true);
  });
});
