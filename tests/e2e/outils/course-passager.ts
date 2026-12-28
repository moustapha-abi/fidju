import { expect } from '@playwright/test';
import { ClientApi, nouvelleCle, type Course, type Lieu, type ReponseApi } from './api';
import { attendreStatutCourse, commanderCoursePassager, libererPassager } from './attribution';
import { type DecorCourse } from './zone';

/**
 * Aides des scénarios de la course du passager, de la commande à la note (critère 2, G2-2.1, G2-2.9, G2-2.11,
 * G2-2.12), partie API. Chaque étape de préparation est contrôlée : un échec ici est un échec de préparation, avec le
 * corps de la réponse en message.
 */

/**
 * Le passager de test demande une estimation avec son jeton, puis tente de commander : la réponse est rendue telle
 * quelle, succès ou refus, pour les scénarios qui attendent un refus. `dropoff` remplace l'arrivée du décor dans la
 * commande seulement (le corps de la commande porte ses propres lieux, que le contrat ne lie pas aux points de
 * l'estimation, `createPassengerRide`) ; l'estimation reste celle du décor.
 */
export async function tenterDeCommander(
  passager: ClientApi,
  decor: DecorCourse,
  options: { cle?: string; dropoff?: Lieu } = {},
): Promise<{ estimationId: string; cle: string; reponse: ReponseApi<Course> }> {
  const estimation = await passager.creerEstimation({
    pickup: decor.depart.point,
    dropoff: decor.arrivee.point,
  });
  expect(estimation.statut, `createPriceEstimate (passager) : ${JSON.stringify(estimation.corps)}`).toBe(201);
  const cle = options.cle ?? nouvelleCle();
  const reponse = await passager.creerCoursePassager(
    {
      priceEstimateId: estimation.corps.id,
      pickup: decor.depart,
      dropoff: options.dropoff ?? decor.arrivee,
      paymentMethod: 'CASH',
    },
    cle,
  );
  return { estimationId: estimation.corps.id, cle, reponse };
}

/**
 * Libère le passager de test (course restée ouverte par un essai interrompu), puis il commande en espèces et la course
 * attend chez l'opérateur (`DISPATCH_OPERATEUR`). Rend la course lue à ce statut.
 *
 * Les paramètres d'attribution sont « jamais saisis » sur une base neuve, et un tricycle sans position du service en
 * cours n'est jamais candidat : dans les deux cas la course bascule chez l'opérateur sans proposition (ADR 0039,
 * point 2 ; ADR 0063, décision 5). Un scénario qui appelle cette fonction n'envoie donc aucune position avant la commande.
 */
export async function commanderEtAttendreOperateur(options: {
  passager: ClientApi;
  operateur: ClientApi;
  chauffeur?: ClientApi;
  decor: DecorCourse;
  suivre: (rideId: string) => void;
}): Promise<Course> {
  const { passager, operateur, chauffeur, decor, suivre } = options;
  await libererPassager(passager, operateur, chauffeur);
  const commandee = await commanderCoursePassager(passager, decor);
  suivre(commandee.id);
  expect(commandee.status).toBe('RECHERCHE');
  return attendreStatutCourse(operateur, commandee.id, 'DISPATCH_OPERATEUR');
}

/**
 * Attribution à la main par l'opérateur, puis arrivée, démarrage et fin de course par le chauffeur : rend la course
 * `TERMINEE` (réponse de `completeRide`).
 */
export async function attribuerEtTerminer(options: {
  operateur: ClientApi;
  chauffeur: ClientApi;
  driverId: string;
  rideId: string;
}): Promise<Course> {
  const { operateur, chauffeur, driverId, rideId } = options;
  const attribution = await operateur.attribuerCourse(rideId, driverId);
  expect(attribution.statut, `assignRideManually : ${JSON.stringify(attribution.corps)}`).toBe(200);
  const arrivee = await chauffeur.signalerArrivee(rideId);
  expect(arrivee.statut, `markRideArrived : ${JSON.stringify(arrivee.corps)}`).toBe(200);
  const depart = await chauffeur.demarrerCourse(rideId);
  expect(depart.statut, `startRide : ${JSON.stringify(depart.corps)}`).toBe(200);
  const fin = await chauffeur.terminerCourse(rideId);
  expect(fin.statut, `completeRide : ${JSON.stringify(fin.corps)}`).toBe(200);
  expect(fin.corps.status).toBe('TERMINEE');
  return fin.corps;
}
