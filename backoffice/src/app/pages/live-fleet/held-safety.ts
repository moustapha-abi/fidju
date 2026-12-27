import { Alert } from '../../api/alert.models';

/** Alerte de sécurité gardée sur le téléphone (`HELD_SAFETY_ALERT`, ADR 0093, proposition 69). */
export function isHeldSafety(alert: Pick<Alert, 'type'>): boolean {
  return alert.type === 'HELD_SAFETY_ALERT';
}

/**
 * Alerte gardée perdue (supprimée à 72 heures, renvoi refusé ou plus gardée) : elle attend un
 * accusé de réception, qui la ferme.
 */
export function isLostHeldSafety(alert: Pick<Alert, 'type' | 'heldSafetyOutcome'>): boolean {
  return (
    isHeldSafety(alert) &&
    (alert.heldSafetyOutcome === 'EXPIRED_ON_PHONE' || alert.heldSafetyOutcome === 'NO_LONGER_HELD')
  );
}

export function heldSafetyCount(alert: Pick<Alert, 'heldActions'>): number {
  return alert.heldActions?.find((entry) => entry.type === 'SAFETY_ALERT')?.count ?? 0;
}
