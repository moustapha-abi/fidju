import { attribuerEtTerminer, commanderEtAttendreOperateur } from '../outils/course-passager';
import { fermerLeService } from '../outils/caisse';
import { expect, test } from '../outils/fixtures';

/**
 * Critère de sortie G2 n° 7, scénario G2-7.6 (motif d'écart selon le rôle), lecture par le **passager** de la course
 * (catalogue `tests/e2e/README.md`, section 4 ; L1-DRV-02, « Motif d'écart » ; ADR 0046 ; contrat, `getPayment` et
 * `listRidePayments`, question 40). La lecture par les autres rôles est dans `g2-7-remise-de-caisse.spec.ts`.
 *
 * Une course hélée n'a pas de compte passager : il faut ici une course commandée par `passager-test`, attribuée à la
 * main (aucune position envoyée avant la commande), terminée, puis encaissée avec un écart et un motif. Ce fichier
 * s'appelle `g2-8-5-…` : il passe après les scénarios qui exigent des paramètres « jamais saisis » et avant
 * `g2-8-attribution-…`.
 *
 * Le même message est contrôlé pour `payment.recordedBy.userId` (nul chez le passager). La valeur rendue au passager
 * par REST (`getPayment`, `listRidePayments`) reste une question ouverte (ADR 0076) : aucun attendu ici.
 *
 * Preuves : JRN-API (passager, opérateur, chauffeur, gestionnaire), TRAMES (`/topic/rides/{rideId}/status` du
 * passager).
 */

/** Schéma `Actor` du contrat, champs lus ici. */
interface Auteur {
  userId?: string | null;
  role?: string;
}

test.describe('Critère 7 — motif d\'écart et passager', () => {
  test('G2-7.6 (passager) · écart à l\'encaissement : le passager lit son paiement sans le motif, en REST et en temps réel [L1-PAY-01, L1-DRV-02, ADR 0046, question 40, getPayment, listRidePayments]', async ({
    scene,
  }) => {
    const { operateur, decor } = scene;
    const passager = scene.client('passager-test');
    const gestionnaire = scene.client('gestionnaire-test');
    const { api, identite, service } = await scene.chauffeur();
    const motif = 'Monnaie manquante, motif e2e confidentiel (vu du passager)';

    const course = await commanderEtAttendreOperateur({
      passager,
      operateur,
      chauffeur: api,
      decor,
      suivre: scene.suivre,
    });
    const passagerStomp = await scene.ouvrirStomp('passager-test');
    await passagerStomp.abonner(`/topic/rides/${course.id}/status`);

    const terminee = await attribuerEtTerminer({
      operateur,
      chauffeur: api,
      driverId: identite.driverId,
      rideId: course.id,
    });
    // Valeur d'essai, sans règle métier : la moitié du montant dû, arrondie à l'entier inférieur.
    const declare = Math.floor(terminee.amountDueXof / 2);
    expect(declare).toBeGreaterThan(0);
    const encaissement = await api.encaisserEspeces(course.id, declare, undefined, motif);
    expect(encaissement.statut, JSON.stringify(encaissement.corps)).toBe(201);
    const paymentId = encaissement.corps.id;

    await test.step('Témoin : le motif est bien enregistré (chauffeur auteur et gestionnaire le lisent)', async () => {
      for (const [nom, client] of [
        ['chauffeur auteur', api],
        ['gestionnaire', gestionnaire],
      ] as const) {
        const lu = await client.lirePaiement(paymentId);
        expect(lu.statut, `${nom} : ${JSON.stringify(lu.corps)}`).toBe(200);
        expect(lu.corps.discrepancyReason, nom).toBe(motif);
        // Le compte de l'auteur est bien enregistré : son absence chez le passager, plus bas, n'est pas un vide.
        expect((lu.corps as { recordedBy?: Auteur }).recordedBy?.userId, nom).toBe(identite.driverId);
      }
    });

    await test.step('Passager : getPayment et listRidePayments rendent le paiement sans le motif', async () => {
      const lu = await passager.lirePaiement(paymentId);
      expect(lu.statut, JSON.stringify(lu.corps)).toBe(200);
      expect(lu.corps.rideId).toBe(course.id);
      expect(lu.corps.amountXof).toBe(declare);
      expect(JSON.stringify(lu.corps)).not.toContain(motif);
      // Le contrat dit « le champ est absent » : un `null` ne fuit rien, mais s'écarte de la lettre du contrat.
      expect.soft(lu.corps, 'getPayment : champ absent').not.toHaveProperty('discrepancyReason');

      const liste = await passager.listerPaiementsCourse(course.id);
      expect(liste.statut, JSON.stringify(liste.corps)).toBe(200);
      const element = liste.corps.items.find((p) => p.id === paymentId);
      expect(element, 'le passager voit le paiement de sa course').toBeDefined();
      expect(JSON.stringify(liste.corps)).not.toContain(motif);
      expect.soft(element, 'listRidePayments : champ absent').not.toHaveProperty('discrepancyReason');
    });

    await test.step('Passager : ni la course, ni son journal, ni la liste de ses courses ne portent le motif', async () => {
      const lue = await passager.lireCourse(course.id);
      expect(lue.statut, JSON.stringify(lue.corps)).toBe(200);
      expect(lue.corps.status).toBe('PAYEE');
      const journal = await passager.listerEvenementsCourse(course.id);
      expect(journal.statut, JSON.stringify(journal.corps)).toBe(200);
      const liste = await passager.get('/api/v1/rides', { status: 'PAYEE', limit: 100 });
      expect(liste.statut, JSON.stringify(liste.corps)).toBe(200);
      // Témoin : sans la course dans la page lue, l'absence du motif ne prouverait rien.
      const page = liste.corps as { items: Array<{ id: string }> };
      expect(page.items.some((r) => r.id === course.id), 'la course figure dans la page de listRides').toBe(true);
      for (const [nom, corps] of [
        ['getRide', lue.corps],
        ['listRideEvents', journal.corps],
        ['listRides', liste.corps],
      ] as const) {
        expect(JSON.stringify(corps), nom).not.toContain(motif);
      }
    });

    await test.step('Temps réel : PAYMENT_RECEIVED arrive au passager sans le motif ni le compte de l\'encaisseur', async () => {
      const recu = await passagerStomp.attendreMessage(
        'PAYMENT_RECEIVED',
        (m) => m.type === 'PAYMENT_RECEIVED' && m.data['rideId'] === course.id,
      );
      const paiement = recu.data['payment'] as Record<string, unknown>;
      expect(paiement['amountXof']).toBe(declare);
      expect(Object.keys(paiement), 'payment sans discrepancyReason').not.toContain('discrepancyReason');
      // Contrat (`Actor.userId`) et `websocket.md`, section 3.4 : `userId` à `null` pour le passager, le rôle reste.
      const auteur = paiement['recordedBy'] as Auteur | null | undefined;
      expect(auteur?.role, 'recordedBy.role reste rendu').toBe('DRIVER');
      expect(auteur?.userId ?? null, 'recordedBy.userId nul ou absent').toBeNull();
      expect(JSON.stringify(paiement), 'compte du chauffeur ailleurs dans data.payment').not.toContain(identite.driverId);
      expect(JSON.stringify(passagerStomp.messages)).not.toContain(motif);
      expect(passagerStomp.erreurs).toEqual([]);
    });

    const recap = await fermerLeService(api, service);
    const remiseId = recap.cashHandoverId as string;

    await test.step('Passager : vue de caisse et « Courses non payées » refusées (403)', async () => {
      const caisse = await passager.listerEncaissementsRemise(remiseId);
      expect(caisse.statut, JSON.stringify(caisse.corps)).toBe(403);
      expect(JSON.stringify(caisse.corps)).not.toContain(motif);
      const impayees = await passager.get('/api/v1/payments/unpaid-rides', { shiftId: service.id });
      expect(impayees.statut, JSON.stringify(impayees.corps)).toBe(403);
    });

    // La remise est laissée dans un état propre : validée au montant remis, avec commentaire (écart avec l'attendu).
    const validation = await gestionnaire.validerRemise(remiseId, declare, 'Écart connu (essai e2e)');
    expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
  });
});
