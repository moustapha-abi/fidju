import { isDeepStrictEqual } from 'node:util';
import { ClientApi, nouvelleCle, type Course, type Estimation, type Point } from '../outils/api';
import { attendreJusqua, pause } from '../outils/attente';
import { libererPassager } from '../outils/attribution';
import { lireConfig } from '../outils/config';
import { expect, test } from '../outils/fixtures';
import {
  adresseSourceTemoin,
  chercherDansJournal,
  envoiDepuis,
  lireJournalDepuis,
  pointTemoin,
  tailleJournal,
} from '../outils/journal-coeur';
import { lieuHorsZone, pointDansUneZone, type DecorCourse } from '../outils/zone';
import { numeroFictif } from '../donnees/numeros-fictifs';

/**
 * Critère de sortie G2 n° 2, scénario G2-2.8 (commande sans compte : connexion à « Commander », reprise sans
 * ressaisie), partie API (catalogue `tests/e2e/README.md`, section 4 ; L1-RID-01 ; ADR 0061 décision 3 ; ADR 0063,
 * décisions 7 à 10 ; contrat, `createPriceEstimate` et `listLandmarks`, « Appel sans compte »).
 *
 * Le visiteur sans compte est un client HTTP sans en-tête `Authorization`. La connexion est jouée par le jeton de
 * `passager-test` (`fidju-dev-cli`) : la connexion par code SMS a son propre scénario (section 6.16). L'écran de
 * l'app (ouverture de la connexion, choix gardés à l'écran, montant réaffiché) n'est pas joué.
 *
 * **Limite de débit.** Les seuils sont ceux de la configuration du cœur (valeurs d'essai du profil `dev`, question 51
 * du contrat) : le test n'en écrit aucun, il appelle jusqu'au premier `429`, puis attend le `Retry-After` rendu. Aucun
 * autre scénario n'appelle le cœur sans compte sur ces deux opérations. Relancé moins d'une fenêtre après lui-même sur
 * le même cœur, le premier test peut recevoir `429`.
 *
 * **Journal du cœur** (section 6.21). Les appels anonymes dont on cherche la trace envoient des points témoins, que
 * aucun appel avec jeton n'envoie, depuis une adresse de boucle locale témoin. Le journal est exigé en CI.
 *
 * Preuves : JRN-API (visiteur sans compte, passager, opérateur), JRN-CŒUR.
 */

const ESTIMATIONS = '/api/v1/pricing/estimates';
/** Borne de sécurité de la boucle : un seuil réglé plus haut ferait échouer le test avec un message. */
const APPELS_AU_PLUS = 100;

/** Client sans compte : aucun jeton, donc aucun en-tête `Authorization` ; `adresse` : adresse source témoin. */
const visiteurSansCompte = (adresse?: string): ClientApi =>
  new ClientApi('visiteur sans compte', lireConfig(), async () => '', adresse ? envoiDepuis(adresse) : fetch);

/** Chemin du journal du cœur ; en CI, son absence fait échouer le test. */
function journalDuCoeur(): string | undefined {
  const journal = lireConfig().journalCoeur;
  if (process.env['CI']) {
    expect(journal, 'FIDJU_E2E_JOURNAL_COEUR est exigé en CI : le journal du cœur doit être relu').toBeTruthy();
  }
  return journal;
}

/** Départ et arrivée témoins, dans la zone de service, distincts des points envoyés avec un jeton. */
function pointsTemoins(decor: DecorCourse): { pickup: Point; dropoff: Point } {
  const dansLaZone = (point: Point): boolean => pointDansUneZone(point, decor.zones);
  const exclus = [decor.depart.point, decor.arrivee.point];
  const pickup = pointTemoin(decor.depart.point, dansLaZone, exclus);
  return { pickup, dropoff: pointTemoin(decor.arrivee.point, dansLaZone, [...exclus, pickup]) };
}

/**
 * Relit le journal écrit depuis `repere` : ni les points témoins ni l'adresse témoin. Témoin de lecture : une
 * estimation avec jeton, faite après les appels anonymes, doit y figurer par son identifiant ; sans elle (autre
 * fichier, niveau INFO coupé, écriture en retard), l'absence ne prouverait rien et le test échoue.
 */
async function verifierJournal(options: {
  journal: string;
  repere: number;
  passager: ClientApi;
  decor: DecorCourse;
  points: Point[];
  adresse: string;
  nom: string;
}): Promise<void> {
  const { journal, repere, passager, decor, points, adresse, nom } = options;
  const temoin = await passager.creerEstimation({ pickup: decor.depart.point, dropoff: decor.arrivee.point });
  expect(temoin.statut, JSON.stringify(temoin.corps)).toBe(201);
  const ecrit = await attendreJusqua('estimation avec jeton au journal du cœur (témoin de lecture)', () => {
    const texte = lireJournalDepuis(journal, repere);
    return texte.includes(temoin.corps.id) ? texte : undefined;
  });
  const constats = chercherDansJournal(ecrit, points, [adresse]);
  await test.info().attach(`JRN-CŒUR (${nom})`, {
    body: JSON.stringify(
      {
        pointsTemoins: points,
        adresseTemoin: adresse,
        lignesLues: ecrit.split('\n').length,
        estimationTemoin: temoin.corps.id,
        constats,
      },
      null,
      2,
    ),
    contentType: 'application/json',
  });
  expect(constats, 'appel anonyme journalisé avec un point ou l\'adresse (lignes comptées depuis le début du test)').toEqual(
    [],
  );
}

interface EstimationRendue extends Estimation {
  promoCode?: string | null;
  pickup: Point;
  dropoff: Point;
}

test.describe('Critère 2 — commande sans compte', () => {
  test('G2-2.8 · sans compte : repères et prix, rien de repris ni de rejoué ; après la connexion, nouvelle estimation et une seule course [L1-RID-01, ADR 0061 décision 3, ADR 0063 décisions 7 à 10, createPriceEstimate, listLandmarks, createPassengerRide]', async ({
    scene,
  }, testInfo) => {
    const { operateur, decor } = scene;
    const passager = scene.client('passager-test');
    const visiteur = visiteurSansCompte();
    const points = { pickup: decor.depart.point, dropoff: decor.arrivee.point };
    await libererPassager(passager, operateur);
    const avant = await passager.parcourirPages<Course>('/api/v1/rides');

    try {
      const tarif = await passager.lireTarif();
      expect(tarif.statut, JSON.stringify(tarif.corps)).toBe(200);

      await test.step('Étape 1 : destination et prix sans connexion (listLandmarks et createPriceEstimate sans jeton)', async () => {
        const reperes = await visiteur.get('/api/v1/places/landmarks', { limit: 100 });
        expect(reperes.statut, JSON.stringify(reperes.corps)).toBe(200);
        const reperesAvecJeton = await passager.get('/api/v1/places/landmarks', { limit: 100 });
        expect(reperesAvecJeton.statut).toBe(200);
        expect(reperes.corps, 'la liste des repères est identique avec ou sans jeton').toEqual(reperesAvecJeton.corps);
      });

      let anonyme!: EstimationRendue;
      await test.step('Le prix sans compte est le tarif en vigueur ; la clé d\'idempotence est ignorée, aucune réponse n\'est rejouée', async () => {
        const cle = nouvelleCle();
        const premiere = await visiteur.post<EstimationRendue>(ESTIMATIONS, points, cle);
        expect(premiere.statut, JSON.stringify(premiere.corps)).toBe(201);
        anonyme = premiere.corps;
        expect(anonyme.priceXof).toBe(tarif.corps.priceXof);
        expect(anonyme.fareId).toBe(tarif.corps.id);
        expect(anonyme.discountXof).toBe(0);
        expect(anonyme.amountDueXof).toBe(tarif.corps.priceXof);
        expect(anonyme.promoCode ?? null).toBeNull();
        expect(anonyme.pickup).toEqual(points.pickup);
        expect(anonyme.dropoff).toEqual(points.dropoff);

        // Même clé et même corps : aucune réponse mémorisée n'est rejouée.
        const seconde = await visiteur.post<EstimationRendue>(ESTIMATIONS, points, cle);
        expect(seconde.statut, JSON.stringify(seconde.corps)).toBe(201);
        expect(seconde.rejouee).toBe(false);
        expect(seconde.corps.id).not.toBe(anonyme.id);
        // Même clé et autre corps : pas de 422 IDEMPOTENCY_KEY_REUSED.
        const inverse = { pickup: points.dropoff, dropoff: points.pickup };
        expect(isDeepStrictEqual(inverse, points)).toBe(false);
        const autre = await visiteur.post<EstimationRendue>(ESTIMATIONS, inverse, cle);
        expect(autre.statut, JSON.stringify(autre.corps)).toBe(201);
        expect(autre.corps.pickup).toEqual(inverse.pickup);
      });

      await test.step('Refus sans compte : numéro de client (401), commande (401) ; aucune course (connexion abandonnée)', async () => {
        const avecNumero = await visiteur.post(ESTIMATIONS, { ...points, customerPhone: numeroFictif() });
        expect(avecNumero.statut, JSON.stringify(avecNumero.corps)).toBe(401);
        expect(avecNumero.code).toBe('UNAUTHENTICATED');
        const commande = await visiteur.creerCoursePassager({
          priceEstimateId: anonyme.id,
          pickup: decor.depart,
          dropoff: decor.arrivee,
          paymentMethod: 'CASH',
        });
        expect(commande.statut, JSON.stringify(commande.corps)).toBe(401);
        expect(commande.code).toBe('UNAUTHENTICATED');
        const apres = await passager.parcourirPages<Course>('/api/v1/rides');
        expect(apres.length, 'aucune course créée sans connexion').toBe(avant.length);
      });

      await test.step('Après la connexion : l\'estimation anonyme n\'est pas reprise (404)', async () => {
        const reprise = await passager.creerCoursePassager(
          { priceEstimateId: anonyme.id, pickup: decor.depart, dropoff: decor.arrivee, paymentMethod: 'CASH' },
          nouvelleCle(),
        );
        if (reprise.statut === 201) {
          scene.suivre(reprise.corps.id);
        }
        expect(reprise.statut, JSON.stringify(reprise.corps)).toBe(404);
        expect(reprise.code).toBe('RESOURCE_NOT_FOUND');
      });

      await test.step('Étape 4 : nouvelle estimation avec le jeton, commande avec les mêmes choix, une seule course', async () => {
        const estimation = await passager.creerEstimation(points);
        expect(estimation.statut, JSON.stringify(estimation.corps)).toBe(201);
        expect(estimation.corps.amountDueXof, 'même montant que sans compte, tarif inchangé').toBe(anonyme.amountDueXof);

        const cle = nouvelleCle();
        const corps = {
          priceEstimateId: estimation.corps.id,
          pickup: decor.depart,
          dropoff: decor.arrivee,
          paymentMethod: 'CASH' as const,
        };
        const commande = await passager.creerCoursePassager(corps, cle);
        expect(commande.statut, JSON.stringify(commande.corps)).toBe(201);
        scene.suivre(commande.corps.id);
        const course = commande.corps as Course & { pickup: { point: Point } };
        expect(course.pickup.point).toEqual(points.pickup);
        expect(course.dropoff?.point).toEqual(points.dropoff);
        expect(course.paymentMethod).toBe('CASH');
        expect(course.amountDueXof).toBe(anonyme.amountDueXof);

        const rejeu = await passager.creerCoursePassager(corps, cle);
        expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(201);
        expect(rejeu.rejouee).toBe(true);
        expect(rejeu.corps.id).toBe(course.id);
        const apres = await passager.parcourirPages<Course>('/api/v1/rides');
        expect(apres.length, 'une seule course de plus').toBe(avant.length + 1);
      });
    } finally {
      await testInfo.attach('JRN-API (visiteur sans compte)', {
        body: JSON.stringify(visiteur.journal, null, 2),
        contentType: 'application/json',
      });
    }
  });

  test('G2-2.8 (journal du cœur) · sans compte : ni points ni adresse au journal, appel admis ou refusé [ADR 0063 décision 10, createPriceEstimate, « Appel sans compte »]', async ({
    scene,
  }, testInfo) => {
    const journal = journalDuCoeur();
    test.skip(!journal, 'non joué : FIDJU_E2E_JOURNAL_COEUR absent, le journal du cœur ne peut pas être relu');
    const passager = scene.client('passager-test');
    const { decor } = scene;
    const adresse = adresseSourceTemoin();
    const visiteur = visiteurSansCompte(adresse);
    const points = pointsTemoins(decor);
    const hors = lieuHorsZone(decor.zones);
    expect(hors, 'un point hors de toute zone').toBeDefined();
    const horsZone = pointTemoin(
      (hors as { point: Point }).point,
      (point) => !pointDansUneZone(point, decor.zones),
      [decor.depart.point, decor.arrivee.point, points.pickup, points.dropoff],
    );

    try {
      const repere = tailleJournal(journal as string);
      /** Chaque appel doit atteindre le cœur avec la réponse attendue : un appel perdu ne prouverait rien. */
      const attendre = async (
        nom: string,
        appel: Promise<{ statut: number; code: string | undefined; corps: unknown }>,
        statut: number,
        code?: string,
      ): Promise<void> => {
        const reponse = await appel;
        expect(reponse.statut, `${nom} : ${JSON.stringify(reponse.corps)}`).toBe(statut);
        expect(reponse.code, nom).toBe(code);
      };

      await attendre('repères', visiteur.get('/api/v1/places/landmarks', { limit: 100 }), 200);
      const cle = nouvelleCle();
      await attendre('estimation', visiteur.post(ESTIMATIONS, points, cle), 201);
      await attendre('même clé', visiteur.post(ESTIMATIONS, points, cle), 201);
      await attendre(
        'arrivée hors zone',
        visiteur.post(ESTIMATIONS, { pickup: points.pickup, dropoff: horsZone }),
        422,
        'OUTSIDE_SERVICE_AREA',
      );
      await attendre(
        'numéro de client',
        visiteur.post(ESTIMATIONS, { ...points, customerPhone: numeroFictif() }),
        401,
        'UNAUTHENTICATED',
      );
      await attendre(
        'code promotionnel',
        visiteur.post(ESTIMATIONS, { ...points, promoCode: 'E2EFICTIF' }),
        401,
        'UNAUTHENTICATED',
      );
      await attendre(
        'corps illisible qui porte une coordonnée',
        visiteur.post(ESTIMATIONS, {
          pickup: points.pickup,
          dropoff: { lat: points.dropoff.lat, lng: `${points.dropoff.lng}x` },
        }),
        400,
        'VALIDATION_ERROR',
      );
      await attendre(
        'commande sans jeton',
        visiteur.creerCoursePassager({
          priceEstimateId: nouvelleCle(),
          pickup: { ...decor.depart, point: points.pickup, landmarkId: undefined },
          dropoff: { ...decor.arrivee, point: points.dropoff, landmarkId: undefined },
          paymentMethod: 'CASH',
        }),
        401,
        'UNAUTHENTICATED',
      );

      await verifierJournal({
        journal: journal as string,
        repere,
        passager,
        decor,
        points: [points.pickup, points.dropoff, horsZone],
        adresse,
        nom: 'appels sans compte',
      });
    } finally {
      await testInfo.attach('JRN-API (visiteur sans compte)', {
        body: JSON.stringify(visiteur.journal, null, 2),
        contentType: 'application/json',
      });
    }
  });

  test('G2-2.8 (limite de débit) · sans compte : 429 RATE_LIMITED avec Retry-After, le passager connecté n\'est pas touché, nouvel essai possible ensuite [L1-RID-01, ADR 0063, contrat createPriceEstimate]', async ({
    scene,
  }, testInfo) => {
    test.setTimeout(180_000);
    const passager = scene.client('passager-test');
    const journal = journalDuCoeur();
    // Sans journal (poste local seulement), l'appel part de l'adresse habituelle.
    const adresse = journal ? adresseSourceTemoin() : undefined;
    const visiteur = visiteurSansCompte(adresse);
    const points = pointsTemoins(scene.decor);
    const repere = journal ? tailleJournal(journal) : 0;

    try {
      let refus: Awaited<ReturnType<ClientApi['post']>> | undefined;
      let admis = 0;
      for (let appel = 0; appel < APPELS_AU_PLUS && !refus; appel += 1) {
        const reponse = await visiteur.post(ESTIMATIONS, points);
        if (reponse.statut === 429) {
          refus = reponse;
        } else {
          expect(reponse.statut, JSON.stringify(reponse.corps)).toBe(201);
          admis += 1;
        }
      }
      expect(refus, `aucun 429 après ${APPELS_AU_PLUS} appels : limite de débit absente ou réglée plus haut`).toBeDefined();
      expect(refus?.code).toBe('RATE_LIMITED');
      const attente = Number(visiteur.journal.at(-1)?.enTeteReponse['retry-after']);
      expect(Number.isInteger(attente) && attente > 0, `Retry-After : ${attente}`).toBe(true);
      testInfo.annotations.push({
        type: 'limite de débit observée',
        description: `${admis} estimations admises avant le 429, Retry-After ${attente} s`,
      });

      // Témoin : depuis une autre adresse, l'appel est admis ; le cœur distingue donc bien l'adresse témoin.
      if (adresse) {
        const autreAdresse = await visiteurSansCompte(adresseSourceTemoin()).post(ESTIMATIONS, points);
        expect(autreAdresse.statut, `autre adresse : ${JSON.stringify(autreAdresse.corps)}`).toBe(201);
      }

      const connecte = await passager.creerEstimation({
        pickup: scene.decor.depart.point,
        dropoff: scene.decor.arrivee.point,
      });
      expect(connecte.statut, `avec un jeton, pendant la limite : ${JSON.stringify(connecte.corps)}`).toBe(201);

      // Les fenêtres du profil dev durent une minute ; au-delà, on ne fait pas attendre la CI.
      expect(attente, 'fenêtre trop longue pour être attendue par le test').toBeLessThanOrEqual(90);
      await pause(attente * 1000 + 500);
      const nouvelEssai = await visiteur.post(ESTIMATIONS, points);
      expect(nouvelEssai.statut, JSON.stringify(nouvelEssai.corps)).toBe(201);

      if (journal && adresse) {
        await verifierJournal({
          journal,
          repere,
          passager,
          decor: scene.decor,
          points: [points.pickup, points.dropoff],
          adresse,
          nom: 'limite de débit',
        });
      } else {
        testInfo.annotations.push({ type: 'non joué', description: 'journal du cœur (FIDJU_E2E_JOURNAL_COEUR absent)' });
      }
    } finally {
      await testInfo.attach('JRN-API (visiteur sans compte)', {
        body: JSON.stringify(visiteur.journal, null, 2),
        contentType: 'application/json',
      });
    }
  });
});
