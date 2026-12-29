import { nouvelleCle, type ClientApi, type Course } from '../outils/api';
import { attendreStatutCourse, libererPassager } from '../outils/attribution';
import { fermerLeService } from '../outils/caisse';
import { lireConfig } from '../outils/config';
import { attribuerEtTerminer } from '../outils/course-passager';
import { expect, test } from '../outils/fixtures';
import { exigerPileLocale, memeInstant } from '../outils/positions';

/**
 * Critère de sortie G2 n° 7, scénario G2-7.4, partie « paiement Wave en ligne en attente puis espèces » (catalogue
 * `tests/e2e/README.md`, section 4 ; L1-PAY-02, ADR 0009, ADR 0061 décision 6, ADR 0096 ; contrat 3.34.0,
 * `initiateMobileMoneyPayment`, `closeShift`, `recordCashPayment`).
 *
 * La session Wave est ouverte chez le **faux fournisseur** de la pile de développement : aucune requête ne sort, rien
 * n'est débité, et le lien rendu est sous le domaine réservé `.invalid`. Aucune notification de Wave n'est jouée : sans
 * secret de webhook dans la pile, « paiement refusé ou abandonné » (et la confirmation) restent hors de ce scénario.
 *
 * Deux cas du contrat : course prévue `WAVE` (attente bornée par le délai saisi) et course prévue en espèces payée en
 * ligne (question 123 du contrat, option C : aucune échéance, attente bornée par la session).
 *
 * **Délai d'essai, sans règle métier** (la valeur réelle est à saisir par le titulaire, L1-PAY-02) : assez long pour
 * ne pas échoir pendant le test. Le délai d'avant est remis en fin d'essai ; jamais saisi, la valeur d'essai reste en
 * base de développement (un délai ne s'efface pas).
 *
 * Preuves : JRN-API (passager, chauffeur, opérateur, gestionnaire, administrateur), TRAMES
 * (`/topic/rides/{rideId}/status`).
 */

const DELAI_D_ESSAI_SECONDES = 600;
const PARAMETRES = '/api/v1/admin/payment/settings';

interface ParametresPaiement {
  mobilePaymentTimeoutSeconds: number | null;
}
type CourseWave = Course & { mobilePaymentDeadlineAt?: string | null };
interface RefusDeFermeture {
  pendingWaveRides?: Array<{ rideId: string; amountDueXof: number; mobilePaymentDeadlineAt: string | null }>;
}

async function saisirDelai(admin: ClientApi, secondes: number): Promise<void> {
  exigerPileLocale(lireConfig());
  const saisie = await admin.put<ParametresPaiement>(PARAMETRES, { mobilePaymentTimeoutSeconds: secondes });
  expect(saisie.statut, `updatePaymentSettings : ${JSON.stringify(saisie.corps)}`).toBe(200);
}

const CAS = [
  { mode: 'WAVE', libelle: 'course prévue en Wave' },
  { mode: 'CASH', libelle: 'course prévue en espèces, payée en ligne' },
] as const;

test.describe('Critère 7 — fermeture du service pendant un paiement Wave en attente', () => {
  for (const { mode, libelle } of CAS) {
    test(`G2-7.4 · ${libelle} : fermeture refusée (409 WAVE_PAYMENT_PENDING), encaissement en espèces, paiement Wave annulé, fermeture acceptée [L1-PAY-02, ADR 0009, ADR 0061 décision 6, initiateMobileMoneyPayment, closeShift, recordCashPayment]`, async ({
      scene,
    }) => {
      const { operateur, decor } = scene;
      const passager = scene.client('passager-test');
      const admin = scene.client('admin-test');
      const { api, identite, service } = await scene.chauffeur();

      const avant = await admin.get<ParametresPaiement>(PARAMETRES);
      expect(avant.statut, `getPaymentSettings : ${JSON.stringify(avant.corps)}`).toBe(200);
      await libererPassager(passager, operateur, api);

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
        const rideId = commande.corps.id;
        scene.suivre(rideId);
        await attendreStatutCourse(operateur, rideId, 'DISPATCH_OPERATEUR');

        const passagerStomp = await scene.ouvrirStomp('passager-test');
        await passagerStomp.abonner(`/topic/rides/${rideId}/status`);

        const terminee = (await attribuerEtTerminer({
          operateur,
          chauffeur: api,
          driverId: identite.driverId,
          rideId,
        })) as CourseWave;
        const du = terminee.amountDueXof;
        const echeance = terminee.mobilePaymentDeadlineAt ?? null;
        if (mode === 'WAVE') {
          expect(echeance, 'échéance posée à la fin de course').not.toBeNull();
          expect(Date.parse(echeance as string)).toBeGreaterThan(Date.now());
        } else {
          expect(echeance, 'aucune échéance pour une course prévue en espèces').toBeNull();
        }

        const cleInitiation = nouvelleCle();
        let paiementWaveId = '';

        await test.step('Le passager lance le paiement Wave : PENDING, montant dû, session bornée', async () => {
          const initie = await passager.initierPaiementWave(rideId, cleInitiation);
          expect(initie.statut, JSON.stringify(initie.corps)).toBe(201);
          paiementWaveId = initie.corps.id;
          expect(initie.corps.method).toBe('WAVE');
          expect(initie.corps.channel).toBe('ONLINE_CHECKOUT');
          expect(initie.corps.status).toBe('PENDING');
          expect(initie.corps.amountXof, 'montant fixé par le serveur').toBe(du);
          expect(Date.parse(initie.corps.expiresAt as string)).toBeGreaterThan(Date.now());
          // Faux fournisseur : un domaine réservé, qui ne mène nulle part.
          expect(new URL(initie.corps.checkoutUrl as string).hostname.endsWith('.invalid')).toBe(true);

          const rejeu = await passager.initierPaiementWave(rideId, cleInitiation);
          expect(rejeu.rejouee, 'rejeu à clé identique').toBe(true);
          expect(rejeu.corps.id).toBe(paiementWaveId);
          const seconde = await passager.initierPaiementWave(rideId);
          expect(seconde.statut, JSON.stringify(seconde.corps)).toBe(409);
          expect(seconde.code).toBe('PAYMENT_IN_PROGRESS');

          await passagerStomp.attendreMessage('PAYMENT_STATUS_CHANGED (PENDING)', (m) => {
            const paiement = m.data['payment'] as { id?: string; status?: string } | undefined;
            return m.type === 'PAYMENT_STATUS_CHANGED' && paiement?.id === paiementWaveId && paiement.status === 'PENDING';
          });
          const lue = await operateur.lireCourse(rideId);
          expect(lue.corps.status, 'la course reste à payer').toBe('TERMINEE');
          expect(lue.corps.paymentMethod, 'mode prévu inchangé').toBe(mode);
        });

        const cleRefus = nouvelleCle();
        const attendues = [[rideId, du]];

        await test.step('Fermeture du service refusée : 409 WAVE_PAYMENT_PENDING, course désignée', async () => {
          const refus = await api.fermerService(service.id, service.startOdometerKm, cleRefus);
          expect(refus.statut, JSON.stringify(refus.corps)).toBe(409);
          expect(refus.code).toBe('WAVE_PAYMENT_PENDING');
          const courses = (refus.corps as unknown as RefusDeFermeture).pendingWaveRides ?? [];
          expect(courses.map((c) => [c.rideId, c.amountDueXof])).toEqual(attendues);
          const rendue = courses[0]?.mobilePaymentDeadlineAt ?? null;
          if (echeance === null) {
            expect(rendue).toBeNull();
          } else {
            expect(memeInstant(rendue as string, echeance)).toBe(true);
          }
          const courant = await api.lireServiceCourant();
          expect(courant.corps?.id, 'le service reste ouvert').toBe(service.id);
        });

        await test.step('Encaissement en espèces : PAYEE, paiement Wave annulé, un seul paiement réussi', async () => {
          const especes = await api.encaisserEspeces(rideId, du);
          expect(especes.statut, JSON.stringify(especes.corps)).toBe(201);
          expect(especes.corps.method).toBe('CASH');
          expect(especes.corps.status).toBe('SUCCEEDED');
          const lue = await operateur.lireCourse(rideId);
          expect(lue.corps.status).toBe('PAYEE');
          expect(lue.corps.finalPriceXof).toBe(du);

          const paiements = await passager.listerPaiementsCourse(rideId);
          expect(paiements.statut, JSON.stringify(paiements.corps)).toBe(200);
          expect(paiements.corps.items.map((p) => [p.method, p.status])).toEqual([
            ['WAVE', 'CANCELLED'],
            ['CASH', 'SUCCEEDED'],
          ]);
          expect(paiements.corps.items[0]?.checkoutUrl ?? null, 'plus de lien de paiement').toBeNull();
          await passagerStomp.attendreMessage('PAYMENT_STATUS_CHANGED (CANCELLED)', (m) => {
            const paiement = m.data['payment'] as { id?: string; status?: string } | undefined;
            return m.type === 'PAYMENT_STATUS_CHANGED' && paiement?.id === paiementWaveId && paiement.status === 'CANCELLED';
          });
        });

        await test.step('Fermeture acceptée ; le refus mémorisé reste celui de sa clé ; remise en espèces seules', async () => {
          const ancien = await api.fermerService(service.id, service.startOdometerKm, cleRefus);
          expect(ancien.statut, 'même clé : même refus').toBe(409);
          expect(ancien.rejouee).toBe(true);
          expect(ancien.code).toBe('WAVE_PAYMENT_PENDING');

          const recap = await fermerLeService(api, service);
          expect(recap.cashCollectedXof).toBe(du);
          expect(recap.mobileMoneyCollectedXof, 'le paiement Wave annulé ne compte pas').toBe(0);
          const validation = await scene.client('gestionnaire-test').validerRemise(recap.cashHandoverId as string, du);
          expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
        });
      } finally {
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
