import { nouvelleCle, type Proposition } from '../outils/api';
import { attendreJusqua, pause } from '../outils/attente';
import { lireConfig } from '../outils/config';
import {
  attendreStatutCourse,
  commanderCoursePassager,
  DELAI_DE_REPONSE_COURT_SECONDES,
  DELAI_DE_REPONSE_LONG_SECONDES,
  libererPassager,
  PAUSE_D_EXPIRATION_SECONDES,
  RAYON_D_ESSAI_METRES,
  saisirParametresDAttribution,
  TENTATIVES_D_ESSAI,
} from '../outils/attribution';
import { expect, test, type Scene, type SceneChauffeur } from '../outils/fixtures';
import { construirePoints, garantirParametresDeSuivi, instantsEspaces } from '../outils/positions';
import { type MessageTempsReel, type SessionStomp } from '../outils/stomp';

/**
 * Critère de sortie G2 n° 2, scénarios G2-2.3 et G2-2.4 : attribution automatique, refus, délai écoulé, bascule chez
 * l'opérateur (catalogue `tests/e2e/README.md`, section 4 ; L1-DSP-01, L1-DSP-02, ADR 0039, ADR 0063).
 *
 * Partie API et STOMP, avec une course commandée par le passager de test (`createPassengerRide`) et **un seul tricycle**
 * (le chauffeur de test du préalable P2) : le classement de plusieurs chauffeurs par temps d'arrivée (G2-2.3, étape 2)
 * et le passage au candidat suivant (G2-2.4, étapes 2 et 3) ne sont pas joués ici.
 *
 * Ce fichier s'appelle `g2-8-…` pour s'exécuter en dernier (l'ordre est alphabétique, un seul processus) : il saisit les
 * paramètres d'attribution, qui ne s'effacent pas (contrat, `updateDispatchSettings`), et les scénarios qui exigent
 * « jamais saisis » (G2-2.5, G2-3) passent avant. Les valeurs saisies sont des valeurs d'essai, sans règle métier
 * (`outils/attribution.ts`) ; elles restent en base de développement. Sans position, aucun tricycle n'est candidat :
 * les scénarios des autres critères, rejoués après ceux-ci sur la même base, ne reçoivent aucune proposition tant
 * qu'aucune position n'est envoyée au cours du service.
 *
 * Données : un passager de développement (`passager-test`), des lieux de la zone de service, une position GPS fictive du
 * tricycle de test posée au point de départ. Aucun numéro de téléphone.
 *
 * Preuves : JRN-API (opérateur, administrateur, passager, chauffeur), TRAMES (`/topic/fleet/rides`,
 * `/user/queue/dispatch/offers` du chauffeur).
 */

const FLEET_RIDES = '/topic/fleet/rides';
const OFFRES = '/user/queue/dispatch/offers';
/** Attente d'une proposition après la commande : la proposition suit la création, après validation de la transaction. */
const ATTENTE_PROPOSITION_MS = 15_000;

interface TricycleEnPosition {
  chauffeur: SceneChauffeur;
  offres: SessionStomp;
}

/**
 * Prépare le tricycle de test : paramètres de suivi (valeurs d'essai si jamais saisis, section 6.12 du README),
 * service ouvert, une position en service posée au point de départ de la course, session STOMP du chauffeur abonnée à
 * ses propositions. L'attribution ne retient un chauffeur que si sa dernière position du service est dans le rayon.
 */
async function preparerTricycle(scene: Scene): Promise<TricycleEnPosition> {
  await garantirParametresDeSuivi(scene.client('admin-test'));
  const chauffeur = await scene.chauffeur();
  const debut = Date.parse(chauffeur.service.startedAt as string);
  const reste = debut + 1_700 - Date.now();
  if (reste > 0) {
    await pause(reste);
  }
  const points = construirePoints(scene.decor.depart.point, instantsEspaces(Date.now() - 100, 1, 400, debut));
  const envoi = await chauffeur.api.envoyerPositions(chauffeur.service.id, points);
  expect(envoi.statut, `submitPositions : ${JSON.stringify(envoi.corps)}`).toBe(200);
  expect(envoi.corps.acceptedCount).toBe(1);

  const offres = await scene.ouvrirStompChauffeur();
  await offres.abonner(OFFRES);
  return { chauffeur, offres };
}

/** Proposition en attente lue par la route de rattrapage (`getCurrentDispatchOffer`), attendue après la commande. */
async function attendreProposition(chauffeur: SceneChauffeur, rideId: string): Promise<Proposition> {
  return attendreJusqua(
    `une proposition pour la course ${rideId}`,
    async () => {
      const lue = await chauffeur.api.lirePropositionCourante();
      return lue.statut === 200 && lue.corps && lue.corps.rideId === rideId ? lue.corps : undefined;
    },
    { delaiMs: ATTENTE_PROPOSITION_MS },
  );
}

function tramePropositionDe(offres: SessionStomp, offerId: string): Promise<MessageTempsReel> {
  return offres.attendreMessage(
    `DISPATCH_OFFER ${offerId}`,
    (m) => m.type === 'DISPATCH_OFFER' && (m.data['offer'] as { id?: string } | undefined)?.id === offerId,
    ATTENTE_PROPOSITION_MS,
  );
}

/** Contrôles communs à toute proposition lue : contenu du contrat, rien qui identifie le client. */
function controlerProposition(proposition: Proposition, rideId: string, delaiSecondes: number): void {
  expect(proposition.rideId).toBe(rideId);
  expect(proposition.status).toBe('PENDING');
  expect(proposition.attempt).toBe(1);
  expect(proposition.pickup.point).toBeDefined();
  expect(proposition.dropoff?.point).toBeDefined();
  // Le délai de réponse est celui des paramètres saisis, à une seconde près.
  const delaiMs = Date.parse(proposition.expiresAt) - Date.parse(proposition.offeredAt);
  expect(Math.abs(delaiMs - delaiSecondes * 1000), `expiresAt - offeredAt = ${delaiMs} ms`).toBeLessThanOrEqual(1_000);
  // Ni le numéro ni le nom du client dans la proposition (websocket.md 3.6, minimisation).
  const cles = Object.keys(proposition);
  for (const interdite of ['customerPhone', 'customerName', 'passenger', 'phone']) {
    expect(cles, `la proposition ne porte pas « ${interdite} »`).not.toContain(interdite);
  }
}

test.describe('Critère 2 — attribution automatique et bascule chez l\'opérateur', () => {
  test('G2-2.3 · proposition au tricycle en position, acceptation : ACCEPTEE au nom du chauffeur, réponse rejouée sans doublon [L1-DSP-01, getCurrentDispatchOffer, acceptDispatchOffer, websocket.md 3.6]', async ({
    scene,
  }, testInfo) => {
    const { operateur } = scene;
    const passager = scene.client('passager-test');
    const parametres = await saisirParametresDAttribution(scene.client('admin-test'), DELAI_DE_REPONSE_LONG_SECONDES, lireConfig());
    testInfo.annotations.push({
      type: 'parametres-d-essai',
      description: `rayon ${RAYON_D_ESSAI_METRES} m, réponse ${DELAI_DE_REPONSE_LONG_SECONDES} s, ${TENTATIVES_D_ESSAI} tentatives : valeurs d'essai, sans règle métier`,
    });
    expect(parametres.maxAttempts).toBe(TENTATIVES_D_ESSAI);

    const { chauffeur, offres } = await preparerTricycle(scene);
    const flotte = await scene.ouvrirStomp('operateur-test');
    await flotte.abonner(FLEET_RIDES);
    await libererPassager(passager, operateur);

    const commandee = await commanderCoursePassager(passager, scene.decor);
    scene.suivre(commandee.id);
    expect(commandee.status).toBe('RECHERCHE');

    let proposition!: Proposition;
    await test.step('Étapes 1 et 2 : la course est proposée au tricycle, qui la lit (route de rattrapage et trame)', async () => {
      proposition = await attendreProposition(chauffeur, commandee.id);
      controlerProposition(proposition, commandee.id, DELAI_DE_REPONSE_LONG_SECONDES);

      const trame = await tramePropositionDe(offres, proposition.id);
      expect(trame.destination).toBe(OFFRES);
      const offreDeLaTrame = trame.data['offer'] as Proposition;
      expect(offreDeLaTrame.rideId).toBe(commandee.id);
      expect(offreDeLaTrame.id).toBe(proposition.id);
      controlerProposition(offreDeLaTrame, commandee.id, DELAI_DE_REPONSE_LONG_SECONDES);

      // Une proposition ne change pas le statut : la course reste en recherche jusqu'à la réponse.
      const lue = await operateur.lireCourse(commandee.id);
      expect(lue.corps.status).toBe('RECHERCHE');
      expect(lue.corps.driver ?? null).toBeNull();
    });

    const cle = nouvelleCle();
    await test.step('Étape 3 : le chauffeur accepte ; ACCEPTEE au nom du chauffeur, de son véhicule et de son service', async () => {
      const acceptee = await chauffeur.api.accepterProposition(proposition.id, cle);
      expect(acceptee.statut, JSON.stringify(acceptee.corps)).toBe(200);
      expect(acceptee.corps.id).toBe(commandee.id);
      expect(acceptee.corps.status).toBe('ACCEPTEE');
      // Vue du chauffeur : jamais l'identifiant du compte passager (ADR 0069, décision 3).
      expect(acceptee.corps.passenger?.id ?? null, 'passenger.id absent de la vue du chauffeur').toBeNull();

      const vue = await operateur.lireCourse(commandee.id);
      expect(vue.corps.status).toBe('ACCEPTEE');
      expect(vue.corps.driver?.id).toBe(chauffeur.identite.driverId);
      expect(vue.corps.vehicle?.id).toBe(chauffeur.identite.vehicleId);
      expect(vue.corps.shiftId).toBe(chauffeur.service.id);

      const attribuee = await flotte.attendreMessage(
        'RIDE_STATUS_CHANGED vers ACCEPTEE',
        (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === commandee.id && m.data['toStatus'] === 'ACCEPTEE',
      );
      expect(attribuee.data['fromStatus']).toBe('RECHERCHE');
      expect((attribuee.data['actor'] as { role?: string } | undefined)?.role).toBe('DRIVER');

      const journal = await operateur.listerEvenementsCourse(commandee.id);
      const derniere = journal.corps.items[journal.corps.items.length - 1];
      expect(derniere?.toStatus).toBe('ACCEPTEE');
      expect(derniere?.fromStatus).toBe('RECHERCHE');
      expect(derniere?.actor.role).toBe('DRIVER');
    });

    await test.step('Rejeu et réponses tardives : même clé, même résultat ; autre clé, 409 OFFER_ALREADY_ANSWERED ; plus de proposition en attente', async () => {
      const rejeu = await chauffeur.api.accepterProposition(proposition.id, cle);
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(200);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.id).toBe(commandee.id);
      expect(rejeu.corps.passenger?.id ?? null, 'rejeu : passenger.id absent de la vue du chauffeur').toBeNull();

      // Vue du chauffeur après l'acceptation : ni `passenger.id`, ni `actor.userId` de l'auteur PASSENGER (ADR 0069,
      // décision 3 ; contrat, listRideEvents).
      const luParLeChauffeur = await chauffeur.api.lireCourse(commandee.id);
      expect(luParLeChauffeur.statut, JSON.stringify(luParLeChauffeur.corps)).toBe(200);
      expect(luParLeChauffeur.corps.passenger?.id ?? null, 'getRide : passenger.id absent').toBeNull();
      const journalDuChauffeur = await chauffeur.api.listerEvenementsCourse(commandee.id);
      expect(journalDuChauffeur.statut, JSON.stringify(journalDuChauffeur.corps)).toBe(200);
      const creation = journalDuChauffeur.corps.items.find((e) => e.actor.role === 'PASSENGER');
      expect(creation, 'l\'événement de création par le passager est dans le journal').toBeDefined();
      expect(creation?.actor.userId ?? null, 'actor.userId du passager absent pour le chauffeur').toBeNull();

      const seconde = await chauffeur.api.accepterProposition(proposition.id);
      expect(seconde.statut, JSON.stringify(seconde.corps)).toBe(409);
      expect(seconde.code).toBe('OFFER_ALREADY_ANSWERED');
      const refus = await chauffeur.api.refuserProposition(proposition.id);
      expect(refus.statut, JSON.stringify(refus.corps)).toBe(409);
      expect(refus.code).toBe('OFFER_ALREADY_ANSWERED');

      const courante = await chauffeur.api.lirePropositionCourante();
      expect(courante.statut).toBe(204);
      const apres = await operateur.lireCourse(commandee.id);
      expect(apres.corps.status).toBe('ACCEPTEE');
    });
  });

  test('G2-2.4 (refus) · le chauffeur refuse : plus de candidat, la course passe chez l\'opérateur (auteur SYSTEM), qui l\'attribue à la main [L1-DSP-02, declineDispatchOffer, assignRideManually]', async ({
    scene,
  }) => {
    const { operateur } = scene;
    const passager = scene.client('passager-test');
    await saisirParametresDAttribution(scene.client('admin-test'), DELAI_DE_REPONSE_LONG_SECONDES, lireConfig());
    const { chauffeur } = await preparerTricycle(scene);
    const flotte = await scene.ouvrirStomp('operateur-test');
    await flotte.abonner(FLEET_RIDES);
    await libererPassager(passager, operateur);

    const commandee = await commanderCoursePassager(passager, scene.decor);
    scene.suivre(commandee.id);
    const proposition = await attendreProposition(chauffeur, commandee.id);
    controlerProposition(proposition, commandee.id, DELAI_DE_REPONSE_LONG_SECONDES);

    const cle = nouvelleCle();
    await test.step('Étape 2 : le chauffeur refuse ; la proposition est close, le statut de la course ne change pas par ce seul refus', async () => {
      const refus = await chauffeur.api.refuserProposition(proposition.id, cle, 'Refus d\'essai (e2e)');
      expect(refus.statut, JSON.stringify(refus.corps)).toBe(200);
      expect(refus.corps.id).toBe(proposition.id);
      expect(refus.corps.status).toBe('DECLINED');
      // Le motif n'est jamais conservé ni rendu (contrat, declineDispatchOffer).
      expect(JSON.stringify(refus.corps)).not.toContain('Refus d\'essai');

      const rejeu = await chauffeur.api.refuserProposition(proposition.id, cle, 'Refus d\'essai (e2e)');
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(200);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.status).toBe('DECLINED');
    });

    await test.step('Étape 4 : aucun autre candidat, la course passe en DISPATCH_OPERATEUR (auteur SYSTEM), le refusant n\'est pas reproposé', async () => {
      const enAttente = await attendreStatutCourse(operateur, commandee.id, 'DISPATCH_OPERATEUR');
      expect(enAttente.driver ?? null).toBeNull();

      const trame = await flotte.attendreMessage(
        'RIDE_STATUS_CHANGED vers DISPATCH_OPERATEUR',
        (m) =>
          m.type === 'RIDE_STATUS_CHANGED' &&
          m.data['rideId'] === commandee.id &&
          m.data['toStatus'] === 'DISPATCH_OPERATEUR',
      );
      expect(trame.data['fromStatus']).toBe('RECHERCHE');
      expect((trame.data['actor'] as { role?: string } | undefined)?.role).toBe('SYSTEM');

      const journal = await operateur.listerEvenementsCourse(commandee.id);
      const derniere = journal.corps.items[journal.corps.items.length - 1];
      expect(derniere?.toStatus).toBe('DISPATCH_OPERATEUR');
      expect(derniere?.actor.role).toBe('SYSTEM');

      // Pas de nouvelle proposition au même chauffeur (contrat, declineDispatchOffer : « n'est plus proposé »).
      await pause(1_500);
      const courante = await chauffeur.api.lirePropositionCourante();
      expect(courante.statut, JSON.stringify(courante.corps)).toBe(204);
    });

    await test.step('Étape 5 : la course est dans « Demandes sans chauffeur »', async () => {
      const file = await operateur.listerDemandesSansChauffeur();
      expect(file.some((c) => c.id === commandee.id && c.status === 'DISPATCH_OPERATEUR')).toBe(true);
    });

    await test.step('Réponses tardives : un second refus ou une acceptation répondent 409 OFFER_ALREADY_ANSWERED', async () => {
      const second = await chauffeur.api.refuserProposition(proposition.id);
      expect(second.statut, JSON.stringify(second.corps)).toBe(409);
      expect(second.code).toBe('OFFER_ALREADY_ANSWERED');
      const acceptation = await chauffeur.api.accepterProposition(proposition.id);
      expect(acceptation.statut, JSON.stringify(acceptation.corps)).toBe(409);
      expect(acceptation.code).toBe('OFFER_ALREADY_ANSWERED');
    });

    await test.step('Étape 7 : l\'opérateur attribue la course à la main au chauffeur en service', async () => {
      const attribution = await operateur.attribuerCourse(commandee.id, chauffeur.identite.driverId);
      expect(attribution.statut, JSON.stringify(attribution.corps)).toBe(200);
      expect(attribution.corps.status).toBe('ACCEPTEE');
      expect(attribution.corps.driver?.id).toBe(chauffeur.identite.driverId);
    });
  });

  test('G2-2.4 (délai écoulé) · aucune réponse : la proposition expire, la course passe chez l\'opérateur (auteur SYSTEM), la réponse tardive est refusée (OFFER_EXPIRED), l\'opérateur annule avec un motif [L1-DSP-02, acceptDispatchOffer, cancelRide, websocket.md 3.6]', async ({
    scene,
  }, testInfo) => {
    test.setTimeout(90_000);
    const { operateur } = scene;
    const passager = scene.client('passager-test');
    await saisirParametresDAttribution(scene.client('admin-test'), DELAI_DE_REPONSE_COURT_SECONDES, lireConfig());
    testInfo.annotations.push({
      type: 'parametres-d-essai',
      description: `rayon ${RAYON_D_ESSAI_METRES} m, réponse ${DELAI_DE_REPONSE_COURT_SECONDES} s, ${TENTATIVES_D_ESSAI} tentatives : valeurs d'essai, sans règle métier`,
    });
    const { chauffeur, offres } = await preparerTricycle(scene);
    const flotte = await scene.ouvrirStomp('operateur-test');
    await flotte.abonner(FLEET_RIDES);
    await libererPassager(passager, operateur);

    const commandee = await commanderCoursePassager(passager, scene.decor);
    scene.suivre(commandee.id);

    // La proposition est lue par la trame : le délai court (quelques secondes) peut s'écouler avant une relecture.
    const trame = await offres.attendreMessage(
      `DISPATCH_OFFER pour la course ${commandee.id}`,
      (m) => m.type === 'DISPATCH_OFFER' && (m.data['offer'] as { rideId?: string } | undefined)?.rideId === commandee.id,
      ATTENTE_PROPOSITION_MS,
    );
    const proposition = trame.data['offer'] as Proposition;
    controlerProposition(proposition, commandee.id, DELAI_DE_REPONSE_COURT_SECONDES);

    await test.step('Étape 3 : sans réponse, la proposition expire (au plus une pause d\'expiration après l\'échéance) et la course passe chez l\'opérateur', async () => {
      const attenteMs = (DELAI_DE_REPONSE_COURT_SECONDES + PAUSE_D_EXPIRATION_SECONDES + 15) * 1000;
      const enAttente = await attendreStatutCourse(operateur, commandee.id, 'DISPATCH_OPERATEUR', attenteMs);
      expect(enAttente.driver ?? null).toBeNull();

      const bascule = await flotte.attendreMessage(
        'RIDE_STATUS_CHANGED vers DISPATCH_OPERATEUR',
        (m) =>
          m.type === 'RIDE_STATUS_CHANGED' &&
          m.data['rideId'] === commandee.id &&
          m.data['toStatus'] === 'DISPATCH_OPERATEUR',
      );
      expect(bascule.data['fromStatus']).toBe('RECHERCHE');
      expect((bascule.data['actor'] as { role?: string } | undefined)?.role).toBe('SYSTEM');
      // La proposition n'a pas été close avant son échéance.
      expect(Date.parse(bascule.sentAt)).toBeGreaterThanOrEqual(Date.parse(proposition.expiresAt) - 1_000);

      const journal = await operateur.listerEvenementsCourse(commandee.id);
      const derniere = journal.corps.items[journal.corps.items.length - 1];
      expect(derniere?.toStatus).toBe('DISPATCH_OPERATEUR');
      expect(derniere?.actor.role).toBe('SYSTEM');
    });

    await test.step('Le chauffeur est averti de la clôture (DISPATCH_OFFER_CLOSED, EXPIRED) et n\'a plus de proposition', async () => {
      const fermee = await offres.attendreMessage(
        `DISPATCH_OFFER_CLOSED ${proposition.id}`,
        (m) => m.type === 'DISPATCH_OFFER_CLOSED' && m.data['offerId'] === proposition.id,
        10_000,
      );
      expect(fermee.data['rideId']).toBe(commandee.id);
      expect(fermee.data['status']).toBe('EXPIRED');
      const courante = await chauffeur.api.lirePropositionCourante();
      expect(courante.statut, JSON.stringify(courante.corps)).toBe(204);
    });

    await test.step('Réponse tardive : acceptation ou refus d\'une proposition échue, 409 OFFER_EXPIRED, rien n\'est attribué', async () => {
      const acceptation = await chauffeur.api.accepterProposition(proposition.id);
      expect(acceptation.statut, JSON.stringify(acceptation.corps)).toBe(409);
      expect(acceptation.code).toBe('OFFER_EXPIRED');
      const refus = await chauffeur.api.refuserProposition(proposition.id);
      expect(refus.statut, JSON.stringify(refus.corps)).toBe(409);
      expect(refus.code).toBe('OFFER_EXPIRED');
      const lue = await operateur.lireCourse(commandee.id);
      expect(lue.corps.status).toBe('DISPATCH_OPERATEUR');
      expect(lue.corps.driver ?? null).toBeNull();
    });

    await test.step('Étapes 5 et 7 : la course est dans « Demandes sans chauffeur » ; l\'opérateur l\'annule avec un motif', async () => {
      const file = await operateur.listerDemandesSansChauffeur();
      expect(file.some((c) => c.id === commandee.id)).toBe(true);

      const annulee = await operateur.annulerCourse(commandee.id, 'Annulation d\'essai après bascule (e2e)');
      expect(annulee.statut, JSON.stringify(annulee.corps)).toBe(200);
      expect(annulee.corps.status).toBe('ANNULEE');
      expect(annulee.corps.cancellation?.cancelledBy.role).toBe('OPERATOR');
      expect(annulee.corps.cancellation?.fromStatus).toBe('DISPATCH_OPERATEUR');

      const apres = await operateur.listerDemandesSansChauffeur();
      expect(apres.some((c) => c.id === commandee.id)).toBe(false);
      // Le passager peut commander de nouveau : une course annulée n'est plus ouverte (ADR 0069).
      const vue = await passager.lireCourse(commandee.id);
      expect(vue.corps.status).toBe('ANNULEE');
    });
  });
});
