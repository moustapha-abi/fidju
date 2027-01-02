import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../../testing/fake-realtime';
import { problem } from '../../../../testing/fleet-fixtures';
import { ride } from '../../../../testing/ride-fixtures';
import { Alert } from '../../../api/alert.models';
import { Ride } from '../../../api/ride.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import {
  ALERT_REFUNDS_TOPIC,
  REALTIME_DESTINATION_ROLES,
} from '../../../realtime/realtime.service';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import { ReconciliationAlerts } from './reconciliation-alerts';

/** Alerte fictive ; les champs hors contrat (montant, numéro) ne doivent jamais sortir. */
const ALERT = {
  id: 'alerte-rapprochement-demo',
  type: 'PAYMENT_RECONCILIATION_REQUIRED',
  status: 'OPEN',
  rideId: 'course-demo',
  paymentId: 'paiement-demo',
  createdAt: '2027-01-02T09:15:00Z',
  amountXof: 98765,
  phoneNumber: '+221770000001',
} as unknown as Alert;

const RESOLVED: Alert = { ...ALERT, status: 'RESOLVED', resolvedAt: '2027-01-02T10:00:00Z' };
const ACK_URL = `/api/v1/alerts/${ALERT.id}/acknowledge`;

describe('Bandeau des paiements à rapprocher', () => {
  let fixture: ComponentFixture<ReconciliationAlerts>;
  let http: HttpTestingController;
  let realtime: FakeRealtimeService;
  let root: HTMLElement;
  let opened: Ride[];

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function create(roles: readonly BackofficeRole[] = ['SUPPORT']) {
    realtime = new FakeRealtimeService();
    TestBed.configureTestingModule({
      imports: [ReconciliationAlerts],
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
    fixture = TestBed.createComponent(ReconciliationAlerts);
    root = fixture.nativeElement as HTMLElement;
    opened = [];
    fixture.componentInstance.openRide.subscribe((value) => opened.push(value));
    await settle();
  }

  const expectList = () => http.expectOne((r) => r.method === 'GET' && r.url === '/api/v1/alerts');

  async function render(items: Alert[] = [ALERT]) {
    await create();
    const request = expectList();
    expect(request.request.params.getAll('status')).toEqual(['OPEN']);
    request.flush({ items, nextCursor: null });
    await settle();
  }

  function text(node: Element | null | undefined): string {
    return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
  }

  const byId = (id: string) => root.querySelector<HTMLElement>(`[data-testid="${id}"]`);
  const lines = () => root.querySelectorAll('li[data-alert]');

  function button(label: string, within: ParentNode = root): HTMLButtonElement {
    const found = Array.from(within.querySelectorAll('button')).find((b) => text(b) === label);
    if (!found) {
      throw new Error(`Bouton introuvable : ${label}`);
    }
    return found;
  }

  async function click(target: HTMLElement) {
    target.click();
    await settle();
  }

  async function type(value: string) {
    const field = root.querySelector('textarea')!;
    field.value = value;
    field.dispatchEvent(new Event('input'));
    await settle();
  }

  async function reply(status: number, code: string) {
    http.expectOne(ACK_URL).flush(problem(status, code), { status, statusText: 'Erreur' });
    await settle();
  }

  afterEach(() => http.verify());

  for (const role of ['OPERATOR', 'FLEET_MANAGER', 'ADMIN'] as const) {
    it(`n’affiche, ne demande et ne suit rien pour ${role}`, async () => {
      await create([role]);

      http.expectNone(() => true);
      expect(realtime.watched).toEqual([]);
      expect(realtime.sessionListeners).toBe(0);
      expect(root.textContent?.trim()).toBe('');
    });
  }

  it('réserve la destination des paiements au support', () => {
    expect(REALTIME_DESTINATION_ROLES[ALERT_REFUNDS_TOPIC]).toEqual(['SUPPORT']);
  });

  it('propose une ligne « Ouvrir la course » sans montant, numéro ni donnée Wave', async () => {
    await render();

    expect(lines()).toHaveLength(1);
    expect(text(root)).toContain('1 paiement à rapprocher');
    expect(text(lines()[0])).toContain('Signalé le');
    expect(button('Ouvrir la course')).toBeDefined();
    const exposed = root.innerHTML;
    for (const secret of ['98765', '98 765', '770000001', 'FCFA', 'paiement-demo']) {
      expect(exposed).not.toContain(secret);
    }
  });

  it('écarte les alertes d’un autre type et n’affiche aucun bandeau sans paiement', async () => {
    await render([{ ...ALERT, type: 'TABLET_SILENT' }]);

    expect(byId('reconciliation-alerts')).toBeNull();
    expect(byId('reconciliation-error')).toBeNull();
  });

  it('relit la course puis la transmet à la page', async () => {
    await render();
    await click(button('Ouvrir la course'));

    const value = ride({ id: 'course-demo' });
    http.expectOne('/api/v1/rides/course-demo').flush(value);
    await settle();

    expect(opened).toEqual([value]);
  });

  it('garde la ligne et propose « Réessayer » quand la course ne s’ouvre pas', async () => {
    await render();
    await click(button('Ouvrir la course'));
    http.expectOne('/api/v1/rides/course-demo').error(new ProgressEvent('error'));
    await settle();

    expect(lines()).toHaveLength(1);
    const failure = byId('reconciliation-open-error')!;
    expect(text(failure)).toContain('La course n’a pas pu être ouverte.');
    await click(button('Réessayer', failure));
    http.expectOne('/api/v1/rides/course-demo').flush(ride({ id: 'course-demo' }));
    await settle();
    expect(opened).toHaveLength(1);
  });

  it('porte la consigne sous le commentaire de l’accusé', async () => {
    await render();
    await click(byId('reconciliation-acknowledge')!);

    const help = text(root.querySelector('#alert-ack-comment-help'));
    expect(help).toContain('ni numéro de téléphone du passager');
    expect(help).toContain('compte Wave ou Orange Money');
    expect(button('Accuser réception', byId('alert-ack-form')!)).toBeDefined();
  });

  it('après l’accusé, l’alerte RESOLVED disparaît et la liste est relue', async () => {
    await render();
    await click(byId('reconciliation-acknowledge')!);
    await type('Rien à rembourser');
    await click(byId('alert-ack-submit')!);

    const request = http.expectOne(ACK_URL);
    expect(request.request.body).toEqual({ comment: 'Rien à rembourser' });
    expect(request.request.headers.get('Idempotency-Key')).toBeTruthy();
    expect(byId('alert-ack-submit')?.getAttribute('aria-disabled')).toBe('true');
    request.flush(RESOLVED);
    await settle();

    expect(lines()).toHaveLength(0);
    expect(byId('alert-ack-form')).toBeNull();
    expectList().flush({ items: [], nextCursor: null });
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    expect(text(byId('reconciliation-announce'))).toContain('L’alerte est fermée.');
  });

  const failures: [string, number, string, string][] = [
    ['403', 403, 'FORBIDDEN', 'Accès refusé'],
    ['404', 404, 'RESOURCE_NOT_FOUND', 'Cette alerte est introuvable'],
    ['409', 409, 'ALERT_ALREADY_ACKNOWLEDGED', 'elle est déjà fermée'],
    ['500', 500, 'INTERNAL_ERROR', 'n’est peut-être pas enregistré'],
  ];
  for (const [name, status, code, message] of failures) {
    it(`accusé refusé (${name}) : message, « Réessayer » et ligne gardée`, async () => {
      await render();
      await click(byId('reconciliation-acknowledge')!);
      await click(byId('alert-ack-submit')!);
      await reply(status, code);

      const form = byId('alert-ack-form')!;
      if (status !== 403) {
        expect(text(form)).toContain(message);
      } else {
        expect(form.querySelector('fj-error-alert')?.textContent?.trim()).toBeTruthy();
      }
      expect(text(byId('alert-ack-submit'))).toBe('Réessayer');
      expect(lines()).toHaveLength(1);
      // Aucune relecture tant que le volet est ouvert (`http.verify`).
      await click(byId('alert-ack-submit')!);
      http.expectOne(ACK_URL).flush(RESOLVED);
      await settle();
      expectList().flush({ items: [], nextCursor: null });
    });
  }

  it('accusé sans réseau : même clé au réessai, ligne gardée', async () => {
    await render();
    await click(byId('reconciliation-acknowledge')!);
    await click(byId('alert-ack-submit')!);
    const first = http.expectOne(ACK_URL);
    const key = first.request.headers.get('Idempotency-Key');
    first.error(new ProgressEvent('error'));
    await settle();

    expect(lines()).toHaveLength(1);
    await click(button('Réessayer', byId('alert-ack-form')!));
    const second = http.expectOne(ACK_URL);
    expect(second.request.headers.get('Idempotency-Key')).toBe(key);
    second.flush(RESOLVED);
    await settle();
    expectList().flush({ items: [], nextCursor: null });
  });

  it('après un 409, la liste est relue à la fermeture du volet', async () => {
    await render();
    await click(byId('reconciliation-acknowledge')!);
    await click(byId('alert-ack-submit')!);
    await reply(409, 'ALERT_ALREADY_ACKNOWLEDGED');
    await click(button('Annuler', byId('alert-ack-form')!));

    expectList().flush({ items: [], nextCursor: null });
    await settle();
    expect(lines()).toHaveLength(0);
  });

  for (const [name, status, code] of [
    ['réseau', 0, ''],
    ['403', 403, 'FORBIDDEN'],
    ['404', 404, 'RESOURCE_NOT_FOUND'],
    ['409', 409, 'CONFLICT'],
  ] as const) {
    it(`liste en échec (${name}) : message, « Réessayer » et lignes gardées`, async () => {
      await render();
      realtime.open();
      const request = expectList();
      if (status === 0) {
        request.error(new ProgressEvent('error'));
      } else {
        request.flush(problem(status, code), { status, statusText: 'Erreur' });
      }
      await settle();

      expect(lines()).toHaveLength(1);
      const failure = byId('reconciliation-error')!;
      expect(text(failure)).toContain('Les paiements à rapprocher n’ont pas pu être lus.');
      await click(button('Réessayer', failure));
      expectList().flush({ items: [ALERT], nextCursor: null });
      await settle();
      expect(byId('reconciliation-error')).toBeNull();
    });
  }

  it('suit la destination : alerte ajoutée, puis retirée une fois RESOLVED', async () => {
    await render([]);
    expect(realtime.watched).toEqual([ALERT_REFUNDS_TOPIC]);

    const push = async (alert: Alert, messageId: string) => {
      realtime.push(
        { type: 'ALERT_UPDATED', messageId, sentAt: ALERT.createdAt, data: { alert } },
        ALERT_REFUNDS_TOPIC,
      );
      await settle();
    };
    await push(ALERT, 'm-1');
    expect(lines()).toHaveLength(1);
    await push(RESOLVED, 'm-2');
    expect(lines()).toHaveLength(0);
  });
});
