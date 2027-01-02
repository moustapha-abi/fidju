import { nouvelleCle, type ClientApi, type Course } from '../outils/api';
import { pause } from '../outils/attente';
import { attendreStatutCourse, libererPassager } from '../outils/attribution';
import { lireConfig } from '../outils/config';
import { expect, test } from '../outils/fixtures';
import { exigerPileLocale, memeInstant } from '../outils/positions';
import { fermerLeService } from '../outils/caisse';

/**
 * Critère de sortie G2 n° 2, scénario G2-2.7, partie « délai écoulé puis espèces » (catalogue `tests/e2e/README.md`,
 * section 4 ; L1-PAY-01, L1-PAY-02, ADR 0009, ADR 0061 décision 6 ; `websocket.md` 3.2 et 3.4).
 *
 * Ce scénario n'initie aucun paiement Wave (la session en attente est jouée par G2-7.4). La course est commandée avec le
 * mode `WAVE`, terminée, et le délai d'attente court sans tentative de paiement. « Wave refusé » est joué par
 * `g2-8-9-wave-refuse-especes.spec.ts` ; l'abandon et les écrans de l'app et du back-office ne le sont pas.
 *
 * **Délai d'essai, sans règle métier** : le titulaire saisit la valeur réelle (L1-PAY-02, question ouverte). Le délai
 * d'avant est remis en fin d'essai ; s'il n'avait jamais été saisi, la valeur d'essai reste en base de développement (un
 * délai ne s'efface pas). Elle ne touche que les courses en paiement mobile : hors ce scénario, seul G2-7.4 en termine
 * une, avec son propre délai d'essai.
 *
 * Preuves : JRN-API (passager, opérateur, chauffeur, gestionnaire, administrateur), TRAMES (`/topic/fleet/rides`,
 * `/topic/rides/{rideId}/status`).
 */

/** Délai d'essai : assez long pour constater le refus de fermeture avant l'échéance. */
const DELAI_D_ESSAI_SECONDES = 20;
/** Pause du cœur entre deux recherches d'échéances atteintes (`fidju.ride.payment-timeout.interval`, 5 s par défaut). */
const PAUSE_D_EMISSION_SECONDES = 5;

const FLEET_RIDES = '/topic/fleet/rides';
const PARAMETRES = '/api/v1/admin/payment/settings';

interface ParametresPaiement {
  mobilePaymentTimeoutSeconds: number | null;
}
type CourseWave = Course & { mobilePaymentDeadlineAt?: string | null };
interface RefusDeFermeture {
  pendingWaveRides?: Array<{ rideId: string; amountDueXof: number; mobilePaymentDeadlineAt: string }>;
}

async function saisirDelai(admin: ClientApi, secondes: number): Promise<void> {
  exigerPileLocale(lireConfig());
  const saisie = await admin.put<ParametresPaiement>(PARAMETRES, { mobilePaymentTimeoutSeconds: secondes });
  expect(saisie.statut, `updatePaymentSettings : ${JSON.stringify(saisie.corps)}`).toBe(200);
  expect(saisie.corps.mobilePaymentTimeoutSeconds).toBe(secondes);
}

test.describe('Critère 2 — paiement Wave : délai écoulé puis espèces', () => {
  test('G2-2.7 · fermeture refusée pendant l\'attente, PAYMENT_TIMEOUT une seule fois, « Courses non payées », encaissement en espèces, PAYEE [L1-PAY-02, ADR 0009, ADR 0061 décision 6, closeShift, listUnpaidRides, recordCashPayment]', async ({
    scene,
  }) => {
    test.setTimeout(150_000);
    const { operateur, decor } = scene;
    const passager = scene.client('passager-test');
    const admin = scene.client('admin-test');
    const { api, identite, service } = await scene.chauffeur();

    const avant = await admin.get<ParametresPaiement>(PARAMETRES);
    expect(avant.statut, `getPaymentSettings : ${JSON.stringify(avant.corps)}`).toBe(200);

    const flotte = await scene.ouvrirStomp('operateur-test');
    await flotte.abonner(FLEET_RIDES);
    await libererPassager(passager, operateur, api);

    const nonPayee = async () => {
      const page = await operateur.parcourirPages<{ ride: CourseWave; overdue: boolean; lastPayment?: unknown }>(
        '/api/v1/payments/unpaid-rides',
        { shiftId: service.id },
      );
      return page.find((ligne) => ligne.ride.id === rideId);
    };

    let rideId = '';
    try {
      await saisirDelai(admin, DELAI_D_ESSAI_SECONDES);

      const estimation = await passager.creerEstimation({ pickup: decor.depart.point, dropoff: decor.arrivee.point });
      expect(estimation.statut, JSON.stringify(estimation.corps)).toBe(201);
      const commande = await passager.creerCoursePassager(
        { priceEstimateId: estimation.corps.id, pickup: decor.depart, dropoff: decor.arrivee, paymentMethod: 'WAVE' },
        nouvelleCle(),
      );
      expect(commande.statut, JSON.stringify(commande.corps)).toBe(201);
      rideId = commande.corps.id;
      scene.suivre(rideId);
      await attendreStatutCourse(operateur, rideId, 'DISPATCH_OPERATEUR');

      const passagerStomp = await scene.ouvrirStomp('passager-test');
      const statut = `/topic/rides/${rideId}/status`;
      await passagerStomp.abonner(statut);

      for (const etape of [
        () => operateur.attribuerCourse(rideId, identite.driverId),
        () => api.signalerArrivee(rideId),
        () => api.demarrerCourse(rideId),
      ]) {
        const reponse = await etape();
        expect(reponse.statut, JSON.stringify(reponse.corps)).toBe(200);
      }
      const fin = await api.terminerCourse(rideId);
      expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
      const terminee = fin.corps as CourseWave;
      expect(terminee.status).toBe('TERMINEE');
      const du = terminee.amountDueXof;
      const echeance = terminee.mobilePaymentDeadlineAt as string;
      expect(echeance, 'échéance posée à la fin de course (mode mobile, délai saisi)').toBeTruthy();
      expect(Date.parse(echeance)).toBeGreaterThan(Date.now());

      await test.step('Attente : PAYMENT_AWAITED au passager, course non payée pas encore en retard', async () => {
        const attendu = await passagerStomp.attendreMessage(
          'PAYMENT_AWAITED',
          (m) => m.type === 'PAYMENT_AWAITED' && m.data['rideId'] === rideId,
        );
        expect(attendu.data['amountDueXof']).toBe(du);
        expect(memeInstant(attendu.data['deadlineAt'] as string, echeance)).toBe(true);
        const ligne = await nonPayee();
        expect(ligne, 'course TERMINEE dans « Courses non payées »').toBeDefined();
        expect(ligne?.overdue).toBe(false);
      });

      await test.step('Fermeture du service refusée : 409 WAVE_PAYMENT_PENDING, course désignée', async () => {
        const refus = await api.fermerService(service.id, service.startOdometerKm);
        expect(refus.statut, JSON.stringify(refus.corps)).toBe(409);
        expect(refus.code).toBe('WAVE_PAYMENT_PENDING');
        const attentes = (refus.corps as unknown as RefusDeFermeture).pendingWaveRides ?? [];
        expect(attentes.map((a) => [a.rideId, a.amountDueXof])).toEqual([[rideId, du]]);
        expect(memeInstant(attentes[0]?.mobilePaymentDeadlineAt as string, echeance)).toBe(true);
        const courant = await api.lireServiceCourant();
        expect(courant.corps?.id, 'le service reste ouvert').toBe(service.id);
      });

      await test.step('Délai écoulé : PAYMENT_TIMEOUT une seule fois sur /topic/fleet/rides et au passager', async () => {
        const delaiMs = (DELAI_D_ESSAI_SECONDES + PAUSE_D_EMISSION_SECONDES + 15) * 1_000;
        const trame = await flotte.attendreMessage(
          'PAYMENT_TIMEOUT sur la flotte',
          (m) => m.type === 'PAYMENT_TIMEOUT' && m.data['rideId'] === rideId,
          delaiMs,
        );
        // Une seconde de tolérance sur les horloges.
        expect(Date.parse(trame.recuA), 'pas avant l\'échéance').toBeGreaterThanOrEqual(Date.parse(echeance) - 1_000);
        expect(trame.destination).toBe(FLEET_RIDES);
        expect(trame.data['paymentMethod']).toBe('WAVE');
        expect(trame.data['amountDueXof']).toBe(du);
        expect(memeInstant(trame.data['deadlineAt'] as string, echeance)).toBe(true);
        expect(trame.data['lastPaymentStatus'] ?? null, 'aucune tentative de paiement').toBeNull();
        expect(trame.data['revision'], 'la course n\'est pas modifiée').toBe(terminee.revision);
        await passagerStomp.attendreMessage(
          'PAYMENT_TIMEOUT au passager',
          (m) => m.type === 'PAYMENT_TIMEOUT' && m.data['rideId'] === rideId,
        );

        // Deux recherches d'échéances de plus : aucune seconde émission.
        await pause((2 * PAUSE_D_EMISSION_SECONDES + 1) * 1_000);
        for (const [sujet, session] of [
          [FLEET_RIDES, flotte],
          [statut, passagerStomp],
        ] as const) {
          const recues = session.messages.filter(
            (m) => m.destination === sujet && m.type === 'PAYMENT_TIMEOUT' && m.data['rideId'] === rideId,
          );
          expect(recues, `PAYMENT_TIMEOUT sur ${sujet}`).toHaveLength(1);
        }
        const ligne = await nonPayee();
        expect(ligne?.overdue, 'course en retard').toBe(true);
        expect(ligne?.ride.status).toBe('TERMINEE');
        expect(ligne?.lastPayment ?? null).toBeNull();
      });

      await test.step('Encaissement en espèces : PAYEE, sortie de « Courses non payées », service fermable', async () => {
        const especes = await api.encaisserEspeces(rideId, du);
        expect(especes.statut, JSON.stringify(especes.corps)).toBe(201);
        expect(especes.corps.method).toBe('CASH');
        expect(especes.corps.status).toBe('SUCCEEDED');
        const lue = await operateur.lireCourse(rideId);
        expect(lue.corps.status).toBe('PAYEE');
        expect(lue.corps.finalPriceXof).toBe(du);
        expect(await nonPayee(), 'course sortie de la liste').toBeUndefined();
        await flotte.attendreMessage(
          'RIDE_STATUS_CHANGED vers PAYEE',
          (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === rideId && m.data['toStatus'] === 'PAYEE',
        );

        const recap = await fermerLeService(api, service);
        const validation = await scene.client('gestionnaire-test').validerRemise(recap.cashHandoverId as string, du);
        expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
      });
    } finally {
      // Une course restée impayée bloquerait le passager sans limite (ADR 0069) : elle est encaissée ici.
      await libererPassager(passager, operateur, api);
      const ancien = avant.corps.mobilePaymentTimeoutSeconds;
      if (ancien !== null) {
        await saisirDelai(admin, ancien);
      }
    }
  });
});
