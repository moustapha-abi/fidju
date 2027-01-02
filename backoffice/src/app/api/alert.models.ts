/**
 * Types des alertes (tag `tracking` de `docs/api/openapi.yaml`, `listAlerts`, `getAlert`),
 * recopiés champ pour champ : mêmes noms, mêmes champs obligatoires, `null` là où le contrat
 * déclare `[type, 'null']`. Le contrat fait foi : toute évolution s'y fait d'abord, puis ici.
 *
 * Minimisation : `passenger` (passager d'une alerte `SAFETY`) ne reprend que l'identifiant et le
 * nom d'affichage, jamais le numéro de téléphone que `PassengerSummary` permet de porter ;
 * `raisedBy` ne garde que le rôle et le nom d'affichage de l'auteur du déclenchement. Le chauffeur
 * reprend `DriverSummary` sans note ni numéro (`ride.models.ts`).
 */
import { VehicleSummary } from './driver.models';
import { Actor, DateTimeUtc, PageInfo, Uuid } from './fleet.models';
import { DriverSummary, Point } from './ride.models';

/** `components.schemas.AlertType`. */
export type AlertType =
  | 'TABLET_SILENT'
  | 'OUT_OF_ZONE'
  | 'OFF_DUTY_MOVEMENT'
  | 'SAFETY'
  | 'MAINTENANCE_DUE'
  | 'DRIVER_LICENSE_EXPIRING'
  | 'OFF_SCHEDULE_SHIFT'
  | 'HELD_DRIVER_ACTIONS'
  | 'HELD_SAFETY_ALERT'
  | 'PAYMENT_RECONCILIATION_REQUIRED';

/** `components.schemas.HeldSafetyAlertOutcome` : ce qu'est devenue l'alerte de sécurité gardée. */
export type HeldSafetyOutcome = 'SAFETY_ALERT_RECEIVED' | 'EXPIRED_ON_PHONE' | 'NO_LONGER_HELD';

/** `components.schemas.HeldDriverActionType` : une valeur inconnue est lue comme `OTHER`. */
export const HELD_ACTION_TYPES = [
  'SHIFT_OPEN',
  'SHIFT_CLOSE',
  'RIDE_STATUS',
  'HAILED_RIDE',
  'DISPATCH_RESPONSE',
  'CASH_PAYMENT',
  'WAVE_QR_DECLARATION',
  'SAFETY_ALERT',
  'OTHER',
] as const;

export type HeldActionType = (typeof HELD_ACTION_TYPES)[number];

/** `components.schemas.HeldDriverActionCount` : un nombre par type, rien d'autre. */
export interface HeldActionCount {
  type: HeldActionType;
  count: number;
}

/**
 * `components.schemas.AlertStatus` : `OPEN` à traiter, `ACKNOWLEDGED` prise en charge,
 * `RESOLVED` close automatiquement.
 */
export type AlertStatus = 'OPEN' | 'ACKNOWLEDGED' | 'RESOLVED';

/** Statuts d'une alerte encore à suivre (`OPEN` et `ACKNOWLEDGED`, `websocket.md` § 3.3). */
export const ACTIVE_ALERT_STATUSES: readonly AlertStatus[] = ['OPEN', 'ACKNOWLEDGED'];

/**
 * Passager d'une alerte `SAFETY` (`PassengerSummary`) réduit à ce que le back-office affiche :
 * identifiant (absent pour un client sans compte) et nom d'affichage. Le numéro de téléphone n'a
 * volontairement aucune place dans ce type.
 */
export interface SafetyPassenger {
  id: Uuid | null;
  displayName: string | null;
}

/** Auteur du déclenchement d'une alerte `SAFETY` (`Actor`) : rôle et nom d'affichage seuls. */
export type SafetyRaiser = Pick<Actor, 'role' | 'displayName'>;

/** `components.schemas.Alert`, sans les champs listés en tête de fichier. */
export interface Alert {
  id: Uuid;
  type: AlertType;
  status: AlertStatus;
  vehicle?: VehicleSummary | null;
  driver?: DriverSummary | null;
  rideId?: Uuid | null;
  /** Paiement mis en rapprochement (`PAYMENT_RECONCILIATION_REQUIRED`) ; non lu par les écrans. */
  paymentId?: Uuid | null;
  shiftId?: Uuid | null;
  /**
   * Position au déclenchement ; pour une tablette silencieuse, dernière position connue. `null`
   * quand aucune position n'est connue.
   */
  position?: Point | null;
  /** Heure de la mesure de `position` (UTC). */
  positionRecordedAt?: DateTimeUtc | null;
  /** Auteur du déclenchement d'une alerte `SAFETY` (passager ou chauffeur). */
  raisedBy?: SafetyRaiser | null;
  /** Passager de la course, pour une alerte `SAFETY`. */
  passenger?: SafetyPassenger | null;
  createdAt: DateTimeUtc;
  /**
   * `HELD_DRIVER_ACTIONS` : actions encore gardées sur le téléphone. `HELD_SAFETY_ALERT` : la seule
   * entrée `SAFETY_ALERT` (dernières valeurs connues une fois l'alerte perdue).
   */
  heldActions?: HeldActionCount[] | null;
  /** `HELD_DRIVER_ACTIONS`, `HELD_SAFETY_ALERT` : heure de la plus ancienne (alerte) gardée. */
  heldSince?: DateTimeUtc | null;
  /** `HELD_DRIVER_ACTIONS`, `HELD_SAFETY_ALERT` : `heldSince` plus 72 heures. */
  heldExpiresAt?: DateTimeUtc | null;
  /** `HELD_DRIVER_ACTIONS` : actions supprimées à 72 heures, cumulées. */
  expiredActions?: HeldActionCount[] | null;
  /** `HELD_SAFETY_ALERT` : issue, `null` tant que l'alerte est en cours. */
  heldSafetyOutcome?: HeldSafetyOutcome | null;
  acknowledgedAt?: DateTimeUtc | null;
  /**
   * Auteur de la prise en charge (`acknowledgeAlert`) : le back-office n'en affiche que le rôle,
   * jamais l'identifiant ni le nom.
   */
  acknowledgedBy?: Actor | null;
  /**
   * Commentaire facultatif de la prise en charge : texte libre, rendu par l'interpolation
   * d'Angular seule (jamais `innerHTML`), jamais journalisé ni gardé dans le navigateur.
   */
  acknowledgementComment?: string | null;
  resolvedAt?: DateTimeUtc | null;
  /** Heure d'envoi du SMS d'escalade d'une alerte `SAFETY` non accusée à temps. */
  escalatedBySmsAt?: DateTimeUtc | null;
  maintenancePlanId?: Uuid | null;
  /**
   * Nature de l'entretien dû (`MaintenancePlan.label`, 100 caractères au plus) d'une alerte
   * `MAINTENANCE_DUE`, `null` pour les autres types. Libellé actuel du plan au moment de la
   * réponse, rendu à tous les rôles qui voient l'alerte, y compris ceux qui ne lisent pas les
   * plans d'entretien (`OPERATOR`, `SUPPORT`) ; contrat 3.6.0, L1-FLT-02.
   */
  maintenancePlanLabel?: string | null;
  driverDocumentId?: Uuid | null;
  dueOdometerKm?: number | null;
  dueDate?: string | null;
}

/** `components.schemas.AlertPage`. */
export interface AlertPage extends PageInfo {
  items: Alert[];
}

/** `components.schemas.AlertAcknowledgement` : corps facultatif de `acknowledgeAlert`. */
export interface AlertAcknowledgement {
  comment?: string;
}

/** `maxLength` de `AlertAcknowledgement.comment`, compté en caractères Unicode comme le serveur. */
export const ALERT_ACKNOWLEDGEMENT_COMMENT_MAX = 1000;
