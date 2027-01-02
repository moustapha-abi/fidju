import { Alert, ALERT_ACKNOWLEDGEMENT_COMMENT_MAX, AlertType } from '../../api/alert.models';
import { BackofficeRole } from '../../auth/roles';
import { isHeldSafety, isLostHeldSafety } from '../live-fleet/held-safety';

/**
 * Rôles du contrat (`x-roles`) de `acknowledgeAlert` : opérateur d'exploitation, gestionnaire de
 * flotte, administrateur. Le support lit les alertes mais ne les prend pas en charge (il
 * recevrait `403`) : le bouton ne lui est pas proposé. Ce n'est qu'un confort d'affichage : l'API
 * reste la seule garantie, et elle restreint encore certains types (`404` pour un rôle qui ne
 * peut pas accuser ce type).
 */
export const ALERT_ACKNOWLEDGE_ROLES: readonly BackofficeRole[] = [
  'OPERATOR',
  'FLEET_MANAGER',
  'ADMIN',
];

/**
 * Types d'alerte qui ont un texte d'introduction propre (`alertAck.intro.*`) : la fermeture
 * automatique y est écrite telle que le contrat la décrit (`acknowledgeAlert`). Les autres types
 * n'ont pas encore de volet de prise en charge ; ils reçoivent le texte sans fermeture. Pour une
 * alerte de sécurité, le texte dit ce que le contrat dit : l'accusé arrête l'escalade par SMS.
 */
const INTRO_TYPES: readonly AlertType[] = [
  'TABLET_SILENT',
  'MAINTENANCE_DUE',
  'SAFETY',
  'OUT_OF_ZONE',
  'DRIVER_LICENSE_EXPIRING',
  'OFF_SCHEDULE_SHIFT',
  'PAYMENT_RECONCILIATION_REQUIRED',
];

/**
 * Alerte de sécurité : l'accusé de réception arrête l'escalade par SMS (`acknowledgeAlert`), la
 * consigne « Ne notez aucun détail médical » s'affiche sous le champ (issue #59, constat C25), et
 * le volet parle d'accusé de réception (charte : bouton « Accuser réception »).
 */
export function isSafetyAlert(alert: Pick<Alert, 'type'>): boolean {
  return alert.type === 'SAFETY';
}

/**
 * Paiement Wave à rapprocher : accusé par le support seul, qui ferme l'alerte (`acknowledgeAlert`,
 * question 159). Le volet porte sa propre consigne et ses propres messages, et propose
 * « Réessayer » tant qu'un nouvel envoi peut aboutir (pas après un refus définitif).
 */
export function isReconciliationAlert(alert: Pick<Alert, 'type'>): boolean {
  return alert.type === 'PAYMENT_RECONCILIATION_REQUIRED';
}

/**
 * Actions gardées dont une partie a été supprimée à 72 heures : le volet parle d'accusé de
 * réception, et cet accusé ferme l'alerte si plus rien n'est gardé (`acknowledgeAlert`).
 */
export function hasExpiredActions(alert: Pick<Alert, 'type' | 'expiredActions'>): boolean {
  return alert.type === 'HELD_DRIVER_ACTIONS' && (alert.expiredActions?.length ?? 0) > 0;
}

/** Clé du texte d'introduction du volet de prise en charge, selon le type de l'alerte. */
export function acknowledgementIntroKey(alert: Alert): string {
  if (isHeldSafety(alert)) {
    return isLostHeldSafety(alert) ? 'alertAck.intro.heldSafetyLost' : 'alertAck.intro.heldSafety';
  }
  if (alert.type === 'HELD_DRIVER_ACTIONS') {
    if (!hasExpiredActions(alert)) {
      return 'alertAck.intro.heldKept';
    }
    return alert.heldActions?.length
      ? 'alertAck.intro.heldExpiredKept'
      : 'alertAck.intro.heldExpiredOnly';
  }
  return INTRO_TYPES.includes(alert.type) ? `alertAck.intro.${alert.type}` : 'alertAck.intro.other';
}

/** Rôles d'auteur traduits (`alertAck.actorRole.*`) ; tout autre rôle s'affiche « inconnu ». */
const ACTOR_ROLES = [
  'PASSENGER',
  'DRIVER',
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
  'ADMIN',
  'SYSTEM',
] as const;

/**
 * Caractère de contrôle refusé par le serveur dans le commentaire (U+0000 à U+001F et U+007F à
 * U+009F), sauf la tabulation et les fins de ligne : même contrôle que `AlertAcknowledgement`
 * dans le cœur.
 */
function isRefusedControl(codePoint: number): boolean {
  if (codePoint === 0x09 || codePoint === 0x0a || codePoint === 0x0d) {
    return false;
  }
  return codePoint <= 0x1f || (codePoint >= 0x7f && codePoint <= 0x9f);
}

/**
 * Longueur d'un commentaire comme le serveur la compte (`maxLength` du contrat, en caractères
 * Unicode) : un émoji compte pour un caractère, pas pour deux.
 */
export function commentLength(text: string): number {
  return Array.from(text).length;
}

/** Ce qui empêche l'envoi du commentaire, ou `null`. Un commentaire vide est admis. */
export type CommentProblem = 'tooLong' | 'controlCharacter' | null;

export function commentProblem(text: string): CommentProblem {
  if (commentLength(text) > ALERT_ACKNOWLEDGEMENT_COMMENT_MAX) {
    return 'tooLong';
  }
  return Array.from(text).some((char) => isRefusedControl(char.codePointAt(0) ?? 0))
    ? 'controlCharacter'
    : null;
}

/** Clé de traduction du rôle de l'auteur de la prise en charge (jamais son nom ni son identifiant). */
export function acknowledgerRoleKey(alert: Alert): string | null {
  const role = alert.acknowledgedBy?.role;
  if (!role) {
    return null;
  }
  return (ACTOR_ROLES as readonly string[]).includes(role)
    ? `alertAck.actorRole.${role}`
    : 'alertAck.actorRole.unknown';
}

/** Commentaire de la prise en charge à afficher, ou `null` s'il n'y en a pas. */
export function acknowledgementComment(alert: Alert): string | null {
  const comment = alert.acknowledgementComment;
  return typeof comment === 'string' && comment.trim() !== '' ? comment : null;
}
