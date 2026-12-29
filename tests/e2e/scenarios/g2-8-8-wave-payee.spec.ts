import { type TestInfo } from '@playwright/test';
import { nouvelleCle, type ClientApi, type Course, type Paiement } from '../outils/api';
import { pause } from '../outils/attente';
import { attendreStatutCourse, libererPassager } from '../outils/attribution';
import { lireConfig } from '../outils/config';
import { expect, test, type Scene, type SceneChauffeur } from '../outils/fixtures';
import { lireJournalDepuis, tailleJournal } from '../outils/journal-coeur';
import { type MessageTempsReel, type SessionStomp } from '../outils/stomp';
import { corpsSuccesWave, envoyerNotificationWave, signatureWave, type EchangeWave } from '../outils/wave-webhook';

/**
 * Critère de sortie G2 n° 2, scénario G2-2.6 « paiement Wave après la course », partie API et STOMP (catalogue
 * `tests/e2e/README.md`, sections 4 et 6.28 ; L1-PAY-02, ADR 0009 ; `initiateMobileMoneyPayment`,
 * `receiveWaveWebhook`).
 *
 * La session Wave est ouverte chez le **faux fournisseur** de la pile de développement et la notification est jouée par
 * le scénario, signée avec le secret d'essai : rien ne sort vers Wave, rien n'est débité. Le format de la notification
 * et de sa signature est **celui que le cœur suppose** (`outils/wave-webhook.ts`), non prouvé contre Wave réel
 * (L0-H3, #12).
 *
 * Le délai d'attente du paiement Wave n'est ni lu ni saisi : sa valeur ne change rien à ce scénario.
 *
 * Preuves : JRN-API (par compte), JRN-WAVE (notifications, sans signature), TRAMES (`/topic/rides/{rideId}/status`).
 */

const PAUSE_ABSENCE_MS = 3_000;

type PaiementEnLigne = Paiement & {
  providerReference?: string | null;
  revision?: number;
  completedAt?: string | null;
};

interface PaiementLance {
  rideId: string;
  du: number;
  paiement: PaiementEnLigne;
  chauffeur: SceneChauffeur;
  passager: ClientApi;
  passagerStomp: SessionStomp;
  chauffeurStomp: SessionStomp;
}

/** Secret d'essai : exigé en CI ; absent en local, le test est sauté (aucune notification ne peut être signée). */
function secretDEssai(): string {
  const secret = lireConfig().waveWebhookSecret;
  if (process.env['CI']) {
    expect(Boolean(secret), 'FIDJU_PAYMENT_WAVE_WEBHOOK_SECRET est exigé en CI').toBe(true);
  }
  test.skip(!secret, 'FIDJU_PAYMENT_WAVE_WEBHOOK_SECRET absent : aucune notification Wave ne peut être signée');
  return secret as string;
}

async function paiementsDe(client: ClientApi, rideId: string): Promise<PaiementEnLigne[]> {
  const reponse = await client.listerPaiementsCourse(rideId);
  expect(reponse.statut, `listRidePayments : ${JSON.stringify(reponse.corps)}`).toBe(200);
  return reponse.corps.items;
}

async function lireCourse(client: ClientApi, rideId: string): Promise<Course> {
  const reponse = await client.lireCourse(rideId);
  expect(reponse.statut, `getRide : ${JSON.stringify(reponse.corps)}`).toBe(200);
  return reponse.corps;
}

const paiementDe = (message: MessageTempsReel): { id?: string; status?: string; method?: string } =>
  (message.data['payment'] ?? {}) as { id?: string; status?: string; method?: string };

/**
 * Commande en Wave, course terminée après attribution à la main, puis session Wave ouverte par le passager. Vérifie au
 * passage que rien n'est débité avant que le passager ne lance le paiement.
 */
async function commanderTerminerEtInitier(scene: Scene): Promise<PaiementLance> {
  const { operateur, decor } = scene;
  const passager = scene.client('passager-test');
  const chauffeur = await scene.chauffeur();
  const { api, identite } = chauffeur;
  await libererPassager(passager, operateur, api);

  const estimation = await passager.creerEstimation({ pickup: decor.depart.point, dropoff: decor.arrivee.point });
  expect(estimation.statut, JSON.stringify(estimation.corps)).toBe(201);
  const commande = await passager.creerCoursePassager(
    { priceEstimateId: estimation.corps.id, pickup: decor.depart, dropoff: decor.arrivee, paymentMethod: 'WAVE' },
    nouvelleCle(),
  );
  expect(commande.statut, JSON.stringify(commande.corps)).toBe(201);
  const rideId = commande.corps.id;
  scene.suivre(rideId);

  // Rien n'est débité à la commande (ADR 0009) : aucun paiement, et aucun ne peut être lancé avant la fin de course.
  expect(commande.corps.paymentStatus ?? null).toBeNull();
  expect(await paiementsDe(passager, rideId), 'aucun paiement à la commande').toEqual([]);
  const tropTot = await passager.initierPaiementWave(rideId);
  expect(tropTot.statut, JSON.stringify(tropTot.corps)).toBe(409);
  expect(tropTot.code).toBe('PAYMENT_NOT_ALLOWED_IN_STATUS');

  await attendreStatutCourse(operateur, rideId, 'DISPATCH_OPERATEUR');
  const passagerStomp = await scene.ouvrirStomp('passager-test');
  await passagerStomp.abonner(`/topic/rides/${rideId}/status`);
  const attribution = await operateur.attribuerCourse(rideId, identite.driverId);
  expect(attribution.statut, `assignRideManually : ${JSON.stringify(attribution.corps)}`).toBe(200);
  const chauffeurStomp = await scene.ouvrirStompChauffeur();
  await chauffeurStomp.abonner(`/topic/rides/${rideId}/status`);
  const arrivee = await api.signalerArrivee(rideId);
  expect(arrivee.statut, `markRideArrived : ${JSON.stringify(arrivee.corps)}`).toBe(200);
  const depart = await api.demarrerCourse(rideId);
  expect(depart.statut, `startRide : ${JSON.stringify(depart.corps)}`).toBe(200);
  const fin = await api.terminerCourse(rideId);
  expect(fin.statut, `completeRide : ${JSON.stringify(fin.corps)}`).toBe(200);
  expect(fin.corps.status).toBe('TERMINEE');
  const du = fin.corps.amountDueXof;
  expect(du).toBeGreaterThan(0);
  expect(await paiementsDe(passager, rideId), 'aucun paiement à la fin de course').toEqual([]);

  const initie = await passager.initierPaiementWave(rideId);
  expect(initie.statut, `initiateMobileMoneyPayment : ${JSON.stringify(initie.corps)}`).toBe(201);
  const paiement = initie.corps as PaiementEnLigne;
  expect([paiement.method, paiement.channel, paiement.status, paiement.amountXof]).toEqual([
    'WAVE',
    'ONLINE_CHECKOUT',
    'PENDING',
    du,
  ]);
  expect(paiement.providerReference, 'référence de la session Wave').toBeTruthy();
  // Faux fournisseur : un domaine réservé, qui ne mène nulle part.
  expect(new URL(paiement.checkoutUrl as string).hostname.endsWith('.invalid')).toBe(true);

  return { rideId, du, paiement, chauffeur, passager, passagerStomp, chauffeurStomp };
}

/** La course est toujours à payer et son paiement Wave inchangé : ni statut ni révision n'ont bougé. */
async function exigerNonPayee(lance: PaiementLance, operateur: ClientApi, revision: number): Promise<void> {
  const course = await lireCourse(operateur, lance.rideId);
  expect([course.status, course.paymentStatus, course.revision]).toEqual(['TERMINEE', 'PENDING', revision]);
  const paiements = await paiementsDe(lance.passager, lance.rideId);
  expect(paiements.map((p) => [p.id, p.status, p.revision])).toEqual([
    [lance.paiement.id, 'PENDING', lance.paiement.revision],
  ]);
}

function exigerAucunPaiementRecu(lance: PaiementLance): void {
  for (const session of [lance.passagerStomp, lance.chauffeurStomp]) {
    expect(session.messages.filter((m) => m.type === 'PAYMENT_RECEIVED')).toEqual([]);
  }
}

/** Partie du journal du cœur à relire ; sans journal, exigé en CI, la partie « journal » est notée non jouée. */
function ouvrirJournalDuCoeur(testInfo: TestInfo): (() => string) | undefined {
  const chemin = lireConfig().journalCoeur;
  if (process.env['CI']) {
    expect(chemin, 'FIDJU_E2E_JOURNAL_COEUR est exigé en CI').toBeTruthy();
  }
  if (!chemin) {
    testInfo.annotations.push({ type: 'non joué', description: 'journal du cœur absent : rien n\'y est vérifié' });
    return undefined;
  }
  const depuis = tailleJournal(chemin);
  return () => lireJournalDepuis(chemin, depuis);
}

/**
 * Le secret ne figure dans aucune pièce que le test joint (échanges, trames), ni les champs fictifs du payeur dans ce
 * que le cœur rend (REST, STOMP). Les comparaisons sont booléennes : un échec n'affiche aucune valeur.
 */
function exigerRienDeFuite(secret: string, marques: string[], rendu: unknown[], notifications: EchangeWave[]): void {
  const duCoeur = JSON.stringify(rendu);
  expect(duCoeur.includes(secret), 'secret dans les échanges ou les trames').toBe(false);
  expect(JSON.stringify(notifications).includes(secret), 'secret dans JRN-WAVE').toBe(false);
  for (const marque of marques) {
    expect(duCoeur.includes(marque), 'donnée du payeur rendue par le cœur').toBe(false);
  }
}

const champsDuPayeur = (): Record<string, string> => ({
  payer_name: `payeur-fictif-nom-${nouvelleCle()}`,
  payer_mobile: `payeur-fictif-compte-${nouvelleCle()}`,
});

test.describe('Critère 2 — course payée par Wave après la course', () => {
  test('G2-2.6 · Wave : rien avant la course, notification mal signée refusée, notification signée : PAYEE une seule fois, rejeu sans effet [L1-PAY-02, ADR 0009, initiateMobileMoneyPayment, receiveWaveWebhook, getPayment, listRidePayments]', async ({
    scene,
  }, testInfo) => {
    test.setTimeout(120_000);
    const secret = secretDEssai();
    const { operateur } = scene;
    const notifications: EchangeWave[] = [];
    const journal = ouvrirJournalDuCoeur(testInfo);
    const payeur = champsDuPayeur();

    try {
      const lance = await commanderTerminerEtInitier(scene);
      const { rideId, du, paiement, passager, passagerStomp, chauffeurStomp, chauffeur } = lance;
      const avant = await lireCourse(operateur, rideId);
      const evenement = `evt-e2e-${nouvelleCle()}`;
      const succes = {
        evenement,
        session: paiement.providerReference as string,
        montantXof: du,
        transaction: `tx-e2e-${nouvelleCle()}`,
        payeur,
      };
      const corps = corpsSuccesWave(succes);

      await test.step('PAYMENT_AWAITED reçu à la fin de course, montant dû', async () => {
        for (const session of [passagerStomp, chauffeurStomp]) {
          const attendu = await session.attendreMessage('PAYMENT_AWAITED', (m) => m.type === 'PAYMENT_AWAITED');
          expect([attendu.data['rideId'], attendu.data['paymentMethod'], attendu.data['amountDueXof']]).toEqual([
            rideId,
            'WAVE',
            du,
          ]);
        }
      });

      await test.step('Notification mal signée : 401, rien n\'est appliqué', async () => {
        const horodatage = Math.floor(Date.now() / 1000);
        const refus: Array<[string, string, string | undefined]> = [
          ['sans signature', corps, undefined],
          ['signée avec un autre secret', corps, signatureWave(corps, `autre-${nouvelleCle()}`)],
          ['corps modifié après signature', corpsSuccesWave({ ...succes, montantXof: du + 1 }), signatureWave(corps, secret)],
          // Une heure : au-delà de la tolérance du cœur (5 minutes).
          ['horodatage trop ancien', corps, signatureWave(corps, secret, horodatage - 3600)],
        ];
        for (const [cas, envoye, signature] of refus) {
          const reponse = await envoyerNotificationWave(envoye, signature, notifications);
          expect(reponse.statut, cas).toBe(401);
          expect(reponse.code, cas).toBe('WEBHOOK_SIGNATURE_INVALID');
        }
        await pause(PAUSE_ABSENCE_MS);
        await exigerNonPayee(lance, operateur, avant.revision);
        exigerAucunPaiementRecu(lance);
      });

      await test.step('Notification signée du montant dû : PAYEE, mode Wave, en direct aux deux', async () => {
        // Même identifiant d'événement que les refus : un envoi refusé ne l'a pas réservé.
        const reponse = await envoyerNotificationWave(corps, signatureWave(corps, secret), notifications);
        expect(reponse.statut, JSON.stringify(reponse.corps)).toBe(200);
        expect([reponse.corps.received, reponse.corps.duplicate ?? false]).toEqual([true, false]);

        for (const session of [passagerStomp, chauffeurStomp]) {
          const recu = await session.attendreMessage('PAYMENT_RECEIVED', (m) => m.type === 'PAYMENT_RECEIVED');
          const statut = await session.attendreMessage(
            'PAYMENT_STATUS_CHANGED (SUCCEEDED)',
            (m) => m.type === 'PAYMENT_STATUS_CHANGED' && paiementDe(m).status === 'SUCCEEDED',
          );
          const payee = await session.attendreMessage(
            'RIDE_STATUS_CHANGED vers PAYEE',
            (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['toStatus'] === 'PAYEE',
          );
          expect(recu.data['rideId']).toBe(rideId);
          expect([paiementDe(recu).id, paiementDe(recu).method, paiementDe(recu).status]).toEqual([
            paiement.id,
            'WAVE',
            'SUCCEEDED',
          ]);
          expect(
            [statut.data['revision'], payee.data['revision']],
            'les trois messages du paiement portent la même révision de course',
          ).toEqual([recu.data['revision'], recu.data['revision']]);
          const types = session.messages.map((m) => m.type);
          expect(types.indexOf('PAYMENT_AWAITED'), 'PAYMENT_AWAITED avant PAYMENT_RECEIVED').toBeLessThan(
            types.indexOf('PAYMENT_RECEIVED'),
          );
        }

        for (const lecteur of [passager, operateur]) {
          const course = await lireCourse(lecteur, rideId);
          expect([course.status, course.paymentStatus, course.paymentMethod, course.finalPriceXof]).toEqual([
            'PAYEE',
            'SUCCEEDED',
            'WAVE',
            du,
          ]);
          expect(course.paidAt).toBeTruthy();
        }
        const paiements = await paiementsDe(passager, rideId);
        expect(paiements.map((p) => [p.id, p.method, p.status, p.amountXof])).toEqual([
          [paiement.id, 'WAVE', 'SUCCEEDED', du],
        ]);
        expect(paiements[0]?.checkoutUrl ?? null, 'plus de lien de paiement').toBeNull();
      });

      await test.step('Rejeu de la même notification : accusé comme doublon, aucun second traitement', async () => {
        const course = await lireCourse(operateur, rideId);
        const paiements = await paiementsDe(passager, rideId);
        // PAYMENT_TIMEOUT écarté : sur une base au délai court, il ne dirait rien du rejeu.
        const trames = () =>
          [passagerStomp, chauffeurStomp].map((s) =>
            s.messages.filter((m) => m.type !== 'PAYMENT_TIMEOUT').map((m) => m.messageId),
          );
        const recues = trames();

        // Trois rejeux : deux fois la même requête, puis le même corps signé de nouveau (autre horodatage).
        const signature = signatureWave(corps, secret);
        for (const rejouee of [signature, signature, signatureWave(corps, secret, Math.floor(Date.now() / 1000) - 1)]) {
          const reponse = await envoyerNotificationWave(corps, rejouee, notifications);
          expect(reponse.statut, JSON.stringify(reponse.corps)).toBe(200);
          expect([reponse.corps.received, reponse.corps.duplicate]).toEqual([true, true]);
        }
        await pause(PAUSE_ABSENCE_MS);

        expect(trames(), 'aucune trame de plus').toEqual(recues);
        for (const session of [passagerStomp, chauffeurStomp]) {
          expect(session.messages.filter((m) => m.type === 'PAYMENT_RECEIVED')).toHaveLength(1);
        }
        expect((await lireCourse(operateur, rideId)).revision).toBe(course.revision);
        expect(await paiementsDe(passager, rideId)).toEqual(paiements);
        const evenements = await operateur.listerEvenementsCourse(rideId);
        expect(evenements.statut, JSON.stringify(evenements.corps)).toBe(200);
        expect(evenements.corps.items.filter((e) => e.toStatus === 'PAYEE')).toHaveLength(1);
      });

      await test.step('Aucune donnée de compte Wave rendue ; secret et payeur absents des pièces et du journal', async () => {
        const lu = await scene.client('gestionnaire-test').lirePaiement(paiement.id);
        expect(lu.statut, JSON.stringify(lu.corps)).toBe(200);
        const marques = Object.values(payeur);
        exigerRienDeFuite(
          secret,
          marques,
          [
            passager.journal,
            operateur.journal,
            chauffeur.api.journal,
            scene.client('gestionnaire-test').journal,
            passagerStomp.messages,
            chauffeurStomp.messages,
          ],
          notifications,
        );
        if (journal) {
          const lignes = journal();
          expect(lignes.includes(evenement), 'témoin : la notification est au journal lu').toBe(true);
          expect(lignes.includes(secret), 'secret au journal du cœur').toBe(false);
          expect(marques.some((marque) => lignes.includes(marque)), 'donnée du payeur au journal du cœur').toBe(false);
        }
      });
    } finally {
      await testInfo.attach('JRN-WAVE', {
        body: JSON.stringify(notifications, null, 2),
        contentType: 'application/json',
      });
      // Une course restée impayée bloquerait le passager sans limite (ADR 0069) : elle est encaissée ici.
      await libererPassager(scene.client('passager-test'), operateur, (await scene.chauffeur()).api);
    }
  });

  test('G2-2.6 · Wave : notification signée d\'un montant différent (en moins, en plus) : la course ne passe pas à PAYEE [L1-PAY-02, receiveWaveWebhook]', async ({
    scene,
  }, testInfo) => {
    test.setTimeout(90_000);
    const secret = secretDEssai();
    const { operateur } = scene;
    const notifications: EchangeWave[] = [];
    const journal = ouvrirJournalDuCoeur(testInfo);

    try {
      const lance = await commanderTerminerEtInitier(scene);
      const { rideId, du, paiement } = lance;
      const avant = await lireCourse(operateur, rideId);
      const evenements: string[] = [];

      for (const montantXof of [du - 1, du + 1]) {
        const evenement = `evt-e2e-${nouvelleCle()}`;
        evenements.push(evenement);
        const corps = corpsSuccesWave({
          evenement,
          session: paiement.providerReference as string,
          montantXof,
          transaction: `tx-e2e-${nouvelleCle()}`,
        });
        const reponse = await envoyerNotificationWave(corps, signatureWave(corps, secret), notifications);
        expect(reponse.statut, JSON.stringify(reponse.corps)).toBe(200);
        expect([reponse.corps.received, reponse.corps.duplicate ?? false]).toEqual([true, false]);
      }

      await pause(PAUSE_ABSENCE_MS);
      await exigerNonPayee(lance, operateur, avant.revision);
      exigerAucunPaiementRecu(lance);
      exigerRienDeFuite(
        secret,
        [],
        [lance.passager.journal, operateur.journal, lance.passagerStomp.messages, lance.chauffeurStomp.messages],
        notifications,
      );

      if (journal) {
        // L'anomalie est journalisée : une ligne par notification, qui nomme l'événement.
        const lignes = journal().split('\n');
        for (const evenement of evenements) {
          expect(
            lignes.some((l) => l.includes(evenement) && l.includes('montant ou devise différents')),
            'anomalie de montant au journal du cœur',
          ).toBe(true);
        }
        expect(lignes.some((l) => l.includes(secret)), 'secret au journal du cœur').toBe(false);
      }
    } finally {
      await testInfo.attach('JRN-WAVE', {
        body: JSON.stringify(notifications, null, 2),
        contentType: 'application/json',
      });
      // La course reste à payer : encaissée en espèces pour libérer le passager (ADR 0069).
      await libererPassager(scene.client('passager-test'), operateur, (await scene.chauffeur()).api);
    }
  });
});
