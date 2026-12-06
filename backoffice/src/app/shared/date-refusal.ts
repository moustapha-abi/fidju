import { formatDakarDateTime } from './format.pipes';

/** Texte d'un refus du serveur, avec ses valeurs : clé de `fr.json` et paramètres. */
export interface RefusalText {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/**
 * Refus `422 ODOMETER_RECORDED_BEFORE_VEHICLE_CREATION` : la date saisie est antérieure à la
 * création du véhicule. Le texte propose la date de création (heure de Dakar) quand le client la
 * connaît ; sinon, il se limite à l'explication.
 */
export function dateBeforeCreationRefusal(createdAt: string | null | undefined): RefusalText {
  const date = formatDakarDateTime(createdAt);
  return date
    ? { key: 'errors.odometerRecordedBeforeVehicleCreationFrom', params: { date } }
    : { key: 'errors.odometerRecordedBeforeVehicleCreation' };
}
