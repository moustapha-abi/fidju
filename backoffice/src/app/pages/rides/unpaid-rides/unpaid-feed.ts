import { UnpaidRide } from '../../../api/payment.models';
import { Ride } from '../../../api/ride.models';
import { RealtimeEnvelope } from '../../../realtime/realtime.service';
import { newerRide, rideFromFleetMessage } from '../ride-feed';

/**
 * Statut des courses de la liste « Courses non payées » (`listUnpaidRides`) : terminées, sans
 * paiement réussi. Une course qui passe `PAYEE` en sort (`docs/api/websocket.md`, section 3.2).
 */
export const UNPAID_STATUS = 'TERMINEE';

export function isUnpaidStatus(ride: Pick<Ride, 'status'>): boolean {
  return ride.status === UNPAID_STATUS;
}

/**
 * `PAYMENT_TIMEOUT` de `/topic/fleet/rides` (`websocket.md`, section 3.4) : délai d'attente du
 * paiement dépassé. Le message ne modifie pas la course : `revision` est sa révision courante, si
 * bien que `data.ride` (statut `TERMINEE`) est le plus souvent déjà connu.
 */
export interface PaymentTimeout {
  readonly rideId: string;
  readonly revision: number;
  /** Course du message si elle est complète et cohérente avec `rideId` et `revision`, sinon `null`. */
  readonly ride: Ride | null;
}

/** Retard annoncé par `message`, ou `null` : autre type, ou identifiant ou révision invalides. */
export function paymentTimeoutFromMessage(message: RealtimeEnvelope): PaymentTimeout | null {
  if (message.type !== 'PAYMENT_TIMEOUT') {
    return null;
  }
  const { rideId, revision } = message.data;
  if (typeof rideId !== 'string' || rideId === '' || !Number.isSafeInteger(revision)) {
    return null;
  }
  // Même validation d'état que `RIDE_STATUS_CHANGED` : le contenu de `data.ride` suit les mêmes règles.
  const ride = rideFromFleetMessage({ ...message, type: 'RIDE_UPDATED' });
  return {
    rideId,
    revision: revision as number,
    ride: ride !== null && ride.id === rideId && ride.revision === revision ? ride : null,
  };
}

/** Ce que la page garde d'un `PAYMENT_TIMEOUT` : la course et sa révision, rien d'autre. */
export type PaymentTimeoutKey = Pick<PaymentTimeout, 'rideId' | 'revision'>;

/** Contexte de la liste affichée au moment du message. */
export interface UnpaidContext {
  /** Curseur de la page suivante : `null` si toutes les courses non payées sont affichées. */
  readonly nextCursor: string | null;
  /**
   * Un volet de détail est ouvert : aucune ligne n'est retirée derrière lui. La ligne affichée
   * prend quand même le nouvel état, et la liste est relue à la fermeture du volet.
   */
  readonly holdRows: boolean;
  /** Un filtre (délai, mode choisi) est appliqué : un retard change alors la liste affichée. */
  readonly filtered: boolean;
}

export interface UnpaidOutcome {
  readonly items: readonly UnpaidRide[];
  /** `none` : message ignoré (plus ancien, sans rapport avec la liste, ou au-delà des pages lues). */
  readonly change: 'none' | 'updated' | 'removed';
  /**
   * La première page doit être relue : entrée d'une course (son dernier paiement n'est pas dans le
   * message), ligne dont le paiement a pu changer, ou ligne retenue par un volet.
   */
  readonly resync: boolean;
}

const IGNORED = (items: readonly UnpaidRide[]): UnpaidOutcome => ({
  items,
  change: 'none',
  resync: false,
});

/**
 * Applique l'état d'une course reçu par `/topic/fleet/rides` à la liste « Courses non payées »
 * (de la plus ancienne fin de course à la plus récente, comme `listUnpaidRides`) :
 *
 * - **course affichée** : message ignoré si sa `revision` n'est pas strictement supérieure ; si elle
 *   n'est plus `TERMINEE` (`PAYEE`), la ligne sort (volet ouvert : gardée avec son nouvel état,
 *   relecture à la fermeture) ; si elle l'est encore, la course de la ligne est remplacée (le
 *   dernier paiement et le retard, que le message ne porte pas, sont gardés) et la première page
 *   est relue, car une révision de plus peut être une tentative de paiement ;
 * - **course absente** : ignorée si elle n'est pas `TERMINEE` ; sinon la première page est relue
 *   (le message ne porte pas le dernier paiement), sauf si d'autres pages restent à lire et que
 *   la fin de course est postérieure à la dernière ligne affichée : sa place est dans une page
 *   suivante, « Afficher plus » la lira.
 */
export function applyPushedToUnpaid(
  items: readonly UnpaidRide[],
  incoming: Ride,
  context: UnpaidContext,
): UnpaidOutcome {
  const index = items.findIndex((item) => item.ride.id === incoming.id);
  if (index >= 0) {
    if (newerRide(items[index].ride, incoming) !== incoming) {
      return IGNORED(items);
    }
    if (!isUnpaidStatus(incoming) && !context.holdRows) {
      return { items: items.filter((_, at) => at !== index), change: 'removed', resync: false };
    }
    return {
      items: items.map((item, at) => (at === index ? { ...item, ride: incoming } : item)),
      change: 'updated',
      resync: true,
    };
  }
  if (!isUnpaidStatus(incoming)) {
    return IGNORED(items);
  }
  if (context.nextCursor !== null && items.length > 0) {
    const last = items[items.length - 1].ride.completedAt;
    const completed = incoming.completedAt;
    if (last && completed && Date.parse(completed) > Date.parse(last)) {
      return IGNORED(items);
    }
  }
  return { items, change: 'none', resync: true };
}

/**
 * Marque en retard la course affichée dont le délai d'attente est dépassé (`PAYMENT_TIMEOUT`).
 * Message ignoré si sa `revision` est plus ancienne que celle de la ligne (un état plus récent a
 * déjà été reçu, le retard se lit alors sur la relecture). Un filtre appliqué demande la
 * relecture, ligne affichée ou non : le retard peut faire entrer une course dans le filtre
 * « Délai dépassé » (ou l'en faire sortir), et seule la relecture le dit (`websocket.md`, 3.2 et
 * 3.4). Sans filtre, une ligne absente est ignorée.
 */
export function applyPaymentTimeout(
  items: readonly UnpaidRide[],
  timeout: PaymentTimeoutKey,
  context: Pick<UnpaidContext, 'filtered'>,
): UnpaidOutcome {
  const index = items.findIndex((item) => item.ride.id === timeout.rideId);
  if (index < 0) {
    return { items, change: 'none', resync: context.filtered };
  }
  if (items[index].ride.revision > timeout.revision) {
    return IGNORED(items);
  }
  const shown = items[index];
  if (shown.overdue) {
    return IGNORED(items);
  }
  return {
    items: items.map((item, at) => (at === index ? { ...item, overdue: true } : item)),
    change: 'updated',
    resync: context.filtered,
  };
}
