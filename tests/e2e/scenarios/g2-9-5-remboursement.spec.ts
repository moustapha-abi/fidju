import { nouvelleCle, type ClientApi, type Course, type Paiement, type Remboursement } from '../outils/api';
import { pause } from '../outils/attente';
import { attendreStatutCourse, libererPassager } from '../outils/attribution';
import { courseDeCaisse, fermerLeService } from '../outils/caisse';
import { lireConfig } from '../outils/config';
import { attribuerEtTerminer } from '../outils/course-passager';
import { expect, test } from '../outils/fixtures';
import { lireJournalDepuis, tailleJournal } from '../outils/journal-coeur';
import { exigerPileLocale } from '../outils/positions';
import { corpsSuccesWave, envoyerNotificationWave, signatureWave, type EchangeWave } from '../outils/wave-webhook';

/**
 * Critères de sortie G2 n° 2 et n° 7, scénarios G2-2.16 « remboursement d'une course payée par Wave » et G2-7.11
 * « remboursement en espèces hors de la caisse du chauffeur » (catalogue `tests/e2e/README.md`, sections 4 et 6.30 ;
 * L1-PAY-03, L1-PAY-04, ADR 0013 ; `createRefund`, `listRefunds`, `getRideReceipt`).
 *
 * Wave est le **faux fournisseur**, pour le paiement comme pour le remboursement (bouchon du cœur, profil `dev`) :
 * aucun argent ne bouge. La confirmation du remboursement par Wave réel n'est pas prouvée (L0-H3, #12).
 *
 * Preuves : JRN-API (par compte), JRN-WAVE (notification, sans signature), TRAMES (`/topic/rides/{rideId}/status`).
 */

const PAUSE_ABSENCE_MS = 3_000;

type PaiementRembourse = Paiement & {
  providerReference?: string | null;
  revision: number;
  refundedAmountXof: number;
  pendingRefundAmountXof: number;
};

async function lireCourse(client: ClientApi, rideId: string): Promise<Course> {
  const reponse = await client.lireCourse(rideId);
  expect(reponse.statut, `getRide : ${JSON.stringify(reponse.corps)}`).toBe(200);
  return reponse.corps;
}

async function lirePaiement(client: ClientApi, paymentId: string): Promise<PaiementRembourse> {
  const reponse = await client.lirePaiement(paymentId);
  expect(reponse.statut, `getPayment : ${JSON.stringify(reponse.corps)}`).toBe(200);
  return reponse.corps as PaiementRembourse;
}

async function remboursementsDe(client: ClientApi, rideId: string): Promise<Remboursement[]> {
  const reponse = await client.listerRemboursements(rideId);
  expect(reponse.statut, `listRefunds : ${JSON.stringify(reponse.corps)}`).toBe(200);
  return reponse.corps.items;
}

async function lireRecu(client: ClientApi, rideId: string) {
  const reponse = await client.lireRecu(rideId);
  expect(reponse.statut, `getRideReceipt : ${JSON.stringify(reponse.corps)}`).toBe(200);
  return reponse.corps;
}

test.describe('Critères 2 et 7 — remboursement d\'une course payée', () => {
  test('G2-2.16 · Wave : remboursement total par le support, une seule fois, total servi au seul passager et porté sur le reçu, sans motif [L1-PAY-03, L1-PAY-04, createRefund, listRefunds, getRideReceipt]', async ({
    scene,
  }, testInfo) => {
    test.setTimeout(120_000);
    exigerPileLocale(lireConfig());
    const secret = lireConfig().waveWebhookSecret;
    const cheminJournal = lireConfig().journalCoeur;
    if (process.env['CI']) {
      expect(Boolean(secret), 'FIDJU_PAYMENT_WAVE_WEBHOOK_SECRET est exigé en CI').toBe(true);
      expect(cheminJournal, 'FIDJU_E2E_JOURNAL_COEUR est exigé en CI').toBeTruthy();
    }
    test.skip(!secret, 'FIDJU_PAYMENT_WAVE_WEBHOOK_SECRET absent : aucune notification Wave ne peut être signée');
    if (!cheminJournal) {
      testInfo.annotations.push({ type: 'non joué', description: 'journal du cœur absent : rien n\'y est vérifié' });
    }
    const debutJournal = cheminJournal ? tailleJournal(cheminJournal) : 0;

    const { operateur, decor } = scene;
    const passager = scene.client('passager-test');
    const support = scene.client('support-test');
    const admin = scene.client('admin-test');
    const gestionnaire = scene.client('gestionnaire-test');
    const { api, identite } = await scene.chauffeur();
    const notifications: EchangeWave[] = [];
    const motif = `motif-fictif-e2e-${nouvelleCle()}`;
    await libererPassager(passager, operateur, api);

    try {
      const estimation = await passager.creerEstimation({ pickup: decor.depart.point, dropoff: decor.arrivee.point });
      expect(estimation.statut, JSON.stringify(estimation.corps)).toBe(201);
      const commande = await passager.creerCoursePassager(
        { priceEstimateId: estimation.corps.id, pickup: decor.depart, dropoff: decor.arrivee, paymentMethod: 'WAVE' },
        nouvelleCle(),
      );
      expect(commande.statut, JSON.stringify(commande.corps)).toBe(201);
      const rideId = commande.corps.id;
      scene.suivre(rideId);
      await attendreStatutCourse(operateur, rideId, 'DISPATCH_OPERATEUR');
      const passagerStomp = await scene.ouvrirStomp('passager-test');
      await passagerStomp.abonner(`/topic/rides/${rideId}/status`);
      const du = (await attribuerEtTerminer({ operateur, chauffeur: api, driverId: identite.driverId, rideId }))
        .amountDueXof;

      const initie = await passager.initierPaiementWave(rideId);
      expect(initie.statut, `initiateMobileMoneyPayment : ${JSON.stringify(initie.corps)}`).toBe(201);
      const wave = initie.corps as PaiementRembourse;
      const demande = { amountXof: du, reason: motif, mode: 'PROVIDER' as const };

      await test.step('Paiement encore en attente : 409 REFUND_NOT_ALLOWED', async () => {
        const refus = await support.rembourser(wave.id, demande);
        expect([refus.statut, refus.code]).toEqual([409, 'REFUND_NOT_ALLOWED']);
      });

      const corps = corpsSuccesWave({
        evenement: `evt-e2e-${nouvelleCle()}`,
        session: wave.providerReference as string,
        montantXof: du,
        transaction: `tx-e2e-${nouvelleCle()}`,
      });
      const notification = await envoyerNotificationWave(corps, signatureWave(corps, secret as string), notifications);
      expect(notification.statut, JSON.stringify(notification.corps)).toBe(200);
      for (const type of ['PAYMENT_RECEIVED', 'PAYMENT_STATUS_CHANGED']) {
        await passagerStomp.attendreMessage(type, (m) => m.type === type);
      }
      await passagerStomp.attendreMessage(
        'RIDE_STATUS_CHANGED vers PAYEE',
        (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['toStatus'] === 'PAYEE',
      );

      const avant = await lireCourse(passager, rideId);
      expect([avant.status, avant.refundedAmountXof]).toEqual(['PAYEE', 0]);
      const paiementAvant = await lirePaiement(support, wave.id);
      expect([paiementAvant.status, paiementAvant.refundedAmountXof]).toEqual(['SUCCEEDED', 0]);
      const recuAvant = await lireRecu(passager, rideId);
      expect([recuAvant.amountPaidXof, recuAvant.refundedAmountXof, recuAvant.refunds]).toEqual([du, 0, []]);

      await test.step('Passager, opérateur, gestionnaire et chauffeur : 403, ni remboursement ni liste', async () => {
        for (const client of [passager, operateur, gestionnaire, api]) {
          const creation = await client.rembourser(wave.id, { ...demande, reason: 'Essai sans le rôle' });
          expect(creation.statut, JSON.stringify(creation.corps)).toBe(403);
          const liste = await client.listerRemboursements(rideId);
          expect(liste.statut, JSON.stringify(liste.corps)).toBe(403);
        }
      });

      await test.step('Sans motif, montant partiel ou supérieur, paiement inconnu : refusés, rien d\'enregistré', async () => {
        const sansMotif = await support.rembourser(wave.id, { ...demande, reason: '  ' });
        expect([sansMotif.statut, sansMotif.code]).toEqual([400, 'VALIDATION_ERROR']);
        for (const amountXof of [du - 1, du + 1]) {
          const refus = await support.rembourser(wave.id, { ...demande, amountXof });
          expect([refus.statut, refus.code]).toEqual([422, 'REFUND_PARTIAL_NOT_ALLOWED']);
        }
        const inconnu = await support.rembourser(nouvelleCle(), demande);
        expect([inconnu.statut, inconnu.code]).toEqual([404, 'RESOURCE_NOT_FOUND']);
        expect(await remboursementsDe(support, rideId)).toEqual([]);
        expect(await lirePaiement(support, wave.id)).toEqual(paiementAvant);
      });

      const evenementsAvant = await operateur.listerEvenementsCourse(rideId);
      const trames = () => passagerStomp.messages.filter((m) => m.type !== 'PAYMENT_TIMEOUT').map((m) => m.messageId);
      await pause(PAUSE_ABSENCE_MS);
      const recues = trames();
      const cle = nouvelleCle();
      let rembourse: Remboursement | undefined;

      await test.step('Support : remboursement par le fournisseur, 201 SUCCEEDED', async () => {
        const reponse = await support.rembourser(wave.id, demande, cle);
        expect(reponse.statut, `createRefund : ${JSON.stringify(reponse.corps)}`).toBe(201);
        rembourse = reponse.corps;
        expect([rembourse.paymentId, rembourse.rideId, rembourse.method, rembourse.mode, rembourse.status]).toEqual([
          wave.id,
          rideId,
          'WAVE',
          'PROVIDER',
          'SUCCEEDED',
        ]);
        expect([rembourse.amountXof, rembourse.reason, rembourse.requestedBy.role]).toEqual([du, motif, 'SUPPORT']);
        expect(rembourse.providerReference, 'référence du remboursement chez le fournisseur').toBeTruthy();
        expect([rembourse.failureReason ?? null, rembourse.unconfirmedReason ?? null]).toEqual([null, null]);
        expect(rembourse.completedAt).toBeTruthy();
      });

      await test.step('Jamais deux fois : rejeu, clé reprise avec un autre corps, nouvelles demandes', async () => {
        const rejeu = await support.rembourser(wave.id, demande, cle);
        expect([rejeu.statut, rejeu.rejouee, rejeu.corps.id, rejeu.corps.status]).toEqual([
          201,
          true,
          rembourse?.id,
          'SUCCEEDED',
        ]);
        const autreCorps = await support.rembourser(wave.id, { ...demande, reason: 'Autre motif d\'essai' }, cle);
        expect([autreCorps.statut, autreCorps.code]).toEqual([422, 'IDEMPOTENCY_KEY_REUSED']);
        const manuel = { amountXof: du, reason: 'Autre essai', mode: 'MANUAL' as const, manualDetails: 'Essai e2e' };
        for (const nouvelle of [await support.rembourser(wave.id, demande), await admin.rembourser(wave.id, manuel)]) {
          expect([nouvelle.statut, nouvelle.code]).toEqual([409, 'REFUND_ALREADY_REFUNDED']);
        }
        expect((await remboursementsDe(admin, rideId)).map((r) => r.id)).toEqual([rembourse?.id]);
      });

      await test.step('Paiement et course : montant remboursé, course toujours PAYEE, sans transition ni trame', async () => {
        const paiement = await lirePaiement(support, wave.id);
        expect([paiement.status, paiement.refundedAmountXof, paiement.pendingRefundAmountXof]).toEqual([
          'SUCCEEDED',
          du,
          0,
        ]);
        expect(paiement.revision).toBeGreaterThan(paiementAvant.revision);

        const apres = await lireCourse(passager, rideId);
        expect([apres.status, apres.paymentStatus, apres.finalPriceXof, apres.refundedAmountXof]).toEqual([
          'PAYEE',
          'SUCCEEDED',
          du,
          du,
        ]);
        expect(apres.revision).toBeGreaterThan(avant.revision);
        // Les autres vues ne portent pas le total remboursé.
        for (const lecteur of [operateur, support, gestionnaire, api]) {
          expect(Object.keys(await lireCourse(lecteur, rideId))).not.toContain('refundedAmountXof');
        }
        const evenements = await operateur.listerEvenementsCourse(rideId);
        expect(evenements.corps.items).toEqual(evenementsAvant.corps.items);
        await pause(PAUSE_ABSENCE_MS);
        expect(trames(), 'aucune trame émise par le remboursement').toEqual(recues);
      });

      await test.step('Reçu du passager : montant et date du remboursement, ni motif ni détail', async () => {
        const recu = await lireRecu(passager, rideId);
        expect([recu.amountPaidXof, recu.refundedAmountXof, recu.paymentMethod]).toEqual([du, du, 'WAVE']);
        expect(recu.refunds).toHaveLength(1);
        expect(Object.keys(recu.refunds[0] ?? {}).sort()).toEqual(['amountXof', 'refundedAt']);
        expect(recu.refunds[0]?.amountXof).toBe(du);
        expect(Date.parse(recu.refunds[0]?.refundedAt ?? '')).toBe(Date.parse(rembourse?.completedAt ?? ''));

        const renduAuPassager = JSON.stringify([
          passager.journal.map((e) => e.corpsReponse),
          passagerStomp.messages,
        ]);
        expect(renduAuPassager.includes(motif), 'motif rendu au passager').toBe(false);
        if (cheminJournal) {
          const lignes = lireJournalDepuis(cheminJournal, debutJournal);
          expect(lignes.includes(rembourse?.id ?? ''), 'témoin : le remboursement est au journal lu').toBe(true);
          expect(lignes.includes(motif), 'motif au journal applicatif du cœur').toBe(false);
        }
      });
    } finally {
      await testInfo.attach('JRN-WAVE', {
        body: JSON.stringify(notifications, null, 2),
        contentType: 'application/json',
      });
      // Une course restée impayée bloquerait le passager sans limite (ADR 0069) : elle est encaissée ici.
      await libererPassager(passager, operateur, api);
    }
  });

  test('G2-7.11 · espèces : remboursement manuel avant et après la validation, récapitulatif et remise inchangés [L1-PAY-03, L1-DRV-02, createRefund, getCashHandover, validateCashHandover]', async ({
    scene,
  }) => {
    test.setTimeout(120_000);
    exigerPileLocale(lireConfig());
    const { decor } = scene;
    const support = scene.client('support-test');
    const admin = scene.client('admin-test');
    const gestionnaire = scene.client('gestionnaire-test');
    const { api, service } = await scene.chauffeur();

    const premiere = await courseDeCaisse(api, decor, scene.suivre);
    const seconde = await courseDeCaisse(api, decor, scene.suivre);
    const total = premiere.course.amountDueXof + seconde.course.amountDueXof;
    const remiseId = (await fermerLeService(api, service)).cashHandoverId as string;

    const lireEtatDeCaisse = async () => {
      const remise = await gestionnaire.lireRemise(remiseId);
      expect(remise.statut, JSON.stringify(remise.corps)).toBe(200);
      const encaissements = await gestionnaire.listerEncaissementsRemise(remiseId);
      expect(encaissements.statut, JSON.stringify(encaissements.corps)).toBe(200);
      const recap = await api.lireRecapService(service.id);
      expect(recap.statut, JSON.stringify(recap.corps)).toBe(200);
      return { remise: remise.corps, encaissements: encaissements.corps.items, recap: recap.corps };
    };

    const manuel = (amountXof: number) => ({
      amountXof,
      reason: 'Remboursement d\'essai e2e',
      mode: 'MANUAL' as const,
      manualDetails: 'Espèces rendues hors de la caisse (essai fictif)',
    });

    const rembourserEnEspeces = async (paiement: Paiement, rideId: string): Promise<void> => {
      const reponse = await support.rembourser(paiement.id, manuel(paiement.amountXof));
      expect(reponse.statut, `createRefund : ${JSON.stringify(reponse.corps)}`).toBe(201);
      expect([reponse.corps.method, reponse.corps.mode, reponse.corps.status]).toEqual(['CASH', 'MANUAL', 'SUCCEEDED']);
      expect(reponse.corps.providerReference ?? null).toBeNull();
      expect((await remboursementsDe(support, rideId)).map((r) => r.id)).toEqual([reponse.corps.id]);
      const course = await lireCourse(support, rideId);
      expect([course.status, course.paymentStatus, course.finalPriceXof]).toEqual([
        'PAYEE',
        'SUCCEEDED',
        paiement.amountXof,
      ]);
      const recu = await lireRecu(support, rideId);
      expect([recu.refundedAmountXof, recu.refunds.map((r) => r.amountXof)]).toEqual([
        paiement.amountXof,
        [paiement.amountXof],
      ]);
      expect(Object.keys(recu.refunds[0] ?? {}).sort()).toEqual(['amountXof', 'refundedAt']);
    };

    const paiementUn = premiere.paiement as Paiement;
    const paiementDeux = seconde.paiement as Paiement;
    const avant = await lireEtatDeCaisse();
    expect([avant.remise.status, avant.remise.expectedAmountXof, avant.remise.cashRideCount]).toEqual([
      'PENDING_VALIDATION',
      total,
      2,
    ]);

    await test.step('Espèces : fournisseur refusé, description de l\'opération exigée', async () => {
      const fournisseur = await support.rembourser(paiementUn.id, {
        ...manuel(paiementUn.amountXof),
        mode: 'PROVIDER',
      });
      expect([fournisseur.statut, fournisseur.code]).toEqual([422, 'REFUND_PROVIDER_NOT_SUPPORTED']);
      const { manualDetails: _omise, ...sansDetails } = manuel(paiementUn.amountXof);
      const refus = await support.rembourser(paiementUn.id, sansDetails);
      expect([refus.statut, refus.code]).toEqual([422, 'REFUND_DETAILS_REQUIRED']);
      expect(await remboursementsDe(support, premiere.course.id)).toEqual([]);
    });

    await test.step('Remboursement avant la validation : caisse inchangée', async () => {
      await rembourserEnEspeces(paiementUn, premiere.course.id);
      expect(await lireEtatDeCaisse()).toEqual(avant);
    });

    await test.step('Remise validée au montant encaissé, sans écart', async () => {
      const validation = await gestionnaire.validerRemise(remiseId, total);
      expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
      expect([validation.corps.status, validation.corps.discrepancyXof]).toEqual(['VALIDATED', 0]);
    });

    await test.step('Remboursement après la validation : remise validée inchangée', async () => {
      const validee = await lireEtatDeCaisse();
      await rembourserEnEspeces(paiementDeux, seconde.course.id);
      expect(await lireEtatDeCaisse()).toEqual(validee);
      // L'administrateur voit les deux remboursements.
      for (const rideId of [premiere.course.id, seconde.course.id]) {
        expect(await remboursementsDe(admin, rideId)).toHaveLength(1);
      }
    });
  });
});
