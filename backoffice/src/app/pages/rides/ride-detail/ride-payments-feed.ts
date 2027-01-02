import { signal } from '@angular/core';

import { Payment, paymentFailureReasonOf, PAYMENT_STATUSES } from '../../../api/payment.models';
import { PAYMENT_METHODS } from '../../../api/ride.models';
import { RealtimeEnvelope } from '../../../realtime/realtime.service';

/** Types de `/topic/rides/{rideId}/status` qui portent `data.payment` (`websocket.md`, 3.4). */
const PAYMENT_STATE_TYPES = new Set(['PAYMENT_STATUS_CHANGED', 'PAYMENT_RECEIVED']);

/**
 * Paiement porté par un message de `/topic/rides/{rideId}/status` pour la course `rideId`, ou
 * `null` : type sans `data.payment`, contenu incomplet ou invalide, ou paiement d'une autre course.
 *
 * Seuls les champs que lit le back-office sont recopiés (minimisation : ni `providerReference`, ni
 * `checkoutUrl` ne sont gardés ; `failureReason` est ramené aux valeurs du contrat ; `recordedBy`, `vehicle` et `declaredAt` ne le
 * sont que pour une déclaration par le QR fixe du marchand, `recordedBy` sans identifiant de
 * compte), et `discrepancyReason` n'est
 * jamais pris d'un message : le contrat ne l'y met pas (section 3.4, « Motif d'écart retiré des
 * messages »), et une valeur qui s'y trouverait quand même serait ignorée.
 */
export function paymentFromMessage(message: RealtimeEnvelope, rideId: string): Payment | null {
  if (!PAYMENT_STATE_TYPES.has(message.type)) {
    return null;
  }
  const candidate: unknown = message.data['payment'];
  if (candidate === null || typeof candidate !== 'object' || Array.isArray(candidate)) {
    return null;
  }
  const raw = candidate as Record<string, unknown>;
  const safeInteger = (value: unknown): value is number =>
    typeof value === 'number' && Number.isSafeInteger(value);
  const id = raw['id'];
  const createdAt = raw['createdAt'];
  const revision = raw['revision'];
  const amountXof = raw['amountXof'];
  const refundedAmountXof = raw['refundedAmountXof'];
  if (
    typeof id !== 'string' ||
    id === '' ||
    raw['rideId'] !== rideId ||
    !(PAYMENT_METHODS as readonly unknown[]).includes(raw['method']) ||
    !(PAYMENT_STATUSES as readonly unknown[]).includes(raw['status']) ||
    !safeInteger(revision) ||
    revision < 1 ||
    !safeInteger(amountXof) ||
    !safeInteger(refundedAmountXof) ||
    typeof createdAt !== 'string' ||
    Number.isNaN(Date.parse(createdAt))
  ) {
    return null;
  }
  const completedAt = raw['completedAt'];
  const amountDueXof = raw['amountDueXof'];
  const channel = raw['channel'];
  const pendingRefundAmountXof = raw['pendingRefundAmountXof'];
  return {
    id,
    rideId,
    method: raw['method'] as Payment['method'],
    status: raw['status'] as Payment['status'],
    revision,
    amountXof,
    refundedAmountXof,
    createdAt,
    completedAt:
      typeof completedAt === 'string' && !Number.isNaN(Date.parse(completedAt))
        ? completedAt
        : null,
    // Champ optionnel : une valeur invalide est omise, sans rejeter le paiement.
    ...(safeInteger(amountDueXof) || amountDueXof === null ? { amountDueXof } : {}),
    ...(safeInteger(pendingRefundAmountXof) ? { pendingRefundAmountXof } : {}),
    // Canal : toute chaîne est gardée (une valeur inconnue est tolérée à l'affichage).
    ...(typeof channel === 'string' ? { channel } : {}),
    ...(channel === 'MERCHANT_QR_DECLARATION' ? declarationFields(raw) : {}),
    ...(typeof raw['failureReason'] === 'string'
      ? { failureReason: paymentFailureReasonOf(raw['failureReason']) }
      : {}),
  };
}

/** Champs propres à une déclaration par le QR fixe du marchand ; ceux qui sont invalides sont omis. */
function declarationFields(
  raw: Record<string, unknown>,
): Pick<Payment, 'recordedBy' | 'vehicle' | 'declaredAt'> {
  const recordedBy = raw['recordedBy'];
  const vehicle = raw['vehicle'];
  const declaredAt = raw['declaredAt'];
  const object = (value: unknown): value is Record<string, unknown> =>
    value !== null && typeof value === 'object' && !Array.isArray(value);
  const text = (value: unknown): string | null =>
    typeof value === 'string' && value.trim() !== '' ? value : null;
  const result: Pick<Payment, 'recordedBy' | 'vehicle' | 'declaredAt'> = {};
  if (object(recordedBy) && typeof recordedBy['role'] === 'string') {
    // Jamais l'identifiant de compte du chauffeur.
    result.recordedBy = { role: recordedBy['role'], displayName: text(recordedBy['displayName']) };
  }
  if (object(vehicle) && typeof vehicle['id'] === 'string' && text(vehicle['plateNumber'])) {
    result.vehicle = {
      id: vehicle['id'],
      plateNumber: vehicle['plateNumber'] as string,
      fleetNumber: text(vehicle['fleetNumber']),
    };
  }
  if (typeof declaredAt === 'string' && !Number.isNaN(Date.parse(declaredAt))) {
    result.declaredAt = declaredAt;
  }
  return result;
}

/** Provenance d'un état de paiement : message du sujet de la course, ou réponse REST. */
export type PaymentSource = 'message' | 'rest';

/** Effet d'un état de paiement sur la liste. */
export interface PaymentChange {
  /** `none` : ignoré (plus ancien ou identique, ou flux fermé). */
  readonly kind: 'none' | 'added' | 'updated';
  /** Statut du paiement avant (`null` s'il était inconnu) et du paiement reçu. */
  readonly from: Payment['status'] | null;
  readonly to: Payment['status'];
}

/**
 * Paiements d'une course tels que le volet les connaît, quelle que soit la provenance de chacun
 * (message ou réponse REST) : l'état P de la règle 4 de `docs/api/websocket.md`, section 2.
 *
 * - un état reçu remplace l'état connu si le paiement est inconnu ou si sa `revision` est
 *   strictement supérieure ; sinon il est ignoré (le statut n'intervient pas) ;
 * - le motif d'écart (`discrepancyReason`) reçu par REST n'est jamais effacé par un message ; une
 *   réponse REST de même `revision` qui le porte complète l'état connu ;
 * - la liste est triée par date de création croissante, comme `listRidePayments`.
 *
 * Mémoire du volet seulement : `close` vide la liste et refuse tout état ensuite (refus 401 ou 403,
 * fermeture du volet).
 */
export class RidePaymentsFeed {
  private readonly shown = signal<readonly Payment[]>([]);
  private closed = false;

  /** Paiements connus, par date de création croissante. */
  readonly items = this.shown.asReadonly();

  apply(incoming: Payment, source: PaymentSource): PaymentChange {
    const ignored: PaymentChange = { kind: 'none', from: null, to: incoming.status };
    if (this.closed) {
      return ignored;
    }
    const current = this.shown();
    const known = current.find((item) => item.id === incoming.id);
    if (known === undefined) {
      const added = source === 'message' ? withoutReason(incoming) : incoming;
      this.shown.set(sorted([...current, added]));
      return { kind: 'added', from: null, to: incoming.status };
    }
    if (incoming.revision > known.revision) {
      const replaced =
        source === 'message' ? { ...withoutReason(incoming), ...reasonOf(known) } : incoming;
      this.shown.set(sorted(current.map((item) => (item === known ? replaced : item))));
      return { kind: 'updated', from: known.status, to: incoming.status };
    }
    if (
      source === 'rest' &&
      incoming.revision === known.revision &&
      hasReason(incoming) &&
      !hasReason(known)
    ) {
      // Même état : la réponse REST complète le motif d'écart que les messages ne portent pas.
      this.shown.set(
        current.map((item) => (item === known ? { ...known, ...reasonOf(incoming) } : item)),
      );
    }
    if (
      source === 'rest' &&
      incoming.revision === known.revision &&
      incoming.amountDueXof !== undefined &&
      known.amountDueXof === undefined
    ) {
      // Même état : la réponse REST complète le montant dû absent de l'état connu.
      const completed = incoming.amountDueXof;
      this.shown.set(
        this.shown().map((item) =>
          item.id === known.id ? { ...item, amountDueXof: completed } : item,
        ),
      );
    }
    return { ...ignored, from: known.status };
  }

  /** Plus rien n'est gardé ni accepté. */
  close(): void {
    this.closed = true;
    this.shown.set([]);
  }
}

function hasReason(payment: Payment): boolean {
  return typeof payment.discrepancyReason === 'string' && payment.discrepancyReason !== '';
}

function reasonOf(payment: Payment): Pick<Payment, 'discrepancyReason'> {
  return hasReason(payment) ? { discrepancyReason: payment.discrepancyReason } : {};
}

function withoutReason(payment: Payment): Payment {
  const copy = { ...payment };
  delete copy.discrepancyReason;
  return copy;
}

function sorted(items: Payment[]): Payment[] {
  return items.sort((a, b) => Date.parse(a.createdAt) - Date.parse(b.createdAt) || 0);
}

/**
 * Paiement lu par REST, réduit avant d'entrer dans le flux : `recordedBy` ne garde que le rôle et
 * le nom affiché, jamais l'identifiant de compte, quel que soit le canal. Les autres champs sont
 * conservés tels quels.
 */
export function reducedRestPayment(source: Payment): Payment {
  // Cause ramenée aux valeurs du contrat : un code brut n'entre jamais dans le flux.
  const payment: Payment = source.failureReason
    ? { ...source, failureReason: paymentFailureReasonOf(source.failureReason) }
    : source;
  const recordedBy: unknown = payment.recordedBy;
  if (recordedBy === null || recordedBy === undefined) {
    return payment;
  }
  const copy: Payment = { ...payment };
  const author = recordedBy as Record<string, unknown>;
  if (typeof author['role'] === 'string') {
    const name = author['displayName'];
    copy.recordedBy = {
      role: author['role'],
      displayName: typeof name === 'string' && name.trim() !== '' ? name : null,
    };
  } else {
    delete copy.recordedBy;
  }
  return copy;
}
