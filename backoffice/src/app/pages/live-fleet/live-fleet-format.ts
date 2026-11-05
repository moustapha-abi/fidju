import { DRIVER_AVAILABILITIES, DriverAvailability } from '../../api/tracking.models';
import { DriverSummary } from '../../api/ride.models';
import { DISPLAY_TIME_ZONE, formatDakarDateTime } from '../../shared/format.pipes';
import { FleetMarkerState } from './fleet-map-adapter';

/** Texte traduit : clé et paramètres. */
export interface Translated {
  readonly key: string;
  readonly params: Record<string, number>;
}

const CLOCK = new Intl.DateTimeFormat('fr-FR', {
  timeZone: DISPLAY_TIME_ZONE,
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hourCycle: 'h23',
});

const DAY = new Intl.DateTimeFormat('fr-FR', {
  timeZone: DISPLAY_TIME_ZONE,
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
});

function parse(value: string | null | undefined): Date | null {
  if (!value) {
    return null;
  }
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? null : date;
}

/**
 * Heure d'une position dans le fuseau `Africa/Dakar`, à la seconde (`10:42:05`) si elle date du
 * jour à Dakar ; sinon jour et heure au format de la charte (`04/11/2026 · 18:12`). Chaîne vide
 * pour une valeur absente ou illisible.
 */
export function formatPositionTime(value: string | null | undefined, now: Date): string {
  const date = parse(value);
  if (!date) {
    return '';
  }
  if (DAY.format(date) !== DAY.format(now)) {
    return formatDakarDateTime(date);
  }
  return CLOCK.format(date);
}

/**
 * Ancienneté d'une position par rapport à `now` : « à l'instant » (moins d'une seconde, ou heure
 * en avance sur le poste), « il y a 8 s », « il y a 3 min », « il y a 2 h 5 min », « il y a 3 j ».
 * Arrondie à l'unité inférieure. `null` pour une valeur absente ou illisible.
 */
export function positionAge(value: string | null | undefined, now: Date): Translated | null {
  const date = parse(value);
  if (!date) {
    return null;
  }
  const seconds = Math.floor((now.getTime() - date.getTime()) / 1000);
  if (seconds < 1) {
    return { key: 'liveFleet.age.now', params: {} };
  }
  if (seconds < 60) {
    return { key: 'liveFleet.age.seconds', params: { seconds } };
  }
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) {
    return { key: 'liveFleet.age.minutes', params: { minutes } };
  }
  const hours = Math.floor(minutes / 60);
  if (hours < 24) {
    return { key: 'liveFleet.age.hours', params: { hours, minutes: minutes % 60 } };
  }
  return { key: 'liveFleet.age.days', params: { days: Math.floor(hours / 24) } };
}

/** État connu du contrat, ou `UNKNOWN` pour une valeur que ce client ne connaît pas encore. */
export function markerState(availability: DriverAvailability | string): FleetMarkerState {
  return (DRIVER_AVAILABILITIES as readonly string[]).includes(availability)
    ? (availability as DriverAvailability)
    : 'UNKNOWN';
}

/** Clé de traduction de l'état d'un véhicule. */
export function availabilityKey(availability: DriverAvailability | string): string {
  return `liveFleet.state.${markerState(availability)}`;
}

/**
 * Nom du chauffeur tel que `DriverSummary` le fournit au back-office : prénom et nom. Aucun autre
 * champ n'est lu (ni note, ni numéro). `null` sans chauffeur.
 */
export function driverName(driver: DriverSummary | null | undefined): string | null {
  if (!driver) {
    return null;
  }
  const name = [driver.firstName, driver.lastName]
    .map((part) => part?.trim() ?? '')
    .filter(Boolean)
    .join(' ');
  return name || null;
}
