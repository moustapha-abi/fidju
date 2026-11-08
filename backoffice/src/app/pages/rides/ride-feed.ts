import { Ride, RIDE_STATUSES, RideStatus } from '../../api/ride.models';
import { RealtimeEnvelope } from '../../realtime/realtime.service';

/**
 * Types de `/topic/fleet/rides` qui portent l'état complet d'une course (`data.ride`) et sa
 * `revision` (`docs/api/websocket.md`, sections 2 et 3.2). `RIDE_UPDATED` n'est pas encore publié
 * par le cœur ; il se fusionne de la même façon. Les autres types (`PAYMENT_TIMEOUT`) sont ignorés.
 */
const RIDE_STATE_TYPES = new Set(['RIDE_STATUS_CHANGED', 'RIDE_UPDATED']);

/**
 * Course portée par un message de `/topic/fleet/rides`, ou `null` : type sans état de course,
 * contenu incomplet, ou `data.revision` / `data.rideId` qui ne correspondent pas à `data.ride`.
 */
export function rideFromFleetMessage(message: RealtimeEnvelope): Ride | null {
  if (!RIDE_STATE_TYPES.has(message.type)) {
    return null;
  }
  const { ride, revision, rideId } = message.data;
  if (ride === null || typeof ride !== 'object' || Array.isArray(ride)) {
    return null;
  }
  const candidate = ride as Partial<Ride>;
  if (
    typeof candidate.id !== 'string' ||
    candidate.id === '' ||
    !Number.isSafeInteger(candidate.revision) ||
    typeof candidate.createdAt !== 'string' ||
    Number.isNaN(Date.parse(candidate.createdAt)) ||
    !(RIDE_STATUSES as readonly unknown[]).includes(candidate.status)
  ) {
    return null;
  }
  if (revision !== undefined && revision !== candidate.revision) {
    return null;
  }
  if (rideId !== undefined && rideId !== candidate.id) {
    return null;
  }
  return candidate as Ride;
}

/**
 * Règle de fusion de la section 2 : l'état reçu ne remplace l'état affiché que si sa `revision` est
 * strictement supérieure. `version` n'ordonne pas.
 */
export function newerRide(shown: Ride | undefined, incoming: Ride): Ride {
  return shown !== undefined && shown.revision >= incoming.revision ? shown : incoming;
}

/** Filtres de la liste vérifiables sur la course elle-même (le statut, seul filtre de la page). */
export interface RideFeedFilters {
  readonly status?: readonly RideStatus[];
}

export function matchesFilters(ride: Ride, filters: RideFeedFilters): boolean {
  return !filters.status || filters.status.length === 0 || filters.status.includes(ride.status);
}

/** Contexte de la liste affichée au moment du message. */
export interface RideFeedContext {
  readonly filters: RideFeedFilters;
  /** Curseur de la page suivante : `null` si toutes les courses du filtre sont affichées. */
  readonly nextCursor: string | null;
  /**
   * Un volet est ouvert : aucune ligne n'est ajoutée ni retirée derrière lui. La ligne affichée
   * prend quand même le nouvel état, et la liste est relue à la fermeture du volet.
   */
  readonly holdRows: boolean;
}

export interface RideFeedOutcome {
  readonly items: readonly Ride[];
  /** `none` : message ignoré (plus ancien, sans rapport avec la liste, ou au-delà des pages lues). */
  readonly change: 'none' | 'updated' | 'added' | 'removed';
  /** La liste doit être relue dès que possible (ajout ou retrait retenus par un volet ouvert). */
  readonly resync: boolean;
}

/**
 * Applique l'état d'une course reçu par `/topic/fleet/rides` à la liste affichée (de la plus
 * récemment créée à la plus ancienne, comme `listRides`) :
 *
 * - **course affichée** : remplacée si sa `revision` est plus récente, sinon message ignoré ; si elle
 *   ne correspond plus au filtre, elle sort de la liste (volet ouvert : gardée avec son nouvel état,
 *   relecture à la fermeture) ;
 * - **course absente** : ignorée si elle ne correspond pas au filtre ; sinon ajoutée à sa place
 *   par date de création, si cette place est dans les pages déjà lues (au-delà, « Afficher plus »
 *   la lira) ; volet ouvert : relecture à la fermeture.
 */
export function applyPushedRide(
  items: readonly Ride[],
  incoming: Ride,
  context: RideFeedContext,
): RideFeedOutcome {
  const index = items.findIndex((item) => item.id === incoming.id);
  const matches = matchesFilters(incoming, context.filters);
  if (index >= 0) {
    if (newerRide(items[index], incoming) !== incoming) {
      return { items, change: 'none', resync: false };
    }
    if (!matches && !context.holdRows) {
      return { items: items.filter((_, at) => at !== index), change: 'removed', resync: false };
    }
    return {
      items: items.map((item, at) => (at === index ? incoming : item)),
      change: 'updated',
      resync: !matches,
    };
  }
  if (!matches) {
    return { items, change: 'none', resync: false };
  }
  const created = Date.parse(incoming.createdAt);
  const position = items.findIndex((item) => Date.parse(item.createdAt) < created);
  if (position < 0 && context.nextCursor !== null) {
    // Plus ancienne que toutes les courses lues, alors que d'autres pages restent à lire.
    return { items, change: 'none', resync: false };
  }
  if (context.holdRows) {
    return { items, change: 'none', resync: true };
  }
  const at = position < 0 ? items.length : position;
  return {
    items: [...items.slice(0, at), incoming, ...items.slice(at)],
    change: 'added',
    resync: false,
  };
}

/**
 * Relecture de la première page fusionnée avec la liste affichée (resynchronisation, section 5) :
 * chaque course de la page garde l'état affiché s'il est plus récent (message reçu pendant la
 * lecture). Avec plusieurs pages affichées, les courses plus anciennes que la page relue sont
 * gardées (elles ne sont pas relues), et celles de sa période qui n'y figurent plus en sortent.
 */
export function mergeFirstPage(
  shown: readonly Ride[],
  page: readonly Ride[],
  pageNextCursor: string | null,
  extraPages: boolean,
): Ride[] {
  const known = new Map(shown.map((item) => [item.id, item]));
  // À `revision` égale, l'état est le même (section 2) : la page relue est prise telle quelle.
  const merged = page.map((item) => {
    const kept = known.get(item.id);
    return kept !== undefined && kept.revision > item.revision ? kept : item;
  });
  if (!extraPages || pageNextCursor === null || page.length === 0) {
    return merged;
  }
  const ids = new Set(page.map((item) => item.id));
  const boundary = Date.parse(page[page.length - 1].createdAt);
  const older = shown.filter((item) => !ids.has(item.id) && Date.parse(item.createdAt) < boundary);
  return [...merged, ...older];
}
