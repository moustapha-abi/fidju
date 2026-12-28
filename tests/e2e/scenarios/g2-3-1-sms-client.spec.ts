import { readFileSync } from 'node:fs';
import { nouvelleCle, type Course } from '../outils/api';
import { attendreJusqua, pause } from '../outils/attente';
import { lireConfig } from '../outils/config';
import { FauxLAfricaMobile } from '../outils/faux-sms';
import { expect, test, type Scene } from '../outils/fixtures';
import { exigerPileDeDeveloppement } from '../outils/keycloak-admin';
import { NUMERO_HORS_LISTE_FICTIF, NUMEROS_FICTIFS } from '../donnees/numeros-fictifs';

/**
 * Critère de sortie G2 n° 3, SMS au client d'une course saisie par l'opérateur : G2-3.1 (partie SMS) et G2-3.3 (étape 1,
 * numéro hors liste fermée). Catalogue `tests/e2e/README.md`, section 4 ; ADR 0071, décision 14 ; ADR 0062, décisions 2
 * et 4 ; L1-NOT-01.
 *
 * Le cœur envoie par son adaptateur LAfricaMobile, pointé vers le bouchon local (`outils/faux-sms.ts`) : aucun SMS réel,
 * aucun appel sortant. Pile exigée : celle de `.github/workflows/e2e.yml` (README, sections 6.16 et 6.19). Aucune base
 * neuve n'est exigée. Le plafond quotidien (G2-3.3, étape 2) n'est pas joué : il demande un cœur relancé avec un autre
 * plafond.
 *
 * Preuves : JRN-API (opérateur, chauffeur), SMS reçus par le bouchon (numéros masqués), lignes du journal du cœur.
 */

/** Textes des SMS d'étape (`backend/src/main/resources/notification/sms-messages.properties`). */
const SMS_ACCEPTEE = 'Course acceptee. Votre chauffeur est en route.';
const SMS_SUR_PLACE = 'Votre tricycle est sur place. Rejoignez-le au point de prise en charge.';

/** Attente avant de conclure qu'aucun SMS de plus n'arrive : l'envoi suit la transition, hors de la réponse HTTP. */
const DELAI_SANS_SMS_MS = 3_000;

async function saisirCourse(scene: Scene, customerPhone: string): Promise<Course> {
  const { operateur, decor } = scene;
  const estimation = await operateur.creerEstimation({
    pickup: decor.depart.point,
    dropoff: decor.arrivee.point,
    customerPhone,
  });
  expect(estimation.statut, `createPriceEstimate : ${JSON.stringify(estimation.corps)}`).toBe(201);
  const creation = await operateur.creerCourseOperateur({
    priceEstimateId: estimation.corps.id,
    customerPhone,
    customerName: 'Client fictif e2e',
    customerLanguage: 'fr',
    pickup: decor.depart,
    dropoff: decor.arrivee,
    paymentMethod: 'CASH',
  });
  expect(creation.statut, `createOperatorRide : ${JSON.stringify(creation.corps)}`).toBe(201);
  scene.suivre(creation.corps.id);
  return creation.corps;
}

test.describe('Critère 3 — SMS au client de la course saisie par l\'opérateur', () => {
  let sms: FauxLAfricaMobile;

  test.beforeAll(async () => {
    const config = lireConfig();
    // Avant le bouchon : on n'agit que sur la pile de développement.
    await exigerPileDeDeveloppement(config);
    sms = await FauxLAfricaMobile.demarrer(config.smsBouchonPort);
  });

  test.afterAll(async () => {
    await sms?.arreter();
  });

  test('G2-3.1 · SMS au client à « Acceptée » et « Sur place » seulement, une fois chacun [ADR 0071 décision 14, ADR 0062, L1-NOT-01, createOperatorRide, assignRideManually, markRideArrived, startRide, completeRide, recordCashPayment]', async ({
    scene,
  }, testInfo) => {
    const numero = NUMEROS_FICTIFS[6] as string;
    const { operateur } = scene;
    const { api, identite } = await scene.chauffeur();
    const course = await saisirCourse(scene, numero);

    await test.step('Création puis bascule chez l\'opérateur : aucun SMS', async () => {
      await attendreJusqua('course chez l\'opérateur', async () => {
        const lue = await operateur.lireCourse(course.id);
        return lue.corps.status === 'DISPATCH_OPERATEUR' ? lue.corps : undefined;
      });
      await pause(DELAI_SANS_SMS_MS);
      expect(sms.messagesRecus(numero)).toEqual([]);
    });

    const cleAttribution = nouvelleCle();
    await test.step('Acceptée : un SMS, au texte sans accent ; rejeu de l\'attribution : pas de second SMS', async () => {
      const attribution = await operateur.attribuerCourse(course.id, identite.driverId, cleAttribution);
      expect(attribution.statut, JSON.stringify(attribution.corps)).toBe(200);
      expect(await sms.attendreMessages(numero, 1)).toEqual([SMS_ACCEPTEE]);
      const rejeu = await operateur.attribuerCourse(course.id, identite.driverId, cleAttribution);
      expect(rejeu.rejouee).toBe(true);
    });

    const cleArrivee = nouvelleCle();
    await test.step('Sur place : un second SMS ; rejeu de l\'arrivée : pas de troisième', async () => {
      const arrivee = await api.signalerArrivee(course.id, cleArrivee);
      expect(arrivee.statut, JSON.stringify(arrivee.corps)).toBe(200);
      expect(await sms.attendreMessages(numero, 2)).toEqual([SMS_ACCEPTEE, SMS_SUR_PLACE]);
      const rejeu = await api.signalerArrivee(course.id, cleArrivee);
      expect(rejeu.rejouee).toBe(true);
    });

    await test.step('Démarrage, fin et encaissement : aucun autre SMS', async () => {
      const depart = await api.demarrerCourse(course.id);
      expect(depart.statut, JSON.stringify(depart.corps)).toBe(200);
      const fin = await api.terminerCourse(course.id);
      expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
      const especes = await api.encaisserEspeces(course.id, fin.corps.amountDueXof);
      expect(especes.statut, JSON.stringify(especes.corps)).toBe(201);
      expect((await operateur.lireCourse(course.id)).corps.status).toBe('PAYEE');
      await pause(DELAI_SANS_SMS_MS);
      expect(sms.messagesRecus(numero)).toEqual([SMS_ACCEPTEE, SMS_SUR_PLACE]);
    });

    // L'adaptateur a envoyé les cinq champs attendus, sous l'expéditeur « Fidju » : le bouchon n'a rien refusé.
    expect(sms.refus).toEqual({ identifiants: 0, corps: 0, methode: 0 });
    await testInfo.attach('SMS-BOUCHON (numéros masqués)', {
      body: JSON.stringify({ expediteur: 'Fidju', textes: sms.messagesRecus(numero) }, null, 2),
      contentType: 'application/json',
    });
  });

  test('G2-3.3 · numéro hors liste fermée : aucun SMS, refus journalisé sans le numéro, la course suit son cycle [ADR 0062 décision 4, createOperatorRide, assignRideManually, markRideArrived]', async ({
    scene,
  }, testInfo) => {
    const numero = NUMERO_HORS_LISTE_FICTIF;
    const journal = lireConfig().journalCoeur;
    if (process.env['CI']) {
      expect(journal, 'FIDJU_E2E_JOURNAL_COEUR est exigé en CI : le refus se lit au journal du cœur').toBeTruthy();
    }
    const { operateur } = scene;
    const { api, identite } = await scene.chauffeur();
    /** Lignes du journal du cœur portant ce motif. */
    const lignes = (motif: string): string[] =>
      journal ? readFileSync(journal, 'utf8').split('\n').filter((ligne) => ligne.includes(motif)) : [];
    const motifRefus = `Envoi de SMS réel refusé (numéro hors liste) : numéro se terminant par ${numero.slice(-2)}`;
    // Relevé avant la course : seuls les refus ajoutés par elle comptent.
    const refusAvant = lignes(motifRefus).length;
    const course = await saisirCourse(scene, numero);
    const attendreRefus = async (statut: string): Promise<void> => {
      if (!journal) {
        await pause(DELAI_SANS_SMS_MS);
        return;
      }
      await attendreJusqua(`refus du SMS « ${statut} » au journal du cœur`, () =>
        lignes(`course ${course.id} statut ${statut} non envoyé`).length > 0 ? true : undefined,
      );
    };

    // Effet du refus sur la course : « à relever, sans attendu fixé » au catalogue ; constaté ici, le cycle continue.
    await attendreJusqua('course chez l\'opérateur', async () => {
      const lue = await operateur.lireCourse(course.id);
      return lue.corps.status === 'DISPATCH_OPERATEUR' ? lue.corps : undefined;
    });
    const attribution = await operateur.attribuerCourse(course.id, identite.driverId);
    expect(attribution.statut, JSON.stringify(attribution.corps)).toBe(200);
    await attendreRefus('ACCEPTEE');
    const arrivee = await api.signalerArrivee(course.id);
    expect(arrivee.statut, JSON.stringify(arrivee.corps)).toBe(200);
    await attendreRefus('SUR_PLACE');
    expect(sms.messagesRecus(numero)).toEqual([]);

    if (!journal) {
      testInfo.annotations.push({ type: 'non joué', description: 'journal du cœur (FIDJU_E2E_JOURNAL_COEUR absent)' });
      return;
    }
    const refus = lignes(motifRefus).slice(refusAvant);
    expect(refus.length, 'un refus journalisé par étape, avec les deux derniers chiffres seulement').toBeGreaterThanOrEqual(2);
    // Forme nationale, avec « 221 » ou « +221 ». Les bornes écartent une suite de chiffres prise dans un identifiant.
    // Le message d'échec ne recopie pas le journal.
    const numeroEntier = new RegExp(`(?<![0-9A-Fa-f])(?:\\+?221)?${numero.slice(4)}(?![0-9A-Fa-f])`);
    expect(numeroEntier.test(readFileSync(journal, 'utf8')), 'numéro complet présent au journal du cœur').toBe(false);
    await testInfo.attach('JRN-CŒUR (refus des SMS)', {
      body: [...lignes(`course ${course.id} statut`), ...refus].join('\n'),
      contentType: 'text/plain',
    });
  });
});
