/**
 * Types des services (tag `driver` de `docs/api/openapi.yaml`, version 2.1.0 ; créneaux planifiés :
 * version 3.1.0 ; véhicule et encaissements d'une remise de caisse : version 3.5.0), recopiés champ pour champ : mêmes noms, mêmes champs obligatoires, `null` là où
 * le contrat déclare `[type, 'null']`. Le contrat fait foi : toute évolution s'y fait d'abord,
 * puis ici.
 */
import { Actor, DateTimeUtc, PageInfo, Uuid } from './fleet.models';

/** `components.schemas.ShiftStatus`. */
export type ShiftStatus = 'OPEN' | 'CLOSED';

export const SHIFT_STATUSES: readonly ShiftStatus[] = ['OPEN', 'CLOSED'];

/** `components.schemas.VehicleSummary`. */
export interface VehicleSummary {
  id: Uuid;
  /** Immatriculation. */
  plateNumber: string;
  fleetNumber?: string | null;
}

/** `components.schemas.Shift`. */
export interface Shift {
  id: Uuid;
  driverId: Uuid;
  vehicle: VehicleSummary;
  status: ShiftStatus;
  startedAt: DateTimeUtc;
  endedAt?: DateTimeUtc | null;
  /** Kilométrage de prise de service (valeur corrigée le cas échéant). */
  startOdometerKm: number;
  /** Kilométrage de fin de service (valeur corrigée le cas échéant). */
  endOdometerKm?: number | null;
  /** Créneau planifié auquel le service est rattaché (L1-DRV-04). */
  plannedShiftId?: Uuid | null;
  /** Vrai si le service a été ouvert hors planning. */
  offSchedule?: boolean;
  /**
   * Rôle de l'auteur de la fermeture (3.27.0), `null` pour un service ouvert. Absent ou inconnu,
   * il est traité comme inconnu : la ligne ne porte aucune mention.
   */
  closedByRole?: 'DRIVER' | 'FLEET_MANAGER' | null;
}

/** `components.schemas.ShiftManagerClose` : corps de `closeShiftByManager` (3.27.0). */
export interface ShiftManagerClose {
  endOdometerKm: number;
}

/** `components.schemas.PendingWaveRide` : course qui bloque la fermeture (aucune donnée passager). */
export interface PendingWaveRide {
  rideId: Uuid;
  amountDueXof: number;
  mobilePaymentDeadlineAt: DateTimeUtc | null;
}

/** `components.schemas.ShiftPage`. */
export interface ShiftPage extends PageInfo {
  items: Shift[];
}

/**
 * `components.schemas.DriverAvailability` : `OFF_DUTY` hors service ; `AVAILABLE` en service, sans
 * course ; `ON_RIDE` en service, course attribuée ou en cours.
 */
export type DriverAvailability = 'OFF_DUTY' | 'AVAILABLE' | 'ON_RIDE';

/**
 * `components.schemas.Driver` (`listDrivers`), sans `averageRating` : la note du chauffeur n'est
 * jamais montrée à l'opérateur ni au support et n'entre pas dans l'attribution (ADR 0033,
 * L1-DSP-02). Le client la retire de chaque élément reçu (`DriverApi.listDrivers`), même si le
 * serveur l'envoyait.
 */
export interface Driver {
  id: Uuid;
  firstName: string;
  lastName: string;
  /** Matricule. */
  employeeNumber: string;
  availability: DriverAvailability;
  currentShiftId?: Uuid | null;
  currentVehicle?: VehicleSummary | null;
  enabled: boolean;
}

/** `components.schemas.DriverPage`. */
export interface DriverPage extends PageInfo {
  items: Driver[];
}

/**
 * Chauffeur de la liste « Chauffeurs et services » lue par le gestionnaire de flotte ou
 * l'administrateur : `Driver` et la note moyenne reçue (`Driver.averageRating`, ADR 0033), `null`
 * sous 5 notes sur la période ou si la valeur reçue sort du contrat (nombre de 1 à 5, multiple de
 * 0,1). La note est
 * affichée telle quelle : jamais recalculée, jamais utilisée pour trier ni pour attribuer.
 */
export interface RatedDriver extends Driver {
  averageRating: number | null;
}

/** Page de `listDrivers` avec la note moyenne (gestionnaire de flotte et administrateur). */
export interface RatedDriverPage extends PageInfo {
  items: RatedDriver[];
}

/**
 * `components.schemas.PlannedShiftStatus` : `PLANNED` à venir, ou en cours sans service ouvert ;
 * `STARTED` un service y est rattaché ; `CANCELLED` annulé ; `MISSED` passé sans service rattaché.
 * Seul un créneau `PLANNED` dont le début n'est pas atteint se modifie ou s'annule (ADR 0038).
 */
export type PlannedShiftStatus = 'PLANNED' | 'STARTED' | 'CANCELLED' | 'MISSED';

export const PLANNED_SHIFT_STATUSES: readonly PlannedShiftStatus[] = [
  'PLANNED',
  'STARTED',
  'CANCELLED',
  'MISSED',
];

/** Limites du contrat pour un créneau planifié (`PlannedShiftCreate`, `PlannedShiftUpdate`). */
export const PLANNED_SHIFT_LIMITS = {
  /** `note.maxLength`. */
  noteMax: 500,
} as const;

/** `components.schemas.PlannedShift` : créneau du planning des services (L1-DRV-04). */
export interface PlannedShift {
  id: Uuid;
  driverId: Uuid;
  /** Prénom et nom, pour l'affichage du planning. */
  driverName?: string | null;
  vehicle: VehicleSummary;
  startsAt: DateTimeUtc;
  endsAt: DateTimeUtc;
  status: PlannedShiftStatus;
  /** Service ouvert sur ce créneau. */
  shiftId?: Uuid | null;
  note?: string | null;
  createdBy?: Actor | null;
  createdAt: DateTimeUtc;
}

/** `components.schemas.PlannedShiftCreate`. */
export interface PlannedShiftCreate {
  driverId: Uuid;
  vehicleId: Uuid;
  /** Postérieur à l'heure du cœur au moment du traitement (`422 PLANNED_SHIFT_START_IN_PAST`). */
  startsAt: DateTimeUtc;
  /** Postérieure à `startsAt`. */
  endsAt: DateTimeUtc;
  note?: string;
}

/**
 * `components.schemas.PlannedShiftUpdate` : seuls les champs présents sont modifiés (au moins un).
 * `note: null` efface la note.
 */
export interface PlannedShiftUpdate {
  driverId?: Uuid;
  vehicleId?: Uuid;
  /** Postérieur à l'heure du cœur au moment du traitement (`422 PLANNED_SHIFT_START_IN_PAST`). */
  startsAt?: DateTimeUtc;
  endsAt?: DateTimeUtc;
  note?: string | null;
}

/** `components.schemas.PlannedShiftPage`. */
export interface PlannedShiftPage extends PageInfo {
  items: PlannedShift[];
}

/**
 * `components.schemas.ShiftSummary` (`getShiftSummary`) : récapitulatif d'un service, ouvert ou
 * fermé. Montants en francs CFA entiers.
 */
export interface ShiftSummary {
  shift: Shift;
  /** Courses terminées ou payées du service. */
  rideCount: number;
  ridesByOrigin: { APP: number; OPERATEUR: number; HELEE: number };
  cancelledRideCount?: number;
  /** Espèces à remettre, comme `CashHandover.expectedAmountXof` (ADR 0012). */
  cashCollectedXof: number;
  /** Paiements mobiles réussis (information, rien à remettre). */
  mobileMoneyCollectedXof: number;
  /** Courses `TERMINEE` sans paiement réussi. */
  unpaidRideCount: number;
  /** Remise de caisse créée à la fermeture du service ; `null` tant que le service est ouvert. */
  cashHandoverId?: Uuid | null;
}

/** `components.schemas.CashHandoverStatus`. */
export type CashHandoverStatus = 'PENDING_VALIDATION' | 'VALIDATED';

export const CASH_HANDOVER_STATUSES: readonly CashHandoverStatus[] = [
  'PENDING_VALIDATION',
  'VALIDATED',
];

/**
 * `components.schemas.CashHandover` : remise de caisse d'un service, créée par le système à la
 * fermeture du service (ADR 0012). Montants en francs CFA entiers.
 */
export interface CashHandover {
  id: Uuid;
  shiftId: Uuid;
  driverId: Uuid;
  /** Véhicule du service (`Shift.vehicle`), toujours présent depuis 3.4.0. */
  vehicle: VehicleSummary;
  status: CashHandoverStatus;
  /** Nombre de courses du service payées en espèces. */
  cashRideCount: number;
  /** Somme des montants dus des courses payées en espèces, calculée par le serveur. */
  expectedAmountXof: number;
  /** Somme des montants déclarés par le chauffeur à chaque encaissement, pour information. */
  declaredAmountXof: number;
  /** Montant remis, saisi par le gestionnaire. */
  receivedAmountXof?: number | null;
  /** `receivedAmountXof - expectedAmountXof` ; négatif si manque. */
  discrepancyXof?: number | null;
  comment?: string | null;
  validatedBy?: Actor | null;
  validatedAt?: DateTimeUtc | null;
  createdAt: DateTimeUtc;
}

/**
 * `components.schemas.CashHandoverValidation` : corps de `validateCashHandover`. Montant remis en
 * francs CFA entiers, positif ou nul ; commentaire obligatoire si l'écart calculé par le serveur
 * (`receivedAmountXof - expectedAmountXof`) est non nul (`422 DISCREPANCY_COMMENT_REQUIRED`).
 */
export interface CashHandoverValidation {
  receivedAmountXof: number;
  comment?: string;
}

/** Bornes du schéma `CashHandoverValidation` du contrat. */
export const CASH_HANDOVER_VALIDATION_LIMITS = {
  receivedAmountXofMin: 0,
  commentMax: 1000,
} as const;

/** `components.schemas.CashHandoverPage`. */
export interface CashHandoverPage extends PageInfo {
  items: CashHandover[];
}

/**
 * `components.schemas.CashHandoverPayment` (`listCashHandoverPayments`, FLEET_MANAGER et ADMIN) :
 * encaissement en espèces compté dans une remise de caisse. Aucune donnée du passager : la course
 * n'est désignée que par son identifiant. Montants en francs CFA entiers.
 */
export interface CashHandoverPayment {
  /** Paiement en espèces réussi (`Payment.id`, méthode `CASH`). */
  paymentId: Uuid;
  /** Course du service payée en espèces. */
  rideId: Uuid;
  /** Heure d'enregistrement de l'encaissement par le serveur (`Payment.completedAt`). */
  collectedAt: DateTimeUtc;
  /** Montant dû de la course (prix annoncé moins la réduction), positif ou nul. */
  amountDueXof: number;
  /** Montant déclaré par le chauffeur à l'encaissement, positif ou nul. */
  amountXof: number;
  /** `amountXof - amountDueXof`, calculé par le serveur ; négatif si le chauffeur a déclaré moins. */
  discrepancyXof: number;
  /**
   * Motif d'écart saisi par le chauffeur, tel quel (500 caractères au plus) ; `null` s'il n'en a
   * saisi aucun. Texte libre : affiché par interpolation seule, jamais journalisé.
   */
  discrepancyReason: string | null;
}

/**
 * Encaissement gardé par le back-office : les seuls champs de `CashHandoverPayment` que l'écran
 * affiche (`paymentId` sert de clé de suivi). Tout autre champ reçu, `rideId` compris, est écarté
 * à la lecture (`DriverApi.listCashHandoverPayments`), avant tout affichage.
 */
export type CashPaymentLine = Pick<
  CashHandoverPayment,
  | 'paymentId'
  | 'collectedAt'
  | 'amountDueXof'
  | 'amountXof'
  | 'discrepancyXof'
  | 'discrepancyReason'
>;

/** `components.schemas.CashHandoverPaymentPage`, éléments réduits aux champs affichés. */
export interface CashHandoverPaymentPage extends PageInfo {
  items: CashPaymentLine[];
}

/**
 * `components.schemas.DriverSettings` : deux entiers `int32`, tous les deux obligatoires. Le contrat
 * ne fixe aucune valeur par défaut ni aucune borne haute métier.
 */
export interface DriverSettings {
  /** Préavis de l'alerte d'expiration du permis, en jours. */
  licenseExpiryNoticeDays: number;
  /** Écart admis entre l'ouverture du service et le créneau planifié, en minutes. */
  plannedShiftToleranceMinutes: number;
}

/** Bornes du contrat : `minimum` de chaque champ et `format: int32`. */
export const DRIVER_SETTINGS_LIMITS = {
  licenseExpiryNoticeDaysMin: 1,
  plannedShiftToleranceMinutesMin: 0,
  max: 2_147_483_647,
} as const;

/** Réponse de `updateDriverSettings` et indication d'un rejeu de la réponse mémorisée. */
export interface DriverSettingsSaved {
  readonly settings: DriverSettings;
  /**
   * En-tête `Idempotent-Replayed: true` : réponse mémorisée de la requête d'origine, dont les
   * valeurs ne sont pas forcément celles en vigueur : l'écran les relit par `GET`.
   */
  readonly replayed: boolean;
}
