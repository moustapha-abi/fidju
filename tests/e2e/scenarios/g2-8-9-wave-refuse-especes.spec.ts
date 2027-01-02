import { nouvelleCle, type ClientApi, type Course, type Paiement } from '../outils/api';
import { pause } from '../outils/attente';
import { attendreStatutCourse, libererPassager } from '../outils/attribution';
import { fermerLeService } from '../outils/caisse';
import { lireConfig } from '../outils/config';
import { attribuerEtTerminer } from '../outils/course-passager';
import { expect, test } from '../outils/fixtures';
import { lireJournalDepuis, tailleJournal } from '../outils/journal-coeur';
import { exigerPileLocale } from '../outils/positions';
import { type MessageTempsReel, type SessionStomp } from '../outils/stomp';
import { corpsEchecWave, envoyerNotificationWave, signatureWave, type EchangeWave } from '../outils/wave-webhook';

/**
 * Critères de sortie G2 n° 2 et n° 7, scénarios G2-2.7 et G2-7.4, partie « Wave refusé, repli en espèces » (catalogue
 * `tests/e2e/README.md`, sections 4 et 6.29 ; L1-PAY-02, ADR 0009, ADR 0061 décision 6 ; `receiveWaveWebhook`,
 * `closeShift`, `recordCashPayment`, `listUnpaidRides`).
 *
 * La session Wave est ouverte chez le **faux fournisseur** et la notification d'échec est jouée par le scénario, signée
 * avec le secret d'essai : rien ne sort vers Wave. Le format de la notification est **celui que le cœur suppose**
 * (`outils/wave-webhook.ts`), non prouvé contre Wave réel (L0-H3, #12).
 *
 * Contrat : un paiement `FAILED` vaut paiement refusé, il n'est plus en attente et la fermeture du service est permise,
 * avant même l'échéance ; la course non réglée reste `TERMINEE`. Les deux ordres sont joués : espèces puis fermeture,
 * et fermeture puis espèces (remise encore à valider).
 *
 * **Non joués** : abandon (aucune notification ne le porte dans le cœur) et expiration de la session (30 minutes).
 *
 * **Délai d'essai, sans règle métier** (la valeur réelle est à saisir par le titulaire, L1-PAY-02) : assez long pour ne
 * pas échoir pendant le test. Le délai d'avant est remis en fin d'essai ; jamais saisi, la valeur d'essai reste en base
 * de développement.
 *
 * Le secret d'essai est cherché dans les pièces et dans la partie du journal du cœur écrite pendant le cas (exigé en CI).
 *
 * Preuves : JRN-API (par compte), JRN-WAVE (notifications, sans signature), TRAMES (`/topic/rides/{rideId}/status`).
 */

const DELAI_D_ESSAI_SECONDES = 600;
const PARAMETRES = '/api/v1/admin/payment/settings';
const PAUSE_ABSENCE_MS = 3_000;
/** Code de la liste connue du cœur (`last_payment_error.code`), envoyé dans la notification. */
const CODE_DE_REFUS = 'insufficient-funds';

interface ParametresPaiement {
  mobilePaymentTimeoutSeconds: number | null;
}
type PaiementEnLigne = Paiement & {
  providerReference?: string | null;
  revision?: number;
  failureReason?: string | null;
};
interface LigneNonPayee {
  ride: Course;
  overdue: boolean;
  lastPayment?: PaiementEnLigne | null;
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

async function saisirDelai(admin: ClientApi, secondes: number): Promise<void> {
  exigerPileLocale(lireConfig());
  const saisie = await admin.put<ParametresPaiement>(PARAMETRES, { mobilePaymentTimeoutSeconds: secondes });
  expect(saisie.statut, `updatePaymentSettings : ${JSON.stringify(saisie.corps)}`).toBe(200);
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

const paiementDe = (message: MessageTempsReel): { id?: string; status?: string; checkoutUrl?: string | null } =>
  (message.data['payment'] ?? {}) as { id?: string; status?: string; checkoutUrl?: string | null };

/** Messages `PAYMENT_STATUS_CHANGED` de ce paiement, au statut donné. */
const changements = (session: SessionStomp, paiementId: string, statut: string): MessageTempsReel[] =>
  session.messages.filter(
    (m) => m.type === 'PAYMENT_STATUS_CHANGED' && paiementDe(m).id === paiementId && paiementDe(m).status === statut,
  );

const CAS = [
  { mode: 'WAVE', fermetureAvant: false, libelle: 'course prévue en Wave, espèces puis fermeture' },
  { mode: 'CASH', fermetureAvant: false, libelle: 'course prévue en espèces payée en ligne, espèces puis fermeture' },
  { mode: 'WAVE', fermetureAvant: true, libelle: 'course prévue en Wave, fermeture dès le refus puis espèces' },
] as const;

test.describe('Critères 2 et 7 — paiement Wave refusé puis espèces', () => {
  for (const { mode, fermetureAvant, libelle } of CAS) {
    test(`G2-2.7 et G2-7.4 · ${libelle} : FAILED une seule fois, « Courses non payées », fermeture permise, PAYEE, remise validée [L1-PAY-02, ADR 0009, ADR 0061 décision 6, receiveWaveWebhook, closeShift, recordCashPayment, listUnpaidRides]`, async ({
      scene,
    }, testInfo) => {
      test.setTimeout(120_000);
      // Avant toute écriture : pile de développement seulement.
      exigerPileLocale(lireConfig());
      const secret = secretDEssai();
      const { operateur, decor } = scene;
      const passager = scene.client('passager-test');
      const admin = scene.client('admin-test');
      const gestionnaire = scene.client('gestionnaire-test');
      const { api, identite, service } = await scene.chauffeur();
      const notifications: EchangeWave[] = [];
      const cheminJournal = lireConfig().journalCoeur;
      if (process.env['CI']) {
        expect(cheminJournal, 'FIDJU_E2E_JOURNAL_COEUR est exigé en CI').toBeTruthy();
      }
      if (!cheminJournal) {
        testInfo.annotations.push({ type: 'non joué', description: 'journal du cœur absent : rien n\'y est vérifié' });
      }
      const debutJournal = cheminJournal ? tailleJournal(cheminJournal) : 0;

      const avant = await admin.get<ParametresPaiement>(PARAMETRES);
      expect(avant.statut, `getPaymentSettings : ${JSON.stringify(avant.corps)}`).toBe(200);
      await libererPassager(passager, operateur, api);

      let rideId = '';
      const nonPayee = async (): Promise<LigneNonPayee | undefined> => {
        const page = await operateur.parcourirPages<LigneNonPayee>('/api/v1/payments/unpaid-rides', {
          shiftId: service.id,
        });
        return page.find((ligne) => ligne.ride.id === rideId);
      };

      try {
        if (mode === 'WAVE') {
          await saisirDelai(admin, DELAI_D_ESSAI_SECONDES);
        }

        const estimation = await passager.creerEstimation({ pickup: decor.depart.point, dropoff: decor.arrivee.point });
        expect(estimation.statut, JSON.stringify(estimation.corps)).toBe(201);
        const commande = await passager.creerCoursePassager(
          { priceEstimateId: estimation.corps.id, pickup: decor.depart, dropoff: decor.arrivee, paymentMethod: mode },
          nouvelleCle(),
        );
        expect(commande.statut, JSON.stringify(commande.corps)).toBe(201);
        rideId = commande.corps.id;
        scene.suivre(rideId);
        await attendreStatutCourse(operateur, rideId, 'DISPATCH_OPERATEUR');

        const passagerStomp = await scene.ouvrirStomp('passager-test');
        await passagerStomp.abonner(`/topic/rides/${rideId}/status`);
        const terminee = await attribuerEtTerminer({
          operateur,
          chauffeur: api,
          driverId: identite.driverId,
          rideId,
        });
        const du = terminee.amountDueXof;
        const chauffeurStomp = await scene.ouvrirStompChauffeur();
        await chauffeurStomp.abonner(`/topic/rides/${rideId}/status`);
        const sessions = [passagerStomp, chauffeurStomp];

        const initie = await passager.initierPaiementWave(rideId);
        expect(initie.statut, `initiateMobileMoneyPayment : ${JSON.stringify(initie.corps)}`).toBe(201);
        const wave = initie.corps as PaiementEnLigne;
        expect([wave.method, wave.status, wave.amountXof]).toEqual(['WAVE', 'PENDING', du]);
        expect(wave.providerReference, 'référence de la session Wave').toBeTruthy();
        const enAttente = await lireCourse(operateur, rideId);

        const cleRefus = nouvelleCle();
        await test.step('Paiement en attente : fermeture refusée, 409 WAVE_PAYMENT_PENDING', async () => {
          const refus = await api.fermerService(service.id, service.startOdometerKm, cleRefus);
          expect(refus.statut, JSON.stringify(refus.corps)).toBe(409);
          expect(refus.code).toBe('WAVE_PAYMENT_PENDING');
          const courses = (refus.corps as unknown as { pendingWaveRides?: Array<{ rideId: string }> }).pendingWaveRides;
          expect(courses?.map((c) => c.rideId)).toEqual([rideId]);
        });

        const evenement = `evt-e2e-${nouvelleCle()}`;
        const session = wave.providerReference as string;
        const corps = corpsEchecWave({ evenement, session, code: CODE_DE_REFUS });
        let refusee: Course | undefined;

        await test.step('Notification d\'échec signée : FAILED (REST et STOMP), course TERMINEE et non payée', async () => {
          const reponse = await envoyerNotificationWave(corps, signatureWave(corps, secret), notifications);
          expect(reponse.statut, JSON.stringify(reponse.corps)).toBe(200);
          expect([reponse.corps.received, reponse.corps.duplicate ?? false]).toEqual([true, false]);

          for (const stomp of sessions) {
            await stomp.attendreMessage(
              'PAYMENT_STATUS_CHANGED (FAILED)',
              (m) => m.type === 'PAYMENT_STATUS_CHANGED' && paiementDe(m).id === wave.id && paiementDe(m).status === 'FAILED',
            );
          }
          refusee = await lireCourse(operateur, rideId);
          expect([refusee.status, refusee.paymentStatus, refusee.paymentMethod]).toEqual(['TERMINEE', 'FAILED', mode]);
          expect(refusee.paidAt ?? null).toBeNull();
          expect(refusee.revision).toBeGreaterThan(enAttente.revision);

          const lu = await passager.lirePaiement(wave.id);
          expect(lu.statut, JSON.stringify(lu.corps)).toBe(200);
          const echoue = lu.corps as PaiementEnLigne;
          expect([echoue.status, echoue.checkoutUrl ?? null]).toEqual(['FAILED', null]);
          // Valeur non figée : le contrat demande un « motif lisible » (écart noté au README, section 6.29).
          expect(echoue.failureReason, 'motif d\'échec renseigné').toBeTruthy();
          expect(echoue.revision).toBe((wave.revision ?? 0) + 1);
          expect((await paiementsDe(passager, rideId)).map((p) => [p.id, p.status])).toEqual([[wave.id, 'FAILED']]);

          for (const stomp of sessions) {
            const [message] = changements(stomp, wave.id, 'FAILED');
            expect(message?.data['revision']).toBe(refusee.revision);
            expect(paiementDe(message as MessageTempsReel).checkoutUrl ?? null).toBeNull();
          }
          const ligne = await nonPayee();
          expect([ligne?.ride.status, ligne?.lastPayment?.status, ligne?.overdue]).toEqual(['TERMINEE', 'FAILED', false]);
        });

        await test.step('Même échec rejoué, puis autre événement de la même session : aucun doublon', async () => {
          const paiements = await paiementsDe(passager, rideId);
          // PAYMENT_TIMEOUT écarté : il ne dirait rien du rejeu.
          const trames = () =>
            sessions.map((s) => s.messages.filter((m) => m.type !== 'PAYMENT_TIMEOUT').map((m) => m.messageId));
          const recues = trames();

          // Même requête, puis même corps signé de nouveau : doublons par l'identifiant d'événement.
          for (const horodatage of [undefined, Math.floor(Date.now() / 1000) - 1]) {
            const rejeu = await envoyerNotificationWave(corps, signatureWave(corps, secret, horodatage), notifications);
            expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(200);
            expect([rejeu.corps.received, rejeu.corps.duplicate]).toEqual([true, true]);
          }
          // Autre identifiant d'événement : accusé, sans effet sur un paiement déjà sorti de PENDING.
          const autre = corpsEchecWave({ evenement: `evt-e2e-${nouvelleCle()}`, session, code: CODE_DE_REFUS });
          const second = await envoyerNotificationWave(autre, signatureWave(autre, secret), notifications);
          expect(second.statut, JSON.stringify(second.corps)).toBe(200);
          await pause(PAUSE_ABSENCE_MS);

          expect(trames(), 'aucune trame de plus').toEqual(recues);
          for (const stomp of sessions) {
            expect(changements(stomp, wave.id, 'FAILED')).toHaveLength(1);
            expect(stomp.messages.filter((m) => m.type === 'PAYMENT_RECEIVED')).toEqual([]);
          }
          expect((await lireCourse(operateur, rideId)).revision).toBe(refusee?.revision);
          expect(await paiementsDe(passager, rideId)).toEqual(paiements);
        });

        const encaisser = async (): Promise<void> => {
          const especes = await api.encaisserEspeces(rideId, du);
          expect(especes.statut, JSON.stringify(especes.corps)).toBe(201);
          expect([especes.corps.method, especes.corps.status]).toEqual(['CASH', 'SUCCEEDED']);
          const lue = await lireCourse(operateur, rideId);
          expect([lue.status, lue.paymentStatus, lue.finalPriceXof]).toEqual(['PAYEE', 'SUCCEEDED', du]);
          // Le paiement refusé reste FAILED : rien à annuler.
          expect((await paiementsDe(passager, rideId)).map((p) => [p.method, p.status])).toEqual([
            ['WAVE', 'FAILED'],
            ['CASH', 'SUCCEEDED'],
          ]);
          for (const stomp of sessions) {
            await stomp.attendreMessage('PAYMENT_RECEIVED', (m) => m.type === 'PAYMENT_RECEIVED');
            expect(changements(stomp, wave.id, 'CANCELLED')).toEqual([]);
          }
          expect(await nonPayee(), 'course sortie de « Courses non payées »').toBeUndefined();
        };

        const fermer = async () => {
          // Le refus mémorisé reste celui de sa clé ; une nouvelle demande porte une nouvelle clé.
          const ancien = await api.fermerService(service.id, service.startOdometerKm, cleRefus);
          expect([ancien.statut, ancien.rejouee, ancien.code]).toEqual([409, true, 'WAVE_PAYMENT_PENDING']);
          return fermerLeService(api, service);
        };

        let remiseId = '';
        if (fermetureAvant) {
          await test.step('Paiement refusé : fermeture acceptée avant l\'échéance, course non payée', async () => {
            const recap = await fermer();
            expect([recap.cashCollectedXof, recap.mobileMoneyCollectedXof, recap.unpaidRideCount]).toEqual([0, 0, 1]);
            remiseId = recap.cashHandoverId as string;
            expect((await nonPayee())?.ride.status).toBe('TERMINEE');
          });
          await test.step('Espèces après la fermeture : PAYEE, remise recalculée', async () => {
            await encaisser();
            const remise = await gestionnaire.lireRemise(remiseId);
            expect(remise.statut, JSON.stringify(remise.corps)).toBe(200);
            expect([remise.corps.expectedAmountXof, remise.corps.cashRideCount]).toEqual([du, 1]);
          });
        } else {
          await test.step('Espèces, service ouvert : PAYEE', encaisser);
          await test.step('Fermeture acceptée : espèces seules dans la remise', async () => {
            const recap = await fermer();
            expect([recap.cashCollectedXof, recap.mobileMoneyCollectedXof, recap.unpaidRideCount]).toEqual([du, 0, 0]);
            remiseId = recap.cashHandoverId as string;
          });
        }

        await test.step('Remise validée par le gestionnaire', async () => {
          const validation = await gestionnaire.validerRemise(remiseId, du);
          expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
        });

        const rendu = JSON.stringify([
          passager.journal,
          operateur.journal,
          api.journal,
          gestionnaire.journal,
          passagerStomp.messages,
          chauffeurStomp.messages,
          notifications,
        ]);
        expect(rendu.includes(secret), 'secret dans les pièces').toBe(false);
        if (cheminJournal) {
          const lignes = lireJournalDepuis(cheminJournal, debutJournal);
          expect(lignes.includes(evenement), 'témoin : la notification est au journal lu').toBe(true);
          expect(lignes.includes(secret), 'secret au journal du cœur').toBe(false);
        }
      } finally {
        await testInfo.attach('JRN-WAVE', {
          body: JSON.stringify(notifications, null, 2),
          contentType: 'application/json',
        });
        // Une course restée impayée bloquerait le passager sans limite (ADR 0069) : elle est encaissée ici.
        await libererPassager(passager, operateur, api);
        const ancien = avant.corps.mobilePaymentTimeoutSeconds;
        if (mode === 'WAVE' && ancien !== null) {
          await saisirDelai(admin, ancien);
        }
      }
    });
  }
});
