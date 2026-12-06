import { formatDakarDateTime } from './format.pipes';

/** Texte d'un refus du serveur, avec ses valeurs : clé de `fr.json` et paramètres. */
export interface RefusalText {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/**
 * Première minute entière admissible : les formulaires n'acceptent que des minutes entières, donc
 * une création à 08:00:35 impose 08:01 (minute supérieure dès que secondes ou millisecondes sont
 * non nulles). L'arrondi se fait sur l'instant, avant le formatage en heure de Dakar.
 */
function firstAdmissibleMinute(createdAt: string | null | undefined): Date | null {
  if (!createdAt) {
    return null;
  }
  const time = new Date(createdAt).getTime();
  if (Number.isNaN(time)) {
    return null;
  }
  return new Date(Math.ceil(time / 60_000) * 60_000);
}

/**
 * Refus `422 ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION` : la date saisie est antérieure à la
 * création du véhicule. Le texte propose la date de création (heure de Dakar) quand le client la
 * connaît ; sinon, il se limite à l'explication.
 */
export function dateBeforeCreationRefusal(createdAt: string | null | undefined): RefusalText {
  const date = formatDakarDateTime(firstAdmissibleMinute(createdAt));
  return date
    ? { key: 'errors.odometerRecordedBeforeVehicleCreationFrom', params: { date } }
    : { key: 'errors.odometerRecordedBeforeVehicleCreation' };
}
