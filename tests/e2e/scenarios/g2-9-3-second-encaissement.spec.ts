import { nouvelleCle, type Paiement, type RemiseCaisse } from '../outils/api';
import { pause } from '../outils/attente';
import { fermerLeService } from '../outils/caisse';
import { expect, test } from '../outils/fixtures';

/**
 * Critère de sortie G2 n° 7, scénario G2-7.10 : une course déjà `PAYEE` en espèces ne s'encaisse pas une seconde fois
 * (suite 3 de #199 ; L1-PAY-01, L1-DRV-02 ; contrat, `recordCashPayment` et `declareWaveQrPayment` :
 * `409 PAYMENT_ALREADY_COMPLETED`, « une course n'a qu'un paiement réussi »).
 *
 * G2-4.3 et G2-2.10 vérifient déjà le code du refus sous une autre clé. Ce scénario ajoute ses effets : aucun second
 * paiement, caisse du service et remise inchangées, avant la fermeture, après elle et après la validation.
 *
 * Par l'API et STOMP, avec le chauffeur de test du préalable P2 et une course hélée (l'origine n'entre pas dans la
 * remise, ADR 0012).
 *
 * Preuves : JRN-API (chauffeur, gestionnaire, opérateur) et TRAMES (chauffeur).
 */

test.describe('Critère 7 — second encaissement d\'une course payée', () => {
  test('G2-7.10 · autre clé : 409 PAYMENT_ALREADY_COMPLETED, un seul paiement, caisse et remise inchangées ; même clé : réponse d\'origine [L1-PAY-01, L1-DRV-02, ADR 0012]', async ({
    scene,
  }) => {
    const { operateur } = scene;
    const gestionnaire = scene.client('gestionnaire-test');
    const { api, service } = await scene.chauffeur();

    const creation = await api.creerCourseHelee(scene.decor.depart.point);
    expect(creation.statut, JSON.stringify(creation.corps)).toBe(201);
    const rideId = creation.corps.id;
    scene.suivre(rideId);
    const stomp = await scene.ouvrirStompChauffeur();
    const statut = `/topic/rides/${rideId}/status`;
    await stomp.abonner(statut);
    const fin = await api.terminerCourse(rideId, undefined, scene.decor.arrivee);
    expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
    const du = fin.corps.amountDueXof;

    const cle = nouvelleCle();
    const corps = { rideId, amountXof: du, occurredAt: new Date().toISOString() };
    const envoyerOrigine = () => api.post<Paiement>('/api/v1/payments/cash', corps, cle);
    const origine = await envoyerOrigine();
    expect(origine.statut, JSON.stringify(origine.corps)).toBe(201);
    expect(origine.rejouee).toBe(false);

    const coursePayee = await operateur.lireCourse(rideId);
    expect(coursePayee.corps.status).toBe('PAYEE');
    const recapAvant = await api.lireRecapService(service.id);
    expect(recapAvant.statut, JSON.stringify(recapAvant.corps)).toBe(200);
    expect(recapAvant.corps.cashCollectedXof).toBe(du);

    const paiementUnique = async (): Promise<void> => {
      const paiements = await operateur.listerPaiementsCourse(rideId);
      expect(paiements.statut, JSON.stringify(paiements.corps)).toBe(200);
      expect(paiements.corps.items.map((p) => [p.id, p.status, p.amountXof])).toEqual([
        [origine.corps.id, 'SUCCEEDED', du],
      ]);
      const course = await operateur.lireCourse(rideId);
      expect(course.corps.status).toBe('PAYEE');
      expect(course.corps.finalPriceXof).toBe(du);
      expect(course.corps.revision, 'la course ne change pas').toBe(coursePayee.corps.revision);
    };
    const rejeuDOrigine = async (): Promise<void> => {
      const rejeu = await envoyerOrigine();
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(201);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps).toEqual(origine.corps);
    };
    const secondRefuse = async (montant: number, motif?: string): Promise<void> => {
      const second = await api.encaisserEspeces(rideId, montant, undefined, motif);
      expect(second.statut, JSON.stringify(second.corps)).toBe(409);
      expect(second.code).toBe('PAYMENT_ALREADY_COMPLETED');
    };

    await test.step('Service ouvert : second encaissement refusé, même montant, autre montant, déclaration Wave par QR', async () => {
      const autreCle = nouvelleCle();
      const second = await api.encaisserEspeces(rideId, du, autreCle);
      expect(second.statut, JSON.stringify(second.corps)).toBe(409);
      expect(second.code).toBe('PAYMENT_ALREADY_COMPLETED');
      // Le refus métier est mémorisé avec sa clé et rejoué à l'identique (contrat, « Idempotence »).
      const refusRejoue = await api.encaisserEspeces(rideId, du, autreCle);
      expect(refusRejoue.statut).toBe(409);
      expect(refusRejoue.rejouee).toBe(true);
      expect(refusRejoue.corps).toEqual(second.corps);

      await secondRefuse(du + 100, 'Essai e2e : second montant');

      // « Course déjà PAYEE, quel que soit le mode » : contrôlé avant le réglage du paiement par QR (ADR 0089).
      const parQr = await api.post(`/api/v1/rides/${rideId}/payments/wave-qr`, {
        amountXof: du,
        occurredAt: new Date().toISOString(),
      });
      expect(parQr.statut, JSON.stringify(parQr.corps)).toBe(409);
      expect(parQr.code).toBe('PAYMENT_ALREADY_COMPLETED');

      await rejeuDOrigine();
      await paiementUnique();
      const recap = await api.lireRecapService(service.id);
      expect(recap.corps, 'récapitulatif du service').toEqual(recapAvant.corps);
    });

    let remise!: RemiseCaisse;
    await test.step('Fermeture : la remise compte la course une seule fois, un nouveau refus ne la change pas', async () => {
      const recap = await fermerLeService(api, service);
      expect(recap.cashCollectedXof).toBe(du);
      const lue = await gestionnaire.lireRemise(recap.cashHandoverId as string);
      expect(lue.statut, JSON.stringify(lue.corps)).toBe(200);
      remise = lue.corps;
      expect(remise.cashRideCount).toBe(1);
      expect(remise.expectedAmountXof).toBe(du);
      expect(remise.declaredAmountXof).toBe(du);

      await secondRefuse(du);
      await rejeuDOrigine();
      expect((await gestionnaire.lireRemise(remise.id)).corps).toEqual(remise);
      const encaissements = await gestionnaire.listerEncaissementsRemise(remise.id);
      expect(encaissements.statut, JSON.stringify(encaissements.corps)).toBe(200);
      expect(encaissements.corps.items.map((e) => [e.paymentId, e.amountXof])).toEqual([[origine.corps.id, du]]);
    });

    await test.step('Remise validée : toujours 409 PAYMENT_ALREADY_COMPLETED, remise validée inchangée', async () => {
      const validation = await gestionnaire.validerRemise(remise.id, du);
      expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
      await secondRefuse(du);
      await rejeuDOrigine();
      expect((await gestionnaire.lireRemise(remise.id)).corps).toEqual(validation.corps);
      await paiementUnique();
    });

    await test.step('Temps réel : un seul PAYMENT_RECEIVED pour la course', async () => {
      await stomp.attendreMessage('PAYMENT_RECEIVED', (m) => m.destination === statut && m.type === 'PAYMENT_RECEIVED');
      await pause(1_500);
      expect(stomp.messages.filter((m) => m.destination === statut && m.type === 'PAYMENT_RECEIVED')).toHaveLength(1);
    });
  });
});
