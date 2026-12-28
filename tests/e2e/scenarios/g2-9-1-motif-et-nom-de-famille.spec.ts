import { nouvelleCle, type ClientApi, type Course } from '../outils/api';
import { pause } from '../outils/attente';
import { CHAUFFEUR_DE_TEST } from '../outils/chauffeur';
import { cheminsDeLaCle, contientLeTexte } from '../outils/confidentialite';
import { commanderEtAttendreOperateur } from '../outils/course-passager';
import { expect, test, type Scene, type SceneChauffeur } from '../outils/fixtures';
import { construirePoints, garantirParametresDeSuivi } from '../outils/positions';
import { type SessionStomp } from '../outils/stomp';

/**
 * Critère de sortie G2 n° 2, scénario G2-2.15 : le motif d'annulation saisi par le chauffeur ou par l'opérateur
 * (ADR 0084, décision 3) et le nom de famille du chauffeur sont absents de tout ce que le passager reçoit, messages
 * temps réel et réponses REST. Témoins positifs : le back-office reçoit les deux, et le passager relit le motif qu'il a
 * saisi lui-même, avec la même recherche.
 *
 * Partie API et STOMP, attribution à la main (aucun tricycle n'a de position avant la commande). Données : `passager-test`,
 * le chauffeur de test, des motifs fictifs uniques par exécution.
 */

const FLEET_RIDES = '/topic/fleet/rides';
const statut = (rideId: string): string => `/topic/rides/${rideId}/status`;
const positionDuChauffeur = (rideId: string): string => `/topic/rides/${rideId}/driver-position`;

interface CourseSuivie {
  chauffeur: SceneChauffeur;
  passager: ClientApi;
  course: Course;
  direct: SessionStomp;
  flotte: SessionStomp;
}

/** Commande, attribution à la main, abonnements du passager et une position : la course est `ACCEPTEE` et suivie. */
async function courseAccepteeEtSuivie(scene: Scene): Promise<CourseSuivie> {
  const { operateur, decor } = scene;
  const passager = scene.client('passager-test');
  await garantirParametresDeSuivi(scene.client('admin-test'));
  const chauffeur = await scene.chauffeur();
  const flotte = await scene.ouvrirStomp('operateur-test');
  await flotte.abonner(FLEET_RIDES);
  const course = await commanderEtAttendreOperateur({
    passager,
    operateur,
    chauffeur: chauffeur.api,
    decor,
    suivre: scene.suivre,
  });
  const direct = await scene.ouvrirStomp('passager-test');
  await direct.abonner(statut(course.id));
  const attribution = await operateur.attribuerCourse(course.id, chauffeur.identite.driverId);
  expect(attribution.statut, JSON.stringify(attribution.corps)).toBe(200);
  await direct.abonner(positionDuChauffeur(course.id));
  expect(direct.erreurs, 'abonnements du passager acceptés').toEqual([]);
  await pause(300);
  const [point] = construirePoints(decor.depart.point, [Date.now() - 50]);
  const envoi = await chauffeur.api.envoyerPositions(chauffeur.service.id, [point as NonNullable<typeof point>]);
  expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
  await direct.attendreMessage('DRIVER_POSITION', (m) => m.type === 'DRIVER_POSITION' && m.data['rideId'] === course.id);
  return { chauffeur, passager, course, direct, flotte };
}

/** Lit la course par les trois routes du passager, et rend ce qu'il a reçu par elles depuis le début du test. */
async function toutLeRestDuPassager(passager: ClientApi, rideId: string): Promise<unknown[]> {
  const lue = await passager.lireCourse(rideId);
  expect(lue.statut, JSON.stringify(lue.corps)).toBe(200);
  const journal = await passager.listerEvenementsCourse(rideId);
  expect(journal.statut, JSON.stringify(journal.corps)).toBe(200);
  const liste = await passager.parcourirPages<Course>('/api/v1/rides', { status: 'ANNULEE' });
  expect(liste.map((c) => c.id)).toContain(rideId);
  return passager.journal.map((echange) => echange.corpsReponse);
}

async function controlerAnnulation(
  suivie: CourseSuivie,
  motif: string,
  role: 'OPERATOR' | 'DRIVER',
): Promise<void> {
  const { passager, course, direct, flotte } = suivie;
  const annonce = await direct.attendreMessage(
    'RIDE_STATUS_CHANGED vers ANNULEE chez le passager',
    (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === course.id && m.data['toStatus'] === 'ANNULEE',
  );
  const vue = annonce.data['ride'] as Course;
  expect(vue.cancellation?.cancelledBy.role, 'le rôle de l\'auteur reste rendu').toBe(role);

  const rest = await toutLeRestDuPassager(passager, course.id);
  for (const [canal, recu] of [
    ['temps réel', direct.messages],
    ['REST', rest],
  ] as const) {
    expect(contientLeTexte(recu, motif), `${canal} : motif d'annulation (ADR 0084)`).toBe(false);
    expect(cheminsDeLaCle(recu, 'lastName'), `${canal} : nom de famille du chauffeur`).toEqual([]);
    expect(contientLeTexte(recu, CHAUFFEUR_DE_TEST.nom), `${canal} : valeur du nom de famille`).toBe(false);
  }
  expect(cheminsDeLaCle(direct.messages, 'reason'), 'aucun champ « reason » dans le temps réel du passager').toEqual([]);

  // Témoin positif : le back-office reçoit le motif et le nom de famille par les mêmes messages.
  const cote = await flotte.attendreMessage(
    'ANNULEE sur la flotte',
    (m) => m.data['rideId'] === course.id && m.data['toStatus'] === 'ANNULEE',
  );
  expect(cote.messageId, 'même message, vue propre à chaque catégorie').toBe(annonce.messageId);
  expect(contientLeTexte(cote, motif)).toBe(true);
  expect(contientLeTexte(flotte.messages, CHAUFFEUR_DE_TEST.nom)).toBe(true);
}

test.describe('Critère 2 — ce que le passager ne reçoit pas', () => {
  test('G2-2.15 (opérateur) · annulation par l\'opérateur : ni motif ni nom de famille au passager, en temps réel et par REST [ADR 0084, ADR 0033, websocket.md 3.4]', async ({
    scene,
  }) => {
    test.setTimeout(90_000);
    const suivie = await courseAccepteeEtSuivie(scene);
    const motif = `Motif opérateur fictif ${nouvelleCle()}`;
    const annulee = await scene.operateur.annulerCourse(suivie.course.id, motif);
    expect(annulee.statut, JSON.stringify(annulee.corps)).toBe(200);
    expect(annulee.corps.cancellation?.reason).toBe(motif);
    await controlerAnnulation(suivie, motif, 'OPERATOR');
  });

  test('G2-2.15 (chauffeur) · annulation par le chauffeur sur place : ni motif ni nom de famille au passager, en temps réel et par REST [L1-RID-04, ADR 0084, websocket.md 3.4]', async ({
    scene,
  }) => {
    test.setTimeout(90_000);
    const suivie = await courseAccepteeEtSuivie(scene);
    const { chauffeur, course, direct } = suivie;
    expect((await chauffeur.api.signalerArrivee(course.id)).statut).toBe(200);
    await direct.attendreMessage(
      'SUR_PLACE chez le passager',
      (m) => m.data['rideId'] === course.id && m.data['toStatus'] === 'SUR_PLACE',
    );
    const motif = `Motif chauffeur fictif ${nouvelleCle()}`;
    const annulee = await chauffeur.api.annulerCourse(course.id, motif);
    expect(annulee.statut, JSON.stringify(annulee.corps)).toBe(200);
    expect(annulee.corps.status).toBe('ANNULEE');
    await controlerAnnulation(suivie, motif, 'DRIVER');
  });

  test('G2-2.15 (témoin) · le passager qui annule relit son propre motif, en temps réel et par REST [ADR 0084, décision 3]', async ({
    scene,
  }) => {
    test.setTimeout(90_000);
    const { passager, course, direct } = await courseAccepteeEtSuivie(scene);
    const motif = `Motif passager fictif ${nouvelleCle()}`;
    const annulee = await passager.annulerCourse(course.id, motif);
    expect(annulee.statut, JSON.stringify(annulee.corps)).toBe(200);
    const annonce = await direct.attendreMessage(
      'ANNULEE chez le passager',
      (m) => m.data['rideId'] === course.id && m.data['toStatus'] === 'ANNULEE',
    );
    expect(contientLeTexte(annonce, motif)).toBe(true);
    expect(contientLeTexte((await passager.lireCourse(course.id)).corps, motif)).toBe(true);
    expect(cheminsDeLaCle(direct.messages, 'lastName')).toEqual([]);
  });
});
