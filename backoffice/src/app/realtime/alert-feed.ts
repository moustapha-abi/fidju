import {
  Alert,
  AlertStatus,
  AlertType,
  HELD_ACTION_TYPES,
  HeldActionCount,
  HeldActionType,
  HeldSafetyOutcome,
} from '../api/alert.models';
import { Actor } from '../api/fleet.models';
import { RealtimeEnvelope } from './realtime.service';

/**
 * Types de `/topic/alerts` qui portent une alerte (`data.alert`, objet `Alert` du contrat ;
 * `docs/api/websocket.md`, section 3.3). Tout autre type est ignoré (section 2).
 */
const ALERT_MESSAGE_TYPES: ReadonlySet<string> = new Set(['ALERT_RAISED', 'ALERT_UPDATED']);

/**
 * Ordre des statuts d'une alerte. Le contrat ne donne aux alertes ni `revision` ni règle de fusion
 * propre (section 2 de `websocket.md`) ; le cycle d'une alerte n'avance que dans un sens :
 * `OPEN`, puis `ACKNOWLEDGED` (`acknowledgeAlert`), puis `RESOLVED` (fermeture automatique), ou
 * `OPEN` puis `RESOLVED` directement. Un état reçu n'est donc jamais plus récent qu'un état d'un
 * statut plus avancé déjà appliqué. C'est l'ordre retenu, à défaut de mieux, tant que le contrat
 * n'en fixe pas d'autre.
 */
const STATUS_RANK: Readonly<Record<AlertStatus, number>> = {
  OPEN: 0,
  ACKNOWLEDGED: 1,
  RESOLVED: 2,
};

/**
 * Rang d'une alerte projetée : le statut d'abord, puis, à statut égal, l'envoi du SMS d'escalade
 * d'une alerte `SAFETY` (`ALERT_UPDATED` à statut inchangé, `websocket.md` § 3.3), qui passe de
 * `null` à une heure et ne revient jamais en arrière. Sans cela, ce message, de même statut que
 * l'alerte affichée, serait pris pour un doublon plus ancien. De même pour l'issue d'une alerte
 * `HELD_SAFETY_ALERT`, acquise une fois connue : un état sans issue est alors plus ancien.
 */
function rankOf(alert: Pick<Alert, 'status' | 'escalatedBySmsAt' | 'heldSafetyOutcome'>): number {
  return (
    STATUS_RANK[alert.status] * 2 + (alert.escalatedBySmsAt || alert.heldSafetyOutcome ? 1 : 0)
  );
}

/**
 * Alerte dont le contenu change à statut égal : les nombres d'une alerte `HELD_DRIVER_ACTIONS`
 * (`ALERT_UPDATED` à chaque signalement du téléphone, `websocket.md` § 3.8). Le contrat ne lui
 * donne pas de `revision` : à statut égal, le dernier message reçu l'emporte (les doublons sont
 * écartés par `messageId`). De même pour le nombre et l'heure d'une alerte `HELD_SAFETY_ALERT`.
 */
function updatedInPlace(alert: Pick<Alert, 'type'>): boolean {
  return alert.type === 'HELD_DRIVER_ACTIONS' || alert.type === 'HELD_SAFETY_ALERT';
}

/** Nombres par type ; `null` si la liste est absente. Entrée illisible écartée, type inconnu lu `OTHER`. */
function heldCountsOf(value: unknown): HeldActionCount[] | null {
  if (!Array.isArray(value)) {
    return null;
  }
  const counts = new Map<HeldActionType, number>();
  for (const entry of value) {
    if (!isRecord(entry) || !isNonEmptyString(entry['type'])) {
      continue;
    }
    const count = entry['count'];
    if (typeof count !== 'number' || !Number.isInteger(count) || count < 1) {
      continue;
    }
    const type = (HELD_ACTION_TYPES as readonly string[]).includes(entry['type'])
      ? (entry['type'] as HeldActionType)
      : 'OTHER';
    counts.set(type, (counts.get(type) ?? 0) + count);
  }
  return Array.from(counts, ([type, count]) => ({ type, count }));
}

/**
 * Issue d'une alerte `HELD_SAFETY_ALERT`. Une valeur inconnue est lue `NO_LONGER_HELD` : l'alerte
 * n'est plus présentée comme en cours, sans affirmer ni réception ni suppression.
 */
function heldOutcomeOf(value: unknown): HeldSafetyOutcome | null {
  if (value === null || value === undefined) {
    return null;
  }
  return value === 'SAFETY_ALERT_RECEIVED' || value === 'EXPIRED_ON_PHONE'
    ? value
    : 'NO_LONGER_HELD';
}

/**
 * Nombre d'alertes de sécurité gardées, seule entrée admise. Une alerte n'est ouverte que si une
 * alerte au moins est gardée : entrée absente ou illisible, on en affiche une plutôt que de cacher
 * la ligne.
 */
function heldSafetyCountsOf(value: unknown): HeldActionCount[] {
  const found = heldCountsOf(value)?.find((entry) => entry.type === 'SAFETY_ALERT');
  return [found ?? { type: 'SAFETY_ALERT', count: 1 }];
}

/** Alerte encore à suivre (`OPEN` ou `ACKNOWLEDGED`). */
export function isActiveAlert(alert: Pick<Alert, 'status'>): boolean {
  return alert.status === 'OPEN' || alert.status === 'ACKNOWLEDGED';
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

function isNonEmptyString(value: unknown): value is string {
  return typeof value === 'string' && value !== '';
}

function isDate(value: unknown): value is string {
  return typeof value === 'string' && !Number.isNaN(Date.parse(value));
}

function optionalDate(value: unknown): string | null {
  return isDate(value) ? value : null;
}

function optionalString(value: unknown): string | null {
  return typeof value === 'string' ? value : null;
}

function optionalNumber(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

const ACTOR_ROLES: readonly Actor['role'][] = [
  'PASSENGER',
  'DRIVER',
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
  'ADMIN',
  'SYSTEM',
];

/** Véhicule : identifiant, immatriculation et numéro ; `null` s'il est absent ou incomplet. */
function vehicleOf(value: unknown): Alert['vehicle'] {
  if (
    !isRecord(value) ||
    !isNonEmptyString(value['id']) ||
    typeof value['plateNumber'] !== 'string'
  ) {
    return null;
  }
  return {
    id: value['id'],
    plateNumber: value['plateNumber'],
    fleetNumber: optionalString(value['fleetNumber']),
  };
}

/** Chauffeur : identifiant, prénom et nom (`DriverSummary` du back-office) ; rien d'autre. */
function driverOf(value: unknown): Alert['driver'] {
  if (
    !isRecord(value) ||
    !isNonEmptyString(value['id']) ||
    typeof value['firstName'] !== 'string'
  ) {
    return null;
  }
  return {
    id: value['id'],
    firstName: value['firstName'],
    lastName: optionalString(value['lastName']),
  };
}

/**
 * Auteur du déclenchement d'une alerte `SAFETY` : rôle et nom d'affichage seuls (jamais
 * l'identifiant du compte).
 */
function raiserOf(value: unknown): Alert['raisedBy'] {
  if (!isRecord(value) || !(ACTOR_ROLES as readonly unknown[]).includes(value['role'])) {
    return null;
  }
  return {
    role: value['role'] as Actor['role'],
    displayName: optionalString(value['displayName']),
  };
}

/**
 * Passager d'une alerte `SAFETY` : identifiant et nom d'affichage seuls. Le numéro de téléphone
 * de `PassengerSummary` n'est jamais lu, même si le serveur en rendait un.
 */
function passengerOf(value: unknown): Alert['passenger'] {
  if (!isRecord(value)) {
    return null;
  }
  return { id: optionalString(value['id']), displayName: optionalString(value['displayName']) };
}

function pointOf(value: unknown): Alert['position'] {
  if (!isRecord(value)) {
    return null;
  }
  const { lat, lng } = value;
  if (
    typeof lat !== 'number' ||
    typeof lng !== 'number' ||
    !Number.isFinite(lat) ||
    !Number.isFinite(lng) ||
    Math.abs(lat) > 90 ||
    Math.abs(lng) > 180
  ) {
    return null;
  }
  return { lat, lng };
}

/** Auteur de la prise en charge : son rôle seul, le seul affiché (ni identifiant, ni nom). */
function acknowledgerOf(value: unknown): Alert['acknowledgedBy'] {
  if (!isRecord(value) || !(ACTOR_ROLES as readonly unknown[]).includes(value['role'])) {
    return null;
  }
  return { role: value['role'] as Actor['role'] };
}

/**
 * Projection d'une alerte reçue (message ou réponse REST) sur les seuls champs que les écrans
 * affichent (minimisation, comme `RideStamp` de « Courses ») :
 *
 * - pour tous les types : identifiant, type, statut, véhicule, heure d'ouverture, heure, rôle de
 *   l'auteur et commentaire de la prise en charge ;
 * - `TABLET_SILENT` : en plus, chauffeur (prénom et nom) et dernière position connue avec son heure ;
 * - `OUT_OF_ZONE` : en plus, premier point hors zone (position et son heure) ; ni chauffeur, ni
 *   course, ni service : la ligne se lit par immatriculation ;
 * - `MAINTENANCE_DUE` : en plus, plan, nature de l'entretien et échéance ;
 * - `DRIVER_LICENSE_EXPIRING` : en plus, chauffeur (prénom et nom) et date d'expiration du permis ;
 *   ni l'identifiant de la pièce ;
 * - `OFF_SCHEDULE_SHIFT` : en plus, chauffeur (prénom et nom) ; ni service ;
 * - `SAFETY` : en plus, chauffeur (prénom et nom), course, position avec son heure, auteur du
 *   déclenchement (rôle et nom d'affichage), passager (identifiant et nom d'affichage) et heure du
 *   SMS d'escalade ;
 * - `HELD_DRIVER_ACTIONS` : en plus, chauffeur (prénom et nom), nombres d'actions gardées et
 *   supprimées par type, heure de la plus ancienne et échéance ; ni service, ni téléphone (ADR
 *   0092, point 2 : ni montant, ni course, ni motif, ni passager).
 * - `HELD_SAFETY_ALERT` : en plus, chauffeur (prénom et nom), nombre d'alertes gardées, heure de la
 *   plus ancienne, échéance et issue ; ni position, ni course, ni passager, ni l'identifiant de
 *   l'alerte réelle.
 * - `REFUND_UNCONFIRMED` : en plus, identifiants de la course et du remboursement ; rien d'autre.
 *
 * Jamais gardés : numéro de téléphone du passager (`SAFETY`), identifiant du compte de l'auteur du
 * déclenchement, identifiant et nom de l'auteur de la prise en charge, service, fermeture. `null` si
 * l'alerte n'est pas d'un des `types` suivis par l'écran, ou si elle sort du contrat
 * (identifiant, type, statut ou heure d'ouverture absents ou invalides).
 */
export function projectAlert(value: unknown, types: readonly AlertType[]): Alert | null {
  if (!isRecord(value)) {
    return null;
  }
  const { id, type, status, createdAt } = value;
  if (
    !isNonEmptyString(id) ||
    !(types as readonly unknown[]).includes(type) ||
    typeof status !== 'string' ||
    !(status in STATUS_RANK) ||
    !isDate(createdAt)
  ) {
    return null;
  }
  const base: Alert = {
    id,
    type: type as AlertType,
    status: status as AlertStatus,
    vehicle: vehicleOf(value['vehicle']),
    createdAt,
    acknowledgedAt: optionalDate(value['acknowledgedAt']),
    acknowledgedBy: acknowledgerOf(value['acknowledgedBy']),
    acknowledgementComment: optionalString(value['acknowledgementComment']),
  };
  if (type === 'TABLET_SILENT') {
    return {
      ...base,
      driver: driverOf(value['driver']),
      position: pointOf(value['position']),
      positionRecordedAt: optionalDate(value['positionRecordedAt']),
    };
  }
  if (type === 'OUT_OF_ZONE') {
    return {
      ...base,
      position: pointOf(value['position']),
      positionRecordedAt: optionalDate(value['positionRecordedAt']),
    };
  }
  if (type === 'HELD_DRIVER_ACTIONS') {
    const heldActions = heldCountsOf(value['heldActions']);
    const expiredActions = heldCountsOf(value['expiredActions']);
    // Listes obligatoires : sans elles, la carte affirmerait à tort que rien n'est gardé.
    if (!heldActions || !expiredActions) {
      return null;
    }
    return {
      ...base,
      driver: driverOf(value['driver']),
      heldActions,
      heldSince: optionalDate(value['heldSince']),
      heldExpiresAt: optionalDate(value['heldExpiresAt']),
      expiredActions,
    };
  }
  if (type === 'HELD_SAFETY_ALERT') {
    return {
      ...base,
      driver: driverOf(value['driver']),
      heldActions: heldSafetyCountsOf(value['heldActions']),
      heldSince: optionalDate(value['heldSince']),
      heldExpiresAt: optionalDate(value['heldExpiresAt']),
      heldSafetyOutcome: heldOutcomeOf(value['heldSafetyOutcome']),
    };
  }
  if (type === 'DRIVER_LICENSE_EXPIRING') {
    return {
      ...base,
      driver: driverOf(value['driver']),
      dueDate: optionalString(value['dueDate']),
    };
  }
  if (type === 'OFF_SCHEDULE_SHIFT') {
    return { ...base, driver: driverOf(value['driver']) };
  }
  if (type === 'REFUND_UNCONFIRMED') {
    return {
      ...base,
      rideId: optionalString(value['rideId']),
      refundId: optionalString(value['refundId']),
    };
  }
  if (type === 'MAINTENANCE_DUE') {
    return {
      ...base,
      maintenancePlanId: optionalString(value['maintenancePlanId']),
      maintenancePlanLabel: optionalString(value['maintenancePlanLabel']),
      dueOdometerKm: optionalNumber(value['dueOdometerKm']),
      dueDate: optionalString(value['dueDate']),
    };
  }
  if (type === 'SAFETY') {
    return {
      ...base,
      driver: driverOf(value['driver']),
      rideId: optionalString(value['rideId']),
      position: pointOf(value['position']),
      positionRecordedAt: optionalDate(value['positionRecordedAt']),
      raisedBy: raiserOf(value['raisedBy']),
      passenger: passengerOf(value['passenger']),
      escalatedBySmsAt: optionalDate(value['escalatedBySmsAt']),
    };
  }
  return base;
}

/**
 * Alerte portée par un message de `/topic/alerts`, projetée (`projectAlert`), ou `null` : autre
 * type de message, alerte d'un type que l'écran ne suit pas, ou contenu hors du contrat.
 */
export function alertFromMessage(
  message: RealtimeEnvelope,
  types: readonly AlertType[],
): Alert | null {
  if (!ALERT_MESSAGE_TYPES.has(message.type)) {
    return null;
  }
  return projectAlert(message.data['alert'], types);
}

/** Effet d'une alerte reçue sur la liste affichée. */
export interface AlertFeedOutcome {
  readonly items: readonly Alert[];
  /** `none` : rien à changer (alerte close et absente de la liste). */
  readonly change: 'none' | 'added' | 'updated' | 'removed';
}

/**
 * Nouvelle alerte placée par heure d'ouverture, la liste allant de la plus récente à la plus
 * ancienne comme `listAlerts` : avant la première alerte plus ancienne, sinon à la fin. L'ordre
 * des alertes déjà affichées (celui du serveur) n'est pas touché.
 */
function insertByNewest(items: readonly Alert[], alert: Alert): Alert[] {
  const created = Date.parse(alert.createdAt);
  const at = items.findIndex((item) => Date.parse(item.createdAt) < created);
  return at < 0 ? [...items, alert] : [...items.slice(0, at), alert, ...items.slice(at)];
}

/**
 * Applique une alerte reçue, déjà retenue par `AlertFeed.accept` ou `AlertFeed.remember`, à la
 * liste affichée : une alerte close (`RESOLVED`) sort de la liste ; une alerte affichée est
 * remplacée (prise en charge : statut, heure, rôle de l'auteur, commentaire) ; une nouvelle alerte
 * à suivre prend sa place par heure d'ouverture.
 */
export function applyAlert(items: readonly Alert[], alert: Alert): AlertFeedOutcome {
  const index = items.findIndex((item) => item.id === alert.id);
  if (!isActiveAlert(alert)) {
    return index < 0
      ? { items, change: 'none' }
      : { items: items.filter((_, at) => at !== index), change: 'removed' };
  }
  if (index >= 0) {
    return { items: items.map((item, at) => (at === index ? alert : item)), change: 'updated' };
  }
  return { items: insertByNewest(items, alert), change: 'added' };
}

/** Nombre d'alertes dont le dernier statut connu est gardé (`AlertFeed`). */
export const KNOWN_ALERTS_LIMIT = 500;

/**
 * Fusion des alertes d'un écran (règle de fusion de `docs/api/websocket.md`, section 2, appliquée
 * aux alertes ; resynchronisation, section 5). Pour chaque alerte, le dernier statut appliqué est
 * gardé, quelle que soit sa provenance (message ou réponse REST), y compris pour une alerte close :
 *
 * 1. un doublon (`messageId`) est déjà écarté par `RealtimeService` ;
 * 2. un message dont le statut est plus avancé que le statut connu, ou d'une alerte inconnue, est
 *    appliqué ; un message d'un statut égal ou moins avancé est ignoré (plus ancien, ou identique) ;
 * 3. une réponse REST est appliquée si son statut est au moins aussi avancé que le statut connu :
 *    à statut égal, elle est prise telle quelle (elle porte le libellé actuel du plan d'entretien,
 *    qui change sans message, contrat 3.6.0) ; plus ancienne, elle garde l'alerte déjà affichée,
 *    ou la retire si elle est close.
 *
 * Une réponse REST est l'état du serveur au moment de la lecture : une alerte affichée qu'elle ne
 * contient plus en sort (sa fermeture a pu être perdue pendant une coupure, que le courtier ne
 * rejoue pas), sauf si un message l'a fait apparaître ou changer pendant la lecture
 * (`beginRead`), après le départ de la requête.
 *
 * Minimisation : seuls l'identifiant et le statut sont gardés ici, en mémoire de l'écran, jamais
 * dans le navigateur, et pour au plus `KNOWN_ALERTS_LIMIT` alertes ; les alertes reçues pendant une
 * lecture le sont sous leur projection (`projectAlert`) jusqu'à la réponse. Rien n'est écrit dans
 * la console.
 */
export class AlertFeed {
  private readonly ranks = new Map<string, number>();
  /** Alertes retenues depuis le départ de la lecture en cours ; `null` hors lecture. */
  private sinceRead: Map<string, Alert> | null = null;

  constructor(
    private readonly types: readonly AlertType[],
    private readonly limit = KNOWN_ALERTS_LIMIT,
  ) {}

  get size(): number {
    return this.ranks.size;
  }

  /**
   * Message de `/topic/alerts` : l'alerte projetée si elle est à appliquer (règle 2), sinon `null`
   * (autre type, type non suivi, contenu hors contrat, état plus ancien ou identique).
   */
  accept(message: RealtimeEnvelope): Alert | null {
    const alert = alertFromMessage(message, this.types);
    if (!alert) {
      return null;
    }
    const known = this.ranks.get(alert.id);
    if (
      known !== undefined &&
      (updatedInPlace(alert) ? known > rankOf(alert) : known >= rankOf(alert))
    ) {
      return null;
    }
    this.touch(alert.id, rankOf(alert));
    this.sinceRead?.set(alert.id, alert);
    return alert;
  }

  /**
   * Alerte rendue par une action (`acknowledgeAlert`) : projetée et retenue si elle est au moins
   * aussi avancée que l'état connu (règle 3), sinon `null`.
   */
  remember(value: Alert): Alert | null {
    const alert = projectAlert(value, this.types);
    if (!alert) {
      return null;
    }
    const known = this.ranks.get(alert.id);
    // Contenu qui change à statut égal : un message déjà appliqué peut être plus récent que la
    // réponse de l'action.
    if (
      known !== undefined &&
      (updatedInPlace(alert) ? known >= rankOf(alert) : known > rankOf(alert))
    ) {
      return null;
    }
    this.touch(alert.id, rankOf(alert));
    return alert;
  }

  /** Lecture REST partie : les messages retenus jusqu'à sa réponse lui seront ajoutés. */
  beginRead(): void {
    this.sinceRead = new Map();
  }

  /** Lecture abandonnée ou en échec. */
  endRead(): void {
    this.sinceRead = null;
  }

  /**
   * Réponse REST rapprochée des états connus (règle 3), puis des alertes retenues pendant la
   * lecture et absentes de la réponse (apparues après son départ). `shown` : liste affichée au
   * moment de la réponse, pour garder une alerte plus avancée que la réponse.
   */
  reconcile(response: readonly Alert[], shown: readonly Alert[]): Alert[] {
    const fresher = new Map(shown.map((alert) => [alert.id, alert]));
    const received = this.sinceRead ?? new Map<string, Alert>();
    for (const [id, alert] of received) {
      fresher.set(id, alert);
    }
    this.sinceRead = null;
    let kept: Alert[] = [];
    const answered = new Set<string>();
    for (const raw of response) {
      const alert = projectAlert(raw, this.types);
      if (!alert) {
        continue;
      }
      answered.add(alert.id);
      const known = this.ranks.get(alert.id);
      if (known === undefined || known <= rankOf(alert)) {
        // Message reçu pendant la lecture, au même statut : gardé s'il porte d'autres nombres.
        const pushed = updatedInPlace(alert) ? received.get(alert.id) : undefined;
        this.touch(alert.id, rankOf(alert));
        kept.push(pushed && rankOf(pushed) === rankOf(alert) ? pushed : alert);
        continue;
      }
      // Réponse plus ancienne qu'un état déjà appliqué : l'état appliqué reste.
      const newer = fresher.get(alert.id);
      if (newer !== undefined && rankOf(newer) === known) {
        kept.push(newer);
      }
    }
    kept = kept.filter(isActiveAlert);
    for (const alert of received.values()) {
      if (
        !answered.has(alert.id) &&
        isActiveAlert(alert) &&
        this.ranks.get(alert.id) === rankOf(alert)
      ) {
        kept = insertByNewest(kept, alert);
      }
    }
    return kept;
  }

  /** Plus rien n'est gardé (destruction de l'écran). */
  clear(): void {
    this.ranks.clear();
    this.sinceRead = null;
  }

  private touch(id: string, rank: number): void {
    this.ranks.delete(id);
    this.ranks.set(id, rank);
    if (this.ranks.size > this.limit) {
      const oldest = this.ranks.keys().next().value;
      if (oldest !== undefined) {
        this.ranks.delete(oldest);
      }
    }
  }
}
