import { AbstractControl, ValidationErrors } from '@angular/forms';

import { dakarDateTimeUtc, dakarDayStartUtc } from './dakar-time';

/** Nombre entier (le contrat déclare `type: integer`). Une valeur vide relève de `required`. */
export function integerValidator(control: AbstractControl): ValidationErrors | null {
  const value: unknown = control.value;
  if (value === null || value === undefined || value === '') {
    return null;
  }
  return Number.isInteger(Number(value)) ? null : { integer: true };
}

/** Texte obligatoire non réduit à des espaces (`minLength: 1` du contrat, après nettoyage). */
export function trimmed(control: AbstractControl): ValidationErrors | null {
  const value: unknown = control.value;
  return typeof value === 'string' && value.length > 0 && value.trim().length === 0
    ? { required: true }
    : null;
}

/**
 * Texte qui ne commence ni ne finit par une espace (identifiant enregistré à l'identique, comme le
 * matricule d'un chauffeur). Une valeur vide relève de `required`.
 */
export function noEdgeSpaces(control: AbstractControl): ValidationErrors | null {
  const value: unknown = control.value;
  return typeof value === 'string' && value.length > 0 && value !== value.trim()
    ? { edgeSpaces: true }
    : null;
}

/**
 * Entier au plus égal à `max` (`format: int32`, ou limite des entiers exacts du navigateur pour
 * `format: int64`) : au-delà, `tooLarge`.
 */
export function maxInteger(max: number): (control: AbstractControl) => ValidationErrors | null {
  return (control) => {
    const value: unknown = control.value;
    if (value === null || value === undefined || value === '') {
      return null;
    }
    return Number(value) > max ? { tooLarge: true } : null;
  };
}

/** Jour civil `AAAA-MM-JJ` existant (champ `type="date"`). Une valeur vide est admise. */
export function calendarDayValidator(control: AbstractControl): ValidationErrors | null {
  const value: unknown = control.value;
  if (value === null || value === undefined || value === '') {
    return null;
  }
  return typeof value === 'string' && dakarDayStartUtc(value) !== null ? null : { day: true };
}

/** Date et heure `AAAA-MM-JJTHH:MM` existantes (champ `type="datetime-local"`). Vide admis. */
export function dateTimeValidator(control: AbstractControl): ValidationErrors | null {
  const value: unknown = control.value;
  if (value === null || value === undefined || value === '') {
    return null;
  }
  return typeof value === 'string' && dakarDateTimeUtc(value) !== null ? null : { dateTime: true };
}

/**
 * Fin postérieure au début, deux champs `datetime-local` saisis à l'heure de Dakar : posé sur le
 * champ de fin, qui doit être revalidé quand le début change. Une saisie vide ou illisible relève
 * des autres validateurs.
 */
export function endAfterStart(
  startControlName: string,
): (control: AbstractControl) => ValidationErrors | null {
  return (control) => {
    const start: unknown = control.parent?.get(startControlName)?.value;
    const end: unknown = control.value;
    const startUtc = typeof start === 'string' ? dakarDateTimeUtc(start) : null;
    const endUtc = typeof end === 'string' ? dakarDateTimeUtc(end) : null;
    if (!startUtc || !endUtc) {
      return null;
    }
    return Date.parse(endUtc) > Date.parse(startUtc) ? null : { endBeforeStart: true };
  };
}

/** Message de validation à afficher sous un champ : clé de `fr.json` et paramètres. */
export interface ValidationMessage {
  readonly key: string;
  readonly params?: Record<string, unknown>;
}

export function validationMessage(control: AbstractControl): ValidationMessage | null {
  const errors = control.errors;
  if (!errors || !(control.touched || control.dirty)) {
    return null;
  }
  if (errors['required']) return { key: 'form.required' };
  if (errors['maxlength'])
    return { key: 'form.maxLength', params: { max: errors['maxlength'].requiredLength } };
  if (errors['integer']) return { key: 'form.integer' };
  if (errors['min']) return { key: 'form.min', params: { min: errors['min'].min } };
  if (errors['tooLarge']) return { key: 'form.tooLarge' };
  if (errors['pattern']) return { key: 'form.imei' };
  if (errors['day']) return { key: 'form.day' };
  if (errors['dateTime']) return { key: 'form.dateTime' };
  if (errors['endBeforeStart']) return { key: 'form.endBeforeStart' };
  if (errors['time']) return { key: 'form.time' };
  if (errors['phone']) return { key: 'form.phone' };
  if (errors['email']) return { key: 'form.email' };
  if (errors['edgeSpaces']) return { key: 'form.edgeSpaces' };
  return { key: 'form.invalid' };
}
