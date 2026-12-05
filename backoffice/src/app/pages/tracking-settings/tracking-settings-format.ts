import { AbstractControl, ValidationErrors } from '@angular/forms';

import {
  DAYS_OF_WEEK,
  DayOfWeek,
  OPERATING_TIME_ZONE,
  OperatingHoursSlot,
  TRACKING_INTEGER_LIMITS,
  TrackingSettings,
} from '../../api/tracking-settings.models';

const WHOLE_NUMBER = /^-?\d+$/;
/** `components.schemas.LocalTime` : `HH:MM`, 24 h. */
const LOCAL_TIME = /^([01][0-9]|2[0-3]):[0-5][0-9]$/;

/**
 * Entier du contrat (`integer`, `format: int32`, `minimum: 1`). Le champ est un texte : `1,5`,
 * `5e2` ou `abc` sont refusés tels qu'ils sont écrits. Seules les bornes du contrat s'appliquent :
 * aucun plafond métier n'est inventé.
 */
export function positiveIntegerValidator(control: AbstractControl): ValidationErrors | null {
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
  if (value < TRACKING_INTEGER_LIMITS.min) {
    return { min: { min: TRACKING_INTEGER_LIMITS.min, actual: value } };
  }
  if (value > TRACKING_INTEGER_LIMITS.max) {
    return { tooLarge: true };
  }
  return null;
}

/** Entier valide lu dans le champ, ou `null`. */
export function parsePositiveInteger(value: unknown): number | null {
  const text = typeof value === 'string' ? value.trim() : '';
  if (!/^\d+$/.test(text)) {
    return null;
  }
  const parsed = Number(text);
  return parsed >= TRACKING_INTEGER_LIMITS.min && parsed <= TRACKING_INTEGER_LIMITS.max
    ? parsed
    : null;
}

/** Heure `HH:MM` (24 h) : obligatoire, puis conforme à `LocalTime`. */
export function localTimeValidator(control: AbstractControl): ValidationErrors | null {
  const raw: unknown = control.value;
  const text = typeof raw === 'string' ? raw.trim() : '';
  if (text === '') {
    return { required: true };
  }
  return LOCAL_TIME.test(text) ? null : { time: true };
}

/** Heure `HH:MM` valide lue dans le champ, ou `null`. */
export function parseLocalTime(value: unknown): string | null {
  const text = typeof value === 'string' ? value.trim() : '';
  return LOCAL_TIME.test(text) ? text : null;
}

/** Jours d'un créneau : au moins un (`minItems: 1`). */
export function daysValidator(control: AbstractControl): ValidationErrors | null {
  const value: unknown = control.value;
  return Array.isArray(value) && value.length > 0 ? null : { days: true };
}

/** Jours dans l'ordre de la semaine (lundi d'abord), sans doublon. */
export function sortedDays(days: readonly DayOfWeek[]): DayOfWeek[] {
  return DAYS_OF_WEEK.filter((day) => days.includes(day));
}

/** Vrai si un jour figure deux fois (`uniqueItems` de `daysOfWeek`). */
export function hasDuplicateDays(days: readonly DayOfWeek[]): boolean {
  return new Set(days).size !== days.length;
}

/**
 * Mêmes contrôles que le schéma `TrackingSettings` (refusés par le serveur en
 * `400 VALIDATION_ERROR`) : cinq valeurs entières de 1 à 2 147 483 647, au moins un créneau,
 * au moins un jour par créneau et aucun en double, heures `HH:MM`, fuseau `Africa/Dakar`.
 * Aucune borne haute métier ni aucun ordre entre les cadences. Dernier garde-fou avant l'envoi.
 */
export function isValidTrackingSettings(settings: TrackingSettings): boolean {
  const integers = [
    settings.reportingIntervals.idleSeconds,
    settings.reportingIntervals.onRideSeconds,
    settings.reportingIntervals.offDutySeconds,
    settings.offDutyMovementThresholdMeters,
    settings.silentTabletThresholdSeconds,
    settings.maxBatchSize,
  ];
  const integersValid = integers.every(
    (value) =>
      Number.isInteger(value) &&
      value >= TRACKING_INTEGER_LIMITS.min &&
      value <= TRACKING_INTEGER_LIMITS.max,
  );
  const hours = settings.operatingHours;
  return (
    integersValid &&
    hours.timeZone === OPERATING_TIME_ZONE &&
    hours.slots.length >= 1 &&
    hours.slots.every(isValidSlot)
  );
}

function isValidSlot(slot: OperatingHoursSlot): boolean {
  return (
    slot.daysOfWeek.length >= 1 &&
    !hasDuplicateDays(slot.daysOfWeek) &&
    LOCAL_TIME.test(slot.opensAt) &&
    LOCAL_TIME.test(slot.closesAt)
  );
}

/** Forme canonique (jours dans l'ordre de la semaine) pour comparer des paramètres. */
export function canonicalSettings(settings: TrackingSettings): TrackingSettings {
  return {
    reportingIntervals: {
      idleSeconds: settings.reportingIntervals.idleSeconds,
      onRideSeconds: settings.reportingIntervals.onRideSeconds,
      offDutySeconds: settings.reportingIntervals.offDutySeconds,
    },
    operatingHours: {
      timeZone: OPERATING_TIME_ZONE,
      slots: settings.operatingHours.slots.map((slot) => ({
        daysOfWeek: sortedDays(slot.daysOfWeek),
        opensAt: slot.opensAt,
        closesAt: slot.closesAt,
      })),
    },
    offDutyMovementThresholdMeters: settings.offDutyMovementThresholdMeters,
    silentTabletThresholdSeconds: settings.silentTabletThresholdSeconds,
    maxBatchSize: settings.maxBatchSize,
  };
}
