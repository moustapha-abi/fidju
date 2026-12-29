import { AbstractControl, ValidationErrors, ValidatorFn } from '@angular/forms';

import { DRIVER_SETTINGS_LIMITS } from '../../api/driver.models';

/** Chiffres seuls, signe moins éventuel (pour annoncer le minimum plutôt que « entier »). */
const WHOLE_NUMBER = /^-?\d+$/;

/**
 * Valeur d'un paramètre du module chauffeurs (`DriverSettings`, `type: integer`, `format: int32`,
 * `minimum` propre au champ). Le champ est un texte : `1,5`, `5e2` ou `abc` sont refusés tels qu'ils
 * sont écrits, sans conversion silencieuse. Seules les bornes du contrat s'appliquent : aucun
 * plafond métier n'est inventé.
 */
export function driverSettingValidator(min: number): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
    const raw: unknown = control.value;
    const text = typeof raw === 'string' ? raw.trim() : '';
    if (text === '') {
      return { required: true };
    }
    if (!WHOLE_NUMBER.test(text)) {
      return { integer: true };
    }
    const value = Number(text);
    if (value < min) {
      return { min: { min, actual: value } };
    }
    if (value > DRIVER_SETTINGS_LIMITS.max) {
      return { tooLarge: true };
    }
    return null;
  };
}

/** Valeur valide lue dans le champ, ou `null`. */
export function parseDriverSetting(value: unknown, min: number): number | null {
  const text = typeof value === 'string' ? value.trim() : '';
  if (!/^\d+$/.test(text)) {
    return null;
  }
  const parsed = Number(text);
  return parsed >= min && parsed <= DRIVER_SETTINGS_LIMITS.max ? parsed : null;
}
