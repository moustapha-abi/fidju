import { AbstractControl, ValidationErrors } from '@angular/forms';

import { DISPATCH_SETTINGS_LIMITS } from '../../api/dispatch-api.service';

/** Chiffres seuls, signe moins éventuel (pour annoncer « au moins 1 » plutôt que « entier »). */
const WHOLE_NUMBER = /^-?\d+$/;

/**
 * Valeur d'un réglage d'attribution (`DispatchSettings`, `type: integer`, `format: int32`,
 * `minimum: 1`). Le champ est un texte : `1,5`, `5e2`, `500 m` ou `abc` sont refusés tels qu'ils
 * sont écrits, sans conversion silencieuse. Seules les bornes du contrat s'appliquent : aucun
 * plafond métier n'est inventé.
 */
export function dispatchSettingValidator(control: AbstractControl): ValidationErrors | null {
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
  if (value < DISPATCH_SETTINGS_LIMITS.min) {
    return { min: { min: DISPATCH_SETTINGS_LIMITS.min, actual: value } };
  }
  if (value > DISPATCH_SETTINGS_LIMITS.max) {
    return { tooLarge: true };
  }
  return null;
}

/** Valeur valide lue dans le champ, ou `null`. */
export function parseDispatchSetting(value: unknown): number | null {
  const text = typeof value === 'string' ? value.trim() : '';
  if (!/^\d+$/.test(text)) {
    return null;
  }
  const parsed = Number(text);
  return parsed >= DISPATCH_SETTINGS_LIMITS.min && parsed <= DISPATCH_SETTINGS_LIMITS.max
    ? parsed
    : null;
}
