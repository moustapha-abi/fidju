import { CHAUFFEUR_DE_TEST, SECOND_CHAUFFEUR_DE_TEST, type FicheChauffeur } from './chauffeur';
import { NUMEROS_FLOTTE_FICTIFS } from '../donnees/numeros-fictifs';

/**
 * Flotte d'essai du critère 5 (G2-5.2) : huit tricycles (ADR 0061), chacun avec son véhicule, sa tablette et son
 * chauffeur fictifs. Les deux premiers sont ceux du préalable P2 ; les six autres suivent le même mécanisme et les
 * mêmes garde-fous (`outils/chauffeur.ts`, ADR 0079). Rien n'est ajouté au royaume de développement importé.
 */
export const TAILLE_DE_LA_FLOTTE = 8;

function ficheDeRang(rang: number, telephone: string): FicheChauffeur {
  const suffixe = String(rang).padStart(2, '0');
  return {
    ...CHAUFFEUR_DE_TEST,
    imei: `0000000000001${suffixe}`,
    sim: `SIM-E2E-00${suffixe}`,
    plaque: `E2E-00${suffixe}-ZG`,
    matricule: `FDJ-E2E-${suffixe}`,
    permis: `PERMIS-E2E-${suffixe}`,
    prenom: 'Chauffeur',
    nom: `Essai e2e ${suffixe}`,
    courriel: `fdj-e2e-${suffixe}@e2e.fidju.invalid`,
    telephone,
  };
}

export const FICHES_DE_LA_FLOTTE: readonly FicheChauffeur[] = [
  CHAUFFEUR_DE_TEST,
  SECOND_CHAUFFEUR_DE_TEST,
  ...NUMEROS_FLOTTE_FICTIFS.map((telephone, index) => ficheDeRang(index + 3, telephone)),
];

/** Calendrier des envois de positions d'un service d'essai. */
export interface PlanDesEnvois {
  /** Durée d'un pas, en secondes : la cadence en course. */
  pasSecondes: number;
  /** Pour chaque pas, les rangs (à partir de 0) des tricycles qui envoient une position. */
  pas: number[][];
}

/**
 * Plan d'un service d'essai à la cadence en vigueur : le tricycle en course (`rangEnCourse`) envoie à chaque pas
 * (`onRideSeconds`), les autres tous les `idleSeconds` (arrondis au pas inférieur, donc jamais plus lents que la
 * cadence). La durée couvre `periodesAuRepos` périodes au repos, début et fin compris.
 */
export function planDesEnvois(
  cadences: { idleSeconds: number; onRideSeconds: number },
  taille: number,
  rangEnCourse: number,
  periodesAuRepos: number,
): PlanDesEnvois {
  const { idleSeconds, onRideSeconds } = cadences;
  if (onRideSeconds <= 0 || idleSeconds < onRideSeconds) {
    throw new Error(`Cadences inattendues : au repos ${idleSeconds} s, en course ${onRideSeconds} s.`);
  }
  const pasAuRepos = Math.floor(idleSeconds / onRideSeconds);
  const rangs = Array.from({ length: taille }, (_, rang) => rang);
  const pas = Array.from({ length: periodesAuRepos * pasAuRepos + 1 }, (_, numero) =>
    rangs.filter((rang) => rang === rangEnCourse || numero % pasAuRepos === 0),
  );
  return { pasSecondes: onRideSeconds, pas };
}
