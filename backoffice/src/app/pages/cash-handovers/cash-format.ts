import { CASH_HANDOVER_STATUSES, Driver } from '../../api/driver.models';
import { isExactAmount } from '../../api/pricing.models';
import { BackofficeRole } from '../../auth/roles';

/** Rôles du contrat (`x-roles`) de `listCashHandovers` et `getCashHandover` au back-office. */
export const CASH_HANDOVER_READ_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

/** Clé de traduction du statut ; un statut inconnu du client a un libellé fixe. */
export function cashStatusKey(status: string): string {
  return (CASH_HANDOVER_STATUSES as readonly string[]).includes(status)
    ? `cash.status.${status}`
    : 'cash.status.unknown';
}

/** Classe de la pastille du statut : `status-unknown` pour toute valeur hors contrat. */
export function cashStatusClass(status: string): string {
  return (CASH_HANDOVER_STATUSES as readonly string[]).includes(status)
    ? `status-${status}`
    : 'status-unknown';
}

/**
 * Montant en francs CFA entiers reçu du serveur, positif ou nul : valeur exacte seulement (entier
 * décodé sans arrondi). Sinon `null`, et l'écran affiche « Montant non affichable ».
 */
export function cashAmount(value: unknown): number | null {
  return isExactAmount(value) && value >= 0 ? value : null;
}

/** Écart en francs CFA entiers : excédent, manque ou aucun écart. */
export interface Gap {
  /** Clé de traduction : `cash.gap.none`, `cash.gap.surplus` ou `cash.gap.shortfall`. */
  readonly key: string;
  /** Valeur absolue de l'écart, à formater avec `fjInteger`. */
  readonly amount: number;
}

/**
 * Écart signé (montant obtenu moins montant de référence) lu en clair : « Excédent de 200 FCFA »,
 * « Manque de 100 FCFA » ou « Aucun écart ». `null` si l'une des valeurs n'est pas un entier exact.
 */
export function gapOf(value: unknown): Gap | null {
  if (!isExactAmount(value)) {
    return null;
  }
  if (value === 0) {
    return { key: 'cash.gap.none', amount: 0 };
  }
  return value > 0
    ? { key: 'cash.gap.surplus', amount: value }
    : { key: 'cash.gap.shortfall', amount: -value };
}

/**
 * Écart déclaré à l'encaissement : somme des montants déclarés par le chauffeur moins le montant
 * attendu, deux champs de la remise (`declaredAmountXof - expectedAmountXof`). Calcul d'affichage
 * seulement : le montant attendu reste celui du serveur.
 */
export function declaredGap(declared: unknown, expected: unknown): Gap | null {
  const own = cashAmount(declared);
  const reference = cashAmount(expected);
  return own === null || reference === null ? null : gapOf(own - reference);
}

/** Prénom et nom du chauffeur, ou chaîne vide s'il n'est pas connu du back-office. */
export function driverName(driver: Driver | null | undefined): string {
  if (!driver) {
    return '';
  }
  return [driver.firstName, driver.lastName].filter((part) => !!part).join(' ');
}
