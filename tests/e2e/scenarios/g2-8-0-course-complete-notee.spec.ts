import { nouvelleCle, type Course, type Note } from '../outils/api';
import { pause } from '../outils/attente';
import { attendreStatutCourse, libererPassager } from '../outils/attribution';
import { commanderEtAttendreOperateur } from '../outils/course-passager';
import { expect, test } from '../outils/fixtures';
import { construirePoints, garantirParametresDeSuivi, memeInstant } from '../outils/positions';
import { type MessageTempsReel } from '../outils/stomp';

/**
 * Critère de sortie G2 n° 2 : une course commandée depuis l'app passager est attribuée, suivie, encaissée et notée de
 * bout en bout (catalogue `tests/e2e/README.md`, section 4 ; scénarios G2-2.1 et G2-2.12 ; G2-2.9 et G2-2.11 sont dans
 * `g2-8-1-commande-et-refus.spec.ts`).
 *
 * Partie API et STOMP, avec un passager de test (`passager-test`, jeton par `fidju-dev-cli`, sans contournement) et un
 * seul tricycle (le chauffeur de test du préalable P2). Le passager commande par `createPassengerRide` ; l'opérateur
 * attribue à la main ; le chauffeur mène la course et encaisse les espèces ; le passager note.
 *
 * **Ordre.** Ce fichier s'appelle `g2-8-0-…` : Playwright joue les fichiers dans l'ordre alphabétique, un seul processus.
 * Il passe donc après tous les fichiers qui exigent des paramètres d'attribution ou de suivi « jamais saisis »
 * (`g2-2-5-…`, `g2-3-…`, `g2-5-…`, `g2-6-…`) et avant `g2-8-attribution-parametres-saisis.spec.ts`, qui saisit les
 * paramètres d'attribution. Il ne saisit lui-même aucun paramètre d'attribution. Aucun scénario de ce fichier n'envoie de
 * position avant la commande : un tricycle sans position du service en cours n'est jamais candidat, la course passe
 * donc chez l'opérateur, que les paramètres d'attribution soient saisis ou non (relance sur la même base comprise).
 * Les paramètres de suivi, utiles à la seule position envoyée en cours de course, sont saisis (valeurs d'essai,
 * `outils/positions.ts`) s'ils manquent.
 *
 * **Passager libéré.** Chaque scénario libère d'abord le passager d'une course restée ouverte par un essai
 * interrompu (`libererPassager`), et se termine sans course ouverte : les courses non payées sont encaissées par le
 * nettoyage de `fixtures.ts`, les autres annulées.
 *
 * Données : un passager de développement, des lieux de la zone de service, un montant lu à `getCurrentFare`. Aucun
 * numéro de téléphone, aucune valeur de tarif écrite en dur.
 *
 * Preuves : JRN-API (opérateur, passager, chauffeur, gestionnaire, administrateur, support), TRAMES
 * (`/topic/fleet/rides`, `/topic/rides/{rideId}/status` du passager et du chauffeur, `/topic/rides/{rideId}/driver-position`).
 */

const FLEET_RIDES = '/topic/fleet/rides';
const statut = (rideId: string): string => `/topic/rides/${rideId}/status`;
const positionDuChauffeur = (rideId: string): string => `/topic/rides/${rideId}/driver-position`;

/** Course menée à `PAYEE` par G2-2.1, reprise par G2-2.12 (le fichier se joue en série). */
interface CoursePayee {
  rideId: string;
  driverId: string;
  passengerId: string;
  montant: number;
}
let coursePayee: CoursePayee | undefined;

function acteur(message: MessageTempsReel): { role?: string; userId?: string | null } | undefined {
  return message.data['actor'] as { role?: string; userId?: string | null } | undefined;
}

function aUneRevisionCroissante(revisions: number[]): void {
  for (let i = 1; i < revisions.length; i += 1) {
    expect(revisions[i] as number, `révision n° ${i} : ${JSON.stringify(revisions)}`).toBeGreaterThan(
      revisions[i - 1] as number,
    );
  }
}

test.describe.serial('Critère 2 — course du passager, de la commande à la note', () => {
  test('G2-2.1 · course en espèces de bout en bout : prix, commande, attribution à la main, suivi, fin, encaissement, PAYEE [L1-RID-01, L1-RID-04, L1-PAY-01, ADR 0007, ADR 0009, ADR 0069 décision 3, websocket.md 3.2 à 3.5]', async ({
    scene,
  }, testInfo) => {
    test.setTimeout(150_000);
    const { operateur, decor } = scene;
    const passager = scene.client('passager-test');
    await garantirParametresDeSuivi(scene.client('admin-test'));
    const chauffeur = await scene.chauffeur();
    const { api, identite, service } = chauffeur;

    const flotte = await scene.ouvrirStomp('operateur-test');
    await flotte.abonner(FLEET_RIDES);
    await libererPassager(passager, operateur, api);

    // Les révisions de la course, relevées à chaque réponse : elles doivent croître strictement (contrat, `Ride.revision`).
    const revisions: number[] = [];

    const tarif = await passager.lireTarif();
    let estimationId = '';
    await test.step('Étape 2 : le prix affiché est le tarif unique lu (getCurrentFare, createPriceEstimate)', async () => {
      expect(tarif.statut, JSON.stringify(tarif.corps)).toBe(200);
      expect(tarif.corps.currency).toBe('XOF');
      expect(Number.isInteger(tarif.corps.priceXof) && tarif.corps.priceXof > 0).toBe(true);

      const estimation = await passager.creerEstimation({
        pickup: decor.depart.point,
        dropoff: decor.arrivee.point,
      });
      expect(estimation.statut, JSON.stringify(estimation.corps)).toBe(201);
      expect(estimation.corps.priceXof).toBe(tarif.corps.priceXof);
      expect(estimation.corps.fareId).toBe(tarif.corps.id);
      expect(estimation.corps.discountXof).toBe(0);
      expect(estimation.corps.amountDueXof).toBe(tarif.corps.priceXof);
      expect(Date.parse(estimation.corps.expiresAt)).toBeGreaterThan(Date.now());
      estimationId = estimation.corps.id;
    });

    let course!: Course;
    let passengerId = '';
    await test.step('Étape 3 : « Commander » en espèces, au prix du tarif lu, rien débité (createPassengerRide, ADR 0009)', async () => {
      const commande = await passager.creerCoursePassager(
        { priceEstimateId: estimationId, pickup: decor.depart, dropoff: decor.arrivee, paymentMethod: 'CASH' },
        nouvelleCle(),
      );
      expect(commande.statut, JSON.stringify(commande.corps)).toBe(201);
      course = commande.corps;
      scene.suivre(course.id);
      expect(course.status).toBe('RECHERCHE');
      expect(course.origin).toBe('APP');
      expect(course.paymentMethod).toBe('CASH');
      expect(course.announcedPriceXof).toBe(tarif.corps.priceXof);
      expect(course.discountXof).toBe(0);
      expect(course.amountDueXof).toBe(tarif.corps.priceXof);
      expect(course.paymentStatus ?? null, 'aucun paiement avant la fin de course').toBeNull();
      expect(course.finalPriceXof ?? null).toBeNull();
      // Vue du passager : son propre compte (la règle de masquage ne vaut que pour le chauffeur).
      expect(course.passenger?.id, 'le passager voit son propre compte').toBeTruthy();
      passengerId = course.passenger?.id as string;
      revisions.push(course.revision);

      const paiements = await operateur.listerPaiementsCourse(course.id);
      expect(paiements.statut, JSON.stringify(paiements.corps)).toBe(200);
      expect(paiements.corps.items, 'rien n\'est débité à la commande').toHaveLength(0);
    });

    await test.step('Étape 4 : la course attend chez l\'opérateur (DISPATCH_OPERATEUR), dans « Demandes sans chauffeur »', async () => {
      const enAttente = await attendreStatutCourse(operateur, course.id, 'DISPATCH_OPERATEUR');
      revisions.push(enAttente.revision);
      expect(enAttente.driver ?? null).toBeNull();
      const file = await operateur.listerDemandesSansChauffeur();
      expect(file.some((c) => c.id === course.id && c.status === 'DISPATCH_OPERATEUR')).toBe(true);
    });

    // Le passager suit sa course : abonné au statut avant l'attribution ; la position du chauffeur n'est admise
    // qu'après l'acceptation (websocket.md 3.5) et un abonnement refusé fermerait la session.
    const passagerStomp = await scene.ouvrirStomp('passager-test');
    await passagerStomp.abonner(statut(course.id));

    await test.step('Étape 5 : l\'opérateur attribue la course à la main au chauffeur en service (assignRideManually)', async () => {
      const cle = nouvelleCle();
      const attribution = await operateur.attribuerCourse(course.id, identite.driverId, cle);
      expect(attribution.statut, JSON.stringify(attribution.corps)).toBe(200);
      expect(attribution.corps.status).toBe('ACCEPTEE');
      expect(attribution.corps.driver?.id).toBe(identite.driverId);
      expect(attribution.corps.vehicle?.id).toBe(identite.vehicleId);
      expect(attribution.corps.shiftId).toBe(service.id);
      revisions.push(attribution.corps.revision);

      const rejeu = await operateur.attribuerCourse(course.id, identite.driverId, cle);
      expect(rejeu.statut).toBe(200);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.revision).toBe(attribution.corps.revision);

      const file = await operateur.listerDemandesSansChauffeur();
      expect(file.some((c) => c.id === course.id)).toBe(false);
      const vue = await passager.lireCourse(course.id);
      expect(vue.statut, JSON.stringify(vue.corps)).toBe(200);
      expect(vue.corps.status).toBe('ACCEPTEE');
    });

    const chauffeurStomp = await scene.ouvrirStompChauffeur();
    await chauffeurStomp.abonner(statut(course.id));
    await passagerStomp.abonner(positionDuChauffeur(course.id));
    expect(passagerStomp.erreurs, 'abonnements du passager acceptés').toEqual([]);
    expect(chauffeurStomp.erreurs, 'abonnement du chauffeur à sa course accepté').toEqual([]);

    await test.step('Suivi : la position du chauffeur arrive au passager (DRIVER_POSITION), sans vitesse, précision ni service', async () => {
      // Le point doit être mesuré à partir de l'acceptation (websocket.md 3.5) : on laisse passer l'instant.
      await pause(300);
      const [point] = construirePoints(decor.depart.point, [Date.now() - 50]);
      const envoi = await api.envoyerPositions(service.id, [point as NonNullable<typeof point>]);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.corps.acceptedCount).toBe(1);

      const trame = await passagerStomp.attendreMessage(
        'DRIVER_POSITION de la course',
        (m) => m.type === 'DRIVER_POSITION' && m.data['rideId'] === course.id,
      );
      expect(trame.destination).toBe(positionDuChauffeur(course.id));
      expect(trame.data['point']).toEqual(point?.point);
      expect(memeInstant(trame.data['recordedAt'] as string, point?.recordedAt as string)).toBe(true);
      for (const interdite of ['speedMetersPerSecond', 'accuracyMeters', 'shiftId', 'vehicleId']) {
        expect(Object.keys(trame.data), `DRIVER_POSITION ne porte pas « ${interdite} »`).not.toContain(interdite);
      }
      const eta = trame.data['pickupEtaSeconds'] ?? null;
      expect(eta === null || (typeof eta === 'number' && eta >= 0), `pickupEtaSeconds : ${String(eta)}`).toBe(true);
    });

    await test.step('Refus de la note avant la fin (G2-2.12) : ACCEPTEE, 409 RIDE_NOT_FINISHED', async () => {
      const refus = await passager.noterCourse(course.id, 5, undefined, nouvelleCle());
      expect(refus.statut, JSON.stringify(refus.corps)).toBe(409);
      expect(refus.code).toBe('RIDE_NOT_FINISHED');
    });

    await test.step('Étape 6 : le chauffeur arrive, démarre, la position suit, puis il termine la course', async () => {
      const arrivee = await api.signalerArrivee(course.id);
      expect(arrivee.statut, JSON.stringify(arrivee.corps)).toBe(200);
      expect(arrivee.corps.status).toBe('SUR_PLACE');
      expect(arrivee.corps.passenger?.id ?? null, 'markRideArrived : passenger.id absent pour le chauffeur').toBeNull();
      revisions.push(arrivee.corps.revision);

      const depart = await api.demarrerCourse(course.id);
      expect(depart.statut, JSON.stringify(depart.corps)).toBe(200);
      expect(depart.corps.status).toBe('EN_COURSE');
      expect(depart.corps.passenger?.id ?? null, 'startRide : passenger.id absent pour le chauffeur').toBeNull();
      revisions.push(depart.corps.revision);

      // En course, la position continue d'arriver au passager, sans temps d'arrivée au départ.
      await pause(300);
      const [enCourse] = construirePoints(decor.arrivee.point, [Date.now() - 50]);
      const envoi = await api.envoyerPositions(service.id, [enCourse as NonNullable<typeof enCourse>]);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      const trame = await passagerStomp.attendreMessage(
        'DRIVER_POSITION en course',
        (m) =>
          m.type === 'DRIVER_POSITION' &&
          m.data['rideId'] === course.id &&
          memeInstant(m.data['recordedAt'] as string, enCourse?.recordedAt as string),
      );
      expect(trame.data['pickupEtaSeconds'] ?? null, 'pas de temps d\'arrivée au départ en cours de course').toBeNull();

      const refus = await api.noterCourse(course.id, 5, undefined, nouvelleCle());
      expect(refus.statut, JSON.stringify(refus.corps)).toBe(409);
      expect(refus.code, 'le chauffeur ne note pas non plus une course non terminée').toBe('RIDE_NOT_FINISHED');
      const refusPassager = await passager.noterCourse(course.id, 5, undefined, nouvelleCle());
      expect(refusPassager.statut, JSON.stringify(refusPassager.corps)).toBe(409);
      expect(refusPassager.code).toBe('RIDE_NOT_FINISHED');

      const fin = await api.terminerCourse(course.id);
      expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
      expect(fin.corps.status).toBe('TERMINEE');
      expect(fin.corps.passenger?.id ?? null, 'completeRide : passenger.id absent pour le chauffeur').toBeNull();
      revisions.push(fin.corps.revision);
    });

    await test.step('Étape 7 : le montant dû est celui du tarif, affiché aux deux ; plus aucune position publiée au passager', async () => {
      const duPourLePassager = await passager.lireCourse(course.id);
      const duPourLeChauffeur = await api.lireCourse(course.id);
      for (const vue of [duPourLePassager, duPourLeChauffeur]) {
        expect(vue.statut, JSON.stringify(vue.corps)).toBe(200);
        expect(vue.corps.status).toBe('TERMINEE');
        expect(vue.corps.amountDueXof).toBe(tarif.corps.priceXof);
      }

      const [apres] = construirePoints(decor.arrivee.point, [Date.now() - 50]);
      const envoi = await api.envoyerPositions(service.id, [apres as NonNullable<typeof apres>]);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      await pause(1_500);
      expect(
        passagerStomp.messages.some(
          (m) =>
            m.type === 'DRIVER_POSITION' && memeInstant(m.data['recordedAt'] as string, apres?.recordedAt as string),
        ),
        'aucune position publiée après la fin de la course',
      ).toBe(false);

      // Un nouvel abonnement du passager à la position est refusé une fois la course terminée.
      const tardif = await scene.ouvrirStomp('passager-test');
      await tardif.abonner(positionDuChauffeur(course.id), 250);
      const erreur = await tardif.attendreErreur();
      expect(erreur.message).toBe('FORBIDDEN');
    });

    let montant = 0;
    await test.step('Étape 8 : le chauffeur encaisse en espèces, la course passe PAYEE (recordCashPayment)', async () => {
      montant = tarif.corps.priceXof;
      const cle = nouvelleCle();
      const encaissement = await api.encaisserEspeces(course.id, montant, cle);
      expect(encaissement.statut, JSON.stringify(encaissement.corps)).toBe(201);
      expect(encaissement.corps.rideId).toBe(course.id);
      expect(encaissement.corps.status).toBe('SUCCEEDED');
      expect(encaissement.corps.amountXof).toBe(montant);

      const rejeu = await api.encaisserEspeces(course.id, montant, cle);
      expect(rejeu.statut).toBe(201);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.id).toBe(encaissement.corps.id);

      const lue = await operateur.lireCourse(course.id);
      expect(lue.corps.status).toBe('PAYEE');
      expect(lue.corps.finalPriceXof).toBe(montant);
      expect(lue.corps.paymentStatus).toBe('SUCCEEDED');
      expect(lue.corps.paidAt).toBeTruthy();
      revisions.push(lue.corps.revision);

      const paiements = await operateur.listerPaiementsCourse(course.id);
      expect(paiements.corps.items).toHaveLength(1);
      expect(paiements.corps.items[0]?.id).toBe(encaissement.corps.id);

      const vuePassager = await passager.lireCourse(course.id);
      expect(vuePassager.corps.status).toBe('PAYEE');
      expect(vuePassager.corps.finalPriceXof).toBe(montant);
    });

    await test.step('Révisions croissantes à chaque réponse de la course', async () => {
      // commande, attente chez l'opérateur, attribution, arrivée, démarrage, fin, paiement.
      expect(revisions).toHaveLength(7);
      aUneRevisionCroissante(revisions);
    });

    await test.step('Journal des transitions : chaque étape, son auteur, une séquence continue (listRideEvents)', async () => {
      const journal = await operateur.listerEvenementsCourse(course.id);
      expect(journal.statut, JSON.stringify(journal.corps)).toBe(200);
      const evenements = journal.corps.items;
      expect(evenements.map((e) => e.toStatus)).toEqual([
        'DEMANDEE',
        'RECHERCHE',
        'DISPATCH_OPERATEUR',
        'ACCEPTEE',
        'SUR_PLACE',
        'EN_COURSE',
        'TERMINEE',
        'PAYEE',
      ]);
      expect(evenements.map((e) => e.actor.role)).toEqual([
        'PASSENGER',
        'SYSTEM',
        'SYSTEM',
        'OPERATOR',
        'DRIVER',
        'DRIVER',
        'DRIVER',
        'DRIVER',
      ]);
      const sequences = evenements.map((e) => e.sequence);
      aUneRevisionCroissante(sequences);
      expect(sequences[sequences.length - 1]).toBeGreaterThanOrEqual(evenements.length);
    });

    await test.step('Trames de /topic/fleet/rides : une par transition, statut d\'origine, révisions croissantes', async () => {
      const cycle = ['RECHERCHE', 'DISPATCH_OPERATEUR', 'ACCEPTEE', 'SUR_PLACE', 'EN_COURSE', 'TERMINEE', 'PAYEE'];
      const origines = ['DEMANDEE', ...cycle.slice(0, -1)];
      const trames: MessageTempsReel[] = [];
      for (const cible of cycle) {
        trames.push(
          await flotte.attendreMessage(
            `RIDE_STATUS_CHANGED vers ${cible}`,
            (m) =>
              m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === course.id && m.data['toStatus'] === cible,
          ),
        );
      }
      trames.forEach((trame, index) => {
        expect(trame.destination).toBe(FLEET_RIDES);
        expect(trame.data['fromStatus']).toBe(origines[index]);
        const ride = trame.data['ride'] as Course;
        expect(ride.id).toBe(course.id);
        expect(ride.status).toBe(cycle[index]);
        expect(ride.revision).toBe(trame.data['revision']);
      });
      aUneRevisionCroissante(trames.map((t) => t.data['revision'] as number));
      expect(acteur(trames[2] as MessageTempsReel)?.role).toBe('OPERATOR');
      expect(acteur(trames[1] as MessageTempsReel)?.role).toBe('SYSTEM');

      // Même message, même `messageId`, vue propre à chaque catégorie (websocket.md 3.4).
      const cote = await Promise.all(
        ['ACCEPTEE', 'SUR_PLACE', 'EN_COURSE', 'TERMINEE', 'PAYEE'].map(async (cible) => ({
          cible,
          passager: await passagerStomp.attendreMessage(
            `passager : RIDE_STATUS_CHANGED vers ${cible}`,
            (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['toStatus'] === cible && m.data['rideId'] === course.id,
          ),
          chauffeur: cible === 'ACCEPTEE'
            ? undefined
            : await chauffeurStomp.attendreMessage(
                `chauffeur : RIDE_STATUS_CHANGED vers ${cible}`,
                (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['toStatus'] === cible && m.data['rideId'] === course.id,
              ),
        })),
      );
      for (const { cible, passager: vuePassager, chauffeur: vueChauffeur } of cote) {
        const fleet = trames[cycle.indexOf(cible)] as MessageTempsReel;
        expect(vuePassager.destination).toBe(statut(course.id));
        expect(vuePassager.messageId, `passager, ${cible} : même messageId que la flotte`).toBe(fleet.messageId);
        expect(vuePassager.data['revision']).toBe(fleet.data['revision']);
        // Vue du passager : `data.actor.userId` toujours nul (ADR 0076, décision 3), le rôle reste rendu.
        expect(acteur(vuePassager)?.userId ?? null, `passager, ${cible} : actor.userId nul`).toBeNull();
        expect(acteur(vuePassager)?.role).toBe(acteur(fleet)?.role);
        if (vueChauffeur) {
          expect(vueChauffeur.messageId, `chauffeur, ${cible} : même messageId que la flotte`).toBe(fleet.messageId);
        }
      }

      // Cycle du paiement après la course, remis au passager seul sur la destination de la course (websocket.md 3.4).
      const attendu = await passagerStomp.attendreMessage(
        'PAYMENT_AWAITED',
        (m) => m.type === 'PAYMENT_AWAITED' && m.data['rideId'] === course.id,
      );
      expect(attendu.data['amountDueXof']).toBe(montant);
      expect(attendu.data['deadlineAt'] ?? null, 'aucune échéance pour une course en espèces').toBeNull();
      expect(attendu.data['revision']).toBe((cote[3] as { passager: MessageTempsReel }).passager.data['revision']);
      const recu = await passagerStomp.attendreMessage(
        'PAYMENT_RECEIVED',
        (m) => m.type === 'PAYMENT_RECEIVED' && m.data['rideId'] === course.id,
      );
      const paiement = recu.data['payment'] as { method?: string; status?: string; amountXof?: number } & Record<string, unknown>;
      expect(paiement.method).toBe('CASH');
      expect(paiement.status).toBe('SUCCEEDED');
      expect(paiement.amountXof).toBe(montant);
      expect(Object.keys(paiement), 'le motif d\'écart n\'est dans aucun message').not.toContain('discrepancyReason');
      expect(recu.data['revision']).toBe((cote[4] as { passager: MessageTempsReel }).passager.data['revision']);
    });

    await test.step('Vue du chauffeur : ni passenger.id ni actor.userId du passager, ni l\'identifiant du compte nulle part (ADR 0069, décision 3)', async () => {
      const journalDuChauffeur = await api.listerEvenementsCourse(course.id);
      expect(journalDuChauffeur.statut, JSON.stringify(journalDuChauffeur.corps)).toBe(200);
      const creation = journalDuChauffeur.corps.items.find((e) => e.actor.role === 'PASSENGER');
      expect(creation, 'l\'événement de création par le passager est dans le journal').toBeDefined();
      expect(creation?.actor.userId ?? null, 'actor.userId du passager absent pour le chauffeur').toBeNull();
      const luParLeChauffeur = await api.lireCourse(course.id);
      expect(luParLeChauffeur.corps.passenger?.id ?? null, 'getRide : passenger.id absent').toBeNull();

      // Balayage : l'identifiant du compte du passager n'apparaît dans aucune réponse ni aucune trame du chauffeur.
      const vuesDuChauffeur = JSON.stringify([
        api.journal.map((echange) => echange.corpsReponse),
        chauffeurStomp.messages,
      ]);
      expect(vuesDuChauffeur, 'identifiant du compte passager dans une vue du chauffeur').not.toContain(passengerId);
      expect(vuesDuChauffeur).toContain(course.id);
    });

    coursePayee = {
      rideId: course.id,
      driverId: identite.driverId,
      passengerId,
      montant,
    };
    testInfo.annotations.push({
      type: 'non-joue',
      description:
        'Suivi par le passager de la position du chauffeur : routes de rattrapage (position du chauffeur, getRide) et app passager (#502, #506) ; SMS et push des étapes (L1-NOT-01) ; captures des écrans.',
    });
  });

  test('G2-2.12 · note de la course : 1 à 5 et commentaire, rejeu, seconde note, rôles, ce que chacun voit [L1-SAF-02, rateRide, ADR 0033, ADR 0069, ADR 0088]', async ({
    scene,
  }) => {
    test.setTimeout(90_000);
    test.skip(!coursePayee, 'G2-2.1 n\'a pas mené de course à PAYEE : rien à noter.');
    const course = coursePayee as CoursePayee;
    const { operateur } = scene;
    const passager = scene.client('passager-test');
    const gestionnaire = scene.client('gestionnaire-test');
    const admin = scene.client('admin-test');
    const support = scene.client('support-test');
    const { api: chauffeur } = await scene.chauffeurHorsService();
    const commentaire = `Commentaire fictif e2e ${nouvelleCle()}`;

    const noteDuChauffeur = async (lecteur: typeof gestionnaire): Promise<number | null> => {
      const liste = await lecteur.listerChauffeurs();
      const ligne = liste.find((c) => c.id === course.driverId);
      expect(ligne, 'le chauffeur de test est dans la liste des chauffeurs').toBeDefined();
      expect(Object.keys(ligne as object), 'averageRating présent pour ce rôle').toContain('averageRating');
      return ligne?.averageRating ?? null;
    };

    let avant: number | null = null;
    await test.step('Avant la note : note moyenne lue par le gestionnaire et l\'administrateur ; clé absente pour l\'opérateur et le support', async () => {
      avant = await noteDuChauffeur(gestionnaire);
      expect(await noteDuChauffeur(admin), 'même règle pour le gestionnaire et l\'administrateur').toBe(avant);
      if (avant !== null) {
        expect(avant).toBeGreaterThanOrEqual(1);
        expect(avant).toBeLessThanOrEqual(5);
        expect(Math.round(avant * 10) / 10, 'une décimale au plus').toBe(avant);
      }
      for (const lecteur of [operateur, support]) {
        const liste = await lecteur.listerChauffeurs();
        const ligne = liste.find((c) => c.id === course.driverId);
        expect(ligne).toBeDefined();
        expect(Object.keys(ligne as object), 'averageRating absent pour l\'opérateur et le support').not.toContain(
          'averageRating',
        );
      }
    });

    await test.step('Contrôles du corps, avant tout enregistrement : note hors de 1 à 5, commentaire trop long, course inconnue, rôles du back-office', async () => {
      for (const score of [0, 6]) {
        const refus = await passager.noterCourse(course.rideId, score, undefined, nouvelleCle());
        expect(refus.statut, `score ${score} : ${JSON.stringify(refus.corps)}`).toBe(400);
        expect(refus.code).toBe('VALIDATION_ERROR');
      }
      const trop = await passager.noterCourse(course.rideId, 5, 'x'.repeat(1001), nouvelleCle());
      expect(trop.statut, JSON.stringify(trop.corps)).toBe(400);
      expect(trop.code).toBe('VALIDATION_ERROR');

      const inconnue = await passager.noterCourse(nouvelleCle(), 5, undefined, nouvelleCle());
      expect(inconnue.statut, JSON.stringify(inconnue.corps)).toBe(404);
      expect(inconnue.code).toBe('RESOURCE_NOT_FOUND');

      for (const lecteur of [operateur, gestionnaire]) {
        const interdit = await lecteur.noterCourse(course.rideId, 5, undefined, nouvelleCle());
        expect(interdit.statut, JSON.stringify(interdit.corps)).toBe(403);
      }
    });

    const revisionAvant = (await operateur.lireCourse(course.rideId)).corps.revision;
    const cle = nouvelleCle();
    let note!: Note;
    await test.step('Étape 2 : le passager note 5 avec un commentaire ; la note est celle de la course PAYEE (ADR 0088)', async () => {
      const reponse = await passager.noterCourse(course.rideId, 5, commentaire, cle);
      expect(reponse.statut, JSON.stringify(reponse.corps)).toBe(201);
      note = reponse.corps;
      expect(note.rideId).toBe(course.rideId);
      expect(note.rater.role).toBe('PASSENGER');
      expect(note.rater.userId).toBe(course.passengerId);
      expect(note.targetUserId).toBe(course.driverId);
      expect(note.score).toBe(5);
      expect(note.comment).toBe(commentaire);
      // Heure du serveur à la réception (ADR 0033) : proche de l'heure de la machine d'essai, supposée celle du cœur.
      expect(Math.abs(Date.parse(note.createdAt) - Date.now())).toBeLessThan(30_000);
    });

    await test.step('Étape 3 : même clé, même corps : la réponse d\'origine, la note n\'est comptée qu\'une fois', async () => {
      const rejeu = await passager.noterCourse(course.rideId, 5, commentaire, cle);
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(201);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.id).toBe(note.id);
      expect(rejeu.corps).toEqual(note);

      const autreCorps = await passager.noterCourse(course.rideId, 4, commentaire, cle);
      expect(autreCorps.statut, JSON.stringify(autreCorps.corps)).toBe(422);
      expect(autreCorps.code).toBe('IDEMPOTENCY_KEY_REUSED');
    });

    await test.step('Étape 4 : une seconde note, autre clé : 409 RATING_ALREADY_SUBMITTED, quelle que soit la note', async () => {
      for (const score of [5, 1]) {
        const seconde = await passager.noterCourse(course.rideId, score, undefined, nouvelleCle());
        expect(seconde.statut, JSON.stringify(seconde.corps)).toBe(409);
        expect(seconde.code).toBe('RATING_ALREADY_SUBMITTED');
      }
    });

    await test.step('Étape 5 : la note moyenne vue du gestionnaire ne baisse pas avec un 5, et existe dès que le seuil est atteint', async () => {
      const apres = await noteDuChauffeur(gestionnaire);
      expect(await noteDuChauffeur(admin)).toBe(apres);
      if (avant !== null) {
        // Au moins 5 notes avant la nôtre : la moyenne existe encore, et un 5 ne la baisse pas.
        expect(apres, 'seuil de 5 notes déjà atteint avant cette note').not.toBeNull();
        expect(apres as number).toBeGreaterThanOrEqual(avant);
      }
      if (apres !== null) {
        expect(apres).toBeGreaterThanOrEqual(1);
        expect(apres).toBeLessThanOrEqual(5);
        expect(Math.round(apres * 10) / 10).toBe(apres);
      }
    });

    await test.step('Le chauffeur note le passager : une note par personne et par course, identifiant du passager masqué (ADR 0069)', async () => {
      const cleChauffeur = nouvelleCle();
      const donnee = await chauffeur.noterCourse(course.rideId, 3, undefined, cleChauffeur);
      expect(donnee.statut, JSON.stringify(donnee.corps)).toBe(201);
      expect(donnee.corps.rater.role).toBe('DRIVER');
      expect(donnee.corps.rater.userId).toBe(course.driverId);
      expect(Object.keys(donnee.corps), 'targetUserId présent').toContain('targetUserId');
      expect(donnee.corps.targetUserId, 'targetUserId nul dans la vue du chauffeur').toBeNull();
      expect(JSON.stringify(donnee.corps)).not.toContain(course.passengerId);

      const rejeu = await chauffeur.noterCourse(course.rideId, 3, undefined, cleChauffeur);
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(201);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.id).toBe(donnee.corps.id);
      expect(rejeu.corps.targetUserId).toBeNull();
      expect(JSON.stringify(rejeu.corps)).not.toContain(course.passengerId);

      const seconde = await chauffeur.noterCourse(course.rideId, 3, undefined, nouvelleCle());
      expect(seconde.statut, JSON.stringify(seconde.corps)).toBe(409);
      expect(seconde.code).toBe('RATING_ALREADY_SUBMITTED');
    });

    await test.step('Ce que chacun voit : le commentaire n\'est dans aucune vue de la course, la note ne fait pas avancer la révision', async () => {
      const lectures = [
        { qui: 'passager', reponse: await passager.lireCourse(course.rideId) },
        { qui: 'opérateur', reponse: await operateur.lireCourse(course.rideId) },
        { qui: 'support', reponse: await support.lireCourse(course.rideId) },
        { qui: 'chauffeur', reponse: await chauffeur.lireCourse(course.rideId) },
        { qui: 'opérateur (journal)', reponse: await operateur.listerEvenementsCourse(course.rideId) },
        { qui: 'opérateur (paiements)', reponse: await operateur.listerPaiementsCourse(course.rideId) },
      ];
      for (const { qui, reponse } of lectures) {
        expect(reponse.statut, `${qui} : ${JSON.stringify(reponse.corps)}`).toBe(200);
        expect(JSON.stringify(reponse.corps), `${qui} : le commentaire du passager`).not.toContain(commentaire);
      }
      for (const lecteur of [operateur, support, gestionnaire, admin]) {
        const liste = JSON.stringify(await lecteur.listerChauffeurs());
        expect(liste, 'liste des chauffeurs : le commentaire').not.toContain(commentaire);
      }
      const apres = await operateur.lireCourse(course.rideId);
      expect(apres.corps.revision, 'une note ne modifie pas la course (Ride.revision)').toBe(revisionAvant);
    });

    await test.step('Seuil de 5 notes : non joué ici', async () => {
      test.info().annotations.push({
        type: 'non-joue',
        description:
          'Seuil de 5 notes (« Nouveau chauffeur » en dessous, moyenne à partir de 5) : le nombre de notes n\'est exposé par aucune route (ADR 0033) et le chauffeur de test en cumule une par exécution sur la même base ; prouvé par les tests du cœur (DriverListServiceRatingTests), pas en bout en bout.',
      });
    });
  });
});

test.describe('Critère 2 — écart du cœur au contrat : chauffeur et note vus du passager', () => {
  test('G2-2.12 (vue du passager) · de ACCEPTEE à EN_COURSE, le passager voit son chauffeur avec sa note moyenne ou « Nouveau chauffeur » [ADR 0033, getRide, websocket.md 3.4] — ÉCART CONNU DU CŒUR', async ({
    scene,
  }) => {
    test.setTimeout(60_000);
    const { operateur, decor } = scene;
    const passager = scene.client('passager-test');
    const { api, identite } = await scene.chauffeur();
    const course = await commanderEtAttendreOperateur({
      passager,
      operateur,
      chauffeur: api,
      decor,
      suivre: scene.suivre,
    });
    const attribution = await operateur.attribuerCourse(course.id, identite.driverId);
    expect(attribution.statut, JSON.stringify(attribution.corps)).toBe(200);

    const vue = await passager.lireCourse(course.id);
    expect(vue.statut, JSON.stringify(vue.corps)).toBe(200);
    expect(vue.corps.status).toBe('ACCEPTEE');

    // Le contrat (`getRide`, `DriverSummary`) et l'ADR 0033 veulent `driver` dans la vue du passager, avec
    // `averageRating` (nul sous 5 notes). Le cœur ne sert pas encore `driver` au passager (`RideDrivers`,
    // `websocket.md` 3.4, « État de la mise en œuvre au cœur ») : écart documenté, signalé à `tests/e2e/README.md`,
    // section 6.6. Tant que l'écart dure, ce test est marqué « échec attendu » ; dès que le cœur sert le chauffeur, la
    // condition tombe et les assertions s'appliquent telles quelles (le test passe, sans marqueur à retirer).
    test.fail(
      vue.corps.driver == null,
      'Écart cœur/contrat : `driver` est nul dans la vue du passager (RideDrivers) ; le contrat et l\'ADR 0033 le servent avec `averageRating`.',
    );
    expect(vue.corps.driver, 'driver servi au passager').toBeTruthy();
    expect(vue.corps.driver?.id).toBe(identite.driverId);
    expect(vue.corps.driver?.firstName).toBeTruthy();
    expect(vue.corps.driver?.lastName ?? null, 'nom de famille réservé au back-office').toBeNull();
    expect(Object.keys(vue.corps.driver as object), 'averageRating servi (nul sous 5 notes)').toContain('averageRating');
    const note = vue.corps.driver?.averageRating ?? null;
    expect(note === null || (note >= 1 && note <= 5 && Math.round(note * 10) / 10 === note)).toBe(true);
  });
});
