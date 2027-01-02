import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { expectBackHome, expectNoBackHome } from '../../../../testing/back-home';
import { FakeAuthService, provideFakeAuth } from '../../../../testing/fake-auth';
import { FakeRealtimeService, provideFakeRealtime } from '../../../../testing/fake-realtime';
import { problem } from '../../../../testing/fleet-fixtures';
import { payment } from '../../../../testing/payment-fixtures';
import { ride } from '../../../../testing/ride-fixtures';
import { Payment } from '../../../api/payment.models';
import {
  Refund,
  RefundFailureReason,
  REFUND_UNCONFIRMED_REASONS,
} from '../../../api/refund.models';
import { Ride } from '../../../api/ride.models';
import { BackofficeRole } from '../../../auth/roles';
import { provideI18n } from '../../../i18n/i18n';
import fr from '../../../i18n/fr.json';
import { RideDetail } from './ride-detail';

const RIDE_ID = '0193f0c2-0000-7000-8000-0000000000d1';
const RIDE_URL = `/api/v1/rides/${RIDE_ID}`;
const PAYMENTS_URL = `${RIDE_URL}/payments`;
const REFUNDS_URL = '/api/v1/refunds';
const CREATE_URL = '/api/v1/payments/p-1/refunds';

const PAID = ride({ status: 'PAYEE', paymentStatus: 'SUCCEEDED', paymentMethod: 'WAVE' });

const WAVE = payment({
  id: 'p-1',
  status: 'SUCCEEDED',
  channel: 'ONLINE_CHECKOUT',
  revision: 2,
  pendingRefundAmountXof: 0,
});

function refund(overrides: Partial<Refund> = {}): Refund {
  return {
    id: 'rf-1',
    paymentId: 'p-1',
    rideId: RIDE_ID,
    method: 'WAVE',
    mode: 'PROVIDER',
    status: 'PENDING',
    amountXof: 500,
    reason: 'Motif démo <b>texte</b>',
    requestedBy: { userId: 'u-secret', role: 'SUPPORT', displayName: 'Support Démo' },
    createdAt: '2026-11-08T11:02:00Z',
    completedAt: null,
    ...overrides,
  };
}

const text = (node: Element | null | undefined): string =>
  (node?.textContent ?? '').replace(/[ \t\n]+/g, ' ').trim();

describe('Remboursement d’une course (L1-PAY-03)', () => {
  let fixture: ComponentFixture<RideDetail>;
  let http: HttpTestingController;
  let root: HTMLElement;
  let busy: boolean[];

  const byId = <E extends HTMLElement = HTMLElement>(id: string): E | null =>
    root.querySelector<E>(`[data-testid="${id}"]`);

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function click(id: string): Promise<void> {
    byId(id)!.click();
    await settle();
  }

  const request = (url: string): TestRequest => http.expectOne((r) => r.url === url);

  /** Répond aux lectures du détail ouvert : paiements, remboursements, historique. */
  async function answerSections(
    payments: Payment[] = [WAVE],
    refunds: Refund[] = [],
  ): Promise<void> {
    request(PAYMENTS_URL).flush({ items: payments, nextCursor: null });
    for (const read of http.match((r) => r.url === REFUNDS_URL)) {
      read.flush({ items: refunds, nextCursor: null });
    }
    http.match((r) => r.url === `${RIDE_URL}/events`);
    await settle();
  }

  async function render(
    roles: readonly BackofficeRole[] = ['SUPPORT'],
    shown: Ride = PAID,
  ): Promise<void> {
    TestBed.configureTestingModule({
      imports: [RideDetail],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideI18n(),
        provideFakeAuth(new FakeAuthService(roles)),
        provideFakeRealtime(new FakeRealtimeService()),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(RideDetail);
    fixture.componentRef.setInput('rideId', RIDE_ID);
    busy = [];
    fixture.componentInstance.busy.subscribe((value) => busy.push(value));
    root = fixture.nativeElement as HTMLElement;
    await settle();
    request(RIDE_URL).flush(shown);
    await settle();
  }

  async function type(id: string, value: string): Promise<void> {
    const field = root.querySelector<HTMLTextAreaElement>(`#${id}`)!;
    field.value = value;
    field.dispatchEvent(new Event('input'));
    await settle();
  }

  async function choose(mode: 'PROVIDER' | 'MANUAL'): Promise<void> {
    root.querySelector<HTMLInputElement>(`input[value="${mode}"]`)!.click();
    await settle();
  }

  /** Ouvre la saisie, choisit Wave, saisit le motif et confirme. */
  async function confirmWave(reason = '  Course facturée par erreur  '): Promise<void> {
    await click('ride-payment-refund');
    await choose('PROVIDER');
    await type('refund-reason', reason);
    await click('refund-check');
  }

  /** Récapitulatif de la demande refusée : paiement, montant et motif. */
  function expectRefusalRecap(): void {
    const recap = byId('refund-refusal-recap')!;
    expect([...recap.querySelectorAll('dt')].map(text)).toEqual([
      fr.rides.detail.refunds.paidWith,
      fr.rides.detail.refunds.amount,
    ]);
    const values = [...recap.querySelectorAll('dd')].map(text);
    expect(values[0]).toBe('Wave');
    expect(values[1]).toContain('500');
    const reason = recap.nextElementSibling!;
    expect(text(reason.querySelector('.refund-label'))).toBe(fr.rides.detail.refunds.reason);
    expect(text(reason.querySelector('.refund-text'))).toBe('Course facturée par erreur');
  }

  describe('rôles et conditions de l’action', () => {
    for (const role of ['SUPPORT', 'ADMIN'] as const) {
      it(`offre « Rembourser » et l’historique au rôle ${role}`, async () => {
        await render([role]);
        await answerSections();

        expect(byId('ride-payment-refund')).not.toBeNull();
        expect(byId('ride-payment-refund')!.getAttribute('aria-label')).toContain('500');
        expect(byId('ride-refunds-empty')).not.toBeNull();
      });
    }

    for (const role of ['OPERATOR', 'FLEET_MANAGER'] as const) {
      it(`ne montre ni action ni historique, et n’appelle pas listRefunds, au rôle ${role}`, async () => {
        await render([role]);
        http.expectNone((r) => r.url === REFUNDS_URL);
        await answerSections();

        expect(byId('ride-payment-refund')).toBeNull();
        expect(byId('ride-refunds')).toBeNull();
      });
    }

    it('n’offre rien sur une course qui n’est pas payée', async () => {
      await render(['SUPPORT'], ride({ status: 'TERMINEE' }));
      http.expectNone((r) => r.url === REFUNDS_URL);
      await answerSections();

      expect(byId('ride-payment-refund')).toBeNull();
      expect(byId('ride-refunds')).toBeNull();
    });

    it('n’offre rien tant que les remboursements ne sont pas lus, ni après un échec de lecture', async () => {
      await render();
      request(PAYMENTS_URL).flush({ items: [WAVE], nextCursor: null });
      await settle();
      expect(byId('ride-payment-refund')).toBeNull();

      request(REFUNDS_URL).flush(problem(500, 'INTERNAL_ERROR'), {
        status: 500,
        statusText: 'x',
      });
      await settle();
      expect(byId('ride-payment-refund')).toBeNull();
      expect(text(byId('ride-refunds-error'))).toContain(fr.rides.detail.refunds.readFailed);
    });

    it('dit le refus 403 de la lecture, avec « Retour à l’accueil »', async () => {
      await render();
      request(REFUNDS_URL).flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'x' });
      request(PAYMENTS_URL).flush({ items: [WAVE], nextCursor: null });
      await settle();

      expectBackHome(byId('ride-refunds-error')!);
      expect(byId('ride-refunds-retry')).toBeNull();
      expect(byId('ride-payment-refund')).toBeNull();
    });

    const blocking: [string, Partial<Refund>, Partial<Payment>, string][] = [
      ['en attente', { status: 'PENDING' }, {}, fr.rides.detail.refunds.blocked.pending],
      ['à vérifier', { status: 'UNCONFIRMED' }, {}, fr.rides.detail.refunds.blocked.unconfirmed],
      ['effectué', { status: 'SUCCEEDED' }, {}, fr.rides.detail.refunds.blocked.refunded],
      [
        'd’un statut inconnu',
        { status: 'AUTRE' as Refund['status'] },
        {},
        fr.rides.detail.refunds.blocked.unknownStatus,
      ],
    ];
    for (const [label, known, amounts, message] of blocking) {
      it(`n’offre aucun second remboursement quand un remboursement est ${label}`, async () => {
        await render();
        await answerSections([{ ...WAVE, ...amounts }], [refund(known)]);

        expect(byId('ride-payment-refund')).toBeNull();
        expect(byId('ride-refund-again')).toBeNull();
        expect(text(byId('ride-payment-refund-blocked'))).toBe(message);
      });
    }

    it('suit aussi la réservation portée par le paiement', async () => {
      await render();
      await answerSections([{ ...WAVE, pendingRefundAmountXof: 500 }]);

      expect(byId('ride-payment-refund')).toBeNull();
      expect(text(byId('ride-payment-refund-blocked'))).toBe(
        fr.rides.detail.refunds.blocked.reserved,
      );
    });
  });

  describe('historique', () => {
    for (const reason of REFUND_UNCONFIRMED_REASONS) {
      it(`dit en français la cause « à vérifier » ${reason}, la course restant payée`, async () => {
        await render();
        await answerSections(
          [WAVE],
          [refund({ status: 'UNCONFIRMED', unconfirmedReason: reason })],
        );

        expect(text(byId('ride-refund-status'))).toBe('À vérifier');
        expect(text(byId('ride-refund-unconfirmed'))).toContain(
          fr.rides.detail.refunds.unconfirmedReason[reason],
        );
        expect(text(byId('ride-refunds'))).not.toContain(reason);
        expect(text(byId('ride-detail-status'))).toBe('Payée');
      });
    }

    const causes: [string | null, string][] = [
      ['PROVIDER_DECLINED', 'Refusé par Wave.'],
      ['NOT_SENT', 'La demande n’est pas partie chez Wave.'],
      ['SUPPORT_REPORTED', 'Constaté par le support\u00a0: Wave n’a pas remboursé.'],
      ['insufficient-funds', 'Cause non précisée.'],
      [null, 'Cause non précisée.'],
    ];
    for (const [code, label] of causes) {
      it(`montre un échec de cause ${code} en clair et propose une nouvelle tentative`, async () => {
        await render();
        await answerSections(
          [WAVE],
          [refund({ status: 'FAILED', failureReason: code as RefundFailureReason | null })],
        );

        expect(text(byId('ride-refund-status'))).toBe('Échec');
        expect(text(byId('ride-refund-failure'))).toBe(label);
        expect(byId('ride-refund-again')).not.toBeNull();
        expect(byId('ride-payment-refund')).not.toBeNull();
        expect(byId('ride-refund-refresh')).toBeNull();
      });
    }

    it('montre un remboursement tracé à la main, sans identifiant de compte ni HTML interprété', async () => {
      await render();
      await answerSections(
        [WAVE],
        [
          refund({
            status: 'SUCCEEDED',
            mode: 'MANUAL',
            manualDetails: 'Espèces remises au bureau',
            completedAt: '2026-11-08T11:02:00Z',
          }),
        ],
      );

      expect(text(byId('ride-refund-payment'))).toBe('Wave');
      expect(text(byId('ride-refund-mode'))).toBe('Tracé à la main');
      expect(text(byId('ride-refunds'))).toContain('Paiement remboursé');
      expect(text(byId('ride-refund-details'))).toBe('Espèces remises au bureau');
      expect(text(byId('ride-refund-by'))).toBe('Support Démo');
      expect(root.innerHTML).not.toContain('u-secret');
      expect(byId('ride-refund-reason')!.querySelector('b')).toBeNull();
    });

    it('lit toutes les pages avant d’offrir quoi que ce soit', async () => {
      await render();
      request(PAYMENTS_URL).flush({ items: [WAVE], nextCursor: null });
      request(REFUNDS_URL).flush({ items: [], nextCursor: 'suite' });
      await settle();
      expect(byId('ride-payment-refund')).toBeNull();

      const next = request(REFUNDS_URL);
      expect(next.request.params.get('cursor')).toBe('suite');
      next.flush({ items: [refund()], nextCursor: null });
      await settle();

      expect(byId('ride-payment-refund')).toBeNull();
      expect(root.querySelectorAll('[data-testid="ride-refund"]')).toHaveLength(1);
    });

    it('relit paiements et remboursements avec « Actualiser »', async () => {
      await render();
      await answerSections([WAVE], [refund()]);

      await click('ride-refund-refresh');
      await answerSections(
        [{ ...WAVE, revision: 3, refundedAmountXof: 500 }],
        [refund({ status: 'SUCCEEDED', completedAt: '2026-11-08T11:05:00Z' })],
      );

      expect(text(byId('ride-refund-status'))).toBe('Effectué');
      expect(byId('ride-refund-refresh')).toBeNull();
      expect(byId('ride-payment-refund')).toBeNull();
    });
  });

  describe('saisie et envoi', () => {
    beforeEach(async () => {
      await render();
      await answerSections();
    });

    it('exige le mode et le motif, et le détail pour un remboursement à la main', async () => {
      await click('ride-payment-refund');
      await click('refund-check');
      expect(byId('refund-question')).toBeNull();
      expect(text(byId('refund-form'))).toContain(fr.rides.detail.refunds.modeRequired);

      await choose('MANUAL');
      await type('refund-reason', '   ');
      await click('refund-check');
      expect(byId('refund-question')).toBeNull();
      expect(root.querySelector('#refund-reason')!.getAttribute('aria-invalid')).toBe('true');
      expect(root.querySelector('#refund-details')!.getAttribute('aria-invalid')).toBe('true');
    });

    it('confirme avant tout envoi, puis envoie le montant payé et le motif', async () => {
      await confirmWave();
      http.expectNone(CREATE_URL);
      expect(text(byId('refund-question'))).toContain('500');
      expect(byId('refund-amount')).toBeNull();

      await click('refund-send');
      const create = request(CREATE_URL);
      expect(create.request.body).toEqual({
        amountXof: 500,
        reason: 'Course facturée par erreur',
        mode: 'PROVIDER',
      });
      expect(create.request.headers.get('Idempotency-Key')).toBeTruthy();
      expect(busy).toEqual([true]);
      // Un second clic pendant l'envoi ne part pas.
      await click('refund-send');
      http.expectNone(CREATE_URL);
      expect(byId<HTMLButtonElement>('refund-back')!.disabled).toBe(true);

      create.flush(refund(), { status: 201, statusText: 'Created' });
      await settle();
      await answerSections([{ ...WAVE, revision: 3, pendingRefundAmountXof: 500 }], [refund()]);

      expect(busy).toEqual([true, false]);
      expect(text(byId('ride-refund-outcome'))).toContain('n’est pas encore effectué');
      expect(byId('ride-payment-refund')).toBeNull();
      expect(text(byId('ride-detail-status'))).toBe('Payée');
    });

    it('garde la clé au renvoi après une réponse perdue, et après un retour à la course', async () => {
      await confirmWave();
      await click('refund-send');
      const first = request(CREATE_URL);
      const key = first.request.headers.get('Idempotency-Key');
      first.error(new ProgressEvent('error'));
      await settle();
      expect(text(byId('refund-refusal'))).toContain('n’est pas arrivée');
      expectRefusalRecap();

      await click('refund-resend');
      const second = request(CREATE_URL);
      expect(second.request.headers.get('Idempotency-Key')).toBe(key);
      expect(second.request.body).toEqual(first.request.body);
      second.flush(problem(500, 'INTERNAL_ERROR'), { status: 500, statusText: 'x' });
      await settle();

      // Retour à la course : paiements et remboursements sont relus avant toute nouvelle demande.
      await click('refund-back');
      expect(byId('ride-payment-refund')).toBeNull();
      await answerSections();
      await confirmWave();
      await click('refund-send');
      expect(request(CREATE_URL).request.headers.get('Idempotency-Key')).toBe(key);
    });

    it('change de clé après un refus', async () => {
      await confirmWave();
      await click('refund-send');
      const first = request(CREATE_URL);
      first.flush(problem(409, 'REFUND_PENDING'), { status: 409, statusText: 'x' });
      await settle();
      expect(text(byId('refund-refusal'))).toContain(fr.rides.detail.refunds.refusal.pending);
      expect(byId('refund-resend')).toBeNull();

      await click('refund-reread');
      await answerSections();
      await confirmWave();
      await click('refund-send');
      expect(request(CREATE_URL).request.headers.get('Idempotency-Key')).not.toBe(
        first.request.headers.get('Idempotency-Key'),
      );
    });

    const refusals: [number, string, string][] = [
      [409, 'REFUND_ALREADY_REFUNDED', fr.rides.detail.refunds.refusal.alreadyRefunded],
      [409, 'REFUND_NOT_ALLOWED', fr.rides.detail.refunds.refusal.notAllowed],
      [422, 'REFUND_PARTIAL_NOT_ALLOWED', fr.rides.detail.refunds.refusal.partial],
      [422, 'IDEMPOTENCY_KEY_REUSED', fr.rides.detail.refunds.refusal.rejected],
      [404, 'RESOURCE_NOT_FOUND', fr.rides.detail.refunds.refusal.notFound],
      [429, 'RATE_LIMITED', fr.errors.rateLimited],
      [409, 'IDEMPOTENCY_REQUEST_IN_PROGRESS', fr.errors.requestInProgress],
    ];
    for (const [status, code, message] of refusals) {
      it(`dit en français le refus ${status} ${code}, sans le texte du serveur`, async () => {
        await confirmWave();
        await click('refund-send');
        request(CREATE_URL).flush(
          { ...problem(status, code), detail: 'DETAIL-SERVEUR' },
          { status, statusText: 'x' },
        );
        await settle();

        expect(text(byId('refund-refusal'))).toContain(message);
        expectRefusalRecap();
        expect(root.textContent).not.toContain('DETAIL-SERVEUR');
        expectNoBackHome(root);
      });
    }

    it('propose de noter à la main quand Wave ne rembourse pas, motif gardé', async () => {
      await confirmWave();
      await click('refund-send');
      request(CREATE_URL).flush(problem(422, 'REFUND_PROVIDER_NOT_SUPPORTED'), {
        status: 422,
        statusText: 'x',
      });
      await settle();

      expectRefusalRecap();
      await click('refund-by-hand');
      expect(root.querySelector<HTMLTextAreaElement>('#refund-reason')!.value).toContain(
        'Course facturée par erreur',
      );
      expect(root.querySelector('#refund-details')).not.toBeNull();
    });

    it('après un 403, propose « Retour à l’accueil »', async () => {
      await confirmWave();
      await click('refund-send');
      request(CREATE_URL).flush(problem(403, 'FORBIDDEN'), { status: 403, statusText: 'x' });
      await settle();

      expect(text(byId('refund-refusal'))).toContain(fr.rides.detail.refunds.refusal.forbidden);
      expectRefusalRecap();
      expectBackHome(root);
    });

    it('renvoie à la saisie sur le champ refusé par le serveur', async () => {
      await confirmWave();
      await click('refund-send');
      request(CREATE_URL).flush(
        problem(400, 'VALIDATION_ERROR', {
          errors: [{ field: 'reason', message: 'DETAIL-SERVEUR' }],
        }),
        { status: 400, statusText: 'x' },
      );
      await settle();

      expect(root.querySelector('#refund-reason')!.getAttribute('aria-invalid')).toBe('true');
      expect(root.textContent).toContain(fr.rides.detail.refunds.fieldRefused);
      expect(root.textContent).not.toContain('DETAIL-SERVEUR');
    });
  });

  it('ne propose que le remboursement à la main pour des espèces, caisse inchangée', async () => {
    await render();
    await answerSections([{ ...WAVE, method: 'CASH', channel: 'CASH_COLLECTION' }]);
    await click('ride-payment-refund');

    expect(root.querySelector('input[type="radio"]')).toBeNull();
    await type('refund-reason', 'Motif démo');
    await type('refund-details', 'Espèces remises au bureau');
    await click('refund-check');
    expect(text(byId('refund-effects'))).toContain(fr.rides.detail.refunds.effectCash);

    await click('refund-send');
    const create = request(CREATE_URL);
    expect(create.request.body).toEqual({
      amountXof: 500,
      reason: 'Motif démo',
      mode: 'MANUAL',
      manualDetails: 'Espèces remises au bureau',
    });
  });
});
