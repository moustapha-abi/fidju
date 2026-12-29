import { type TestInfo } from '@playwright/test';
import { type ClientApi, type Course } from '../outils/api';
import { clientApiChauffeur } from '../outils/chauffeur';
import { expect, test, type SceneChauffeur } from '../outils/fixtures';

/**
 * Critère de sortie G2 n° 4, scénarios G2-4.2 (tablette d'un autre véhicule) et G2-4.5 (course en cours vue depuis une
 * autre tablette) : règle « Tablette appelante » (contrat, section « Sécurité et rôles » ; ADR 0040, point 5 ;
 * `backend/README.md`). Partie API seulement.
 *
 * Le premier chauffeur de test se connecte sur la tablette du second (jeton du client `fidju-tablette-<tabletId>` de
 * celle-ci) : aucun compte, client Keycloak ni numéro n'est ajouté à ceux du préalable P2.
 *
 * Ce fichier s'appelle `g2-9-4-…` : il met le second tricycle en service et passe donc après les scénarios à un seul
 * tricycle.
 */

/** Client HTTP du chauffeur `a` connecté sur la tablette du véhicule de `b`. */
function surLaTabletteDe(a: SceneChauffeur, b: SceneChauffeur): ClientApi {
  return clientApiChauffeur({
    ...a.identite,
    tabletId: b.identite.tabletId,
    vehicleId: b.identite.vehicleId,
    clientId: b.identite.clientId,
  });
}

async function joindreJournal(testInfo: TestInfo, api: ClientApi): Promise<void> {
  await testInfo.attach('JRN-API (chauffeur sur l’autre tablette)', {
    body: JSON.stringify(api.journal, null, 2),
    contentType: 'application/json',
  });
}

async function coursesDe(operateur: ClientApi, chauffeur: SceneChauffeur): Promise<string[]> {
  const courses = await operateur.parcourirPages<Course>('/api/v1/rides', { driverId: chauffeur.identite.driverId });
  return courses.map((course) => course.id).sort();
}

function attendreInconnue(reponse: { statut: number; code: string | undefined; corps: unknown }, geste: string): void {
  expect(reponse.statut, `${geste} : ${JSON.stringify(reponse.corps)}`).toBe(404);
  expect(reponse.code, geste).toBe('RESOURCE_NOT_FOUND');
}

test.describe('Critère 4 — tablette d’un autre véhicule', () => {
  test('G2-4.2 · depuis la tablette d’un autre véhicule : 409 NO_OPEN_SHIFT, aucune course créée, service ni lu ni fermé [contrat « Tablette appelante », ADR 0040]', async ({
    scene,
  }, testInfo) => {
    const a = await scene.chauffeur();
    const b = await scene.secondChauffeur();
    const autreTablette = surLaTabletteDe(a, b);
    const avantA = await coursesDe(scene.operateur, a);
    const avantB = await coursesDe(scene.operateur, b);

    try {
      // Témoin : sur sa tablette, le chauffeur a bien un service ouvert ; sur l'autre, il n'en voit aucun.
      expect((await a.api.lireServiceCourant()).corps?.id).toBe(a.service.id);
      expect((await autreTablette.lireServiceCourant()).statut).toBe(204);

      const refus = await autreTablette.creerCourseHelee(scene.decor.depart.point);
      if (refus.statut === 201) {
        scene.suivre(refus.corps.id);
      }
      expect(refus.statut, JSON.stringify(refus.corps)).toBe(409);
      expect(refus.code).toBe('NO_OPEN_SHIFT');
      expect(await coursesDe(scene.operateur, a)).toEqual(avantA);
      expect(await coursesDe(scene.operateur, b)).toEqual(avantB);

      attendreInconnue(
        await autreTablette.fermerService(a.service.id, a.service.startOdometerKm),
        'closeShift depuis l’autre tablette',
      );
      expect((await a.api.lireServiceCourant()).corps?.id, 'le service reste ouvert').toBe(a.service.id);
      expect((await b.api.lireServiceCourant()).corps?.id, 'le service de l’autre tricycle reste ouvert').toBe(
        b.service.id,
      );
    } finally {
      await joindreJournal(testInfo, autreTablette);
    }
  });

  test('G2-4.5 · course hélée en cours : ni lue, ni modifiée, ni terminée, ni encaissée depuis la tablette d’un autre véhicule [contrat « Tablette appelante », ADR 0040]', async ({
    scene,
  }, testInfo) => {
    const a = await scene.chauffeur();
    const b = await scene.secondChauffeur();
    const autreTablette = surLaTabletteDe(a, b);
    const { decor, operateur } = scene;

    const creation = await a.api.creerCourseHelee(decor.depart.point);
    expect(creation.statut, JSON.stringify(creation.corps)).toBe(201);
    const rideId = creation.corps.id;
    scene.suivre(rideId);

    try {
      await test.step('Course EN_COURSE : inconnue pour l’autre tablette, inchangée pour le back-office', async () => {
        const avant = (await operateur.lireCourse(rideId)).corps;
        expect(avant.status).toBe('EN_COURSE');

        attendreInconnue(await autreTablette.lireCourse(rideId), 'getRide');
        const listees = await autreTablette.parcourirPages<Course>('/api/v1/rides');
        expect(listees.map((course) => course.id)).not.toContain(rideId);
        attendreInconnue(await autreTablette.definirDestination(rideId, decor.arrivee), 'setRideDropoff');
        attendreInconnue(await autreTablette.annulerCourse(rideId, 'Essai e2e depuis une autre tablette'), 'cancelRide');
        attendreInconnue(await autreTablette.terminerCourse(rideId, undefined, decor.arrivee), 'completeRide');

        const apres = (await operateur.lireCourse(rideId)).corps;
        expect(apres.status).toBe('EN_COURSE');
        expect(apres.revision).toBe(avant.revision);
      });

      await test.step('Course TERMINEE : aucun encaissement depuis l’autre tablette, puis encaissement sur la bonne', async () => {
        const fin = await a.api.terminerCourse(rideId, undefined, decor.arrivee);
        expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
        const montant = fin.corps.amountDueXof;

        attendreInconnue(await autreTablette.encaisserEspeces(rideId, montant), 'recordCashPayment');
        expect((await operateur.lireCourse(rideId)).corps.status).toBe('TERMINEE');
        const paiements = await operateur.listerPaiementsCourse(rideId);
        expect(paiements.statut, JSON.stringify(paiements.corps)).toBe(200);
        expect(paiements.corps.items, 'aucun paiement enregistré').toEqual([]);

        const encaissement = await a.api.encaisserEspeces(rideId, montant);
        expect(encaissement.statut, JSON.stringify(encaissement.corps)).toBe(201);
        expect((await operateur.lireCourse(rideId)).corps.status).toBe('PAYEE');
      });
    } finally {
      await joindreJournal(testInfo, autreTablette);
    }
  });
});
