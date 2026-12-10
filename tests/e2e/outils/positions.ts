import { lireConfig, type Config } from './config';
import { exigerAdresseDeDeveloppement } from './keycloak-admin';
import { type ClientApi, type ParametresSuivi, type Point, type PointPosition } from './api';

/**
 * Paramètres de suivi saisis par les scénarios quand la base n'en a jamais reçu (`getTrackingSettings` à
 * `404 TRACKING_SETTINGS_NOT_SET`). **Valeurs d'essai, sans règle métier** : le contrat n'en fixe aucune (question
 * ouverte 12 du README du contrat, issue #202 pour le délai de la tablette silencieuse). Le titulaire les saisit en
 * recette ; ces valeurs ne servent que sur la pile de développement.
 *
 * - `maxBatchSize` volontairement petit (20) pour jouer `422 POSITION_BATCH_TOO_LARGE` avec peu de points ;
 * - `silentTabletThresholdSeconds` long (3600) pour qu'aucune alerte `TABLET_SILENT` ne naisse pendant un essai ;
 * - `operatingHours`, `offDutySeconds` et `offDutyMovementThresholdMeters` sont sans effet pendant le pilote (ADR 0065).
 */
export const PARAMETRES_DE_SUIVI_D_ESSAI: ParametresSuivi = {
  reportingIntervals: { idleSeconds: 30, onRideSeconds: 10, offDutySeconds: 300 },
  operatingHours: {
    timeZone: 'Africa/Dakar',
    slots: [
      {
        daysOfWeek: ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'],
        opensAt: '06:00',
        closesAt: '22:00',
      },
    ],
  },
  offDutyMovementThresholdMeters: 200,
  silentTabletThresholdSeconds: 3600,
  maxBatchSize: 20,
};

/**
 * Points mesurés aux instants donnés (millisecondes depuis l'époque), autour d'un lieu de la zone de service. Chaque
 * point s'écarte du précédent d'environ deux mètres : des coordonnées distinctes rendent un point reconnaissable dans
 * la trame ou dans la vue de la flotte. Aucun instant n'est choisi ici : l'appelant les donne.
 */
export function construirePoints(lieu: Point, instantsMs: number[]): PointPosition[] {
  return instantsMs.map((instant, rang) => ({
    recordedAt: new Date(instant).toISOString(),
    point: { lat: lieu.lat + rang * 0.00002, lng: lieu.lng + rang * 0.00002 },
    speedMetersPerSecond: 4.5,
    headingDegrees: 90,
    accuracyMeters: 8,
  }));
}

/**
 * `nombre` instants strictement croissants, espacés de `pasMs`, le dernier à `finMs`. Lève une erreur si le premier
 * tombe avant `plancherMs` (par exemple le début du service) : le test attend alors davantage avant d'envoyer.
 */
export function instantsEspaces(finMs: number, nombre: number, pasMs: number, plancherMs: number): number[] {
  const instants = Array.from({ length: nombre }, (_, rang) => finMs - (nombre - 1 - rang) * pasMs);
  const premier = instants[0] as number;
  if (premier < plancherMs) {
    throw new Error(
      `Le premier instant (${new Date(premier).toISOString()}) précède le plancher (${new Date(plancherMs).toISOString()}).`,
    );
  }
  return instants;
}

/** Écart en millisecondes entre deux instants ISO 8601 : `fin` moins `debut`. */
export function ecartMs(debutIso: string, finIso: string): number {
  return Date.parse(finIso) - Date.parse(debutIso);
}

/** Vrai si deux instants ISO 8601 désignent le même instant (formats de sérialisation différents acceptés). */
export function memeInstant(a: string, b: string): boolean {
  return Date.parse(a) === Date.parse(b);
}

/** Refuse toute adresse du cœur ou de Keycloak qui n'est pas celle de la pile de développement. */
export function exigerPileLocale(config: Pick<Config, 'apiUrl' | 'keycloakUrl'>): void {
  exigerAdresseDeDeveloppement(config.apiUrl, 'cœur');
  exigerAdresseDeDeveloppement(config.keycloakUrl, 'Keycloak');
}

/**
 * Lit les paramètres de suivi ; si la base n'en a jamais reçu (`404 TRACKING_SETTINGS_NOT_SET`), saisit les valeurs
 * d'essai (`updateTrackingSettings`, compte administrateur). Rend les paramètres en vigueur et `saisisParLeTest`.
 * Les paramètres ne s'effacent pas (contrat) : une base qui en a reçu ne revient pas à l'état « jamais saisis ».
 */
export async function garantirParametresDeSuivi(
  admin: ClientApi,
  config: Pick<Config, 'apiUrl' | 'keycloakUrl'> = lireConfig(),
): Promise<{ parametres: ParametresSuivi; saisisParLeTest: boolean }> {
  const lecture = await admin.lireParametresSuivi();
  if (lecture.statut === 200) {
    return { parametres: lecture.corps, saisisParLeTest: false };
  }
  if (lecture.statut !== 404 || lecture.code !== 'TRACKING_SETTINGS_NOT_SET') {
    throw new Error(`getTrackingSettings : HTTP ${lecture.statut} ${lecture.code ?? ''} ${JSON.stringify(lecture.corps ?? '')}`);
  }
  // Garde-fou avant toute écriture : un paramètre saisi ne s'efface pas, on n'écrit que sur la pile de développement.
  exigerPileLocale(config);
  const saisie = await admin.modifierParametresSuivi(PARAMETRES_DE_SUIVI_D_ESSAI);
  if (saisie.statut !== 200) {
    throw new Error(`updateTrackingSettings : HTTP ${saisie.statut} ${saisie.code ?? ''} ${JSON.stringify(saisie.corps ?? '')}`);
  }
  return { parametres: saisie.corps, saisisParLeTest: true };
}
