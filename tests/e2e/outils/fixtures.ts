import { test as base, expect } from '@playwright/test';
import { ClientApi, nouvelleCle, type Course, type CorpsCourseOperateur, type Estimation } from './api';
import { lireConfig } from './config';
import { jetonDe, type CompteTest } from './jetons';
import { SessionStomp } from './stomp';
import { preparerDecor, type DecorCourse } from './zone';
import { numeroFictif } from '../donnees/numeros-fictifs';

/** Course créée par un scénario, avec l'estimation et la clé qui l'ont produite. */
export interface CourseDeTest {
  estimation: Estimation;
  corps: CorpsCourseOperateur;
  cle: string;
  course: Course;
}

export interface Scene {
  /** Client HTTP de l'opérateur de test, dont le journal est joint en preuve JRN-API en fin de test. */
  operateur: ClientApi;
  /** Zone de service et deux lieux dans cette zone, lus au cœur. */
  decor: DecorCourse;
  /** Crée une course saisie par l'opérateur (estimation puis `createOperatorRide`), annulée en fin de test. */
  creerCourse: (options?: { note?: string }) => Promise<CourseDeTest>;
  /** Ouvre une session STOMP pour le compte donné ; elle est fermée et ses trames jointes (TRAMES) en fin de test. */
  ouvrirStomp: (compte: CompteTest) => Promise<SessionStomp>;
  /** Garde une course pour l'annuler en fin de test (création faite hors de `creerCourse`). */
  suivre: (rideId: string) => void;
}

interface FixturesTest {
  scene: Scene;
}

interface FixturesTravailleur {
  decorPartage: DecorCourse;
}

/**
 * Cadre commun des scénarios : décor lu une fois par processus de test, opérateur journalisé, nettoyage des courses et
 * des sessions STOMP en fin de test, preuves jointes au rapport (JRN-API, TRAMES).
 */
export const test = base.extend<FixturesTest, FixturesTravailleur>({
  decorPartage: [
    // eslint-disable-next-line no-empty-pattern
    async ({}, use) => {
      const decor = await preparerDecor(new ClientApi('operateur-test'));
      await use(decor);
    },
    { scope: 'worker' },
  ],

  scene: async ({ decorPartage }, use, testInfo) => {
    const config = lireConfig();
    const operateur = new ClientApi('operateur-test', config);
    const courses = new Set<string>();
    const sessions: Array<{ compte: CompteTest; session: SessionStomp }> = [];

    const scene: Scene = {
      operateur,
      decor: decorPartage,
      suivre: (rideId) => {
        courses.add(rideId);
      },
      creerCourse: async (options = {}) => {
        const client = numeroFictif();
        const estimationReponse = await operateur.creerEstimation({
          pickup: decorPartage.depart.point,
          dropoff: decorPartage.arrivee.point,
          customerPhone: client,
        });
        expect(estimationReponse.statut, `createPriceEstimate : ${JSON.stringify(estimationReponse.corps)}`).toBe(201);
        const corps: CorpsCourseOperateur = {
          priceEstimateId: estimationReponse.corps.id,
          customerPhone: client,
          customerName: 'Client fictif e2e',
          customerLanguage: 'fr',
          pickup: decorPartage.depart,
          dropoff: decorPartage.arrivee,
          paymentMethod: 'CASH',
          ...(options.note ? { note: options.note } : {}),
        };
        const cle = nouvelleCle();
        const reponse = await operateur.creerCourseOperateur(corps, cle);
        expect(reponse.statut, `createOperatorRide : ${JSON.stringify(reponse.corps)}`).toBe(201);
        courses.add(reponse.corps.id);
        return { estimation: estimationReponse.corps, corps, cle, course: reponse.corps };
      },
      ouvrirStomp: async (compte) => {
        const jeton = await jetonDe(compte, config);
        const session = await SessionStomp.ouvrir(jeton, { wsUrl: config.wsUrl });
        sessions.push({ compte, session });
        return session;
      },
    };

    await use(scene);

    // Nettoyage : annuler les courses encore annulables pour que le scénario soit rejouable (courses d'essai seulement).
    for (const rideId of courses) {
      try {
        await operateur.annulerCourse(rideId, 'Nettoyage du scénario e2e');
      } catch {
        // Nettoyage au mieux : une course déjà annulée répond 409, une panne réseau ne doit pas masquer le verdict.
      }
    }
    for (const { session } of sessions) {
      await session.fermer();
    }

    await testInfo.attach('JRN-API', {
      body: JSON.stringify(operateur.journal, null, 2),
      contentType: 'application/json',
    });
    await testInfo.attach('TRAMES', {
      body: JSON.stringify(
        sessions.map(({ compte, session }) => ({ compte, messages: session.messages, erreurs: session.erreurs })),
        null,
        2,
      ),
      contentType: 'application/json',
    });
  },
});

export { expect };
