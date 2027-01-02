import { Actor } from '../../api/fleet.models';
import { ACTOR_ROLES, isExactAmount } from '../../api/pricing.models';
import {
  PAYMENT_CHANNELS,
  PAYMENT_STATUSES,
  Payment,
  PaymentChannel,
  paymentFailureReasonOf,
} from '../../api/payment.models';
import {
  Refund,
  REFUND_FAILURE_REASONS,
  REFUND_MODES,
  REFUND_STATUSES,
  REFUND_UNCONFIRMED_REASONS,
} from '../../api/refund.models';
import { PAYMENT_METHODS, Place, Ride, RIDE_ORIGINS, RIDE_STATUSES } from '../../api/ride.models';
import { BackofficeRole } from '../../auth/roles';

/**
 * Relecture du détail d'une course quand le direct est indisponible, en secondes : le rythme de
 * « Courses » (`RIDES_REFRESH_SECONDS`, décision du product owner titulaire du 2 novembre 2026),
 * dont le détail est un volet. Une constante propre au détail : `rides.ts` importe le détail.
 */
export const RIDE_DETAIL_REFRESH_SECONDS = 30;

/**
 * Rôles du back-office qui lisent l'historique d'une course (`x-roles` de `listRideEvents` réduits
 * au back-office ; accès identique à `getRide`, ADMIN refusé).
 */
export const RIDE_HISTORY_ROLES: readonly BackofficeRole[] = [
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
];

/**
 * Rôles du back-office qui lisent les paiements d'une course (`x-roles` de `listRidePayments`
 * réduits au back-office). Le détail d'une course n'est ouvert qu'à OPERATOR, FLEET_MANAGER et
 * SUPPORT ; ADMIN figure au contrat de la route et reste ici pour l'aligner sur lui.
 */
export const RIDE_PAYMENT_ROLES: readonly BackofficeRole[] = [
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
  'ADMIN',
];

/**
 * Rôles auxquels le contrat sert le motif d'écart (`Payment.discrepancyReason`) : gestionnaire de
 * flotte et administrateur. L'opérateur et le support ne le voient jamais, même si une réponse le
 * portait par erreur.
 */
export const RIDE_PAYMENT_REASON_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

/** Rôles de `createRefund` et de `listRefunds` (`x-roles`). */
export const RIDE_REFUND_ROLES: readonly BackofficeRole[] = ['SUPPORT', 'ADMIN'];

/** Rôle de `recordRefundOutcome` (`x-roles`) : le support seul (choix 146 A). */
export const REFUND_OUTCOME_ROLES: readonly BackofficeRole[] = ['SUPPORT'];

/**
 * Remboursement Wave « à vérifier » dont les renvois par le cœur sont épuisés : son issue peut
 * être notée. Le cœur reste seul juge (`409 REFUND_OUTCOME_NOT_ALLOWED`).
 */
export function isAwaitingSupport(refund: Refund): boolean {
  return (
    refund.status === 'UNCONFIRMED' &&
    refund.mode === 'PROVIDER' &&
    Boolean(refund.supportCheckRequiredAt)
  );
}

/** Ce qui interdit une nouvelle demande de remboursement sur un paiement réussi. */
export type RefundBlock = 'unconfirmed' | 'pending' | 'unknownStatus' | 'refunded' | 'reserved';

/**
 * Remboursement total seulement : un remboursement réussi, en attente, à vérifier ou d'un statut
 * inconnu du client interdit toute nouvelle demande, qu'il soit lu dans l'historique ou dans les
 * montants du paiement. `null` : rien ne s'y oppose.
 */
export function ridePaymentRefundBlock(
  payment: Payment,
  refunds: readonly Refund[],
): RefundBlock | null {
  const statuses: readonly string[] = refunds
    .filter((refund) => refund.paymentId === payment.id)
    .map((refund) => refund.status);
  if (statuses.includes('UNCONFIRMED')) {
    return 'unconfirmed';
  }
  if (statuses.includes('PENDING')) {
    return 'pending';
  }
  if (statuses.some((status) => !(REFUND_STATUSES as readonly string[]).includes(status))) {
    return 'unknownStatus';
  }
  if (statuses.includes('SUCCEEDED') || payment.refundedAmountXof > 0) {
    return 'refunded';
  }
  return (payment.pendingRefundAmountXof ?? 0) > 0 ? 'reserved' : null;
}

/** Paiement réussi d'un montant exact : le seul qui se rembourse (`409 REFUND_NOT_ALLOWED`). */
export function isRefundablePayment(payment: Payment): boolean {
  return payment.status === 'SUCCEEDED' && (exactXof(payment.amountXof) ?? 0) > 0;
}

/**
 * `mode: PROVIDER` n'est proposé que pour un paiement Wave en ligne : espèces et QR du marchand se
 * tracent à la main (`createRefund`).
 */
export function canRefundThroughProvider(payment: Payment): boolean {
  return payment.method === 'WAVE' && ridePaymentChannel(payment) === 'ONLINE_CHECKOUT';
}

/** Moyen du paiement remboursé, avec la déclaration par le QR du marchand à part. */
export function rideRefundPaymentKey(payment: Pick<Payment, 'channel' | 'method'>): string {
  return ridePaymentChannel(payment) === 'MERCHANT_QR_DECLARATION'
    ? 'rides.detail.refunds.waveQr'
    : ridePaymentMethodKey(payment.method);
}

export function rideRefundStatusKey(status: string): string {
  return (REFUND_STATUSES as readonly string[]).includes(status)
    ? `rides.detail.refunds.status.${status}`
    : 'rides.detail.refunds.status.unknown';
}

export function rideRefundStatusClass(status: string): string {
  return (REFUND_STATUSES as readonly string[]).includes(status)
    ? `refund-${status}`
    : 'refund-unknown';
}

export function rideRefundModeKey(mode: string): string {
  return (REFUND_MODES as readonly string[]).includes(mode)
    ? `rides.detail.refunds.mode.${mode}`
    : 'rides.detail.refunds.mode.unknown';
}

/** Libellé de la cause « à vérifier » ; absente ou inconnue du client : « Cause non précisée ». */
export function rideRefundUnconfirmedKey(reason: string | null | undefined): string {
  return reason && (REFUND_UNCONFIRMED_REASONS as readonly string[]).includes(reason)
    ? `rides.detail.refunds.unconfirmedReason.${reason}`
    : 'rides.detail.refunds.unconfirmedReason.unknown';
}

/** Clé de traduction du statut d'un paiement ; un statut inconnu du client a un libellé fixe. */
export function ridePaymentStatusKey(status: string): string {
  return (PAYMENT_STATUSES as readonly string[]).includes(status)
    ? `rides.detail.payments.status.${status}`
    : 'rides.detail.payments.status.unknown';
}

/** Classe de la pastille du statut d'un paiement ; `pay-unknown` pour toute valeur hors contrat. */
export function ridePaymentStatusClass(status: string): string {
  return (PAYMENT_STATUSES as readonly string[]).includes(status) ? `pay-${status}` : 'pay-unknown';
}

// Déplacée dans `shared/phone.ts` (affichage partagé) ; réexportée pour les imports existants.
export { formatPhoneNumber } from '../../shared/phone';

/** Clé de traduction du statut ; un statut inconnu du client a un libellé fixe. */
export function rideStatusKey(status: string): string {
  return (RIDE_STATUSES as readonly string[]).includes(status)
    ? `rides.status.${status}`
    : 'rides.status.unknown';
}

/** Clé de traduction de l'origine ; une origine inconnue du client a un libellé fixe. */
export function rideOriginKey(origin: string): string {
  return (RIDE_ORIGINS as readonly string[]).includes(origin)
    ? `rides.origin.${origin}`
    : 'rides.origin.unknown';
}

/**
 * Montant en francs CFA entiers reçu du serveur : valeur exacte seulement (`int64` décodé sans
 * arrondi), jamais négative. Sinon `null`, et l'écran affiche « Montant non affichable ».
 */
export function exactXof(value: unknown): number | null {
  return isExactAmount(value) && value >= 0 ? value : null;
}

/** Prénom et nom du chauffeur (le nom n'est servi qu'au back-office) ; jamais sa note. */
export function rideDriverName(item: Ride): string {
  const driver = item.driver;
  if (!driver) {
    return '';
  }
  return [driver.firstName, driver.lastName].filter((part) => !!part).join(' ');
}

/**
 * Course anonymisée (ADR 0063) : `anonymizedAt` est renseigné. Seul ce champ la distingue d'une
 * course hélée dont la destination n'a jamais été saisie ; départ, destination, client et motif
 * d'annulation n'ont alors jamais à être lus. La course reste pseudonymisée.
 */
export function isRideAnonymized(item: Pick<Ride, 'anonymizedAt'> | null | undefined): boolean {
  return !!item?.anonymizedAt;
}

/** Libellé d'un lieu ; jamais ses coordonnées. */
export function ridePlaceLabel(place: Place | null | undefined): string {
  return place?.label?.trim() ?? '';
}

/** Clé de traduction du mode de paiement ; un mode inconnu du client a un libellé fixe. */
export function ridePaymentMethodKey(method: string): string {
  return (PAYMENT_METHODS as readonly string[]).includes(method)
    ? `rides.paymentMethod.${method}`
    : 'rides.paymentMethod.unknown';
}

/**
 * Clé de traduction du rôle de l'auteur d'une annulation (`Actor.role`) ; jamais son identifiant.
 * Un rôle inconnu du client a un libellé fixe.
 */
export function rideCancelledByKey(role: string | null | undefined): string {
  return role && (ACTOR_ROLES as readonly string[]).includes(role)
    ? `rides.detail.cancelledByRole.${role}`
    : 'rides.detail.cancelledByRole.unknown';
}

/** Clé de traduction du rôle de l'auteur d'un événement de l'historique (« Système » pour SYSTEM). */
export function rideHistoryRoleKey(role: string | null | undefined): string {
  return role && (ACTOR_ROLES as readonly string[]).includes(role)
    ? `rides.detail.history.actorRole.${role}`
    : 'rides.detail.history.actorRole.unknown';
}

/**
 * Nom de l'auteur d'un événement de l'historique, d'après `Actor.displayName` seulement, ou `null`
 * pour n'afficher que le rôle. Jamais pour le système, ni pour un passager : le volet ne montre pas
 * le client (constat 1 de la revue de conformité du détail). Jamais `userId`.
 */
export function rideHistoryAuthorName(actor: Actor | null | undefined): string | null {
  if (!actor || actor.role === 'SYSTEM' || actor.role === 'PASSENGER') {
    return null;
  }
  const name = typeof actor.displayName === 'string' ? actor.displayName.trim() : '';
  return name || null;
}

/** Canal d'affichage d'un paiement : les trois du contrat, ou `unknown` pour une valeur inconnue. */
export type RidePaymentChannelView = PaymentChannel | 'unknown';

/**
 * Canal d'un paiement (règle 2 de `docs/api/README.md`). `channel` absent ou nul : `CASH_COLLECTION`
 * si `method` vaut `CASH`, sinon `ONLINE_CHECKOUT`. Une valeur inconnue du client donne `unknown`,
 * affiché comme un paiement ordinaire de son mode, sans erreur.
 */
export function ridePaymentChannel(
  payment: Pick<Payment, 'channel' | 'method'>,
): RidePaymentChannelView {
  const channel = payment.channel;
  if (channel === undefined || channel === null) {
    return payment.method === 'CASH' ? 'CASH_COLLECTION' : 'ONLINE_CHECKOUT';
  }
  return (PAYMENT_CHANNELS as readonly string[]).includes(channel)
    ? (channel as PaymentChannel)
    : 'unknown';
}

/** Libellé du tricycle d'une déclaration : numéro de flotte et plaque, ou la plaque seule. */
export function ridePaymentVehicleLabel(vehicle: Payment['vehicle']): string {
  if (!vehicle) {
    return '';
  }
  const fleet = vehicle.fleetNumber?.trim() ?? '';
  const plate = vehicle.plateNumber?.trim() ?? '';
  return fleet !== '' && plate !== '' ? `${fleet}\u00a0· ${plate}` : fleet || plate;
}

/** Libellé de la cause d'un paiement `FAILED` ; cause absente ou inconnue : « non précisée ». */
export function ridePaymentFailureKey(reason: unknown): string {
  return `rides.detail.payments.failureReason.${paymentFailureReasonOf(reason)}`;
}

/** Libellé de la cause d'un remboursement `FAILED` ; cause absente ou inconnue : « non précisée ». */
export function rideRefundFailureKey(reason: unknown): string {
  return (REFUND_FAILURE_REASONS as readonly unknown[]).includes(reason)
    ? `rides.detail.refunds.failureReasons.${reason as string}`
    : 'rides.detail.refunds.failureUnknown';
}
