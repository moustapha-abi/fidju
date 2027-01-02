import { payment } from '../../../../testing/payment-fixtures';
import { Payment } from '../../../api/payment.models';
import { RealtimeEnvelope } from '../../../realtime/realtime.service';
import { paymentFromMessage, RidePaymentsFeed } from './ride-payments-feed';

const RIDE_ID = '0193f0c2-0000-7000-8000-0000000000d1';

const WAVE = payment({
  id: 'p-1',
  rideId: RIDE_ID,
  status: 'PENDING',
  revision: 1,
  createdAt: '2026-11-29T10:31:00Z',
});
const CASH = payment({
  id: 'p-2',
  rideId: RIDE_ID,
  method: 'CASH',
  status: 'SUCCEEDED',
  revision: 1,
  createdAt: '2026-11-29T10:35:00Z',
});

function message(data: Record<string, unknown>, type = 'PAYMENT_STATUS_CHANGED'): RealtimeEnvelope {
  return { type, messageId: 'm-1', sentAt: '2026-11-29T10:36:00Z', data };
}

describe('paymentFromMessage', () => {
  it('rend le paiement de PAYMENT_STATUS_CHANGED et de PAYMENT_RECEIVED, sans autre champ', () => {
    const extra = {
      ...WAVE,
      providerReference: 'référence',
      checkoutUrl: 'https://pay.example',
      failureReason: 'insufficient-funds',
      recordedBy: { userId: 'u-1', role: 'DRIVER' },
      discrepancyReason: 'motif',
    };
    for (const type of ['PAYMENT_STATUS_CHANGED', 'PAYMENT_RECEIVED']) {
      expect(paymentFromMessage(message({ payment: extra }, type), RIDE_ID)).toEqual({
        id: 'p-1',
        rideId: RIDE_ID,
        method: 'WAVE',
        status: 'PENDING',
        revision: 1,
        amountXof: 500,
        refundedAmountXof: 0,
        createdAt: '2026-11-29T10:31:00Z',
        completedAt: null,
        // Code brut du fournisseur jamais gardé : valeur de repli du contrat.
        failureReason: 'PROVIDER_ERROR',
      });
    }
  });

  it('garde le montant réservé par un remboursement, qui interdit une nouvelle demande', () => {
    const reserved = { ...WAVE, status: 'SUCCEEDED', pendingRefundAmountXof: 500 };
    expect(
      paymentFromMessage(message({ payment: reserved }), RIDE_ID)?.pendingRefundAmountXof,
    ).toBe(500);
  });

  it('garde canal, auteur sans identifiant, véhicule et heure d’une déclaration par le QR', () => {
    const declared = {
      ...WAVE,
      status: 'SUCCEEDED',
      channel: 'MERCHANT_QR_DECLARATION',
      recordedBy: { userId: 'u-1', role: 'DRIVER', displayName: 'Modou DÉMO' },
      vehicle: { id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02', extra: 'x' },
      declaredAt: '2026-11-29T10:20:00Z',
    };
    const result = paymentFromMessage(message({ payment: declared }, 'PAYMENT_RECEIVED'), RIDE_ID);
    expect(result?.channel).toBe('MERCHANT_QR_DECLARATION');
    expect(result?.recordedBy).toEqual({ role: 'DRIVER', displayName: 'Modou DÉMO' });
    expect(result?.vehicle).toEqual({ id: 'v-2', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' });
    expect(result?.declaredAt).toBe('2026-11-29T10:20:00Z');
  });

  it('omet les champs invalides d’une déclaration sans rejeter le paiement', () => {
    const declared = {
      ...WAVE,
      channel: 'MERCHANT_QR_DECLARATION',
      recordedBy: 'x',
      vehicle: { id: 3 },
      declaredAt: 'pas une date',
    };
    const result = paymentFromMessage(message({ payment: declared }, 'PAYMENT_RECEIVED'), RIDE_ID);
    expect(result).not.toBeNull();
    expect(result?.recordedBy).toBeUndefined();
    expect(result?.vehicle).toBeUndefined();
    expect(result?.declaredAt).toBeUndefined();
  });

  it('ne garde ni auteur ni véhicule hors déclaration, et garde un canal inconnu tel quel', () => {
    const online = {
      ...WAVE,
      channel: 'ONLINE_CHECKOUT',
      recordedBy: { role: 'DRIVER' },
      vehicle: { id: 'v', plateNumber: 'P' },
    };
    const result = paymentFromMessage(message({ payment: online }), RIDE_ID);
    expect(result?.channel).toBe('ONLINE_CHECKOUT');
    expect(result?.recordedBy).toBeUndefined();
    expect(result?.vehicle).toBeUndefined();
    expect(
      paymentFromMessage(message({ payment: { ...WAVE, channel: 'CANAL_FUTUR' } }), RIDE_ID)
        ?.channel,
    ).toBe('CANAL_FUTUR');
  });

  it('garde le montant dû d’un encaissement en espèces (entier sûr ou null)', () => {
    const received = (amountDueXof: unknown) =>
      paymentFromMessage(
        message({ payment: { ...CASH, amountDueXof } }, 'PAYMENT_RECEIVED'),
        RIDE_ID,
      );
    expect(received(600)?.amountDueXof).toBe(600);
    expect(received(null)?.amountDueXof).toBeNull();
  });

  it('omet un montant dû invalide sans rejeter le paiement', () => {
    for (const invalid of [600.5, 2 ** 53, '600', NaN, {}]) {
      const result = paymentFromMessage(
        message({ payment: { ...CASH, amountDueXof: invalid } }, 'PAYMENT_RECEIVED'),
        RIDE_ID,
      );
      expect(result).not.toBeNull();
      expect(result && 'amountDueXof' in result).toBe(false);
    }
  });

  it('ignore les autres types, un paiement d’une autre course et un contenu invalide', () => {
    expect(paymentFromMessage(message({ payment: WAVE }, 'PAYMENT_AWAITED'), RIDE_ID)).toBeNull();
    expect(paymentFromMessage(message({ payment: WAVE }, 'RIDE_UPDATED'), RIDE_ID)).toBeNull();
    expect(paymentFromMessage(message({ payment: WAVE }), 'autre')).toBeNull();
    expect(paymentFromMessage(message({}), RIDE_ID)).toBeNull();
    expect(paymentFromMessage(message({ payment: null }), RIDE_ID)).toBeNull();
    for (const broken of [
      { id: '' },
      { revision: 0 },
      { revision: '2' },
      { status: 'INCONNU' },
      { method: 'CHEQUE' },
      { amountXof: 12.5 },
      { refundedAmountXof: '0' },
      { createdAt: 'hier' },
    ]) {
      expect(paymentFromMessage(message({ payment: { ...WAVE, ...broken } }), RIDE_ID)).toBeNull();
    }
  });
});

describe('RidePaymentsFeed (règle 4)', () => {
  it('ajoute un paiement inconnu à sa place par date de création', () => {
    const feed = new RidePaymentsFeed();

    expect(feed.apply(CASH, 'message')).toEqual({ kind: 'added', from: null, to: 'SUCCEEDED' });
    expect(feed.apply(WAVE, 'message').kind).toBe('added');

    expect(feed.items().map((item) => item.id)).toEqual(['p-1', 'p-2']);
  });

  it('remplace sur une revision strictement supérieure, quel que soit le statut', () => {
    const feed = new RidePaymentsFeed();
    feed.apply({ ...WAVE, status: 'SUCCEEDED', revision: 3 }, 'message');

    const refunded = { ...WAVE, status: 'SUCCEEDED' as const, revision: 4, refundedAmountXof: 200 };
    expect(feed.apply(refunded, 'rest')).toEqual({
      kind: 'updated',
      from: 'SUCCEEDED',
      to: 'SUCCEEDED',
    });
    expect(feed.items()[0].refundedAmountXof).toBe(200);
  });

  it('ignore une revision inférieure ou égale, du message comme de la réponse REST', () => {
    const feed = new RidePaymentsFeed();
    feed.apply({ ...WAVE, status: 'FAILED', revision: 2 }, 'message');

    expect(feed.apply({ ...WAVE, status: 'SUCCEEDED', revision: 2 }, 'message').kind).toBe('none');
    expect(feed.apply({ ...WAVE, status: 'PENDING', revision: 1 }, 'rest').kind).toBe('none');
    expect(feed.apply({ ...WAVE, status: 'SUCCEEDED', revision: 2 }, 'rest').kind).toBe('none');

    expect(feed.items()[0].status).toBe('FAILED');
  });

  it('une réponse REST plus récente que le message l’emporte, et inversement', () => {
    const feed = new RidePaymentsFeed();
    feed.apply({ ...WAVE, status: 'FAILED', revision: 2 }, 'message');
    feed.apply({ ...WAVE, status: 'SUCCEEDED', revision: 3 }, 'rest');
    expect(feed.items()[0].status).toBe('SUCCEEDED');

    feed.apply({ ...WAVE, status: 'FAILED', revision: 2 }, 'message');
    expect(feed.items()[0].status).toBe('SUCCEEDED');
  });

  it('ne retient jamais le motif d’écart d’un message', () => {
    const feed = new RidePaymentsFeed();
    feed.apply({ ...CASH, discrepancyReason: 'depuis un message' }, 'message');
    feed.apply({ ...WAVE, revision: 1 }, 'message');
    feed.apply({ ...WAVE, revision: 2, discrepancyReason: 'depuis un message' }, 'message');

    expect(feed.items().map((item) => item.discrepancyReason)).toEqual([undefined, undefined]);
  });

  it('le motif reçu par REST n’est pas effacé par un message de revision supérieure', () => {
    const feed = new RidePaymentsFeed();
    feed.apply({ ...CASH, discrepancyReason: 'monnaie' }, 'rest');

    feed.apply({ ...CASH, revision: 2, refundedAmountXof: 100 }, 'message');

    const [kept] = feed.items();
    expect(kept.revision).toBe(2);
    expect(kept.discrepancyReason).toBe('monnaie');
  });

  it('une réponse REST de même revision qui porte le motif complète l’état reçu par message', () => {
    const feed = new RidePaymentsFeed();
    feed.apply(CASH, 'message');
    expect(feed.items()[0].discrepancyReason).toBeUndefined();

    expect(feed.apply({ ...CASH, discrepancyReason: 'monnaie' }, 'rest').kind).toBe('none');

    expect(feed.items()[0].discrepancyReason).toBe('monnaie');
  });

  it('une réponse REST de même revision complète le montant dû absent de l’état reçu par message', () => {
    const feed = new RidePaymentsFeed();
    feed.apply(CASH, 'message');
    expect(feed.items()[0].amountDueXof).toBeUndefined();

    expect(feed.apply({ ...CASH, amountDueXof: 600 }, 'rest').kind).toBe('none');
    expect(feed.items()[0].amountDueXof).toBe(600);
  });

  it('close vide la liste et refuse tout état ensuite', () => {
    const feed = new RidePaymentsFeed();
    feed.apply(WAVE, 'message');

    feed.close();

    expect(feed.items()).toEqual([]);
    expect(feed.apply(CASH, 'message').kind).toBe('none');
    expect(feed.apply(CASH, 'rest').kind).toBe('none');
    expect(feed.items()).toEqual([]);
  });

  it('ne touche pas aux objets reçus', () => {
    const feed = new RidePaymentsFeed();
    const received: Payment = { ...CASH, discrepancyReason: 'monnaie' };

    feed.apply(received, 'message');

    expect(received.discrepancyReason).toBe('monnaie');
  });
});
