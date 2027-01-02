import type { Resultat } from './api.js';
import type { Course } from './course.js';

export type Ecran =
  | { type: 'chargement' }
  | { type: 'echec' }
  | { type: 'indisponible' }
  | {
      type: 'course';
      course: Course;
      /** Heure de la dernière lecture réussie. */
      lueA: Date;
      enCours: boolean;
      enEchec: boolean;
    };

/**
 * Écran qui suit une réponse. Un échec garde les dernières informations à l'écran ; un lien arrêté
 * les efface.
 */
export function ecranSuivant(courant: Ecran, resultat: Resultat, maintenant: Date): Ecran {
  switch (resultat.type) {
    case 'course':
      return {
        type: 'course',
        course: resultat.course,
        lueA: maintenant,
        enCours: false,
        enEchec: false,
      };
    case 'indisponible':
      return { type: 'indisponible' };
    case 'erreur':
      return courant.type === 'course'
        ? { ...courant, enCours: false, enEchec: true }
        : { type: 'echec' };
  }
}
