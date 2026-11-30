import { Ride } from '../../api/ride.models';
import { newerRide, RideFeedOutcome } from '../rides/ride-feed';

/**
 * Statut des courses de la file « Demandes sans chauffeur » (`listUnassignedRides`) : elles
 * attendent l'opérateur. Une course qui prend un autre statut (attribuée, annulée…) en sort.
 */
export const AWAITING_OPERATOR_STATUS = 'DISPATCH_OPERATEUR';

/** Filtre de statut de la file, au format des filtres de `KnownRides` (`ride-feed.ts`). */
export const AWAITING_OPERATOR_FILTERS = { status: [AWAITING_OPERATOR_STATUS] } as const;

export function isAwaitingOperator(ride: Pick<Ride, 'status'>): boolean {
  return ride.status === AWAITING_OPERATOR_STATUS;
}

/** Clé de tri de la file : heure de création, puis identifiant (ordre du serveur, croissant). */
export interface QueueKey {
  readonly createdAt: string;
  readonly id: string;
}

export function compareQueue(a: QueueKey, b: QueueKey): number {
  const gap = Date.parse(a.createdAt) - Date.parse(b.createdAt);
  if (gap !== 0) {
    return gap;
  }
  return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
}

/** Contexte de la file affichée au moment du message. */
export interface QueueContext {
  /** Curseur de la page suivante : `null` si toute la file est affichée. */
  readonly nextCursor: string | null;
  /**
   * Clé de la dernière demande reçue par REST (dernière ligne de la dernière page lue), même si
   * elle a quitté la liste depuis. `null` si aucune page n'a été lue. Une demande poussée plus
   * récente que cette borne, alors que d'autres pages restent à lire, a sa place dans une page
   * suivante : « Afficher plus » la lira.
   */
  readonly pageBound: QueueKey | null;
  /**
   * Un volet est ouvert : aucune ligne n'est ajoutée ni retirée derrière lui. La ligne affichée
   * prend quand même le nouvel état, et la liste est relue à la fermeture du volet.
   */
  readonly holdRows: boolean;
}

/**
 * Applique l'état d'une course reçu par `/topic/fleet/rides` à la file affichée (de la plus
 * ancienne à la plus récente, comme `listUnassignedRides`) :
 *
 * - **demande affichée** : remplacée si sa `revision` est plus récente, sinon message ignoré ;
 *   si elle n'est plus `DISPATCH_OPERATEUR`, elle sort de la liste (volet ouvert : gardée avec son
 *   nouvel état, relecture à la fermeture du volet) ;
 * - **demande absente** : ignorée si elle n'est pas `DISPATCH_OPERATEUR` ; sinon ajoutée à sa
 *   place par heure de création, si cette place est dans les pages déjà lues ; volet ouvert :
 *   relecture à la fermeture du volet.
 *
 * L'objet `Ride` du message est celui de `listUnassignedRides` (schéma `Ride`, websocket.md 3.2) :
 * la ligne se construit sans relecture.
 */
export function applyPushedToQueue(
  items: readonly Ride[],
  incoming: Ride,
  context: QueueContext,
): RideFeedOutcome {
  const awaiting = isAwaitingOperator(incoming);
  const index = items.findIndex((item) => item.id === incoming.id);
  if (index >= 0) {
    if (newerRide(items[index], incoming) !== incoming) {
      return { items, change: 'none', resync: false };
    }
    if (!awaiting && !context.holdRows) {
      return { items: items.filter((_, at) => at !== index), change: 'removed', resync: false };
    }
    return {
      items: items.map((item, at) => (at === index ? incoming : item)),
      change: 'updated',
      resync: !awaiting,
    };
  }
  if (!awaiting) {
    return { items, change: 'none', resync: false };
  }
  if (
    context.nextCursor !== null &&
    (context.pageBound === null || compareQueue(incoming, context.pageBound) > 0)
  ) {
    // Plus récente que la dernière demande lue, alors que d'autres pages restent à lire : sa
    // place est dans une page suivante.
    return { items, change: 'none', resync: false };
  }
  if (context.holdRows) {
    return { items, change: 'none', resync: true };
  }
  const position = items.findIndex((item) => compareQueue(item, incoming) > 0);
  const at = position < 0 ? items.length : position;
  return {
    items: [...items.slice(0, at), incoming, ...items.slice(at)],
    change: 'added',
    resync: false,
  };
}

/**
 * Borne des pages lues (`QueueContext.pageBound`) après la lecture de `page` : la clé la plus
 * récente entre `previous` et les demandes de la page, telles que renvoyées par le serveur. Rend
 * `previous` si la page est vide.
 */
export function newestQueueKey(
  page: readonly Ride[],
  previous: QueueKey | null = null,
): QueueKey | null {
  let newest = previous;
  for (const item of page) {
    if (newest === null || compareQueue(item, newest) > 0) {
      newest = { createdAt: item.createdAt, id: item.id };
    }
  }
  return newest;
}
