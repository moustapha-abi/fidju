import { test as base, expect } from '@playwright/test';
import {
  ClientApi,
  nouvelleCle,
  type Course,
  type CorpsCourseOperateur,
  type Estimation,
  type Service,
} from './api';
import {
  clientApiChauffeur,
  jetonChauffeur,
  preparerChauffeurUneFois,
  type IdentiteChauffeur,
  type PreparationChauffeur,
} from './chauffeur';
import { lireConfig } from './config';
import { jetonDe, type CompteTest } from './jetons';
import { SessionStomp } from './stomp';
import { destinationDeSecours, preparerDecor, type DecorCourse } from './zone';
import { numeroFictif } from '../donnees/numeros-fictifs';

/** Course créée par un scénario, avec l'estimation et la clé qui l'ont produite. */
export interface CourseDeTest {
  estimation: Estimation;
  corps: CorpsCourseOperateur;
  cle: string;
  course: Course;
}

/** Chauffeur de test en service : identité du préalable P2, client HTTP au nom de sa tablette, service ouvert. */
export interface SceneChauffeur {
  identite: IdentiteChauffeur;
  /** Client HTTP du chauffeur : jeton du client `fidju-tablette-<tabletId>`, journal joint en preuve (JRN-API). */
  api: ClientApi;
  /** Service ouvert par `openShift` au début du test, fermé en fin de test. */
  service: Service;
}

export interface Scene {
  /** Client HTTP de l'opérateur de test, dont le journal est joint en preuve JRN-API en fin de test. */
  operateur: ClientApi;
  /** Client HTTP d'un autre compte de test (gestionnaire, administrateur, support) ; son journal est joint en fin de test. */
  client: (compte: CompteTest) => ClientApi;
  /** Zone de service et deux lieux dans cette zone, lus au cœur. */
  decor: DecorCourse;
  /** Crée une course saisie par l'opérateur (estimation puis `createOperatorRide`), annulée en fin de test. */
  creerCourse: (options?: { note?: string }) => Promise<CourseDeTest>;
  /** Ouvre une session STOMP pour le compte donné ; elle est fermée et ses trames jointes (TRAMES) en fin de test. */
  ouvrirStomp: (compte: CompteTest) => Promise<SessionStomp>;
  /** Session STOMP au nom du chauffeur de test (jeton du client de sa tablette) ; fermée et jointe aux TRAMES en fin de test. */
  ouvrirStompChauffeur: () => Promise<SessionStomp>;
  /**
   * Prépare le chauffeur de test (préalable P2, `outils/chauffeur.ts`, une fois par processus), retrouve un éventuel
   * service resté ouvert, le ferme, puis ouvre un service neuf sur le véhicule de sa tablette. Le service est fermé en
   * fin de test.
   */
  chauffeur: () => Promise<SceneChauffeur>;
  /**
   * Prépare le chauffeur de test (préalable P2) et ferme un éventuel service resté ouvert, sans en ouvrir un autre :
   * pour les scénarios qui exigent « aucun service ouvert » (G2-4.2). Une remise de caisse naît de la fermeture d'un
   * service resté ouvert.
   */
  chauffeurHorsService: () => Promise<{ identite: IdentiteChauffeur; api: ClientApi }>;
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
    const sessions: Array<{ compte: CompteTest | 'chauffeur'; session: SessionStomp }> = [];
    let chauffeurEnService: SceneChauffeur | undefined;
    let preparation: PreparationChauffeur | undefined;
    let horsService: ClientApi | undefined;
    const autresClients = new Map<CompteTest, ClientApi>();

    const fermerServiceRestant = async (api: ClientApi): Promise<void> => {
      const reste = await api.lireServiceCourant();
      if (reste.statut === 200 && reste.corps) {
        const fermeture = await api.fermerService(reste.corps.id, reste.corps.startOdometerKm);
        expect(fermeture.statut, `closeShift d'un service resté ouvert : ${JSON.stringify(fermeture.corps)}`).toBe(200);
      }
    };

    const scene: Scene = {
      operateur,
      decor: decorPartage,
      client: (compte) => {
        let client = autresClients.get(compte);
        if (!client) {
          client = new ClientApi(compte, config);
          autresClients.set(compte, client);
        }
        return client;
      },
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
      chauffeurHorsService: async () => {
        preparation = await preparerChauffeurUneFois(config);
        const { identite } = preparation;
        const api = clientApiChauffeur(identite, config);
        horsService = api;
        await fermerServiceRestant(api);
        return { identite, api };
      },
      chauffeur: async () => {
        if (chauffeurEnService) {
          return chauffeurEnService;
        }
        preparation = await preparerChauffeurUneFois(config);
        const { identite } = preparation;
        const api = clientApiChauffeur(identite, config);

        // Un service resté ouvert par un essai interrompu : on le ferme avant d'en ouvrir un autre.
        await fermerServiceRestant(api);

        // Kilométrage de départ : le dernier relevé du véhicule (`openShift` refuse un kilométrage inférieur).
        const vehicules = await new ClientApi('gestionnaire-test', config).listerVehicules();
        const vehicule = vehicules.find((v) => v.id === identite.vehicleId);
        expect(vehicule, 'le véhicule du chauffeur de test doit exister').toBeDefined();
        const ouverture = await api.ouvrirService(vehicule?.odometerKm ?? 0);
        expect(ouverture.statut, `openShift : ${JSON.stringify(ouverture.corps)}`).toBe(201);
        chauffeurEnService = { identite, api, service: ouverture.corps };
        return chauffeurEnService;
      },
      ouvrirStomp: async (compte) => {
        const jeton = await jetonDe(compte, config);
        const session = await SessionStomp.ouvrir(jeton, { wsUrl: config.wsUrl });
        sessions.push({ compte, session });
        return session;
      },
      ouvrirStompChauffeur: async () => {
        preparation = await preparerChauffeurUneFois(config);
        const jeton = await jetonChauffeur(preparation.identite, config);
        const session = await SessionStomp.ouvrir(jeton, { wsUrl: config.wsUrl });
        sessions.push({ compte: 'chauffeur', session });
        return session;
      },
    };

    await use(scene);

    // Nettoyage : annuler les courses encore annulables pour que le scénario soit rejouable (courses d'essai seulement).
    for (const rideId of courses) {
      try {
        // Une course EN_COURSE (active pour le chauffeur, `hasActiveRide`) n'est pas annulable par l'opérateur : le
        // chauffeur la termine, puis encaisse les espèces, sinon il resterait indisponible (DRIVER_NOT_AVAILABLE).
        if (chauffeurEnService) {
          await sortirDeLEtatActif(chauffeurEnService.api, operateur, rideId, decorPartage);
        }
        await operateur.annulerCourse(rideId, 'Nettoyage du scénario e2e');
      } catch {
        // Nettoyage au mieux : une course déjà annulée répond 409, une panne réseau ne doit pas masquer le verdict.
      }
    }
    if (chauffeurEnService) {
      try {
        await chauffeurEnService.api.fermerService(
          chauffeurEnService.service.id,
          chauffeurEnService.service.startOdometerKm,
        );
      } catch {
        // Au mieux : un service resté ouvert est fermé au prochain appel de `scene.chauffeur()`.
      }
    }
    for (const { session } of sessions) {
      await session.fermer();
    }

    await testInfo.attach('JRN-API', {
      body: JSON.stringify(operateur.journal, null, 2),
      contentType: 'application/json',
    });
    for (const [compte, client] of autresClients) {
      await testInfo.attach(`JRN-API (${compte})`, {
        body: JSON.stringify(client.journal, null, 2),
        contentType: 'application/json',
      });
    }
    const journalChauffeur = chauffeurEnService?.api ?? horsService;
    if (journalChauffeur && preparation) {
      await testInfo.attach('JRN-API (chauffeur)', {
        body: JSON.stringify(journalChauffeur.journal, null, 2),
        contentType: 'application/json',
      });
      await testInfo.attach('PREPARATION-P2', {
        body: JSON.stringify(
          { identite: preparation.identite, traces: preparation.traces, journal: preparation.journal },
          null,
          2,
        ),
        contentType: 'application/json',
      });
    }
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

/**
 * Nettoyage au mieux d'une course du scénario encore `EN_COURSE` ou `TERMINEE` : le chauffeur la termine si besoin
 * (`completeRide`, avec la destination de secours du décor si la course hélée n'en a pas, sinon `422 DROPOFF_REQUIRED`),
 * puis encaisse les espèces (`recordCashPayment`, `TERMINEE` vers `PAYEE`). Une course `TERMINEE` non payée ne
 * s'annule pas (`RIDE_NOT_CANCELLABLE`) et bloquerait son passager sans limite de durée (`PASSENGER_RIDE_ALREADY_OPEN`,
 * ADR 0069) : elle est donc encaissée aussi. Les statuts actifs `ACCEPTEE` et `SUR_PLACE` restent annulés par
 * l'opérateur. Ne lève jamais d'erreur.
 */
async function sortirDeLEtatActif(
  chauffeur: ClientApi,
  lecteur: ClientApi,
  rideId: string,
  decor: DecorCourse,
): Promise<void> {
  try {
    const lue = await lecteur.lireCourse(rideId);
    if (lue.statut !== 200 || (lue.corps.status !== 'EN_COURSE' && lue.corps.status !== 'TERMINEE')) {
      return;
    }
    let terminee = lue.corps;
    if (lue.corps.status === 'EN_COURSE') {
      const fin = await chauffeur.terminerCourse(rideId, undefined, destinationDeSecours(lue.corps, decor));
      if (fin.statut !== 200) {
        return;
      }
      terminee = fin.corps;
    }
    const montant = terminee.amountDueXof;
    if (terminee.paymentMethod === 'CASH' && montant > 0) {
      await chauffeur.encaisserEspeces(rideId, montant);
    }
  } catch {
    // Au mieux : le verdict du scénario prime.
  }
}
