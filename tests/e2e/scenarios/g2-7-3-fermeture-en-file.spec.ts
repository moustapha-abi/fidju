import { nouvelleCle, type Course, type Paiement, type RecapService } from '../outils/api';
import { pause } from '../outils/attente';
import { courseDeCaisse } from '../outils/caisse';
import { expect, test } from '../outils/fixtures';

/**
 * Critère de sortie G2 n° 7, scénario G2-7.3, partie API : le service est fermé pendant une coupure, avec des actions
 * encore en file ; au retour du réseau, fin de course, encaissements puis fermeture sont rejoués dans l'ordre, et la
 * remise de caisse les inclut (catalogue `tests/e2e/README.md`, section 4 ; L1-DRV-01, ADR 0012 ; contrat, section
 * « Idempotence » et `closeShift`).
 *
 * La coupure est simulée : les gestes sont datés (`occurredAt`), puis envoyés ensuite. La file du téléphone et ses
 * écrans ne sont pas joués (DÉPEND). Les courses sont hélées (`outils/caisse.ts`), sur le service du chauffeur de test.
 *
 * Preuves : JRN-API (chauffeur, gestionnaire).
 */

test.describe('Critère 7 — fermeture du service mise en file', () => {
  test('G2-7.3 · fin de course, encaissements et fermeture rejoués dans l\'ordre : une seule remise, qui les inclut [L1-DRV-01, ADR 0012, completeRide, recordCashPayment, closeShift, getCashHandover]', async ({
    scene,
  }) => {
    const gestionnaire = scene.client('gestionnaire-test');
    const { api, identite, service } = await scene.chauffeur();

    // Avant la coupure : une course déjà terminée dont l'encaissement restera en file, une course en cours.
    const { course: terminee } = await courseDeCaisse(api, scene.decor, scene.suivre, { encaisse: null });
    const creation = await api.creerCourseHelee(scene.decor.depart.point);
    expect(creation.statut, JSON.stringify(creation.corps)).toBe(201);
    scene.suivre(creation.corps.id);
    const enCours = creation.corps;

    // Coupure : les gestes sont datés, rien ne part.
    await pause(300);
    const gestes = new Date().toISOString();
    await pause(700);

    await test.step('Pendant la coupure, le serveur n\'a ni fermé le service ni créé de remise', async () => {
      const recap = await api.lireRecapService(service.id);
      expect(recap.statut, JSON.stringify(recap.corps)).toBe(200);
      expect(recap.corps.cashHandoverId).toBeNull();
      expect(recap.corps.cashCollectedXof).toBe(0);
    });

    /** Une action de la file : même corps et même clé à chaque envoi. */
    const action = <T>(chemin: string, corps: unknown) => {
      const cle = nouvelleCle();
      return { chemin, envoyer: () => api.post<T>(chemin, corps, cle) };
    };
    const fin = action<Course>(`/api/v1/rides/${enCours.id}/complete`, {
      occurredAt: gestes,
      dropoff: scene.decor.arrivee,
    });
    const premiereEspece = action<Paiement>('/api/v1/payments/cash', {
      rideId: terminee.id,
      amountXof: terminee.amountDueXof,
      occurredAt: gestes,
    });
    // Course hélée : le montant dû est celui de sa création (la destination n'a pas d'effet sur le prix, L1-RID-03).
    const secondeEspece = action<Paiement>('/api/v1/payments/cash', {
      rideId: enCours.id,
      amountXof: enCours.amountDueXof,
      occurredAt: gestes,
    });
    const fermeture = action<RecapService>(`/api/v1/driver/shifts/${service.id}/close`, {
      endOdometerKm: service.startOdometerKm,
      occurredAt: gestes,
    });
    const attendu = terminee.amountDueXof + enCours.amountDueXof;

    let recap: RecapService | undefined;
    await test.step('Reprise : la file repart dans l\'ordre, la fermeture en dernier', async () => {
      const resultatFin = await fin.envoyer();
      expect(resultatFin.statut, JSON.stringify(resultatFin.corps)).toBe(200);
      expect(resultatFin.corps.status).toBe('TERMINEE');
      expect(resultatFin.corps.amountDueXof).toBe(enCours.amountDueXof);
      for (const espece of [premiereEspece, secondeEspece]) {
        const reponse = await espece.envoyer();
        expect(reponse.statut, JSON.stringify(reponse.corps)).toBe(201);
        expect(reponse.corps.status).toBe('SUCCEEDED');
      }
      const reponse = await fermeture.envoyer();
      expect(reponse.statut, JSON.stringify(reponse.corps)).toBe(200);
      recap = reponse.corps;
      expect(recap.cashHandoverId).toBeTruthy();
      expect(recap.cashCollectedXof).toBe(attendu);
      expect(recap.unpaidRideCount).toBe(0);
    });
    const remiseId = recap?.cashHandoverId as string;

    await test.step('Réponses perdues : toute la file repart, réponses d\'origine', async () => {
      for (const a of [fin, premiereEspece, secondeEspece, fermeture]) {
        const rejeu = await a.envoyer();
        expect(rejeu.rejouee, `${a.chemin} : ${JSON.stringify(rejeu.corps)}`).toBe(true);
      }
      expect((await fermeture.envoyer()).corps).toEqual(recap);
      const autreCle = await api.fermerService(service.id, service.startOdometerKm);
      expect(autreCle.statut, JSON.stringify(autreCle.corps)).toBe(409);
      expect(autreCle.code).toBe('NO_OPEN_SHIFT');
    });

    await test.step('Une seule remise pour le service, avec les deux encaissements rejoués', async () => {
      const remises = await gestionnaire.listerRemises({ driverId: identite.driverId });
      expect(remises.filter((r) => r.shiftId === service.id).map((r) => r.id)).toEqual([remiseId]);
      const remise = await gestionnaire.lireRemise(remiseId);
      expect(remise.statut, JSON.stringify(remise.corps)).toBe(200);
      expect(remise.corps.status).toBe('PENDING_VALIDATION');
      expect(remise.corps.cashRideCount).toBe(2);
      expect(remise.corps.expectedAmountXof).toBe(attendu);
      const encaissements = await gestionnaire.listerEncaissementsRemise(remiseId);
      expect(encaissements.statut, JSON.stringify(encaissements.corps)).toBe(200);
      expect(encaissements.corps.items.map((e) => e.rideId).sort()).toEqual([terminee.id, enCours.id].sort());
    });

    // Base de développement laissée propre, comme les scénarios de caisse.
    const validation = await gestionnaire.validerRemise(remiseId, attendu);
    expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
  });
});
