import { AbstractControl, ValidationErrors } from '@angular/forms';

import { FARE_LIMITS } from '../../api/pricing.models';

/** Chiffres seuls, signe moins éventuel (pour annoncer « au moins 1 » plutôt que « entier »). */
const WHOLE_NUMBER = /^-?\d+$/;

/**
 * Montant saisi en francs CFA entiers (`FareUpdate.priceXof`, `type: integer`, `minimum: 1`).
 * Le champ est un texte : `500,5`, `5e2`, `500 FCFA` ou `abc` sont refusés tels qu'ils sont
 * écrits, sans conversion silencieuse. Aucun plafond métier (aucun dans le contrat) : seule la
 * limite des entiers exacts du navigateur (`Number.MAX_SAFE_INTEGER`) est refusée, pour ne
 * jamais envoyer un montant arrondi.
 */
export function fareAmountValidator(control: AbstractControl): ValidationErrors | null {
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
  if (value < FARE_LIMITS.priceXofMin) {
    return { min: { min: FARE_LIMITS.priceXofMin, actual: value } };
  }
  if (!Number.isSafeInteger(value)) {
    return { tooLarge: true };
  }
  return null;
}

/** Montant valide lu dans le champ, ou `null`. */
export function parseFareAmount(value: unknown): number | null {
  const text = typeof value === 'string' ? value.trim() : '';
  if (!/^\d+$/.test(text)) {
    return null;
  }
  const amount = Number(text);
  return Number.isSafeInteger(amount) && amount >= FARE_LIMITS.priceXofMin ? amount : null;
}
