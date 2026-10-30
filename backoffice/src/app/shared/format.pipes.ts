import { Pipe, PipeTransform } from '@angular/core';

/** Fuseau d'affichage de toutes les dates du back-office (ADR 0015, point 8). */
export const DISPLAY_TIME_ZONE = 'Africa/Dakar';

const DATE_TIME = new Intl.DateTimeFormat('fr-FR', {
  timeZone: DISPLAY_TIME_ZONE,
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
});

const INTEGER = new Intl.NumberFormat('fr-FR', { maximumFractionDigits: 0 });

/**
 * Instant UTC (RFC 3339) affiché dans le fuseau `Africa/Dakar`, quel que soit le fuseau du poste,
 * au format de la charte : `23/10/2026 · 10:42`. Chaîne vide pour une valeur absente ou illisible.
 */
export function formatDakarDateTime(value: string | Date | null | undefined): string {
  if (value === null || value === undefined || value === '') {
    return '';
  }
  const date = value instanceof Date ? value : new Date(value);
  if (Number.isNaN(date.getTime())) {
    return '';
  }
  const parts = Object.fromEntries(
    DATE_TIME.formatToParts(date).map((part) => [part.type, part.value]),
  ) as Record<string, string>;
  return `${parts['day']}/${parts['month']}/${parts['year']} · ${parts['hour']}:${parts['minute']}`;
}

/** Seul tube d'affichage des dates (ADR 0015, point 8). */
@Pipe({ name: 'fjDateTime' })
export class DakarDateTimePipe implements PipeTransform {
  transform(value: string | Date | null | undefined): string {
    return formatDakarDateTime(value);
  }
}

/** Entier avec séparateur des milliers à la française (espace insécable fine). */
@Pipe({ name: 'fjInteger' })
export class IntegerPipe implements PipeTransform {
  transform(value: number | null | undefined): string {
    return value === null || value === undefined ? '' : INTEGER.format(value);
  }
}
