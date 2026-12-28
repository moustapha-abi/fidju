import { type ClientApi, type Course, type Proposition } from '../outils/api';
import { attendreJusqua, pause } from '../outils/attente';
import {
  commanderCoursePassager,
  DELAI_DE_REPONSE_LONG_SECONDES,
  libererPassager,
  saisirParametresDAttribution,
} from '../outils/attribution';
import { CHAUFFEUR_DE_TEST, SECOND_CHAUFFEUR_DE_TEST } from '../outils/chauffeur';
import { lireConfig } from '../outils/config';
import { cheminsDeLaCle, contientLeTexte } from '../outils/confidentialite';
import { expect, test, type SceneChauffeur } from '../outils/fixtures';
import { construirePoints, garantirParametresDeSuivi, memeInstant } from '../outils/positions';
import { type MessageTempsReel, type SessionStomp } from '../outils/stomp';

/**
 * Critère de sortie G2 n° 2, scénario G2-2.14 : deux chauffeurs en service en même temps, deux passagers qui commandent
 * (catalogue `tests/e2e/README.md`, section 4 ; L1-DSP-01, L1-RID-04, L1-PAY-01, ADR 0069, ADR 0084).
 *
 * Partie API et STOMP. L'attribution est automatique, selon les règles déjà en place au cœur : classement par temps
 * d'arrivée, et un chauffeur qui a une proposition en attente n'est pas candidat (`DispatchAttribution`). Le premier
 * tricycle est posé au départ, le second un peu plus loin : la première course est proposée au premier, la seconde,
 * commandée tant que la première proposition attend, au second.
 *
 * Ce fichier s'appelle `g2-9-0-…` : il saisit les paramètres d'attribution (valeurs d'essai) et passe donc après tous
 * les fichiers qui exigent « jamais saisis ».
 *
 * Données : `passager-test` et le second passager (`outils/second-passager.ts`), les deux chauffeurs de test, des lieux
 * de la zone de service, un tarif lu au cœur. Aucun numéro de client, aucune donnée réelle.
 */

const FLEET_RIDES = '/topic/fleet/rides';
const OFFRES = '/user/queue/dispatch/offers';
const statut = (rideId: string): string => `/topic/rides/${rideId}/status`;
const positionDuChauffeur = (rideId: string): string => `/topic/rides/${rideId}/driver-position`;
/** Écart en latitude (environ 220 m) entre le premier tricycle, au départ, et le second. */
const ECART_DU_SECOND_TRICYCLE = 0.002;

/** Identifiant de course d'un message de course ou de proposition. */
function courseDuMessage(message: MessageTempsReel): string {
  const offre = message.data['offer'] as { rideId?: string } | undefined;
  return String(offre?.rideId ?? message.data['rideId'] ?? '');
}

async function placer(chauffeur: SceneChauffeur, point: { lat: number; lng: number }): Promise<string> {
  const debut = Date.parse(chauffeur.service.startedAt as string);
  const reste = debut + 1_000 - Date.now();
  if (reste > 0) {
    await pause(reste);
  }
  const [mesure] = construirePoints(point, [Date.now() - 100]);
  const envoi = await chauffeur.api.envoyerPositions(chauffeur.service.id, [mesure as NonNullable<typeof mesure>]);
  expect(envoi.statut, `submitPositions : ${JSON.stringify(envoi.corps)}`).toBe(200);
  expect(envoi.corps.acceptedCount).toBe(1);
  return (mesure as NonNullable<typeof mesure>).recordedAt;
}

async function attendreProposition(chauffeur: SceneChauffeur, rideId: string): Promise<Proposition> {
  return attendreJusqua(
    `une proposition pour la course ${rideId}`,
    async () => {
      const lue = await chauffeur.api.lirePropositionCourante();
      return lue.statut === 200 && lue.corps?.rideId === rideId ? lue.corps : undefined;
    },
    { delaiMs: 15_000 },
  );
}

/** Abonnement qui doit être refusé, sur une session jetable (le refus la ferme). */
async function refuseLAbonnement(session: SessionStomp, destination: string): Promise<void> {
  await session.abonner(destination, 250);
  const erreur = await session.attendreErreur();
  expect(erreur.message, destination).toBe('FORBIDDEN');
}

async function coursesLisibles(lecteur: ClientApi): Promise<string[]> {
  return (await lecteur.parcourirPages<Course>('/api/v1/rides')).map((course) => course.id);
}

test.describe('Critère 2 — plusieurs chauffeurs à la fois', () => {
  test('G2-2.14 · deux tricycles en service, deux passagers : deux chauffeurs distincts, chacun ne voit que sa course, les deux vont jusqu\'à PAYEE sans interférence [L1-DSP-01, L1-RID-04, L1-PAY-01, ADR 0069, websocket.md 3.4 à 3.6]', async ({
    scene,
  }) => {
    test.setTimeout(180_000);
    const { operateur, decor } = scene;
    const passagerA = scene.client('passager-test');
    const second = await scene.secondPassager();
    const passagerB = second.api;
    await garantirParametresDeSuivi(scene.client('admin-test'));
    await saisirParametresDAttribution(scene.client('admin-test'), DELAI_DE_REPONSE_LONG_SECONDES, lireConfig());

    const a = await scene.chauffeur();
    const b = await scene.secondChauffeur();
    expect(a.identite.driverId).not.toBe(b.identite.driverId);
    expect(a.identite.vehicleId).not.toBe(b.identite.vehicleId);
    for (const passager of [passagerA, passagerB]) {
      await libererPassager(passager, operateur, a.api);
      await libererPassager(passager, operateur, b.api);
    }

    const tarif = await passagerA.lireTarif();
    expect(tarif.statut, JSON.stringify(tarif.corps)).toBe(200);

    const flotte = await scene.ouvrirStomp('operateur-test');
    await flotte.abonner(FLEET_RIDES);
    const offresA = await scene.ouvrirStompChauffeur();
    await offresA.abonner(OFFRES);
    const offresB = await scene.ouvrirStompSecondChauffeur();
    await offresB.abonner(OFFRES);
    expect([...offresA.erreurs, ...offresB.erreurs], 'abonnements aux propositions acceptés').toEqual([]);

    const departA = decor.depart.point;
    const departB = { lat: departA.lat + ECART_DU_SECOND_TRICYCLE, lng: departA.lng };
    await placer(a, departA);
    await placer(b, departB);

    let courseA!: Course;
    let courseB!: Course;
    let offreA!: Proposition;
    let offreB!: Proposition;
    await test.step('Deux commandes : la première course est proposée au tricycle le plus proche, la seconde à l\'autre (le premier a une proposition en attente)', async () => {
      courseA = await commanderCoursePassager(passagerA, decor);
      scene.suivre(courseA.id);
      offreA = await attendreProposition(a, courseA.id);
      expect((await b.api.lirePropositionCourante()).statut, 'le second tricycle n\'a encore aucune proposition').toBe(204);

      courseB = await commanderCoursePassager(passagerB, decor);
      scene.suivre(courseB.id);
      offreB = await attendreProposition(b, courseB.id);
      expect(courseB.id).not.toBe(courseA.id);
      const encore = await a.api.lirePropositionCourante();
      expect(encore.corps?.id, 'le premier garde sa seule proposition').toBe(offreA.id);
    });

    await test.step('Un chauffeur ne répond pas à la proposition de l\'autre (404), puis chacun accepte la sienne en même temps', async () => {
      for (const reponse of [
        await a.api.accepterProposition(offreB.id),
        await b.api.accepterProposition(offreA.id),
        await a.api.refuserProposition(offreB.id),
        await b.api.refuserProposition(offreA.id),
      ]) {
        expect(reponse.statut, JSON.stringify(reponse.corps)).toBe(404);
        expect(reponse.code).toBe('RESOURCE_NOT_FOUND');
      }
      const [acceptationA, acceptationB] = await Promise.all([
        a.api.accepterProposition(offreA.id),
        b.api.accepterProposition(offreB.id),
      ]);
      for (const [acceptation, course, chauffeur] of [
        [acceptationA, courseA, a],
        [acceptationB, courseB, b],
      ] as const) {
        expect(acceptation.statut, JSON.stringify(acceptation.corps)).toBe(200);
        expect(acceptation.corps.id).toBe(course.id);
        expect(acceptation.corps.status).toBe('ACCEPTEE');
        const vue = await operateur.lireCourse(course.id);
        expect(vue.corps.driver?.id).toBe(chauffeur.identite.driverId);
        expect(vue.corps.vehicle?.id).toBe(chauffeur.identite.vehicleId);
        expect(vue.corps.shiftId).toBe(chauffeur.service.id);
      }
    });

    const directPassagerA = await scene.ouvrirStomp('passager-test');
    const directPassagerB = await second.ouvrirStomp();
    const directA = await scene.ouvrirStompChauffeur();
    const directB = await scene.ouvrirStompSecondChauffeur();
    await directPassagerA.abonner(statut(courseA.id));
    await directPassagerA.abonner(positionDuChauffeur(courseA.id));
    await directPassagerB.abonner(statut(courseB.id));
    await directPassagerB.abonner(positionDuChauffeur(courseB.id));
    await directA.abonner(statut(courseA.id));
    await directB.abonner(statut(courseB.id));
    for (const session of [directPassagerA, directPassagerB, directA, directB]) {
      expect(session.erreurs, 'chacun suit sa propre course').toEqual([]);
    }

    await test.step('Cloisonnement : ni REST ni temps réel ne donnent la course de l\'autre', async () => {
      for (const [lecteur, autre] of [
        [passagerA, courseB],
        [passagerB, courseA],
        [a.api, courseB],
        [b.api, courseA],
      ] as const) {
        const lecture = await lecteur.lireCourse(autre.id);
        expect(lecture.statut, JSON.stringify(lecture.corps)).toBe(404);
        expect((await lecteur.listerEvenementsCourse(autre.id)).statut).toBe(404);
      }
      for (const [lecteur, sienne, autre] of [
        [passagerA, courseA, courseB],
        [passagerB, courseB, courseA],
        [a.api, courseA, courseB],
        [b.api, courseB, courseA],
      ] as const) {
        const liste = await coursesLisibles(lecteur);
        expect(liste).toContain(sienne.id);
        expect(liste).not.toContain(autre.id);
      }
      await refuseLAbonnement(await scene.ouvrirStomp('passager-test'), statut(courseB.id));
      await refuseLAbonnement(await scene.ouvrirStomp('passager-test'), positionDuChauffeur(courseB.id));
      await refuseLAbonnement(await second.ouvrirStomp(), statut(courseA.id));
      await refuseLAbonnement(await second.ouvrirStomp(), positionDuChauffeur(courseA.id));
      await refuseLAbonnement(await scene.ouvrirStompChauffeur(), statut(courseB.id));
      await refuseLAbonnement(await scene.ouvrirStompSecondChauffeur(), statut(courseA.id));

      const surLaSienne = await a.api.signalerArrivee(courseB.id);
      expect(surLaSienne.statut, 'le premier chauffeur ne fait pas avancer la course du second').toBe(404);
      expect((await b.api.signalerArrivee(courseA.id)).statut).toBe(404);
    });

    let mesureA = '';
    let mesureB = '';
    await test.step('Les deux courses avancent en alternance ; chaque geste ne change que sa course', async () => {
      // Positions mesurées après l'acceptation, avant la prise en charge (websocket.md 3.5).
      await pause(300);
      mesureA = await placer(a, departA);
      mesureB = await placer(b, departB);
      // La position est publiée de façon asynchrone et seulement tant que la course est active :
      // l'attendre chez chaque passager avant de faire avancer les courses.
      for (const [session, course, mesure] of [
        [directPassagerA, courseA, mesureA],
        [directPassagerB, courseB, mesureB],
      ] as const) {
        await session.attendreMessage(
          `DRIVER_POSITION de la course ${course.id}`,
          (m) =>
            m.type === 'DRIVER_POSITION' &&
            m.data['rideId'] === course.id &&
            memeInstant(m.data['recordedAt'] as string, mesure),
        );
      }

      const attendus = async (statutA: Course['status'], statutB: Course['status']): Promise<void> => {
        expect((await operateur.lireCourse(courseA.id)).corps.status).toBe(statutA);
        expect((await operateur.lireCourse(courseB.id)).corps.status).toBe(statutB);
      };
      expect((await a.api.signalerArrivee(courseA.id)).statut).toBe(200);
      await attendus('SUR_PLACE', 'ACCEPTEE');
      expect((await b.api.signalerArrivee(courseB.id)).statut).toBe(200);
      await attendus('SUR_PLACE', 'SUR_PLACE');
      expect((await b.api.demarrerCourse(courseB.id)).statut).toBe(200);
      await attendus('SUR_PLACE', 'EN_COURSE');
      expect((await a.api.demarrerCourse(courseA.id)).statut).toBe(200);
      await attendus('EN_COURSE', 'EN_COURSE');
      expect((await a.api.terminerCourse(courseB.id)).statut, 'terminer la course de l\'autre').toBe(404);
      expect((await b.api.terminerCourse(courseB.id)).statut).toBe(200);
      await attendus('EN_COURSE', 'TERMINEE');
      expect((await a.api.encaisserEspeces(courseB.id, tarif.corps.priceXof)).statut, 'encaisser la course de l\'autre').toBe(404);
      expect((await b.api.encaisserEspeces(courseB.id, tarif.corps.priceXof)).statut).toBe(201);
      await attendus('EN_COURSE', 'PAYEE');
      expect((await a.api.terminerCourse(courseA.id)).statut).toBe(200);
      expect((await a.api.encaisserEspeces(courseA.id, tarif.corps.priceXof)).statut).toBe(201);
      await attendus('PAYEE', 'PAYEE');
    });

    await test.step('Fin : un seul paiement et un journal propre à chaque course', async () => {
      for (const [course, chauffeur] of [
        [courseA, a],
        [courseB, b],
      ] as const) {
        const paiements = await operateur.listerPaiementsCourse(course.id);
        expect(paiements.corps.items).toHaveLength(1);
        expect(paiements.corps.items[0]?.amountXof).toBe(tarif.corps.priceXof);
        const journal = (await operateur.listerEvenementsCourse(course.id)).corps.items;
        expect(journal.map((e) => e.toStatus)).toEqual([
          'DEMANDEE',
          'RECHERCHE',
          'ACCEPTEE',
          'SUR_PLACE',
          'EN_COURSE',
          'TERMINEE',
          'PAYEE',
        ]);
        for (const evenement of journal.filter((e) => e.actor.role === 'DRIVER')) {
          expect(evenement.actor.userId).toBe(chauffeur.identite.driverId);
        }
      }
    });

    await test.step('Temps réel : chaque passager et chaque chauffeur n\'a reçu que sa course ; aucun nom de famille au passager', async () => {
      for (const [session, course] of [
        [directPassagerA, courseA],
        [directPassagerB, courseB],
        [directA, courseA],
        [directB, courseB],
      ] as const) {
        await session.attendreMessage(
          'RIDE_STATUS_CHANGED vers PAYEE',
          (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['toStatus'] === 'PAYEE',
        );
        expect([...new Set(session.messages.map(courseDuMessage))]).toEqual([course.id]);
      }
      for (const [session, course, mesure, autreMesure] of [
        [offresA, courseA, mesureA, mesureB],
        [offresB, courseB, mesureB, mesureA],
      ] as const) {
        expect(session.messages.map((m) => m.type)).toContain('DISPATCH_OFFER');
        expect([...new Set(session.messages.map(courseDuMessage))], 'file personnelle du chauffeur').toEqual([course.id]);
        expect(mesure).not.toBe(autreMesure);
      }
      for (const [session, mesure] of [
        [directPassagerA, mesureA],
        [directPassagerB, mesureB],
      ] as const) {
        const positions = session.messages.filter((m) => m.type === 'DRIVER_POSITION');
        expect(positions.length, 'le passager suit son chauffeur').toBeGreaterThan(0);
        for (const position of positions) {
          expect(memeInstant(position.data['recordedAt'] as string, mesure), 'position de son seul chauffeur').toBe(true);
        }
        expect(cheminsDeLaCle(session.messages, 'lastName'), 'nom de famille dans le temps réel du passager').toEqual([]);
        for (const nom of [CHAUFFEUR_DE_TEST.nom, SECOND_CHAUFFEUR_DE_TEST.nom]) {
          expect(contientLeTexte(session.messages, nom)).toBe(false);
        }
      }
      // Témoin : la même recherche trouve le nom de famille dans la vue du back-office.
      await flotte.attendreMessage(
        'PAYEE des deux courses sur la flotte',
        (m) => m.data['rideId'] === courseA.id && m.data['toStatus'] === 'PAYEE',
      );
      expect(contientLeTexte(flotte.messages, SECOND_CHAUFFEUR_DE_TEST.nom)).toBe(true);
      expect(cheminsDeLaCle(flotte.messages, 'lastName').length).toBeGreaterThan(0);
    });

    await test.step('REST du passager : aucun nom de famille dans les réponses reçues', async () => {
      for (const passager of [passagerA, passagerB]) {
        const corps = passager.journal.map((echange) => echange.corpsReponse);
        expect(cheminsDeLaCle(corps, 'lastName')).toEqual([]);
        for (const nom of [CHAUFFEUR_DE_TEST.nom, SECOND_CHAUFFEUR_DE_TEST.nom]) {
          expect(contientLeTexte(corps, nom)).toBe(false);
        }
      }
    });
  });
});
