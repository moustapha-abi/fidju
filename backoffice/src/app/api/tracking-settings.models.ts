/**
 * Types des paramètres de suivi (tag `tracking` de `docs/api/openapi.yaml`, version 3.18.0,
 * `getTrackingSettings` et `updateTrackingSettings`, L1-TRK-01), recopiés champ pour champ. Le
 * contrat fait foi : toute évolution s'y fait d'abord, puis ici. Il ne fixe aucune valeur par
 * défaut ni aucune borne haute.
 */

/** `components.schemas.DayOfWeek`. */
export type DayOfWeek =
  'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY';

/** Les sept jours, du lundi au dimanche : ordre d'affichage et ordre d'envoi. */
export const DAYS_OF_WEEK: readonly DayOfWeek[] = [
  'MONDAY',
  'TUESDAY',
  'WEDNESDAY',
  'THURSDAY',
  'FRIDAY',
  'SATURDAY',
  'SUNDAY',
];

/** `components.schemas.ReportingIntervals` : trois cadences en secondes (`int32`, minimum 1). */
export interface ReportingIntervals {
  /** En service, hors course. */
  idleSeconds: number;
  /** En course. */
  onRideSeconds: number;
  /** Hors service, pendant les heures d'ouverture. Sans effet pendant le pilote (ADR 0065). */
  offDutySeconds: number;
}

/** `components.schemas.OperatingHoursSlot` : `HH:MM` ; `closesAt` antérieure à `opensAt` passe minuit. */
export interface OperatingHoursSlot {
  /** Au moins un jour, sans doublon. */
  daysOfWeek: DayOfWeek[];
  opensAt: string;
  closesAt: string;
}

/** `components.schemas.OperatingHours` : fuseau `Africa/Dakar` seul, au moins un créneau. */
export interface OperatingHours {
  timeZone: 'Africa/Dakar';
  slots: OperatingHoursSlot[];
}

/** `components.schemas.TrackingSettings` : les cinq valeurs sont toujours envoyées ensemble. */
export interface TrackingSettings {
  reportingIntervals: ReportingIntervals;
  /** Sans effet pendant le pilote (ADR 0065). */
  operatingHours: OperatingHours;
  /** Mètres (`int32`, minimum 1). Sans effet pendant le pilote (ADR 0064 et 0065). */
  offDutyMovementThresholdMeters: number;
  /** Secondes (`int32`, minimum 1). */
  silentTabletThresholdSeconds: number;
  /** Points par lot (`int32`, minimum 1). */
  maxBatchSize: number;
}

/** Bornes du contrat : `format: int32` et `minimum: 1` ; aucune borne haute métier. */
export const TRACKING_INTEGER_LIMITS = { min: 1, max: 2_147_483_647 } as const;

/** Le seul fuseau du contrat (`const: Africa/Dakar`). */
export const OPERATING_TIME_ZONE = 'Africa/Dakar' as const;

/** Réponse de `updateTrackingSettings` et indication d'un rejeu de la réponse mémorisée. */
export interface TrackingSettingsSaved {
  readonly settings: TrackingSettings;
  /** En-tête `Idempotent-Replayed: true` : l'écran relit alors les paramètres par `GET`. */
  readonly replayed: boolean;
}
