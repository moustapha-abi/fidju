import { expect } from '@playwright/test';
import { type ClientApi, type Course, type Paiement, type RecapService } from './api';
import { type DecorCourse } from './zone';

/**
 * Aides des scénarios de caisse (critère 7) : produire des courses terminées, payées ou non, sur le service ouvert
 * du chauffeur de test, par la course hélée (`createHailedRide` : un geste, aucun dispatch, `EN_COURSE` d'emblée).
 *
 * L'origine de la course n'entre pas dans la remise de caisse : seules comptent les courses du service payées en
 * espèces (ADR 0012 ; contrat, `CashHandover.expectedAmountXof`). La course hélée est donc le moyen le plus court
 * d'obtenir n courses en espèces au prix annoncé.
 */

/** Une course hélée menée jusqu'à `TERMINEE`, avec son encaissement s'il a eu lieu. */
export interface CourseDeCaisse {
  /** Course au statut `TERMINEE` (réponse de la fin de course) : `amountDueXof` est le montant dû. */
  course: Course;
  paiement?: Paiement;
}

export interface OptionsCourseDeCaisse {
  /** Montant déclaré à l'encaissement ; absent : le montant dû. `null` : la course n'est pas encaissée. */
  encaisse?: number | null;
  /** Motif d'écart, exigé si le montant déclaré diffère du montant dû. */
  motif?: string;
}

/**
 * Crée une course hélée, la termine avec une destination, puis l'encaisse en espèces (sauf `encaisse: null`).
 * Chaque étape est contrôlée : un échec ici est un échec de préparation, avec le corps de la réponse en message.
 */
export async function courseDeCaisse(
  chauffeur: ClientApi,
  decor: DecorCourse,
  suivre: (rideId: string) => void,
  options: OptionsCourseDeCaisse = {},
): Promise<CourseDeCaisse> {
  const creation = await chauffeur.creerCourseHelee(decor.depart.point);
  expect(creation.statut, `createHailedRide : ${JSON.stringify(creation.corps)}`).toBe(201);
  suivre(creation.corps.id);
  expect(creation.corps.status).toBe('EN_COURSE');

  const fin = await chauffeur.terminerCourse(creation.corps.id, undefined, decor.arrivee);
  expect(fin.statut, `completeRide : ${JSON.stringify(fin.corps)}`).toBe(200);
  expect(fin.corps.status).toBe('TERMINEE');
  if (options.encaisse === null) {
    return { course: fin.corps };
  }

  const montant = options.encaisse ?? fin.corps.amountDueXof;
  const encaissement = await chauffeur.encaisserEspeces(creation.corps.id, montant, undefined, options.motif);
  expect(encaissement.statut, `recordCashPayment : ${JSON.stringify(encaissement.corps)}`).toBe(201);
  expect(encaissement.corps.status).toBe('SUCCEEDED');
  return { course: fin.corps, paiement: encaissement.corps };
}

/** Ferme le service au kilométrage de début (aucun trajet mesuré) et rend le récapitulatif de fermeture. */
export async function fermerLeService(
  chauffeur: ClientApi,
  service: { id: string; startOdometerKm: number },
  cle?: string,
): Promise<RecapService> {
  const fermeture = await chauffeur.fermerService(service.id, service.startOdometerKm, cle);
  expect(fermeture.statut, `closeShift : ${JSON.stringify(fermeture.corps)}`).toBe(200);
  expect(fermeture.corps.cashHandoverId, "la fermeture doit renvoyer l'identifiant de la remise de caisse").toBeTruthy();
  return fermeture.corps;
}
