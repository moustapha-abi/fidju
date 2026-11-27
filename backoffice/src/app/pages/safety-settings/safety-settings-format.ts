import { AbstractControl, ValidationErrors } from '@angular/forms';

import { SAFETY_TIMEOUT_LIMITS } from '../../api/safety-api.service';
import { phoneDigits, SENEGAL_PREFIX } from '../../shared/phone';

const WHOLE_NUMBER = /^-?\d+$/;

/**
 * Délai d'escalade (`SafetySettings.acknowledgementTimeoutSeconds`, `integer`, `int32`,
 * `minimum: 1`). Le champ est un texte : `1,5`, `5e2` ou `abc` sont refusés tels qu'ils sont
 * écrits. Seules les bornes du contrat s'appliquent : aucun plafond métier n'est inventé.
 */
export function timeoutValidator(control: AbstractControl): ValidationErrors | null {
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
  if (value < SAFETY_TIMEOUT_LIMITS.min) {
    return { min: { min: SAFETY_TIMEOUT_LIMITS.min, actual: value } };
  }
  if (value > SAFETY_TIMEOUT_LIMITS.max) {
    return { tooLarge: true };
  }
  return null;
}

/** Délai valide lu dans le champ, ou `null`. */
export function parseTimeout(value: unknown): number | null {
  const text = typeof value === 'string' ? value.trim() : '';
  if (!/^\d+$/.test(text)) {
    return null;
  }
  const parsed = Number(text);
  return parsed >= SAFETY_TIMEOUT_LIMITS.min && parsed <= SAFETY_TIMEOUT_LIMITS.max ? parsed : null;
}

/** Ligne de numéro : obligatoire, puis 9 chiffres après l'indicatif (`PhoneNumber`). */
export function escalationPhoneValidator(control: AbstractControl): ValidationErrors | null {
  const value: unknown = control.value;
  if (typeof value !== 'string' || value.trim() === '') {
    return { required: true };
  }
  return /^[0-9]{9}$/.test(phoneDigits(value)) ? null : { phone: true };
}

/** Numéro au format du contrat (`+221` et 9 chiffres) lu dans une ligne valide, ou `null`. */
export function parseEscalationPhone(value: unknown): string | null {
  if (typeof value !== 'string') {
    return null;
  }
  const digits = phoneDigits(value);
  return /^[0-9]{9}$/.test(digits) ? `${SENEGAL_PREFIX}${digits}` : null;
}

/**
 * Indices des lignes dont le numéro est déjà présent plus haut dans la liste (le contrat refuse
 * un numéro présent deux fois : `uniqueItems`). Seules les lignes au format valide se comparent.
 */
export function duplicateIndexes(values: readonly string[]): ReadonlySet<number> {
  const seen = new Set<string>();
  const duplicates = new Set<number>();
  values.forEach((value, index) => {
    const phone = parseEscalationPhone(value);
    if (phone === null) {
      return;
    }
    if (seen.has(phone)) {
      duplicates.add(index);
    }
    seen.add(phone);
  });
  return duplicates;
}
