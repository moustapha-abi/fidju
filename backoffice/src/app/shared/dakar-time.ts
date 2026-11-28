import { DISPLAY_TIME_ZONE } from './format.pipes';

/** Jour civil saisi dans un champ `type="date"` : `AAAA-MM-JJ`. */
const DAY = /^(\d{4})-(\d{2})-(\d{2})$/;

const ZONE_PARTS = new Intl.DateTimeFormat('en-US', {
  timeZone: DISPLAY_TIME_ZONE,
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hourCycle: 'h23',
});

/** Décalage du fuseau d'affichage par rapport à l'UTC à un instant donné, en millisecondes. */
function zoneOffsetMs(instant: number): number {
  const parts = Object.fromEntries(
    ZONE_PARTS.formatToParts(new Date(instant)).map((part) => [part.type, part.value]),
  ) as Record<string, string>;
  const asUtc = Date.UTC(
    Number(parts['year']),
    Number(parts['month']) - 1,
    Number(parts['day']),
    Number(parts['hour']),
    Number(parts['minute']),
    Number(parts['second']),
  );
  return asUtc - Math.floor(instant / 1000) * 1000;
}

function parseDay(day: string): [number, number, number] | null {
  const match = DAY.exec(day);
  if (!match) {
    return null;
  }
  const [year, month, date] = [Number(match[1]), Number(match[2]), Number(match[3])];
  const check = new Date(Date.UTC(year, month - 1, date));
  if (
    check.getUTCFullYear() !== year ||
    check.getUTCMonth() !== month - 1 ||
    check.getUTCDate() !== date
  ) {
    return null;
  }
  return [year, month, date];
}

/**
 * Instant UTC (RFC 3339) du début d'un jour civil dans le fuseau `Africa/Dakar`, quel que soit le
 * fuseau du poste. `offsetDays` décale le jour (1 : début du lendemain). `null` pour un jour
 * illisible.
 */
export function dakarDayStartUtc(day: string, offsetDays = 0): string | null {
  const parsed = parseDay(day);
  if (!parsed) {
    return null;
  }
  const [year, month, date] = parsed;
  const wallClock = Date.UTC(year, month - 1, date + offsetDays);
  let instant = wallClock - zoneOffsetMs(wallClock);
  // Second passage : décalage relu à l'instant trouvé (changement d'heure éventuel du fuseau).
  instant = wallClock - zoneOffsetMs(instant);
  return new Date(instant).toISOString();
}

/** Jour civil `AAAA-MM-JJ` d'un instant dans le fuseau `Africa/Dakar` (valeur d'un champ date). */
export function dakarDay(instant: number): string {
  const parts = Object.fromEntries(
    ZONE_PARTS.formatToParts(new Date(instant)).map((part) => [part.type, part.value]),
  ) as Record<string, string>;
  return `${parts['year']}-${parts['month']}-${parts['day']}`;
}

/** Date et heure saisies dans un champ `type="datetime-local"` : `AAAA-MM-JJTHH:MM`. */
const LOCAL_DATE_TIME = /^(\d{4}-\d{2}-\d{2})T(\d{2}):(\d{2})$/;

/**
 * Instant UTC (RFC 3339) d'une date et d'une heure saisies à l'heure de Dakar (champ
 * `datetime-local`), quel que soit le fuseau du poste. `null` pour une saisie illisible.
 */
export function dakarDateTimeUtc(value: string): string | null {
  const match = LOCAL_DATE_TIME.exec(value);
  if (!match) {
    return null;
  }
  const [hours, minutes] = [Number(match[2]), Number(match[3])];
  if (hours > 23 || minutes > 59) {
    return null;
  }
  const parsed = parseDay(match[1]);
  if (!parsed) {
    return null;
  }
  const wallClock = Date.UTC(parsed[0], parsed[1] - 1, parsed[2], hours, minutes);
  let instant = wallClock - zoneOffsetMs(wallClock);
  // Second passage : décalage relu à l'instant trouvé (changement d'heure éventuel du fuseau).
  instant = wallClock - zoneOffsetMs(instant);
  return new Date(instant).toISOString();
}

/**
 * Valeur d'un champ `datetime-local` (`AAAA-MM-JJTHH:MM`, heure de Dakar) pour un instant UTC reçu
 * du serveur, quel que soit le fuseau du poste ; les secondes sont ignorées. `''` pour un instant
 * illisible. Réciproque de `dakarDateTimeUtc` à la minute près.
 */
export function dakarDateTimeLocal(instant: string): string {
  const time = Date.parse(instant);
  if (Number.isNaN(time)) {
    return '';
  }
  const parts = Object.fromEntries(
    ZONE_PARTS.formatToParts(new Date(time)).map((part) => [part.type, part.value]),
  ) as Record<string, string>;
  return `${parts['year']}-${parts['month']}-${parts['day']}T${parts['hour']}:${parts['minute']}`;
}

/** Durée entre deux instants, en heures et minutes entières ; `null` si illisible ou négative. */
export function durationParts(
  start: string | null | undefined,
  end: string | null | undefined,
): { hours: number; minutes: number } | null {
  if (!start || !end) {
    return null;
  }
  const elapsed = new Date(end).getTime() - new Date(start).getTime();
  if (Number.isNaN(elapsed) || elapsed < 0) {
    return null;
  }
  const totalMinutes = Math.floor(elapsed / 60_000);
  return { hours: Math.floor(totalMinutes / 60), minutes: totalMinutes % 60 };
}
