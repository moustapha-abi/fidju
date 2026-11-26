import { AbstractControl, ValidationErrors, ValidatorFn } from '@angular/forms';

import { PAYMENT_SETTINGS_LIMITS } from '../../api/payment.models';

/**
 * Durée de séjour annoncée par la politique de confidentialité publiée : valeur décidée par
 * l'ADR 0061 (point 9). Ce n'est ni une valeur par défaut ni une valeur proposée du formulaire :
 * le champ n'est rempli que par la valeur en vigueur lue dans l'API. Elle sert uniquement à
 * décider si l'enregistrement exige une confirmation explicite (toute autre valeur impose de
 * mettre à jour la politique et le registre des traitements).
 */
export const PUBLISHED_UNPAID_LISTING_DAYS = 90;

/** Chiffres seuls, signe moins éventuel (pour annoncer « au moins 1 » plutôt que « entier »). */
const WHOLE_NUMBER = /^-?\d+$/;

export interface Bounds {
  readonly min: number;
  readonly max: number;
}

/**
 * Entier saisi dans un champ texte, dans les bornes du contrat : `1,5`, `5e2` ou `abc` sont
 * refusés tels qu'ils sont écrits, sans conversion silencieuse. Aucun plafond métier n'est inventé.
 */
export function boundedIntegerValidator(bounds: Bounds): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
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
    if (value < bounds.min) {
      return { min: { min: bounds.min, actual: value } };
    }
    if (value > bounds.max) {
      return { tooLarge: true };
    }
    return null;
  };
}

export const timeoutValidator = boundedIntegerValidator(PAYMENT_SETTINGS_LIMITS.timeout);
export const listingDaysValidator = boundedIntegerValidator(PAYMENT_SETTINGS_LIMITS.listingDays);

/** Valeur valide lue dans le champ, dans les bornes données, ou `null`. */
export function parseBounded(value: unknown, bounds: Bounds): number | null {
  const text = typeof value === 'string' ? value.trim() : '';
  if (!/^\d+$/.test(text)) {
    return null;
  }
  const parsed = Number(text);
  return parsed >= bounds.min && parsed <= bounds.max ? parsed : null;
}
