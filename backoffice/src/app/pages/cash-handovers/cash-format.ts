import { AbstractControl, ValidationErrors } from '@angular/forms';

import { CASH_HANDOVER_STATUSES, Driver, VehicleSummary } from '../../api/driver.models';
import { isExactAmount } from '../../api/pricing.models';
import { BackofficeRole } from '../../auth/roles';

/** Rôles du contrat (`x-roles`) de `listCashHandovers` et `getCashHandover` au back-office. */
export const CASH_HANDOVER_READ_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

/**
 * Rôles du contrat (`x-roles`) de `listCashHandoverPayments` : encaissements en espèces d'une
 * remise, avec leurs écarts et le motif saisi par le chauffeur. Tout autre rôle ne lance pas la
 * lecture et ne voit pas la section.
 */
export const CASH_HANDOVER_PAYMENT_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

/**
 * Rôles du contrat (`x-roles`) de `validateCashHandover` : le gestionnaire de flotte seul. Les
 * autres rôles qui lisent les remises (administrateur) les voient en lecture seule.
 */
export const CASH_HANDOVER_VALIDATE_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER'];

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

/**
 * Véhicule de la remise (`CashHandover.vehicle`, obligatoire depuis 3.4.0), ou `null` si la réponse
 * reçue ne le porte pas : l'écran dit alors « Non disponible » au lieu d'échouer.
 */
export function vehicleOf(handover: {
  readonly vehicle?: VehicleSummary | null;
}): VehicleSummary | null {
  const vehicle = handover.vehicle;
  return vehicle && typeof vehicle.plateNumber === 'string' && vehicle.plateNumber.trim() !== ''
    ? vehicle
    : null;
}

/** Prénom et nom du chauffeur, ou chaîne vide s'il n'est pas connu du back-office. */
export function driverName(driver: Driver | null | undefined): string {
  if (!driver) {
    return '';
  }
  return [driver.firstName, driver.lastName].filter((part) => !!part).join(' ');
}

/** Chiffres seuls, signe moins éventuel (pour dire « au moins 0 » plutôt que « entier »). */
const WHOLE_NUMBER = /^-?\d+$/;

/**
 * Montant remis saisi en francs CFA entiers (`CashHandoverValidation.receivedAmountXof`,
 * `type: integer`, `minimum: 0`). Le champ est un texte : `1900,5`, `19e2`, `1 900` ou
 * `1900 FCFA` sont refusés tels qu'ils sont écrits, sans conversion silencieuse ; au-delà des
 * entiers exacts du navigateur (`Number.MAX_SAFE_INTEGER`), le montant est refusé pour ne jamais
 * envoyer une valeur arrondie.
 */
export function receivedAmountValidator(control: AbstractControl): ValidationErrors | null {
  const raw: unknown = control.value;
  const text =
    typeof raw === 'string' ? raw.trim() : raw === null || raw === undefined ? '' : String(raw);
  if (text === '') {
    return { required: true };
  }
  if (!WHOLE_NUMBER.test(text)) {
    return { integer: true };
  }
  const value = Number(text);
  if (value < 0) {
    return { min: { min: 0, actual: value } };
  }
  if (!Number.isSafeInteger(value)) {
    return { tooLarge: true };
  }
  return null;
}

/** Montant remis valide lu dans le champ (entier exact, positif ou nul), ou `null`. */
export function parseReceivedAmount(value: unknown): number | null {
  const text = typeof value === 'string' ? value.trim() : '';
  if (!/^\d+$/.test(text)) {
    return null;
  }
  const amount = Number(text);
  return Number.isSafeInteger(amount) ? amount : null;
}
