import { attribuerEtTerminer, commanderEtAttendreOperateur } from '../outils/course-passager';
import { attendreStatutCourse } from '../outils/attribution';
import { courseDeCaisse, fermerLeService } from '../outils/caisse';
import { expect, test } from '../outils/fixtures';

/**
 * Critère de sortie G2 n° 7, scénario G2-7.9 : la remise de caisse d'un service est rapprochée de ses courses, quelle
 * que soit leur origine (app, opérateur, hélée). G2-7.1 et G2-7.2 ne jouent que des courses hélées (ADR 0012 ;
 * L1-DRV-02 : « la somme des courses du service payées en espèces »).
 *
 * Par l'API, avec le passager de test et le chauffeur de test du préalable P2. Aucune position n'est envoyée : les deux
 * courses à attribuer attendent chez l'opérateur, qui les attribue à la main. Le fichier passe avant les scénarios qui
 * saisissent les paramètres d'attribution et ne les saisit pas.
 *
 * Preuves : JRN-API (opérateur, passager, gestionnaire, chauffeur).
 */

test.describe('Critère 7 — remise de caisse, courses des trois origines', () => {
  test('G2-7.9 · une course de l\'app, une de l\'opérateur et une hélée payées en espèces : la remise du service les réunit [ADR 0012, L1-DRV-02]', async ({
    scene,
  }) => {
    const { operateur } = scene;
    const passager = scene.client('passager-test');
    const gestionnaire = scene.client('gestionnaire-test');
    const { identite, api, service } = await scene.chauffeur();
    const { driverId } = identite;
    /** Courses encaissées, dans l'ordre des encaissements. */
    const payees: { rideId: string; du: number }[] = [];

    const encaisser = async (rideId: string, du: number): Promise<void> => {
      const paiement = await api.encaisserEspeces(rideId, du);
      expect(paiement.statut, `recordCashPayment : ${JSON.stringify(paiement.corps)}`).toBe(201);
      payees.push({ rideId, du });
    };

    await test.step('Course de l\'app : commandée par le passager, attribuée à la main, terminée, encaissée', async () => {
      const commandee = await commanderEtAttendreOperateur({
        passager,
        operateur,
        chauffeur: api,
        decor: scene.decor,
        suivre: scene.suivre,
      });
      const terminee = await attribuerEtTerminer({ operateur, chauffeur: api, driverId, rideId: commandee.id });
      expect(terminee.origin).toBe('APP');
      await encaisser(terminee.id, terminee.amountDueXof);
    });

    await test.step('Course saisie par l\'opérateur : attribuée à la main, terminée, encaissée', async () => {
      const { course } = await scene.creerCourse();
      await attendreStatutCourse(operateur, course.id, 'DISPATCH_OPERATEUR');
      const terminee = await attribuerEtTerminer({ operateur, chauffeur: api, driverId, rideId: course.id });
      expect(terminee.origin).toBe('OPERATEUR');
      await encaisser(terminee.id, terminee.amountDueXof);
    });

    await test.step('Course hélée : créée par le chauffeur, terminée, encaissée', async () => {
      const { course } = await courseDeCaisse(api, scene.decor, scene.suivre);
      expect(course.origin).toBe('HELEE');
      payees.push({ rideId: course.id, du: course.amountDueXof });
    });

    const attendu = payees.reduce((somme, p) => somme + p.du, 0);
    let remiseId = '';
    await test.step('Fermeture du service : une course par origine, espèces à remettre égales aux trois montants dus', async () => {
      const recap = await fermerLeService(api, service);
      expect(recap.ridesByOrigin).toEqual({ APP: 1, OPERATEUR: 1, HELEE: 1 });
      expect(recap.rideCount).toBe(3);
      expect(recap.unpaidRideCount).toBe(0);
      expect(recap.cashCollectedXof).toBe(attendu);
      remiseId = recap.cashHandoverId as string;
    });

    await test.step('Remise : les trois courses dans l\'ordre des encaissements, puis validation sans écart', async () => {
      const remise = await gestionnaire.lireRemise(remiseId);
      expect(remise.statut, JSON.stringify(remise.corps)).toBe(200);
      expect(remise.corps.status).toBe('PENDING_VALIDATION');
      expect(remise.corps.shiftId).toBe(service.id);
      expect(remise.corps.driverId).toBe(driverId);
      expect(remise.corps.cashRideCount).toBe(3);
      expect(remise.corps.expectedAmountXof).toBe(attendu);
      expect(remise.corps.declaredAmountXof).toBe(attendu);

      const encaissements = await gestionnaire.listerEncaissementsRemise(remiseId);
      expect(encaissements.statut, JSON.stringify(encaissements.corps)).toBe(200);
      expect(encaissements.corps.items.map((e) => [e.rideId, e.amountDueXof, e.amountXof])).toEqual(
        payees.map((p) => [p.rideId, p.du, p.du]),
      );

      const validation = await gestionnaire.validerRemise(remiseId, attendu);
      expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
      expect(validation.corps.status).toBe('VALIDATED');
      expect(validation.corps.discrepancyXof).toBe(0);
    });
  });
});
