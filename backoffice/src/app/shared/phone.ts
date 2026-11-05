import { AbstractControl, ValidationErrors } from '@angular/forms';

/** Indicatif du Sénégal : le contrat n'admet que `^\+221[0-9]{9}$` (`PhoneNumber`). */
export const SENEGAL_PREFIX = '+221';

/** Chiffres saisis après l'indicatif : espaces ignorés, `+221` collé en tête accepté. */
export function phoneDigits(value: string): string {
  const compact = value.replace(/\s+/g, '');
  return compact.startsWith(SENEGAL_PREFIX) ? compact.slice(SENEGAL_PREFIX.length) : compact;
}

/** Numéro E.164 du contrat à partir de la saisie (`+221` suivi des 9 chiffres). */
export function toE164(value: string): string {
  return `${SENEGAL_PREFIX}${phoneDigits(value)}`;
}

/**
 * Forme du contrat seulement (9 chiffres après l'indicatif) ; la validité fine reste au serveur
 * (`INVALID_PHONE_NUMBER`). Une valeur vide relève de `required`.
 */
export function phoneValidator(control: AbstractControl): ValidationErrors | null {
  const value: unknown = control.value;
  if (typeof value !== 'string' || value.trim() === '') {
    return null;
  }
  return /^[0-9]{9}$/.test(phoneDigits(value)) ? null : { phone: true };
}
