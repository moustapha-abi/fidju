import { Ride, RIDE_STATUSES, RideStatus } from '../../api/ride.models';
import { RealtimeEnvelope } from '../../realtime/realtime.service';

/**
 * Types de `/topic/fleet/rides` qui portent l'état complet d'une course (`data.ride`) et sa
 * `revision` et que les listes appliquent (`docs/api/websocket.md`, sections 2 et 3.2).
 * `RIDE_UPDATED` se fusionne comme `RIDE_STATUS_CHANGED`. `PAYMENT_TIMEOUT` n'est pas appliqué aux
 * listes : il ne modifie pas la course (« Courses non payées » le lit à part, `unpaid-feed.ts`).
 */
const RIDE_STATE_TYPES = new Set(['RIDE_STATUS_CHANGED', 'RIDE_UPDATED']);

/**
 * Types de `/topic/rides/{rideId}/status` qui portent l'état complet de la course (section 3.4) :
 * les deux précédents et les quatre messages du cycle du paiement, tous fusionnés par la règle 3
 * de la section 2.
 */
const RIDE_TOPIC_STATE_TYPES = new Set([
  ...RIDE_STATE_TYPES,
  'PAYMENT_AWAITED',
  'PAYMENT_STATUS_CHANGED',
  'PAYMENT_TIMEOUT',
  'PAYMENT_RECEIVED',
]);

/**
 * Course portée par un message de `/topic/fleet/rides`, ou `null` : type sans état de course,
 * contenu incomplet, ou `data.revision` / `data.rideId` qui ne correspondent pas à `data.ride`.
 */
export function rideFromFleetMessage(message: RealtimeEnvelope): Ride | null {
  return rideFromTypes(message, RIDE_STATE_TYPES);
}

/**
 * Course portée par un message de `/topic/rides/{rideId}/status`, ou `null` : mêmes contrôles que
 * `rideFromFleetMessage`, avec en plus les messages `PAYMENT_*` qui portent `data.ride`.
 */
export function rideFromRideMessage(message: RealtimeEnvelope): Ride | null {
  return rideFromTypes(message, RIDE_TOPIC_STATE_TYPES);
}

function rideFromTypes(message: RealtimeEnvelope, types: ReadonlySet<string>): Ride | null {
  if (!types.has(message.type)) {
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

export function matchesFilters(ride: Pick<Ride, 'status'>, filters: RideFeedFilters): boolean {
  return !filters.status || filters.status.length === 0 || filters.status.includes(ride.status);
}

/** Contexte de la liste affichée au moment du message. */
export interface RideFeedContext {
  readonly filters: RideFeedFilters;
  /** Curseur de la page suivante : `null` si toutes les courses du filtre sont affichées. */
  readonly nextCursor: string | null;
  /**
   * Borne des pages lues : date de création de la plus ancienne course reçue par REST (première
   * page et « Afficher plus »), même si elle a quitté la liste depuis (filtre). `null` si aucune
   * course n'a été lue. Indépendante des lignes restantes : une liste vidée par des retraits garde
   * sa borne, et une nouvelle course plus récente y est encore ajoutée.
   */
  readonly pageBound: string | null;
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
 *   par date de création, si cette place est dans les pages déjà lues, c'est-à-dire si elle est
 *   créée après la borne `pageBound` quand d'autres pages restent à lire (sinon « Afficher plus »
 *   la lira) ; la liste affichée peut être vide ; volet ouvert : relecture à la fermeture.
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
  if (
    context.nextCursor !== null &&
    (context.pageBound === null || created <= Date.parse(context.pageBound))
  ) {
    // Pas plus récente que la plus ancienne course lue, alors que d'autres pages restent à lire :
    // sa place est dans une page suivante (à date égale aussi, l'ordre de la page suivante décide).
    return { items, change: 'none', resync: false };
  }
  const position = items.findIndex((item) => Date.parse(item.createdAt) < created);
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
 * Borne des pages lues (`RideFeedContext.pageBound`) après la lecture de `page` : date de création
 * la plus ancienne entre `previous` et les courses de la page, telles que renvoyées par le serveur
 * (avant tout filtrage local). Rend `previous` si la page est vide.
 */
export function oldestCreatedAt(
  page: readonly Ride[],
  previous: string | null = null,
): string | null {
  let oldest = previous;
  for (const item of page) {
    if (oldest === null || Date.parse(item.createdAt) < Date.parse(oldest)) {
      oldest = item.createdAt;
    }
  }
  return oldest;
}

/**
 * Relecture de la première page fusionnée avec la liste affichée (resynchronisation, section 5) :
 * chaque course de la page garde l'état affiché s'il est plus récent (message reçu pendant la
 * lecture). Le résultat ne contient que la page relue : avec plusieurs pages affichées, les pages
 * suivantes, que le courtier ne rejoue pas et qu'aucune lecture n'a vérifiées, sont abandonnées
 * (retour à la première page, annoncé par la page).
 */
export function mergeFirstPage(shown: readonly Ride[], page: readonly Ride[]): Ride[] {
  const known = new Map(shown.map((item) => [item.id, item]));
  // À `revision` égale, l'état est le même (section 2) : la page relue est prise telle quelle.
  return page.map((item) => {
    const kept = known.get(item.id);
    return kept !== undefined && kept.revision > item.revision ? kept : item;
  });
}

/** Nombre de courses dont le dernier état connu est gardé (`KnownRides`). */
export const KNOWN_RIDES_LIMIT = 1_000;

/**
 * Projection d'une course gardée par `KnownRides` : de quoi écarter un état plus ancien
 * (`revision`) et vérifier le filtre (`status`), sans aucune donnée personnelle (ni client, ni
 * chauffeur, ni lieu, ni motif d'annulation).
 */
export interface RideStamp {
  readonly id: string;
  readonly revision: number;
  readonly status: RideStatus;
  readonly createdAt: string;
}

function stampOf(ride: Ride): RideStamp {
  return { id: ride.id, revision: ride.revision, status: ride.status, createdAt: ride.createdAt };
}

/** Page REST rapprochée du dernier état connu (`KnownRides.reconcilePage`). */
export interface ReconciledPage {
  readonly items: Ride[];
  /**
   * Une course de la page, plus ancienne que son dernier état connu, en a été retirée faute d'état
   * complet plus récent, alors que cet état correspond au filtre : la liste doit être relue.
   */
  readonly incomplete: boolean;
}

/**
 * Dernier état connu de chaque course, quelle que soit sa provenance (message ou réponse REST) et
 * qu'elle soit affichée ou non : c'est l'état R de la règle de fusion (section 2). Une course sortie
 * de la liste (filtre) garde ainsi sa `revision`, et un état plus ancien reçu ensuite ne la fait
 * pas réapparaître. Minimisation : seule une projection (`RideStamp`) est gardée, jamais l'objet
 * `Ride` complet ; l'état complet n'existe que dans les lignes affichées et dans les messages en
 * attente d'application. Taille bornée (`KNOWN_RIDES_LIMIT`) : la course touchée le moins
 * récemment est oubliée la première. Mémoire de la page seulement, jamais écrite dans le
 * navigateur ; vidée à la destruction de la page (`clear`).
 */
export class KnownRides {
  private readonly states = new Map<string, RideStamp>();

  constructor(private readonly limit = KNOWN_RIDES_LIMIT) {}

  get size(): number {
    return this.states.size;
  }

  get(rideId: string): RideStamp | undefined {
    return this.states.get(rideId);
  }

  /** Plus rien n'est gardé (destruction de la page). */
  clear(): void {
    this.states.clear();
  }

  /**
   * Réponse REST (course relue, ou renvoyée par une action) : `true` si sa `revision` est
   * supérieure ou égale à l'état connu (à `revision` égale, l'état est le même et la réponse est
   * prise telle quelle, comme `mergeFirstPage`), et elle devient l'état connu ; `false` si elle est
   * plus ancienne : l'état connu est gardé, et la réponse ne doit pas être affichée telle quelle.
   */
  remember(ride: Ride): boolean {
    const known = this.states.get(ride.id);
    if (known !== undefined && known.revision > ride.revision) {
      this.touch(known);
      return false;
    }
    this.touch(stampOf(ride));
    return true;
  }

  /**
   * Message reçu (règles 2 et 3) : `true` et état retenu si sa `revision` est strictement
   * supérieure à l'état connu ; `false` s'il est plus ancien ou identique, à ignorer.
   */
  accept(ride: Ride): boolean {
    const known = this.states.get(ride.id);
    if (known !== undefined && known.revision >= ride.revision) {
      return false;
    }
    this.touch(stampOf(ride));
    return true;
  }

  /**
   * Page REST reçue : chaque course passe par `remember` (une réponse n'est jamais bloquée par un
   * état plus ancien ou identique). Une réponse plus ancienne que l'état connu n'est pas affichée
   * telle quelle : elle prend l'état complet plus récent que la page a encore sous la main
   * (`fresher` : lignes affichées et messages en attente d'application), sinon elle est retirée de
   * la page, et la page est signalée incomplète si l'état connu correspond au filtre. Une course
   * dont l'état retenu ne correspond plus au filtre sort de la page.
   */
  reconcilePage(
    items: readonly Ride[],
    filters: RideFeedFilters,
    fresher: Iterable<Ride> = [],
  ): ReconciledPage {
    const full = new Map<string, Ride>();
    for (const candidate of fresher) {
      const held = full.get(candidate.id);
      if (held === undefined || held.revision < candidate.revision) {
        full.set(candidate.id, candidate);
      }
    }
    let incomplete = false;
    const kept: Ride[] = [];
    for (const item of items) {
      if (this.remember(item)) {
        kept.push(item);
        continue;
      }
      const replacement = full.get(item.id);
      if (replacement !== undefined && replacement.revision > item.revision) {
        kept.push(replacement);
        continue;
      }
      const known = this.states.get(item.id);
      incomplete ||= known !== undefined && matchesFilters(known, filters);
    }
    return { items: kept.filter((item) => matchesFilters(item, filters)), incomplete };
  }

  /** État retenu, placé en dernier (le plus récemment touché) ; la plus ancienne course sort. */
  private touch(stamp: RideStamp): void {
    this.states.delete(stamp.id);
    this.states.set(stamp.id, stamp);
    if (this.states.size > this.limit) {
      const oldest = this.states.keys().next().value;
      if (oldest !== undefined) {
        this.states.delete(oldest);
      }
    }
  }
}
