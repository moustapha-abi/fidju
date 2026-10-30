import { Pipe, PipeTransform } from '@angular/core';
import { AbstractControl, ValidationErrors } from '@angular/forms';

import { FARE_LIMITS, isExactAmount } from '../../api/pricing.models';
import { IntegerPipe } from '../../shared/format.pipes';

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

/** Texte d'un montant reçu : clé de traduction et paramètres. */
export interface FareAmountText {
  readonly key: string;
  readonly params: Readonly<Record<string, string>>;
}

const INTEGER = new IntegerPipe();

/** Seul texte d'un montant reçu du serveur : « 500 FCFA », ou « Montant non affichable ». */
export const UNAVAILABLE_AMOUNT: FareAmountText = { key: 'pricing.amountUnavailable', params: {} };

/**
 * Montant reçu du serveur, affiché en FCFA s'il est exact ; sinon un texte fixe, jamais une
 * valeur arrondie par le décodage JSON (voir `isExactAmount`).
 */
export function fareAmountText(value: unknown): FareAmountText {
  return isExactAmount(value)
    ? { key: 'pricing.amount', params: { amount: INTEGER.transform(value) } }
    : UNAVAILABLE_AMOUNT;
}

/** Tube d'affichage de tout montant reçu (tarif, historique, confirmation). */
@Pipe({ name: 'fjFareAmount' })
export class FareAmountPipe implements PipeTransform {
  transform(value: unknown): FareAmountText {
    return fareAmountText(value);
  }
}
