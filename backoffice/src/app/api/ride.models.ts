/**
 * Types des courses (tag `ride` de `docs/api/openapi.yaml`), réduits aux champs que lit le
 * back-office et recopiés tels quels : mêmes noms, mêmes champs obligatoires, `null` là où le
 * contrat déclare `[type, 'null']`. Le contrat fait foi : toute évolution s'y fait d'abord, puis
 * ici.
 *
 * Volontairement absents : `DriverSummary.averageRating` (note du chauffeur, jamais montrée à
 * l'opérateur ni au support, ADR 0033) et `DriverSummary.contactPhoneNumber`. Le point d'un lieu
 * est typé comme dans le contrat, mais aucune coordonnée brute n'est affichée.
 */
import { VehicleSummary } from './driver.models';
import { Actor, DateTimeUtc, PageInfo, Uuid } from './fleet.models';
import type { PaymentStatus } from './payment.models';

/** `components.schemas.RideStatus` : cycle de la section 6 du dossier de conception. */
export type RideStatus =
  | 'DEMANDEE'
  | 'RECHERCHE'
  | 'DISPATCH_OPERATEUR'
  | 'ACCEPTEE'
  | 'SUR_PLACE'
  | 'EN_COURSE'
  | 'TERMINEE'
  | 'PAYEE'
  | 'ANNULEE';

export const RIDE_STATUSES: readonly RideStatus[] = [
  'DEMANDEE',
  'RECHERCHE',
  'DISPATCH_OPERATEUR',
  'ACCEPTEE',
  'SUR_PLACE',
  'EN_COURSE',
  'TERMINEE',
  'PAYEE',
  'ANNULEE',
];

/**
 * Statuts depuis lesquels `cancelRide` passe la course à `ANNULEE` (contrat ; L1-RID-04 :
 * annulation possible jusqu'à la prise en charge). Ailleurs, le serveur répond
 * `409 RIDE_NOT_CANCELLABLE`.
 */
export const CANCELLABLE_RIDE_STATUSES: readonly RideStatus[] = [
  'DEMANDEE',
  'RECHERCHE',
  'DISPATCH_OPERATEUR',
  'ACCEPTEE',
  'SUR_PLACE',
];

/** Course encore annulable d'après son statut connu du client (le serveur reste seul juge). */
export function isCancellable(status: string): boolean {
  return (CANCELLABLE_RIDE_STATUSES as readonly string[]).includes(status);
}

/** `components.schemas.RideOrigin`. */
export type RideOrigin = 'APP' | 'OPERATEUR' | 'HELEE';

export const RIDE_ORIGINS: readonly RideOrigin[] = ['HELEE', 'OPERATEUR', 'APP'];

/** `components.schemas.PaymentMethod`. */
export type PaymentMethod = 'CASH' | 'WAVE' | 'ORANGE_MONEY';

export const PAYMENT_METHODS: readonly PaymentMethod[] = ['CASH', 'WAVE', 'ORANGE_MONEY'];

/** `components.schemas.Point` (WGS 84). */
export interface Point {
  lat: number;
  lng: number;
}

/**
 * `components.schemas.Landmark` (`listLandmarks`) : repère local de Ziguinchor. Données :
 * © les contributeurs d'OpenStreetMap, licence ODbL 1.0 (attribution obligatoire partout où les
 * repères sont proposés).
 */
export interface Landmark {
  id: Uuid;
  name: string;
  /** Quartier, `null` s'il est inconnu. */
  neighborhood?: string | null;
  point: Point;
}

/** `components.schemas.LandmarkPage`. */
export interface LandmarkPage extends PageInfo {
  items: Landmark[];
}

/** `components.schemas.Place` : le back-office n'en affiche que le libellé. */
export interface Place {
  point: Point;
  /** Libellé lisible (quartier, repère, adresse). */
  label?: string | null;
  landmarkId?: Uuid | null;
}

/** `components.schemas.PassengerSummary`. */
export interface PassengerSummary {
  /** Absent pour un client sans compte (course opérateur) ou une course hélée. */
  id?: Uuid | null;
  displayName?: string | null;
  /** E.164 sénégalais ; rendu seulement si le contrat le sert au rôle connecté. */
  phoneNumber?: string | null;
}

/** `components.schemas.DriverSummary`, sans `contactPhoneNumber` ni `averageRating`. */
export interface DriverSummary {
  id: Uuid;
  firstName: string;
  /** Fourni au back-office uniquement. */
  lastName?: string | null;
}

/**
 * `components.schemas.RideCancellationInfo` : annulation d'une course `ANNULEE`. Le motif est un
 * texte libre saisi par l'auteur : il n'est rendu que par l'interpolation d'Angular (jamais
 * `innerHTML`) et n'est jamais journalisé.
 */
export interface RideCancellationInfo {
  /** Auteur ; le back-office n'en affiche que le rôle. */
  cancelledBy: Actor;
  /** Absent pour une course anonymisée (ADR 0063, décision 15) : le client le traite comme `null`. */
  reason?: string | null;
  /** Statut de la course au moment de l'annulation (facultatif dans le contrat). */
  fromStatus?: RideStatus | null;
  cancelledAt: DateTimeUtc;
}

/** `components.schemas.Ride` (champs lus par la liste et par le détail d'une course). */
export interface Ride {
  id: Uuid;
  origin: RideOrigin;
  status: RideStatus;
  version: number;
  revision: number;
  passenger?: PassengerSummary | null;
  driver?: DriverSummary | null;
  vehicle?: VehicleSummary | null;
  shiftId?: Uuid | null;
  /** Absent pour une course anonymisée (`anonymizedAt` renseigné, contrat 3.12.0) : traité comme `null`. */
  pickup?: Place | null;
  /**
   * `null` ou absente pour une course hélée tant que la destination n'est pas saisie, et `null`
   * pour une course anonymisée : seul `anonymizedAt` distingue les deux cas.
   */
  dropoff?: Place | null;
  /** Prix annoncé en francs CFA entiers (`int64`). */
  announcedPriceXof: number;
  discountXof: number;
  /** `announcedPriceXof - discountXof`. */
  amountDueXof: number;
  paymentMethod: PaymentMethod;
  /** Statut du dernier paiement de la course ; `null` ou absent tant qu'aucun n'existe. */
  paymentStatus?: PaymentStatus | null;
  /**
   * Échéance du paiement mobile (fin de course plus le délai d'attente) ; `null` ou absente pour
   * une course en espèces ou sans délai saisi.
   */
  mobilePaymentDeadlineAt?: DateTimeUtc | null;
  /** Renseignée pour une course `ANNULEE`. */
  cancellation?: RideCancellationInfo | null;
  /** Langue des SMS d'une course saisie par l'opérateur ; `null` pour une course anonymisée. */
  customerLanguage?: Language | null;
  /**
   * Date de l'anonymisation (12 mois après `createdAt`, ADR 0063) ; `null` ou absente sinon. La
   * course reste pseudonymisée : c'est encore une donnée personnelle.
   */
  anonymizedAt?: DateTimeUtc | null;
  createdAt: DateTimeUtc;
  /** Horodatages des étapes, `null` tant que l'étape n'est pas atteinte. */
  acceptedAt?: DateTimeUtc | null;
  arrivedAt?: DateTimeUtc | null;
  startedAt?: DateTimeUtc | null;
  completedAt?: DateTimeUtc | null;
  paidAt?: DateTimeUtc | null;
  cancelledAt?: DateTimeUtc | null;
}

/** `components.schemas.Language` : langue des SMS envoyés au client. */
export type Language = 'fr' | 'wo';

/**
 * `components.schemas.OperatorRideCreate` (`createOperatorRide`, OPERATOR) : course saisie pour un
 * client qui appelle, à partir d'une estimation affichée avant validation.
 */
export interface OperatorRideCreate {
  /** Estimation valide (`PriceEstimate.id`) ; le prix annoncé en est repris. */
  priceEstimateId: Uuid;
  /** Numéro du client, E.164 sénégalais (`PhoneNumber`). Donnée personnelle : jamais journalisé. */
  customerPhone: string;
  /** Au plus 100 caractères. */
  customerName?: string;
  customerLanguage?: Language;
  pickup: Place;
  dropoff: Place;
  paymentMethod?: PaymentMethod;
  /** Au plus 500 caractères. */
  note?: string;
}

/** Bornes de `OperatorRideCreate` et de `Place` dans le contrat. */
export const OPERATOR_RIDE_LIMITS = {
  customerNameMax: 100,
  placeLabelMax: 200,
} as const;

/**
 * `components.schemas.RideCancellation` (`cancelRide`) : motif obligatoire. `position` et
 * `occurredAt` servent aux appareils qui rejouent une action hors ligne ; le back-office ne les
 * envoie pas (le serveur horodate l'annulation à sa réception).
 */
export interface RideCancellation {
  /** De 1 à 500 caractères. Texte libre : jamais journalisé ni affiché autrement qu'en texte. */
  reason: string;
}

/** Bornes de `RideCancellation.reason` dans le contrat. */
export const RIDE_CANCELLATION_LIMITS = {
  reasonMax: 500,
} as const;

/** `components.schemas.RidePage`. */
export interface RidePage extends PageInfo {
  items: Ride[];
}

/**
 * `components.schemas.RideEvent` (`listRideEvents`) : une transition de la course, journalisée par
 * le cœur. Recopié du contrat, mais l'historique du back-office n'affiche que l'ordre
 * (`sequence`), `fromStatus`, `toStatus`, `occurredAt` et l'auteur (nom affiché ou rôle) : ni
 * `position` (position GPS), ni `actor.userId`, ni `recordedAt`, ni `reason` (le motif d'une
 * annulation reste dans le bloc « Annulation » du détail).
 */
export interface RideEvent {
  id: Uuid;
  rideId: Uuid;
  /** Rang de l'événement dans la course (à partir de 1) ; égal à `Ride.version` après lui. */
  sequence: number;
  /** Absent (ou `null`) pour l'événement de création. */
  fromStatus?: RideStatus | null;
  toStatus: RideStatus;
  actor: Actor;
  position?: Point | null;
  /** Motif (annulation). Texte libre : jamais affiché dans l'historique. */
  reason?: string | null;
  /** Heure de l'action (heure de l'appareil si fournie). */
  occurredAt: DateTimeUtc;
  /** Heure d'enregistrement par le serveur. */
  recordedAt: DateTimeUtc;
}

/** `components.schemas.RideEventPage` : ordre chronologique croissant (`sequence`). */
export interface RideEventPage extends PageInfo {
  items: RideEvent[];
}
