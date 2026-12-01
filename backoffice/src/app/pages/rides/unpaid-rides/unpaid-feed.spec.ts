import { payment, unpaidRide } from '../../../../testing/payment-fixtures';
import { ride } from '../../../../testing/ride-fixtures';
import { UnpaidRide } from '../../../api/payment.models';
import { Ride } from '../../../api/ride.models';
import { RealtimeEnvelope } from '../../../realtime/realtime.service';
import {
  applyPaymentTimeout,
  applyPushedToUnpaid,
  paymentTimeoutFromMessage,
  UnpaidContext,
} from './unpaid-feed';

function unpaid(id: string, completedAt: string, overrides: Partial<Ride> = {}): UnpaidRide {
  return unpaidRide({
    ride: ride({ id, status: 'TERMINEE', completedAt, revision: 4, ...overrides }),
    lastPayment: payment({ rideId: id }),
  });
}

const A = unpaid('r-1', '2026-11-30T08:00:00Z');
const B = unpaid('r-2', '2026-11-30T09:00:00Z');
const CONTEXT: UnpaidContext = { nextCursor: null, holdRows: false, filtered: false };

function newer(item: UnpaidRide, changes: Partial<Ride> = {}): Ride {
  return { ...item.ride, ...changes, revision: item.ride.revision + 1 };
}

function timeoutMessage(data: Record<string, unknown>, type = 'PAYMENT_TIMEOUT'): RealtimeEnvelope {
  return { type, messageId: 'm-1', sentAt: '2026-11-30T10:00:00Z', data };
}

describe('Courses non payées : flux poussé', () => {
  describe('applyPushedToUnpaid', () => {
    it('retire la ligne d’une course qui passe PAYEE', () => {
      const outcome = applyPushedToUnpaid([A, B], newer(B, { status: 'PAYEE' }), CONTEXT);
      expect(outcome.items.map((item) => item.ride.id)).toEqual(['r-1']);
      expect(outcome.change).toBe('removed');
      expect(outcome.resync).toBe(false);
    });

    it('garde la ligne payée derrière un volet ouvert et demande la relecture', () => {
      const outcome = applyPushedToUnpaid([A, B], newer(B, { status: 'PAYEE' }), {
        ...CONTEXT,
        holdRows: true,
      });
      expect(outcome.items).toHaveLength(2);
      expect(outcome.items[1].ride.status).toBe('PAYEE');
      expect(outcome.change).toBe('updated');
      expect(outcome.resync).toBe(true);
    });

    it('ignore un état de `revision` inférieure ou égale', () => {
      for (const revision of [3, 4]) {
        const outcome = applyPushedToUnpaid([A], { ...A.ride, status: 'PAYEE', revision }, CONTEXT);
        expect(outcome.change).toBe('none');
        expect(outcome.items).toEqual([A]);
      }
    });

    it('relit la première page pour une course TERMINEE absente', () => {
      const incoming = ride({ id: 'r-3', status: 'TERMINEE', revision: 1 });
      const outcome = applyPushedToUnpaid([A], incoming, CONTEXT);
      expect(outcome).toEqual({ items: [A], change: 'none', resync: true });
    });

    it('ignore une course absente qui n’est pas TERMINEE', () => {
      const incoming = ride({ id: 'r-3', status: 'PAYEE', revision: 1 });
      expect(applyPushedToUnpaid([A], incoming, CONTEXT).resync).toBe(false);
    });

    it('laisse à « Afficher plus » une course terminée après la dernière ligne lue', () => {
      const incoming = ride({
        id: 'r-3',
        status: 'TERMINEE',
        revision: 1,
        completedAt: '2026-11-30T10:00:00Z',
      });
      const outcome = applyPushedToUnpaid([A, B], incoming, { ...CONTEXT, nextCursor: 'p2' });
      expect(outcome.resync).toBe(false);
      const earlier = { ...incoming, completedAt: '2026-11-30T08:30:00Z' };
      expect(applyPushedToUnpaid([A, B], earlier, { ...CONTEXT, nextCursor: 'p2' }).resync).toBe(
        true,
      );
    });

    it('garde le dernier paiement et le retard d’une ligne mise à jour', () => {
      const late = { ...A, overdue: true };
      const outcome = applyPushedToUnpaid([late], newer(late, { amountDueXof: 1700 }), CONTEXT);
      expect(outcome.items[0].overdue).toBe(true);
      expect(outcome.items[0].lastPayment).toBe(late.lastPayment);
      expect(outcome.items[0].ride.amountDueXof).toBe(1700);
    });
  });

  describe('paymentTimeoutFromMessage', () => {
    it('lit rideId, revision et la course du message', () => {
      const message = timeoutMessage({ rideId: 'r-1', revision: 4, ride: A.ride });
      expect(paymentTimeoutFromMessage(message)).toEqual({
        rideId: 'r-1',
        revision: 4,
        ride: A.ride,
      });
    });

    it('rend `ride: null` si la course du message est incohérente', () => {
      const message = timeoutMessage({ rideId: 'r-1', revision: 5, ride: A.ride });
      expect(paymentTimeoutFromMessage(message)?.ride).toBeNull();
    });

    it('ignore un autre type, un identifiant ou une révision invalides', () => {
      expect(paymentTimeoutFromMessage(timeoutMessage({ rideId: 'r-1', revision: 4 }, 'X'))).toBe(
        null,
      );
      expect(paymentTimeoutFromMessage(timeoutMessage({ rideId: '', revision: 4 }))).toBeNull();
      expect(
        paymentTimeoutFromMessage(timeoutMessage({ rideId: 'r-1', revision: 'x' })),
      ).toBeNull();
    });
  });

  describe('applyPaymentTimeout', () => {
    const timeout = { rideId: 'r-1', revision: 4, ride: null };

    it('marque la ligne en retard', () => {
      const outcome = applyPaymentTimeout([A, B], timeout, CONTEXT);
      expect(outcome.items.map((item) => item.overdue)).toEqual([true, false]);
      expect(outcome.change).toBe('updated');
      expect(outcome.resync).toBe(false);
    });

    it('ignore une course absente, déjà en retard, ou plus récente que le message', () => {
      expect(applyPaymentTimeout([B], timeout, CONTEXT).change).toBe('none');
      expect(applyPaymentTimeout([{ ...A, overdue: true }], timeout, CONTEXT).change).toBe('none');
      const newerRow = { ...A, ride: { ...A.ride, revision: 5 } };
      expect(applyPaymentTimeout([newerRow], timeout, CONTEXT).change).toBe('none');
    });

    it('demande la relecture quand un filtre est appliqué', () => {
      expect(applyPaymentTimeout([A], timeout, { filtered: true }).resync).toBe(true);
    });

    it('filtre appliqué : demande la relecture pour une course absente de la liste', () => {
      // Filtre « Délai dépassé » : la course terminée, connue mais pas encore en retard, n'est pas
      // dans la réponse ; son retard peut l'y faire entrer.
      const outcome = applyPaymentTimeout([B], timeout, { filtered: true });
      expect(outcome.change).toBe('none');
      expect(outcome.items).toEqual([B]);
      expect(outcome.resync).toBe(true);
    });

    it('sans filtre : une course absente ne demande pas de relecture', () => {
      expect(applyPaymentTimeout([B], timeout, CONTEXT).resync).toBe(false);
    });
  });
});
