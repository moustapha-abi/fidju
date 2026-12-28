import { nouvelleCle, type Course, type Paiement, type ResultatLot } from '../outils/api';
import { pause } from '../outils/attente';
import { commanderEtAttendreOperateur } from '../outils/course-passager';
import { expect, test } from '../outils/fixtures';
import { construirePoints, garantirParametresDeSuivi, memeInstant } from '../outils/positions';

/**
 * Critère de sortie G2 n° 2, scénario G2-2.10, partie API : coupure du réseau du tricycle pendant la course, puis
 * reprise sans doublon (catalogue `tests/e2e/README.md`, section 4 ; L1-PAY-01, L1-TRK-01 ; contrat, section
 * « Idempotence »).
 *
 * La coupure est simulée : la fin de course, l'encaissement et les positions sont mesurés, puis envoyés ensuite dans
 * l'ordre avec `occurredAt`, puis renvoyés comme après des réponses perdues. La file du téléphone n'est pas jouée
 * (DÉPEND, #396, #284, #286, #402, #484). Passager `passager-test`, un seul tricycle (préalable P2). Aucune position
 * n'est envoyée avant la commande (section 6.15).
 *
 * Preuves : JRN-API (passager, opérateur, chauffeur, administrateur), TRAMES (`/topic/fleet/rides`).
 */

const FLEET_RIDES = '/topic/fleet/rides';
const CYCLE = [
  'DEMANDEE',
  'RECHERCHE',
  'DISPATCH_OPERATEUR',
  'ACCEPTEE',
  'SUR_PLACE',
  'EN_COURSE',
  'TERMINEE',
  'PAYEE',
];

test.describe('Critère 2 — coupure pendant la course', () => {
  test('G2-2.10 · transitions, encaissement et positions rejoués : chaque transition une fois, un paiement, mêmes réponses [L1-PAY-01, L1-TRK-01, markRideArrived, startRide, completeRide, recordCashPayment, submitPositions]', async ({
    scene,
  }) => {
    const { operateur, decor } = scene;
    const passager = scene.client('passager-test');
    await garantirParametresDeSuivi(scene.client('admin-test'));
    const { api, identite, service } = await scene.chauffeur();
    const flotte = await scene.ouvrirStomp('operateur-test');
    await flotte.abonner(FLEET_RIDES);

    const course = await commanderEtAttendreOperateur({
      passager,
      operateur,
      chauffeur: api,
      decor,
      suivre: scene.suivre,
    });
    const rideId = course.id;
    const attribution = await operateur.attribuerCourse(rideId, identite.driverId);
    expect(attribution.statut, JSON.stringify(attribution.corps)).toBe(200);

    /** Une action de la file : même chemin, même corps et même clé à chaque envoi. */
    const action = <T>(chemin: string, corps: unknown) => {
      const cle = nouvelleCle();
      return { chemin, corps, envoyer: () => api.post<T>(chemin, corps, cle) };
    };
    /** Envoie l'action, la renvoie aussitôt (réponse perdue) et rend la première réponse. */
    const envoyerDeuxFois = async <T>(a: ReturnType<typeof action<T>>, statut: number) => {
      const premiere = await a.envoyer();
      expect(premiere.statut, `${a.chemin} : ${JSON.stringify(premiere.corps)}`).toBe(statut);
      expect(premiere.rejouee).toBe(false);
      const rejeu = await a.envoyer();
      expect(rejeu.statut, `${a.chemin} (rejeu) : ${JSON.stringify(rejeu.corps)}`).toBe(statut);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps as unknown).toEqual(premiere.corps);
      return premiere.corps;
    };

    const arrivee = action<Course>(`/api/v1/rides/${rideId}/arrive`, { occurredAt: new Date().toISOString() });
    expect((await envoyerDeuxFois(arrivee, 200)).status).toBe('SUR_PLACE');
    const depart = action<Course>(`/api/v1/rides/${rideId}/start`, { occurredAt: new Date().toISOString() });
    expect((await envoyerDeuxFois(depart, 200)).status).toBe('EN_COURSE');

    // Coupure : positions et gestes sont mesurés, rien ne part.
    await pause(300);
    const debutCoupure = Date.now();
    await pause(400);
    const gesteFin = new Date().toISOString();
    await pause(400);
    const points = construirePoints(decor.arrivee.point, [debutCoupure, Date.parse(gesteFin), Date.now()]);

    // Reprise : la file repart dans l'ordre.
    const fin = action<Course>(`/api/v1/rides/${rideId}/complete`, { occurredAt: gesteFin });
    const terminee = await envoyerDeuxFois(fin, 200);
    expect(terminee.status).toBe('TERMINEE');
    const especes = action<Paiement>('/api/v1/payments/cash', {
      rideId,
      amountXof: terminee.amountDueXof,
      occurredAt: gesteFin,
    });
    const paiement = await envoyerDeuxFois(especes, 201);
    const payee = await operateur.lireCourse(rideId);
    expect(payee.corps.status).toBe('PAYEE');

    await test.step('Positions de la coupure : acceptées une fois, puis comptées en doublons', async () => {
      const cle = nouvelleCle();
      const lot = await api.envoyerPositions(service.id, points, cle);
      expect(lot.statut, JSON.stringify(lot.corps)).toBe(200);
      expect(lot.corps.acceptedCount).toBe(points.length);
      expect(lot.corps.duplicateCount).toBe(0);
      const rejeu = await api.envoyerPositions(service.id, points, cle);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps).toEqual(lot.corps);
      const autreCle = await api.envoyerPositions(service.id, points);
      expect(autreCle.statut, JSON.stringify(autreCle.corps)).toBe(200);
      const resultat: ResultatLot = autreCle.corps;
      expect(resultat.acceptedCount).toBe(0);
      expect(resultat.duplicateCount).toBe(points.length);
    });

    await test.step('Toute la file repart encore après le paiement : réponses d\'origine, course inchangée', async () => {
      for (const a of [arrivee, depart, fin, especes]) {
        const rejeu = await a.envoyer();
        expect(rejeu.rejouee, a.chemin).toBe(true);
      }
      const lue = await operateur.lireCourse(rideId);
      expect(lue.corps.status).toBe('PAYEE');
      expect(lue.corps.revision).toBe(payee.corps.revision);
    });

    await test.step('Autre clé : second encaissement 409 PAYMENT_ALREADY_COMPLETED, seconde fin de course refusée', async () => {
      const second = await api.encaisserEspeces(rideId, terminee.amountDueXof);
      expect(second.statut, JSON.stringify(second.corps)).toBe(409);
      expect(second.code).toBe('PAYMENT_ALREADY_COMPLETED');
      const secondeFin = await api.terminerCourse(rideId);
      expect(secondeFin.statut, JSON.stringify(secondeFin.corps)).toBe(409);
      expect(secondeFin.code).toBe('INVALID_RIDE_TRANSITION');
    });

    await test.step('Un paiement, et chaque transition une seule fois au journal comme sur le sujet de la flotte', async () => {
      const paiements = await operateur.listerPaiementsCourse(rideId);
      expect(paiements.corps.items.map((p) => p.id)).toEqual([paiement.id]);

      const journal = await operateur.listerEvenementsCourse(rideId);
      expect(journal.statut, JSON.stringify(journal.corps)).toBe(200);
      expect(journal.corps.items.map((e) => e.toStatus)).toEqual(CYCLE);
      const termineeAuJournal = journal.corps.items.find((e) => e.toStatus === 'TERMINEE');
      expect(memeInstant(termineeAuJournal?.occurredAt as string, gesteFin), 'heure du geste, pas de l\'envoi').toBe(true);

      await pause(1_500);
      const trames = flotte.messages
        .filter((m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === rideId)
        .map((m) => m.data['toStatus'] as string);
      for (const statut of ['ACCEPTEE', 'SUR_PLACE', 'EN_COURSE', 'TERMINEE', 'PAYEE']) {
        expect(trames.filter((t) => t === statut), `trames vers ${statut}`).toHaveLength(1);
      }
    });
  });
});
