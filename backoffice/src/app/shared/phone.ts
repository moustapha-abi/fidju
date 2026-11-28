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

/** Numéro sénégalais E.164 du contrat (`PhoneNumber`). */
const SENEGAL_PHONE = /^\+221(\d{2})(\d{3})(\d{2})(\d{2})$/;

/**
 * Numéro E.164 sénégalais lisible au téléphone : `+221 77 000 00 01`. Tout autre texte est rendu
 * tel quel (le serveur reste seul juge de la validité du numéro).
 */
export function formatPhoneNumber(value: string | null | undefined): string {
  if (!value) {
    return '';
  }
  const match = SENEGAL_PHONE.exec(value);
  return match ? `+221 ${match[1]} ${match[2]} ${match[3]} ${match[4]}` : value;
}
