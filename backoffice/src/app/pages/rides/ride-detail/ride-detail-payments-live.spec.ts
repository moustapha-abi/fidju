import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../../testing/fake-realtime';
import { problem } from '../../../../testing/fleet-fixtures';
import { payment } from '../../../../testing/payment-fixtures';
import { ride } from '../../../../testing/ride-fixtures';
import { Payment } from '../../../api/payment.models';
import { Ride } from '../../../api/ride.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import { RealtimeEnvelope, rideStatusTopic } from '../../../realtime/realtime.service';
import { ANNOUNCE_DELAY_MS } from '../../../shared/live-message';
import { RIDE_DETAIL_REFRESH_SECONDS } from '../ride-format';
import { RideDetail } from './ride-detail';

const RIDE_ID = '0193f0c2-0000-7000-8000-0000000000d1';
const RIDE_URL = `/api/v1/rides/${RIDE_ID}`;
const PAYMENTS_URL = `${RIDE_URL}/payments`;
const TOPIC = rideStatusTopic(RIDE_ID);
const REASON = 'Monnaie rendue en moins <b>ne pas interpréter</b>';

/** Course terminée à payer par Wave, paiement attendu (révision de course 7, sans tentative). */
const AWAITED: Ride = ride({
  id: RIDE_ID,
  status: 'TERMINEE',
  version: 5,
  revision: 7,
  paymentMethod: 'WAVE',
  paymentStatus: null,
  mobilePaymentDeadlineAt: '2026-11-29T10:40:00Z',
  createdAt: '2026-11-29T09:50:00Z',
  completedAt: '2026-11-29T10:30:00Z',
});

/** Première tentative Wave : en attente (course 8, paiement 1). */
const PENDING_RIDE: Ride = { ...AWAITED, revision: 8, paymentStatus: 'PENDING' };
const WAVE_PENDING: Payment = payment({
  id: 'p-wave',
  rideId: RIDE_ID,
  method: 'WAVE',
  status: 'PENDING',
  revision: 1,
  amountXof: 500,
  createdAt: '2026-11-29T10:31:00Z',
});

/** Refus (course 9, paiement 2). */
const FAILED_RIDE: Ride = { ...AWAITED, revision: 9, paymentStatus: 'FAILED' };
const WAVE_FAILED: Payment = {
  ...WAVE_PENDING,
  status: 'FAILED',
  revision: 2,
  completedAt: '2026-11-29T10:32:00Z',
};

/** Encaissement en espèces (course 10, paiement espèces 1), puis passage à payée (course 11). */
const CASH: Payment = payment({
  id: 'p-cash',
  rideId: RIDE_ID,
  method: 'CASH',
  status: 'SUCCEEDED',
  revision: 1,
  amountXof: 500,
  createdAt: '2026-11-29T10:35:00Z',
  completedAt: '2026-11-29T10:35:00Z',
});
const RECEIVED_RIDE: Ride = { ...AWAITED, revision: 10, paymentStatus: 'SUCCEEDED' };
const PAID_RIDE: Ride = {
  ...RECEIVED_RIDE,
  status: 'PAYEE',
  version: 6,
  revision: 11,
  paidAt: '2026-11-29T10:35:00Z',
};

function text(node: Element | null | undefined): string {
  return (node?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

describe('Détail d’une course : paiements en direct (/topic/rides/{rideId}/status)', () => {
  let fixture: ComponentFixture<RideDetail>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let realtime: FakeRealtimeService;
  let sequence = 0;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
    vi.setSystemTime(new Date('2026-11-29T10:36:00Z'));
  });

  afterEach(() => {
    // L'historique a sa propre suite.
    http.match((r) => r.url.endsWith('/events'));
    http.verify();
    vi.useRealTimers();
  });

  async function settle() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function create(roles: readonly BackofficeRole[] = ['OPERATOR']) {
    realtime = new FakeRealtimeService();
    TestBed.configureTestingModule({
      imports: [RideDetail],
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
    fixture = TestBed.createComponent(RideDetail);
    fixture.componentRef.setInput('rideId', RIDE_ID);
    root = fixture.nativeElement as HTMLElement;
    await settle();
  }

  function rideRequest(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === RIDE_URL);
  }

  function paymentsRequest(): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === PAYMENTS_URL);
  }

  /** Course et paiements lus, volet en direct. */
  async function render(
    served: Ride = AWAITED,
    payments: Payment[] = [],
    roles: readonly BackofficeRole[] = ['OPERATOR'],
  ) {
    await create(roles);
    rideRequest().flush(served);
    await settle();
    paymentsRequest().flush({ items: payments, nextCursor: null });
    await settle();
    realtime.open();
    await settle();
    rideRequest().flush(served);
    await settle();
  }

  function envelope(type: string, data: Record<string, unknown>): RealtimeEnvelope {
    sequence += 1;
    return {
      type,
      messageId: `payment-message-${sequence}`,
      sentAt: '2026-11-29T10:36:00Z',
      data,
    };
  }

  /** Message du cycle du paiement (`websocket.md`, 3.4), reçu sur la destination de la course. */
  async function push(
    type: string,
    shown: Ride,
    paid?: Record<string, unknown>,
    extra: Record<string, unknown> = {},
  ) {
    realtime.push(
      envelope(type, {
        rideId: RIDE_ID,
        revision: shown.revision,
        ...(paid ? { payment: paid } : {}),
        ride: shown,
        ...extra,
      }),
      TOPIC,
    );
    await settle();
  }

  function recap(testId: string): string {
    return text(root.querySelector(`[data-testid="${testId}"]`));
  }

  function cards(): HTMLElement[] {
    return Array.from(root.querySelectorAll<HTMLElement>('[data-ride-payment]'));
  }

  function cardTexts(): string[] {
    return cards().map((card) => text(card));
  }

  async function announced(): Promise<string> {
    await new Promise((resolve) => setTimeout(resolve, ANNOUNCE_DELAY_MS));
    await settle();
    const zone = root.querySelector('[data-testid="ride-detail-announce"]');
    expect(zone?.getAttribute('role')).toBe('status');
    expect(zone?.getAttribute('aria-live')).toBe('polite');
    return text(zone);
  }

  /** Vide l'annonce en attente avant un autre message. */
  async function flushAnnouncement(): Promise<void> {
    await announced();
  }

  function refuse(request: TestRequest, code: number) {
    request.flush(problem(code, code === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN'), {
      status: code,
      statusText: 'Refus',
    });
  }

  describe('état de la course (règle 3)', () => {
    it('affiche l’état du paiement de la course lue, sans tentative : « Aucun paiement »', async () => {
      await render();

      expect(recap('ride-detail-payment-state')).toBe('Aucun paiement');
      expect(recap('ride-detail-payment-deadline')).toContain('29/11/2026');
      expect(root.querySelector('[data-testid="ride-detail-payment-overdue"]')).toBeNull();
    });

    it('PAYMENT_AWAITED : montant dû et échéance mis à jour sans action, sans annonce de statut', async () => {
      const served = { ...AWAITED, revision: 5, amountDueXof: 400, mobilePaymentDeadlineAt: null };
      await render(served);
      expect(recap('ride-detail-amounts')).toContain('400 FCFA');
      expect(root.querySelector('[data-testid="ride-detail-payment-deadline"]')).toBeNull();

      await push('PAYMENT_AWAITED', AWAITED, undefined, {
        paymentMethod: 'WAVE',
        deadlineAt: AWAITED.mobilePaymentDeadlineAt,
      });

      expect(recap('ride-detail-amounts')).not.toContain('400 FCFA');
      expect(recap('ride-detail-payment-deadline')).toContain('29/11/2026');
    });

    it('PAYMENT_STATUS_CHANGED : l’état du paiement de la course et sa liste se mettent à jour, annoncés une fois', async () => {
      await render();

      await push('PAYMENT_STATUS_CHANGED', PENDING_RIDE, { ...WAVE_PENDING });

      expect(recap('ride-detail-payment-state')).toBe('En attente');
      expect(cardTexts()).toHaveLength(1);
      expect(cardTexts()[0]).toContain('Wave');
      expect(cardTexts()[0]).toContain('En attente');
      expect(await announced()).toBe('Paiement de la course modifié : En attente.');

      await push('PAYMENT_STATUS_CHANGED', FAILED_RIDE, { ...WAVE_FAILED });

      expect(recap('ride-detail-payment-state')).toBe('Refusé');
      expect(cardTexts()).toHaveLength(1);
      expect(cardTexts()[0]).toContain('Refusé');
      expect(await announced()).toBe('Paiement de la course modifié : Refusé.');
    });

    it('un message qui change le statut de la course ne l’annonce qu’une fois, par le statut', async () => {
      await render(RECEIVED_RIDE, [{ ...CASH }]);

      await push('RIDE_STATUS_CHANGED', PAID_RIDE);
      expect(await announced()).toBe('Statut de la course modifié : Payée.');

      // Même état de course et de paiement, autre type : rien de nouveau à annoncer.
      await push('PAYMENT_RECEIVED', PAID_RIDE, { ...CASH });
      expect(await announced()).toBe('Statut de la course modifié : Payée.');
    });

    it('PAYMENT_RECEIVED : paiement réussi et course à jour, une seule annonce par changement', async () => {
      await render(PENDING_RIDE, [{ ...WAVE_FAILED }]);

      await push('PAYMENT_STATUS_CHANGED', RECEIVED_RIDE, { ...CASH });
      expect(await announced()).toBe('Paiement de la course modifié : Réussi.');
      await push('PAYMENT_RECEIVED', RECEIVED_RIDE, { ...CASH }, { receiptAvailable: true });

      expect(recap('ride-detail-payment-state')).toBe('Réussi');
      expect(cardTexts()).toHaveLength(2);
      expect(await announced()).toBe('Paiement de la course modifié : Réussi.');
    });

    it('PAYMENT_TIMEOUT à la révision déjà affichée : course inchangée, retard affiché', async () => {
      await render(FAILED_RIDE);
      expect(root.querySelector('[data-testid="ride-detail-payment-overdue"]')).toBeNull();

      await push('PAYMENT_TIMEOUT', FAILED_RIDE, undefined, {
        paymentMethod: 'WAVE',
        amountDueXof: 500,
        deadlineAt: FAILED_RIDE.mobilePaymentDeadlineAt,
        lastPaymentStatus: 'FAILED',
      });

      expect(recap('ride-detail-payment-overdue')).toBe('Délai dépassé');
      expect(recap('ride-detail-payment-state')).toBe('Refusé');
    });

    it('un PAYMENT_TIMEOUT sans échéance connue de la course affiche aussi le retard', async () => {
      await render({ ...FAILED_RIDE, mobilePaymentDeadlineAt: null });

      await push('PAYMENT_TIMEOUT', { ...FAILED_RIDE, mobilePaymentDeadlineAt: null });

      expect(recap('ride-detail-payment-deadline')).toBe('Délai dépassé');
    });

    it('le retard se déduit de l’échéance dépassée, au tour du minuteur, sans message', async () => {
      const soon = { ...PENDING_RIDE, mobilePaymentDeadlineAt: '2026-11-29T10:36:20Z' };
      await render(soon);
      expect(root.querySelector('[data-testid="ride-detail-payment-overdue"]')).toBeNull();

      vi.advanceTimersByTime(RIDE_DETAIL_REFRESH_SECONDS * 1000);
      await settle();
      http.match((r) => r.method === 'GET' && r.url === RIDE_URL);
      await settle();

      expect(recap('ride-detail-payment-overdue')).toBe('Délai dépassé');
    });

    it('une course payée ou une course non terminée n’est jamais en retard', async () => {
      await render({ ...PAID_RIDE, mobilePaymentDeadlineAt: '2026-11-29T10:00:00Z' });
      await push('PAYMENT_TIMEOUT', PAID_RIDE);
      expect(root.querySelector('[data-testid="ride-detail-payment-overdue"]')).toBeNull();
    });

    it('ignore un état de course dont la revision n’est pas supérieure (règle 3)', async () => {
      await render(FAILED_RIDE);

      await push('PAYMENT_STATUS_CHANGED', PENDING_RIDE, { ...WAVE_PENDING });
      await push('PAYMENT_AWAITED', AWAITED);

      expect(recap('ride-detail-payment-state')).toBe('Refusé');
    });

    it('un message de paiement d’une autre course, ou dont la course est incohérente, est ignoré', async () => {
      await render();
      const other = '0193f0c2-0000-7000-8000-0000000000e2';

      realtime.push(
        envelope('PAYMENT_STATUS_CHANGED', {
          rideId: other,
          revision: 8,
          payment: { ...WAVE_PENDING, rideId: other },
          ride: { ...PENDING_RIDE, id: other },
        }),
        TOPIC,
      );
      realtime.push(
        envelope('PAYMENT_STATUS_CHANGED', {
          rideId: RIDE_ID,
          revision: 99,
          payment: { ...WAVE_PENDING },
          ride: PENDING_RIDE,
        }),
        TOPIC,
      );
      realtime.push(
        envelope('PAYMENT_STATUS_CHANGED', {
          rideId: RIDE_ID,
          revision: 8,
          payment: { ...WAVE_PENDING },
          ride: { ...PENDING_RIDE, id: other },
        }),
        TOPIC,
      );
      await settle();

      expect(recap('ride-detail-payment-state')).toBe('Aucun paiement');
      expect(cards()).toHaveLength(0);
    });
  });

  describe('paiements (règle 4)', () => {
    it('ajoute un paiement inconnu à sa place, par date de création', async () => {
      await render(FAILED_RIDE, [{ ...WAVE_FAILED }]);
      const early = payment({
        id: 'p-early',
        rideId: RIDE_ID,
        method: 'ORANGE_MONEY',
        status: 'CANCELLED',
        revision: 3,
        createdAt: '2026-11-29T10:30:30Z',
      });

      await push('PAYMENT_STATUS_CHANGED', FAILED_RIDE, { ...early });
      await push('PAYMENT_RECEIVED', RECEIVED_RIDE, { ...CASH });

      const methods = cards().map((card) => card.getAttribute('data-payment-method'));
      expect(methods).toEqual(['ORANGE_MONEY', 'WAVE', 'CASH']);
    });

    it('un message écarté pour sa course met quand même son paiement à jour', async () => {
      await render(RECEIVED_RIDE, [
        { ...WAVE_FAILED, status: 'CANCELLED', revision: 2 },
        { ...CASH },
      ]);
      expect(cardTexts()[0]).toContain('Abandonné');

      // Confirmation tardive du fournisseur : le paiement avance, la course n'a pas bougé.
      await push(
        'PAYMENT_STATUS_CHANGED',
        RECEIVED_RIDE,
        { ...WAVE_FAILED, status: 'SUCCEEDED', revision: 3 },
        {},
      );

      expect(cardTexts()[0]).toContain('Réussi');
      expect(recap('ride-detail-payment-state')).toBe('Réussi');
      expect(await announced()).toBe('Paiement de la course modifié : Réussi.');
    });

    it('ignore un état de paiement dont la revision n’est pas supérieure, quel que soit le statut', async () => {
      await render(FAILED_RIDE, [{ ...WAVE_FAILED }]);

      await push('PAYMENT_STATUS_CHANGED', FAILED_RIDE, { ...WAVE_PENDING });
      await push('PAYMENT_STATUS_CHANGED', FAILED_RIDE, { ...WAVE_FAILED, status: 'SUCCEEDED' });

      expect(cardTexts()).toHaveLength(1);
      expect(cardTexts()[0]).toContain('Refusé');
    });

    it('un remboursement (revision supérieure, statut inchangé) met le montant à jour sans annonce', async () => {
      await render(RECEIVED_RIDE, [{ ...CASH }]);
      await flushAnnouncement();

      await push('PAYMENT_STATUS_CHANGED', RECEIVED_RIDE, {
        ...CASH,
        revision: 2,
        refundedAmountXof: 200,
      });

      expect(cardTexts()[0]).toContain('Remboursé');
      expect(await announced()).toBe('Détail de la course affiché.');
    });

    it('ignore un paiement mal formé ou d’une autre course, mais applique la course', async () => {
      await render();

      await push('PAYMENT_STATUS_CHANGED', PENDING_RIDE, { ...WAVE_PENDING, revision: 0 });
      expect(cards()).toHaveLength(0);
      expect(recap('ride-detail-payment-state')).toBe('En attente');

      await push('PAYMENT_STATUS_CHANGED', FAILED_RIDE, {
        ...WAVE_FAILED,
        rideId: '0193f0c2-0000-7000-8000-0000000000e2',
      });
      expect(cards()).toHaveLength(0);
      expect(recap('ride-detail-payment-state')).toBe('Refusé');
    });

    it('n’affiche ni la référence du fournisseur ni le lien de paiement d’un message', async () => {
      await render();

      await push('PAYMENT_STATUS_CHANGED', PENDING_RIDE, {
        ...WAVE_PENDING,
        providerReference: 'référence-secrète-du-fournisseur',
        checkoutUrl: 'https://pay.example/secret',
        failureReason: 'raison-interne',
        recordedBy: { userId: 'u-secret', role: 'DRIVER' },
      });

      expect(cards()).toHaveLength(1);
      expect(text(root)).not.toContain('référence-secrète');
      expect(text(root)).not.toContain('pay.example');
      expect(text(root)).not.toContain('raison-interne');
      expect(text(root)).not.toContain('u-secret');
    });
  });

  describe('motif d’écart', () => {
    const CASH_SHORT: Payment = {
      ...CASH,
      amountXof: 400,
      amountDueXof: 500,
      discrepancyReason: REASON,
    };

    it('le motif reçu par REST n’est pas effacé par un message', async () => {
      await render(RECEIVED_RIDE, [CASH_SHORT], ['FLEET_MANAGER']);
      expect(text(root.querySelector('[data-testid="ride-payment-reason"]'))).toContain(REASON);

      await push('PAYMENT_STATUS_CHANGED', RECEIVED_RIDE, {
        ...CASH,
        amountXof: 400,
        revision: 2,
        refundedAmountXof: 100,
      });

      expect(cardTexts()[0]).toContain('Remboursé');
      expect(text(root.querySelector('[data-testid="ride-payment-reason"]'))).toContain(REASON);
    });

    it('un motif qui se trouverait dans un message n’est jamais pris', async () => {
      await render(RECEIVED_RIDE, [], ['FLEET_MANAGER']);

      await push('PAYMENT_RECEIVED', RECEIVED_RIDE, {
        ...CASH,
        discrepancyReason: 'motif-injecté-par-message',
      });

      expect(cards()).toHaveLength(1);
      expect(text(root)).not.toContain('motif-injecté-par-message');
    });

    it('l’opérateur ne voit jamais de motif, même si une réponse REST en portait un', async () => {
      await render(RECEIVED_RIDE, [CASH_SHORT], ['OPERATOR']);
      expect(root.querySelector('[data-testid="ride-payment-reason"]')).toBeNull();

      await push('PAYMENT_STATUS_CHANGED', RECEIVED_RIDE, { ...CASH, revision: 2 });

      expect(root.querySelector('[data-testid="ride-payment-reason"]')).toBeNull();
      expect(text(root)).not.toContain('Monnaie rendue');
    });
  });

  describe('messages reçus pendant les premières lectures', () => {
    it('un paiement reçu pendant la lecture des paiements est fusionné avec la réponse', async () => {
      await create();
      rideRequest().flush(AWAITED);
      await settle();
      // La liste des paiements est en cours de lecture : trois messages arrivent.
      await push('PAYMENT_STATUS_CHANGED', FAILED_RIDE, { ...WAVE_FAILED });
      await push('PAYMENT_RECEIVED', RECEIVED_RIDE, { ...CASH });
      expect(root.querySelector('[data-ride-payment]')).toBeNull();

      // La réponse REST est plus ancienne pour le paiement Wave : l'état reçu l'emporte.
      paymentsRequest().flush({ items: [{ ...WAVE_PENDING }], nextCursor: null });
      await settle();

      expect(cardTexts()).toHaveLength(2);
      expect(cardTexts()[0]).toContain('Refusé');
      expect(cardTexts()[1]).toContain('Espèces');
      expect(recap('ride-detail-payment-state')).toBe('Réussi');
    });

    it('une réponse REST plus récente que le message reçu l’emporte (règle 4)', async () => {
      await create();
      rideRequest().flush(AWAITED);
      await settle();
      await push('PAYMENT_STATUS_CHANGED', PENDING_RIDE, { ...WAVE_PENDING });

      paymentsRequest().flush({ items: [{ ...WAVE_FAILED }], nextCursor: null });
      await settle();

      expect(cardTexts()).toHaveLength(1);
      expect(cardTexts()[0]).toContain('Refusé');
    });

    it('un message de course reçu pendant la première lecture attend sa réponse', async () => {
      await create();
      await push('PAYMENT_STATUS_CHANGED', FAILED_RIDE, { ...WAVE_FAILED });
      await push('PAYMENT_STATUS_CHANGED', PENDING_RIDE, { ...WAVE_PENDING });

      rideRequest().flush(AWAITED);
      await settle();
      paymentsRequest().flush({ items: [], nextCursor: null });
      await settle();

      expect(recap('ride-detail-payment-state')).toBe('Refusé');
      expect(cardTexts()).toHaveLength(1);
      expect(cardTexts()[0]).toContain('Refusé');
    });

    it('un message reçu après un échec de lecture des paiements est gardé pour « Réessayer »', async () => {
      await create();
      rideRequest().flush(AWAITED);
      await settle();
      paymentsRequest().flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'Erreur',
      });
      await settle();

      await push('PAYMENT_STATUS_CHANGED', PENDING_RIDE, { ...WAVE_PENDING });
      expect(cards()).toHaveLength(0);

      Array.from(root.querySelectorAll('button'))
        .find((b) => text(b) === 'Réessayer')
        ?.click();
      await settle();
      paymentsRequest().flush({ items: [], nextCursor: null });
      await settle();

      expect(cards()).toHaveLength(1);
    });
  });

  describe('refus 401 ou 403 et fermeture', () => {
    function expectLiveClosed(): void {
      expect(realtime.listeners).toBe(0);
      expect(realtime.sessionListeners).toBe(0);
    }

    it.each([401, 403])(
      'relecture de la course refusée (%i) : paiements effacés, direct fermé, rien ne revient',
      async (code) => {
        await render(PENDING_RIDE, [{ ...WAVE_PENDING }]);
        expect(cards()).toHaveLength(1);

        realtime.open();
        await settle();
        refuse(rideRequest(), code);
        await settle();

        expectLiveClosed();
        expect(cards()).toHaveLength(0);
        expect(text(root)).not.toContain('Wave');
        await push('PAYMENT_STATUS_CHANGED', FAILED_RIDE, { ...WAVE_FAILED });
        expect(cards()).toHaveLength(0);
        expect(root.querySelector('[data-testid="ride-detail-payment-state"]')).toBeNull();
      },
    );

    it.each([401, 403])(
      'lecture des paiements refusée (%i) : plus aucun paiement reçu n’est affiché',
      async (code) => {
        await create();
        rideRequest().flush(AWAITED);
        await settle();
        refuse(paymentsRequest(), code);
        await settle();

        await push('PAYMENT_STATUS_CHANGED', PENDING_RIDE, { ...WAVE_PENDING });
        await push('PAYMENT_RECEIVED', RECEIVED_RIDE, { ...CASH });

        expect(cards()).toHaveLength(0);
        expect(text(root)).not.toContain('Espèces');
      },
    );

    it.each([401, 403])(
      'page suivante des paiements refusée (%i), puis PAYMENT_RECEIVED : rien n’est affiché',
      async (code) => {
        await create();
        rideRequest().flush(AWAITED);
        await settle();
        paymentsRequest().flush({ items: [{ ...WAVE_FAILED }], nextCursor: 'suite' });
        await settle();
        Array.from(root.querySelectorAll('button'))
          .find((b) => text(b) === 'Afficher plus de paiements')
          ?.click();
        await settle();
        refuse(paymentsRequest(), code);
        await settle();
        expect(cards()).toHaveLength(0);

        await push('PAYMENT_RECEIVED', RECEIVED_RIDE, { ...CASH });

        expect(cards()).toHaveLength(0);
        expect(text(root)).not.toContain('Espèces');
        expect(text(root)).not.toContain('Refusé');
      },
    );

    it('à la fermeture du volet : désabonné, plus rien n’est gardé', async () => {
      await render(PENDING_RIDE, [{ ...WAVE_PENDING }]);

      fixture.destroy();

      expectLiveClosed();
    });
  });

  describe('confidentialité', () => {
    it('n’écrit aucune donnée de paiement dans la console', async () => {
      const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((level) =>
        vi.spyOn(console, level).mockImplementation(() => undefined),
      );
      await render(AWAITED, [], ['FLEET_MANAGER']);
      await push('PAYMENT_STATUS_CHANGED', PENDING_RIDE, {
        ...WAVE_PENDING,
        providerReference: 'référence-secrète',
      });
      await push('PAYMENT_TIMEOUT', FAILED_RIDE);
      await push('PAYMENT_RECEIVED', RECEIVED_RIDE, { ...CASH });
      await push('PAYMENT_STATUS_CHANGED', RECEIVED_RIDE, {
        ...WAVE_FAILED,
        providerReference: 'référence-secrète',
        revision: 3,
      });
      realtime.drop();
      vi.advanceTimersByTime(RIDE_DETAIL_REFRESH_SECONDS * 1000);
      await settle();
      refuse(rideRequest(), 403);
      await settle();

      for (const spy of spies) {
        const written = JSON.stringify(spy.mock.calls);
        expect(written).not.toContain('référence-secrète');
        expect(written).not.toContain('p-wave');
        expect(written).not.toContain('p-cash');
        expect(written).not.toContain('500');
        spy.mockRestore();
      }
    });
  });
});
