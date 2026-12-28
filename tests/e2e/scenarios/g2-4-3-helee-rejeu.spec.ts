import { nouvelleCle, type Course, type Lieu, type Paiement } from '../outils/api';
import { pause } from '../outils/attente';
import { expect, test } from '../outils/fixtures';
import { memeInstant } from '../outils/positions';

/**
 * Critère de sortie G2 n° 4, scénario G2-4.3, partie API : réseau coupé, la création de la course hélée, la fin de course
 * et l'encaissement partent de la file, puis chaque appel est rejoué avec sa clé d'origine (catalogue
 * `tests/e2e/README.md`, section 4 ; L1-RID-03, L1-PAY-01 ; contrat, section « Idempotence »).
 *
 * La coupure est simulée : les heures des gestes sont relevées, les envois partent plus tard avec `occurredAt`, puis les
 * mêmes requêtes (même clé, même corps) repartent comme après une réponse perdue. La file du téléphone n'est pas jouée
 * (DÉPEND, #396, #284, #286).
 *
 * Preuves : JRN-API (opérateur, chauffeur), TRAMES (`/topic/fleet/rides`).
 */

const FLEET_RIDES = '/topic/fleet/rides';

test.describe('Critère 4 — course hélée, réseau coupé', () => {
  test('G2-4.3 · création, fin de course et encaissement rejoués avec leur clé : une course, un paiement, Idempotent-Replayed [L1-RID-03, L1-PAY-01, createHailedRide, completeRide, recordCashPayment]', async ({
    scene,
  }) => {
    const { operateur, decor } = scene;
    const stomp = await scene.ouvrirStomp('operateur-test');
    await stomp.abonner(FLEET_RIDES);
    const { identite, api, service } = await scene.chauffeur();
    const coursesDuChauffeur = (): Promise<Course[]> =>
      operateur.parcourirPages<Course>('/api/v1/rides', { driverId: identite.driverId });
    const avant = await coursesDuChauffeur();

    // Gestes faits sans réseau : la position et l'heure sont celles du geste, l'envoi part plus tard.
    const gesteCreation = new Date().toISOString();
    await pause(500);
    const gesteFin = new Date().toISOString();
    await pause(500);

    const creation = { pickup: decor.depart.point, occurredAt: gesteCreation };
    const cleCreation = nouvelleCle();
    const creee = await api.post<Course & { pickup?: Lieu }>('/api/v1/driver/hailed-rides', creation, cleCreation);
    expect(creee.statut, JSON.stringify(creee.corps)).toBe(201);
    expect(creee.rejouee).toBe(false);
    const rideId = creee.corps.id;
    scene.suivre(rideId);
    expect(creee.corps.pickup?.point, 'départ à la position mesurée au geste').toEqual(decor.depart.point);

    const fin = { dropoff: decor.arrivee, occurredAt: gesteFin };
    const cleFin = nouvelleCle();
    const terminee = await api.post<Course>(`/api/v1/rides/${rideId}/complete`, fin, cleFin);
    expect(terminee.statut, JSON.stringify(terminee.corps)).toBe(200);
    expect(terminee.corps.status).toBe('TERMINEE');

    const encaissement = { rideId, amountXof: terminee.corps.amountDueXof, occurredAt: gesteFin };
    const cleEncaissement = nouvelleCle();
    const paye = await api.post<Paiement>('/api/v1/payments/cash', encaissement, cleEncaissement);
    expect(paye.statut, JSON.stringify(paye.corps)).toBe(201);
    const apresEnvoi = await operateur.lireCourse(rideId);
    expect(apresEnvoi.corps.status).toBe('PAYEE');

    await test.step('Toute la file est rejouée dans l\'ordre, deux fois : mêmes réponses, Idempotent-Replayed', async () => {
      for (let tour = 1; tour <= 2; tour += 1) {
        // La course est déjà payée et le chauffeur libre : un rejeu mal reconnu créerait ici une seconde course.
        const c = await api.post<Course>('/api/v1/driver/hailed-rides', creation, cleCreation);
        expect(c.statut, `création, tour ${tour} : ${JSON.stringify(c.corps)}`).toBe(201);
        expect(c.rejouee).toBe(true);
        expect(c.corps).toEqual(creee.corps);

        const f = await api.post<Course>(`/api/v1/rides/${rideId}/complete`, fin, cleFin);
        expect(f.statut, `fin, tour ${tour} : ${JSON.stringify(f.corps)}`).toBe(200);
        expect(f.rejouee).toBe(true);
        expect(f.corps).toEqual(terminee.corps);

        const p = await api.post<Paiement>('/api/v1/payments/cash', encaissement, cleEncaissement);
        expect(p.statut, `encaissement, tour ${tour} : ${JSON.stringify(p.corps)}`).toBe(201);
        expect(p.rejouee).toBe(true);
        expect(p.corps).toEqual(paye.corps);
      }
    });

    await test.step('Un second encaissement sous une autre clé est refusé : 409 PAYMENT_ALREADY_COMPLETED', async () => {
      const second = await api.encaisserEspeces(rideId, terminee.corps.amountDueXof);
      expect(second.statut, JSON.stringify(second.corps)).toBe(409);
      expect(second.code).toBe('PAYMENT_ALREADY_COMPLETED');
    });

    await test.step('Une course, un paiement, trois transitions au journal, aux heures des gestes', async () => {
      const apres = await coursesDuChauffeur();
      expect(apres.length).toBe(avant.length + 1);

      const paiements = await operateur.listerPaiementsCourse(rideId);
      expect(paiements.statut, JSON.stringify(paiements.corps)).toBe(200);
      expect(paiements.corps.items.map((p) => p.id)).toEqual([paye.corps.id]);

      const journal = await operateur.listerEvenementsCourse(rideId);
      expect(journal.statut, JSON.stringify(journal.corps)).toBe(200);
      const evenements = journal.corps.items;
      expect(evenements.map((e) => e.toStatus)).toEqual(['EN_COURSE', 'TERMINEE', 'PAYEE']);
      expect(memeInstant(evenements[0]?.occurredAt as string, gesteCreation), 'heure du geste de création').toBe(true);
      expect(memeInstant(evenements[1]?.occurredAt as string, gesteFin), 'heure du geste de fin').toBe(true);

      const lue = await operateur.lireCourse(rideId);
      expect(lue.corps.revision, 'les rejeux ne modifient pas la course').toBe(apresEnvoi.corps.revision);
      expect(lue.corps.shiftId).toBe(service.id);
    });

    await test.step('Aucune trame en double sur /topic/fleet/rides', async () => {
      await pause(1_500);
      const statuts = stomp.messages
        .filter((m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === rideId)
        .map((m) => m.data['toStatus']);
      expect(statuts).toEqual(['EN_COURSE', 'TERMINEE', 'PAYEE']);
    });
  });
});
