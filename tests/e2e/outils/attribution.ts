import { expect } from '@playwright/test';
import { ClientApi, nouvelleCle, type Course, type ParametresAttribution, type StatutCourse } from './api';
import { attendreJusqua } from './attente';
import { lireConfig, type Config } from './config';
import { exigerPileLocale } from './positions';
import { type DecorCourse } from './zone';

/**
 * Aides des scénarios d'attribution (critère 2, L1-DSP-01 et L1-DSP-02), partie API et STOMP.
 *
 * Les paramètres d'attribution (rayon, délai de réponse, nombre de tentatives) ne se saisissent qu'en bloc et ne
 * s'effacent pas (contrat, `updateDispatchSettings`). Le contrat n'en fixe aucune valeur (dossier, section 6 : calibrés
 * pendant le pilote) : celles de ce fichier sont des **valeurs d'essai, sans règle métier**, à ne jamais reprendre en
 * recette ; le titulaire saisit les siennes.
 */

/** Rayon d'essai : assez large pour que le tricycle de test, posé au point de départ de la course, soit toujours retenu. */
export const RAYON_D_ESSAI_METRES = 5_000;

/** Nombre de tentatives d'essai. Avec un seul tricycle de test, les candidats s'épuisent avant d'atteindre ce nombre. */
export const TENTATIVES_D_ESSAI = 3;

/** Délai de réponse d'essai assez long pour qu'un test lise puis répondre à la proposition sans la voir expirer. */
export const DELAI_DE_REPONSE_LONG_SECONDES = 30;

/** Délai de réponse d'essai court (minimum du contrat : 1 s) pour jouer l'absence de réponse. */
export const DELAI_DE_REPONSE_COURT_SECONDES = 2;

/**
 * Pause du cœur entre deux recherches de propositions échues (`fidju.dispatch.offer-expiry.interval`, 5 s par défaut,
 * `OfferExpiryProperties`) : une proposition est close au plus tard cette durée après son échéance.
 */
export const PAUSE_D_EXPIRATION_SECONDES = 5;

/** Statuts qui comptent comme « course ouverte » pour un passager (contrat, `createPassengerRide`). */
const STATUTS_OUVERTS: StatutCourse[] = [
  'DEMANDEE',
  'RECHERCHE',
  'DISPATCH_OPERATEUR',
  'ACCEPTEE',
  'SUR_PLACE',
  'EN_COURSE',
  'TERMINEE',
];

export function parametresDEssai(delaiDeReponseSecondes: number): ParametresAttribution {
  return {
    searchRadiusMeters: RAYON_D_ESSAI_METRES,
    offerTimeoutSeconds: delaiDeReponseSecondes,
    maxAttempts: TENTATIVES_D_ESSAI,
  };
}

/**
 * Saisit les paramètres d'attribution d'essai (`updateDispatchSettings`, compte administrateur) et rend ceux que le
 * cœur renvoie. Garde-fou avant toute écriture : un paramètre saisi ne s'efface pas, on n'écrit que sur la pile de
 * développement.
 */
export async function saisirParametresDAttribution(
  admin: ClientApi,
  delaiDeReponseSecondes: number,
  config: Pick<Config, 'apiUrl' | 'keycloakUrl'> = lireConfig(),
): Promise<ParametresAttribution> {
  exigerPileLocale(config);
  const voulus = parametresDEssai(delaiDeReponseSecondes);
  const saisie = await admin.modifierParametresAttribution(voulus);
  expect(saisie.statut, `updateDispatchSettings : ${JSON.stringify(saisie.corps)}`).toBe(200);
  expect(saisie.corps).toEqual(voulus);
  return saisie.corps;
}

/**
 * Le passager de test commande une course en espèces, du départ à l'arrivée du décor : estimation demandée avec son
 * propre jeton (`createPriceEstimate`, seule reprise acceptée par `createPassengerRide`), puis `createPassengerRide`.
 * Aucun contournement : `passager-test` obtient son jeton par `fidju-dev-cli` (`infra/README.md`, « Comptes de test »),
 * le cœur lit son identité dans le `sub` du jeton.
 */
export async function commanderCoursePassager(
  passager: ClientApi,
  decor: DecorCourse,
  cle: string = nouvelleCle(),
): Promise<Course> {
  const estimation = await passager.creerEstimation({
    pickup: decor.depart.point,
    dropoff: decor.arrivee.point,
  });
  expect(estimation.statut, `createPriceEstimate (passager) : ${JSON.stringify(estimation.corps)}`).toBe(201);
  const course = await passager.creerCoursePassager(
    {
      priceEstimateId: estimation.corps.id,
      pickup: decor.depart,
      dropoff: decor.arrivee,
      paymentMethod: 'CASH',
    },
    cle,
  );
  expect(course.statut, `createPassengerRide : ${JSON.stringify(course.corps)}`).toBe(201);
  return course.corps;
}

/** Attend que la course passe au statut donné (la bascule et les propositions suivent la création, après validation). */
export async function attendreStatutCourse(
  lecteur: ClientApi,
  rideId: string,
  statut: StatutCourse,
  delaiMs = 10_000,
): Promise<Course> {
  return attendreJusqua(
    `la course ${rideId} au statut ${statut}`,
    async () => {
      const reponse = await lecteur.lireCourse(rideId);
      return reponse.statut === 200 && reponse.corps.status === statut ? reponse.corps : undefined;
    },
    { delaiMs },
  );
}

/**
 * Libère le passager de test : une course restée ouverte par un essai interrompu l'empêcherait de commander
 * (`409 PASSENGER_RIDE_ALREADY_OPEN`). Chaque course ouverte qu'il lit est annulée par l'opérateur, au mieux : une
 * course `EN_COURSE` ou `TERMINEE` ne s'annule pas. Si le client du chauffeur de test est donné, une telle course
 * (attribuée au chauffeur de test, quel que soit le mode prévu) est menée à `PAYEE` : fin de course si besoin, puis encaissement du
 * montant dû. Sans lui, l'erreur est ignorée (le test qui commande le dira).
 */
export async function libererPassager(
  passager: ClientApi,
  operateur: ClientApi,
  chauffeur?: ClientApi,
): Promise<void> {
  // Garde-fou avant toute écriture (annulation, fin de course, encaissement) : pile de développement seulement.
  exigerPileLocale(lireConfig());
  for (const statut of STATUTS_OUVERTS) {
    const page = await passager.get<{ items: Course[] }>('/api/v1/rides', { status: statut, limit: 100 });
    if (page.statut !== 200) {
      continue;
    }
    for (const course of page.corps.items) {
      const annulation = await operateur.annulerCourse(course.id, 'Nettoyage du scénario e2e (passager de test)');
      if (annulation.statut === 200 || !chauffeur) {
        continue;
      }
      // Course non annulable (EN_COURSE ou TERMINEE) : le chauffeur de test la termine et l'encaisse, au mieux.
      let due = course.amountDueXof;
      if (course.status === 'EN_COURSE') {
        const fin = await chauffeur.terminerCourse(course.id);
        if (fin.statut !== 200) {
          continue;
        }
        due = fin.corps.amountDueXof;
      }
      // Les espèces sont aussi le repli d'une course prévue en Wave (contrat, recordCashPayment, ADR 0009).
      if (due > 0) {
        await chauffeur.encaisserEspeces(course.id, due);
      }
    }
  }
}
