import { nouvelleCle, type ClientApi, type Course, type Estimation, type Paiement, type ReponseApi } from '../outils/api';
import { libererPassager } from '../outils/attribution';
import { expect, test } from '../outils/fixtures';
import { ecartsDuRefus } from '../outils/refus';

/**
 * L1-SEC-01, partie 3 : une clé d'idempotence reprise par un autre compte ne rend jamais la réponse d'autrui (contrat,
 * section « Idempotence » : « la clé étant rattachée à l'appelant »). Catalogue `tests/e2e/README.md`, section 6.31.
 *
 * Comptes fictifs : les deux passagers et les deux chauffeurs des sections 6.10 et 6.17. Preuve : JRN-API par compte.
 */

/** La réponse est traitée pour elle-même : ni rejouée, ni porteuse d'un identifiant de l'autre compte. */
function exigerRienDAutrui(reponse: ReponseApi<unknown>, identifiantsDAutrui: string[]): void {
  expect(reponse.rejouee, 'en-tête Idempotent-Replayed').toBe(false);
  const corps = JSON.stringify(reponse.corps);
  for (const identifiant of identifiantsDAutrui) {
    expect(corps.includes(identifiant), 'identifiant de l\'autre compte dans la réponse').toBe(false);
  }
}

test.describe('L1-SEC-01 — clé d\'idempotence d\'un autre compte', () => {
  test('passagers : même clé et même corps, l\'estimation et la course d\'autrui ne sont jamais rendues [createPriceEstimate, createPassengerRide]', async ({
    scene,
  }) => {
    test.setTimeout(90_000);
    const { operateur, decor } = scene;
    const premier = scene.client('passager-test');
    const second = (await scene.secondPassager()).api;
    await libererPassager(premier, operateur);
    await libererPassager(second, operateur);

    const demande = { pickup: decor.depart.point, dropoff: decor.arrivee.point };
    const estimer = (client: ClientApi, cle: string) => client.post<Estimation>('/api/v1/pricing/estimates', demande, cle);
    const cleEstimation = nouvelleCle();
    const sienne = await estimer(premier, cleEstimation);
    expect(sienne.statut, JSON.stringify(sienne.corps)).toBe(201);
    const autre = await estimer(second, cleEstimation);
    expect(autre.statut, JSON.stringify(autre.corps)).toBe(201);
    exigerRienDAutrui(autre, [sienne.corps.id]);

    const commande = (priceEstimateId: string) =>
      ({ priceEstimateId, pickup: decor.depart, dropoff: decor.arrivee, paymentMethod: 'CASH' }) as const;
    const cleCourse = nouvelleCle();
    const course = await premier.creerCoursePassager(commande(sienne.corps.id), cleCourse);
    expect(course.statut, JSON.stringify(course.corps)).toBe(201);
    scene.suivre(course.corps.id);

    // Le second reprend la clé ET le corps du premier : sa requête est traitée pour lui, l'estimation n'est pas la sienne.
    const reprise = await second.creerCoursePassager(commande(sienne.corps.id), cleCourse);
    expect([reprise.statut, reprise.code], JSON.stringify(reprise.corps)).toEqual([404, 'RESOURCE_NOT_FOUND']);
    exigerRienDAutrui(reprise, [course.corps.id, sienne.corps.id]);
    expect(ecartsDuRefus(reprise.corps)).toEqual([]);

    const propre = await second.creerCoursePassager(commande(autre.corps.id), nouvelleCle());
    expect(propre.statut, JSON.stringify(propre.corps)).toBe(201);
    scene.suivre(propre.corps.id);
    expect(propre.corps.id).not.toBe(course.corps.id);

    // Témoin : la réponse du premier est bien mémorisée sous cette clé, et lui seul la retrouve.
    const rejeu = await premier.creerCoursePassager(commande(sienne.corps.id), cleCourse);
    expect([rejeu.statut, rejeu.rejouee, rejeu.corps.id]).toEqual([201, true, course.corps.id]);
  });

  test('chauffeurs : course hélée et encaissement repris sous la même clé, rien du premier n\'est rendu [createHailedRide, recordCashPayment]', async ({
    scene,
  }) => {
    test.setTimeout(90_000);
    const { decor } = scene;
    const premier = (await scene.chauffeur()).api;
    const second = (await scene.secondChauffeur()).api;

    const cleCourse = nouvelleCle();
    const helee = (client: ClientApi) => client.creerCourseHelee(decor.depart.point, decor.arrivee, cleCourse);
    const sienne = await helee(premier);
    expect(sienne.statut, JSON.stringify(sienne.corps)).toBe(201);
    scene.suivre(sienne.corps.id);
    const autre = await helee(second);
    expect(autre.statut, JSON.stringify(autre.corps)).toBe(201);
    scene.suivre(autre.corps.id);
    exigerRienDAutrui(autre, [sienne.corps.id, sienne.corps.shiftId as string]);

    const terminer = async (client: ClientApi, course: Course): Promise<number> => {
      const fin = await client.terminerCourse(course.id);
      expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
      return fin.corps.amountDueXof;
    };
    const du = await terminer(premier, sienne.corps);
    const duSecond = await terminer(second, autre.corps);

    const clePaiement = nouvelleCle();
    const encaisser = (client: ClientApi): Promise<ReponseApi<Paiement>> =>
      client.encaisserEspeces(sienne.corps.id, du, clePaiement);
    const encaisse = await encaisser(premier);
    expect(encaisse.statut, JSON.stringify(encaisse.corps)).toBe(201);

    const reprise = await encaisser(second);
    expect([reprise.statut, reprise.code], JSON.stringify(reprise.corps)).toEqual([404, 'RESOURCE_NOT_FOUND']);
    exigerRienDAutrui(reprise, [encaisse.corps.id]);
    expect(ecartsDuRefus(reprise.corps, [sienne.corps.id])).toEqual([]);

    const rejeu = await encaisser(premier);
    expect([rejeu.statut, rejeu.rejouee, rejeu.corps.id]).toEqual([201, true, encaisse.corps.id]);

    const propre = await second.encaisserEspeces(autre.corps.id, duSecond);
    expect(propre.statut, JSON.stringify(propre.corps)).toBe(201);
  });
});
