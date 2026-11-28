import { Point } from '../../api/ride.models';
import {
  DRIVER_AVAILABILITIES,
  DriverAvailability,
  VehicleLiveStatus,
} from '../../api/tracking.models';
import { RealtimeEnvelope } from '../../realtime/realtime.service';

/**
 * Position poussée par `/topic/fleet/positions` (type `VEHICLE_POSITION`, `docs/api/websocket.md`
 * section 3.1), réduite à ce que l'écran affiche. Minimisation : ni vitesse, ni cap, ni précision,
 * ni source ne sont gardés ; rien n'est écrit dans le navigateur.
 */
export interface VehiclePositionUpdate {
  readonly vehicleId: string;
  /** `undefined` : champ absent du message, le numéro affiché est gardé. */
  readonly fleetNumber: string | null | undefined;
  readonly driverId: string | null;
  readonly shiftId: string | null;
  readonly availability: DriverAvailability;
  readonly currentRideId: string | null;
  readonly recordedAt: string;
  readonly point: Point;
  readonly receivedAt: string | null;
}

function optionalId(value: unknown): string | null | false {
  if (value === undefined || value === null) {
    return null;
  }
  return typeof value === 'string' && value !== '' ? value : false;
}

function isDate(value: unknown): value is string {
  return typeof value === 'string' && !Number.isNaN(Date.parse(value));
}

function isPoint(value: unknown): value is Point {
  if (value === null || typeof value !== 'object') {
    return false;
  }
  const { lat, lng } = value as Record<string, unknown>;
  return (
    typeof lat === 'number' &&
    typeof lng === 'number' &&
    Number.isFinite(lat) &&
    Number.isFinite(lng) &&
    Math.abs(lat) <= 90 &&
    Math.abs(lng) <= 180
  );
}

/**
 * Position portée par un message de `/topic/fleet/positions`, ou `null` : autre type (ignoré,
 * section 2), ou contenu incomplet ou hors du contrat (identifiant, état, heure ou point absents ou
 * invalides).
 */
export function positionFromFleetMessage(message: RealtimeEnvelope): VehiclePositionUpdate | null {
  if (message.type !== 'VEHICLE_POSITION') {
    return null;
  }
  const data = message.data;
  const { vehicleId, availability, position, fleetNumber, receivedAt } = data;
  const driverId = optionalId(data['driverId']);
  const shiftId = optionalId(data['shiftId']);
  const currentRideId = optionalId(data['currentRideId']);
  if (
    typeof vehicleId !== 'string' ||
    vehicleId === '' ||
    !(DRIVER_AVAILABILITIES as readonly unknown[]).includes(availability) ||
    driverId === false ||
    shiftId === false ||
    currentRideId === false ||
    !(fleetNumber === undefined || fleetNumber === null || typeof fleetNumber === 'string') ||
    !(receivedAt === undefined || receivedAt === null || isDate(receivedAt)) ||
    position === null ||
    typeof position !== 'object' ||
    Array.isArray(position)
  ) {
    return null;
  }
  const { recordedAt, point } = position as Record<string, unknown>;
  if (!isDate(recordedAt) || !isPoint(point)) {
    return null;
  }
  return {
    vehicleId,
    fleetNumber,
    driverId,
    shiftId,
    availability: availability as DriverAvailability,
    currentRideId,
    recordedAt,
    point: { lat: point.lat, lng: point.lng },
    receivedAt: receivedAt ?? null,
  };
}

/**
 * Règle 5 de la section 2 : une position s'applique seulement si son `recordedAt` est strictement
 * plus récent que celui de la position déjà affichée pour le véhicule (jamais de retour en arrière).
 */
export function isNewerPosition(
  shownRecordedAt: string | null | undefined,
  incoming: string,
): boolean {
  return (
    shownRecordedAt === null ||
    shownRecordedAt === undefined ||
    Date.parse(incoming) > Date.parse(shownRecordedAt)
  );
}

/** La plus récente des deux positions d'un même véhicule (`recordedAt`). */
export function newerUpdate(
  shown: VehiclePositionUpdate | undefined,
  incoming: VehiclePositionUpdate,
): VehiclePositionUpdate {
  return shown !== undefined && !isNewerPosition(shown.recordedAt, incoming.recordedAt)
    ? shown
    : incoming;
}

export interface FleetFeedOutcome {
  readonly items: readonly VehicleLiveStatus[];
  /** `none` : message sans effet (plus ancien, ou à relire) ; `updated` : ligne mise à jour. */
  readonly change: 'none' | 'updated';
  /** La liste doit être relue par REST : le message ne suffit pas à afficher la ligne. */
  readonly resync: boolean;
}

/**
 * Applique une position poussée à la liste affichée (`listLatestVehiclePositions`, triée par
 * immatriculation) :
 *
 * - **véhicule affiché, même chauffeur** : position, heure de réception, état, service et course
 *   remplacés si le point est plus récent que celui affiché, sinon message ignoré. La tablette
 *   silencieuse (`silent`) reste celle de la dernière lecture : elle vient des alertes, pas des
 *   positions.
 * - **véhicule absent de la liste** : le message ne porte ni immatriculation ni nom du chauffeur, et
 *   le tri de la liste est celui du serveur ; la règle la plus sûre est la relecture complète de la
 *   liste (une requête légère : 3 tricycles au pilote, une seule page), comme la resynchronisation
 *   de « Courses ». Une lecture ciblée (`getLatestVehiclePosition`) demanderait sa propre fusion,
 *   l'ordre d'insertion et la gestion de son échec, sans rien apporter à cette taille de flotte.
 * - **autre chauffeur que celui affiché** (nouveau service) : le message ne donne que son
 *   identifiant ; afficher la position sous le nom de l'ancien chauffeur l'attribuerait à tort.
 *   Rien n'est appliqué, la liste est relue de même : elle rend le nom et ce point.
 * - **état `OFF_DUTY`** : les positions hors service ne sont jamais publiées (section 3.1,
 *   ADR 0011) ; un tel message n'est pas affiché, et la liste est relue pour l'état du véhicule. Le
 *   tricycle hors service reste grisé à sa dernière position de service (ADR 0043).
 */
export function applyPushedPosition(
  items: readonly VehicleLiveStatus[],
  update: VehiclePositionUpdate,
): FleetFeedOutcome {
  const index = items.findIndex((item) => item.vehicle.id === update.vehicleId);
  if (index < 0) {
    return { items, change: 'none', resync: true };
  }
  const shown = items[index];
  if (!isNewerPosition(shown.lastPosition?.recordedAt, update.recordedAt)) {
    return { items, change: 'none', resync: false };
  }
  if (update.availability === 'OFF_DUTY' || update.driverId !== (shown.driver?.id ?? null)) {
    return { items, change: 'none', resync: true };
  }
  const updated: VehicleLiveStatus = {
    ...shown,
    vehicle:
      update.fleetNumber === undefined
        ? shown.vehicle
        : { ...shown.vehicle, fleetNumber: update.fleetNumber },
    shiftId: update.shiftId,
    availability: update.availability,
    currentRideId: update.currentRideId,
    lastPosition: { recordedAt: update.recordedAt, point: update.point },
    receivedAt: update.receivedAt,
  };
  return {
    items: items.map((item, at) => (at === index ? updated : item)),
    change: 'updated',
    resync: false,
  };
}

export interface ReconciledFleet {
  readonly items: VehicleLiveStatus[];
  /**
   * Une position poussée plus récente que la réponse n'a pas pu s'y appliquer (autre chauffeur ou
   * état hors service, voir `applyPushedPosition`) : la liste doit être relue.
   */
  readonly incomplete: boolean;
}

/**
 * Réponse REST rapprochée des dernières positions poussées (resynchronisation, section 5,
 * étape 6) : un véhicule dont la position poussée est plus récente que celle de la réponse prend la
 * position poussée (message reçu pendant ou avant la lecture). La réponse n'est jamais bloquée par
 * une position plus ancienne ou identique.
 */
export function reconcileFleet(
  items: readonly VehicleLiveStatus[],
  pushed: Iterable<VehiclePositionUpdate>,
): ReconciledFleet {
  let reconciled: readonly VehicleLiveStatus[] = items;
  let incomplete = false;
  for (const update of pushed) {
    const outcome = applyPushedPosition(reconciled, update);
    reconciled = outcome.items;
    const known = reconciled.some((item) => item.vehicle.id === update.vehicleId);
    // Un véhicule retiré de la flotte depuis le message n'a plus à être relu.
    incomplete ||= outcome.resync && known;
  }
  return { items: [...reconciled], incomplete };
}

/** Nombre de véhicules dont la dernière position poussée est gardée (`KnownPositions`). */
export const KNOWN_POSITIONS_LIMIT = 200;

/**
 * Dernière position poussée appliquée par véhicule : l'état de la règle 5 de la section 2, gardé
 * hors des lignes affichées pour qu'une réponse REST plus ancienne qu'un message ne fasse pas
 * reculer un repère. Taille bornée (`KNOWN_POSITIONS_LIMIT`, bien au-delà des 3 tricycles du
 * pilote) ; mémoire de la page seulement, jamais écrite dans le navigateur, vidée à sa destruction.
 */
export class KnownPositions {
  private readonly positions = new Map<string, VehiclePositionUpdate>();

  constructor(private readonly limit = KNOWN_POSITIONS_LIMIT) {}

  get size(): number {
    return this.positions.size;
  }

  values(): IterableIterator<VehiclePositionUpdate> {
    return this.positions.values();
  }

  /** `true` et position retenue si elle est plus récente que la dernière reçue ; sinon `false`. */
  accept(update: VehiclePositionUpdate): boolean {
    const known = this.positions.get(update.vehicleId);
    if (known !== undefined && !isNewerPosition(known.recordedAt, update.recordedAt)) {
      return false;
    }
    this.positions.delete(update.vehicleId);
    this.positions.set(update.vehicleId, update);
    if (this.positions.size > this.limit) {
      const oldest = this.positions.keys().next().value;
      if (oldest !== undefined) {
        this.positions.delete(oldest);
      }
    }
    return true;
  }

  /** Véhicules qui ne sont plus dans la flotte lue : leur position est oubliée. */
  keepOnly(vehicleIds: ReadonlySet<string>): void {
    for (const id of Array.from(this.positions.keys())) {
      if (!vehicleIds.has(id)) {
        this.positions.delete(id);
      }
    }
  }

  clear(): void {
    this.positions.clear();
  }
}
