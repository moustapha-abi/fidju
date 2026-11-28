import { Alert } from '../../api/alert.models';
import { formatCalendarDay, formatInteger } from '../../shared/format.pipes';

/** Texte à traduire : clé et paramètres déjà mis en forme. */
export interface DueLine {
  readonly key: string;
  readonly params: Record<string, string>;
}

/**
 * Échéance d'une alerte « entretien dû » (`MAINTENANCE_DUE`), telle que le serveur la recopie du
 * plan à l'ouverture de l'alerte : kilométrage (`dueOdometerKm`) et/ou date (`dueDate`), dans cet
 * ordre. Kilométrage avec le séparateur des milliers français ; date au format `23/10/2026`, jour
 * civil du fuseau `Africa/Dakar` reçu tel quel, sans conversion. Aucune échéance lisible : une
 * ligne « Échéance non indiquée ». Rien n'est calculé ici (ni reste, ni préavis) : seul le serveur
 * décide qu'un entretien est dû.
 */
export function maintenanceDueLines(alert: Pick<Alert, 'dueOdometerKm' | 'dueDate'>): DueLine[] {
  const lines: DueLine[] = [];
  const km = alert.dueOdometerKm;
  if (typeof km === 'number' && Number.isFinite(km)) {
    lines.push({ key: 'maintenanceDue.dueKm', params: { km: formatInteger(km) } });
  }
  const day = formatCalendarDay(alert.dueDate);
  if (day) {
    lines.push({ key: 'maintenanceDue.dueDate', params: { date: day } });
  }
  if (lines.length === 0) {
    lines.push({ key: 'maintenanceDue.dueUnknown', params: {} });
  }
  return lines;
}
