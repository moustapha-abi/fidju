import { randomUUID } from 'node:crypto';
import { nouvelleCle, type EtatVehicule, type PointPosition, type ResultatLot, type Service } from '../outils/api';
import { pause } from '../outils/attente';
import { lireConfig } from '../outils/config';
import { expect, test } from '../outils/fixtures';
import {
  construirePoints,
  ecartMs,
  exigerPileLocale,
  garantirParametresDeSuivi,
  instantsEspaces,
  memeInstant,
  PARAMETRES_DE_SUIVI_D_ESSAI,
} from '../outils/positions';
import { type MessageTempsReel, type SessionStomp } from '../outils/stomp';

/**
 * Critère de sortie G2 n° 5 : les tricycles remontent leur position pendant tout le service (catalogue
 * `tests/e2e/README.md`, section 4). Partie API et STOMP seulement, avec un seul tricycle (le chauffeur de test du
 * préalable P2) : huit tricycles, téléphone réel et terrain ne sont pas joués ici (section 6.12 du README).
 *
 * Le chauffeur envoie ses positions sous l'identité de sa tablette (`submitPositions`, `shiftId` obligatoire avec le
 * rôle `DRIVER`). Les instants de mesure sont pris sur l'horloge de la machine d'essai, qui est celle du cœur sur la
 * pile de développement ; chaque test attend que son service ait au moins 1,7 s d'existence pour que les points
 * mesurés « avant » restent dans la période du service.
 *
 * Preuves : JRN-API (opérateur, autres comptes, chauffeur), TRAMES (`/topic/fleet/positions`).
 */

const FLEET_POSITIONS = '/topic/fleet/positions';
const ROLES_ADMIS = ['operateur-test', 'gestionnaire-test', 'support-test', 'admin-test'] as const;

interface DonneesPosition {
  vehicleId: string;
  driverId: string | null;
  shiftId: string | null;
  availability: string;
  currentRideId: string | null;
  position: PointPosition & { source?: string };
  receivedAt: string;
}

function donnees(message: MessageTempsReel): DonneesPosition {
  return message.data as unknown as DonneesPosition;
}

/** Trame `VEHICLE_POSITION` du véhicule dont la position mesurée est à l'instant donné. */
function trameDeLInstant(session: SessionStomp, vehicleId: string, recordedAt: string): MessageTempsReel | undefined {
  return session.messages.find(
    (m) =>
      m.type === 'VEHICLE_POSITION' &&
      m.data['vehicleId'] === vehicleId &&
      memeInstant(donnees(m).position.recordedAt, recordedAt),
  );
}

function trameAttendue(session: SessionStomp, vehicleId: string, recordedAt: string): Promise<MessageTempsReel> {
  return session.attendreMessage(
    `VEHICLE_POSITION du véhicule pour la mesure de ${recordedAt}`,
    (m) =>
      m.type === 'VEHICLE_POSITION' &&
      m.data['vehicleId'] === vehicleId &&
      memeInstant(donnees(m).position.recordedAt, recordedAt),
  );
}

function debutDuService(service: Service): number {
  expect(service.startedAt, 'openShift doit rendre startedAt').toBeTruthy();
  return Date.parse(service.startedAt as string);
}

/** Attend que le service ait au moins `ageMs` : les points mesurés avant l'envoi restent dans la période du service. */
async function attendreAgeDuService(service: Service, ageMs = 1_700): Promise<void> {
  const reste = debutDuService(service) + ageMs - Date.now();
  if (reste > 0) {
    await pause(reste);
  }
}

function etatDuVehicule(etat: { statut: number; corps: EtatVehicule }): EtatVehicule {
  expect(etat.statut, JSON.stringify(etat.corps)).toBe(200);
  return etat.corps;
}

test.describe('Critère 5 — positions des tricycles', () => {
  // Doit passer avant tout test qui saisit les paramètres de suivi : un paramètre saisi ne s'efface pas (contrat).
  test('G2-5.5 · paramètres de suivi jamais saisis : lecture 404, envoi en 5xx sans rien écrire ni mémoriser, puis le même lot passe après la saisie [contrat 3.18.0, getTrackingSettings, submitPositions]', async ({
    scene,
  }) => {
    const admin = scene.client('admin-test');
    const avant = await admin.lireParametresSuivi();
    test.skip(
      avant.statut === 200,
      'Paramètres de suivi déjà saisis sur cette base : l’état « jamais saisis » ne revient pas (contrat, updateTrackingSettings). Scénario rejouable sur base neuve seulement.',
    );

    await test.step('Étape 1 : lecture à 404 TRACKING_SETTINGS_NOT_SET', async () => {
      expect(avant.statut, JSON.stringify(avant.corps)).toBe(404);
      expect(avant.code).toBe('TRACKING_SETTINGS_NOT_SET');
    });

    const { identite, api, service } = await scene.chauffeur();
    await attendreAgeDuService(service);
    const fin = Date.now() - 100;
    const points = construirePoints(scene.decor.depart.point, instantsEspaces(fin, 2, 400, debutDuService(service)));
    const cle = nouvelleCle();

    await test.step('Étape 2 : un lot échoue en erreur serveur (5xx), sans rien enregistrer', async () => {
      const envoi = await api.envoyerPositions(service.id, points, cle);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBeGreaterThanOrEqual(500);
      expect(envoi.statut).toBeLessThan(600);

      // Rien d'écrit : la dernière position du véhicule n'est aucun des deux points du lot.
      const etat = etatDuVehicule(await scene.operateur.lireEtatVehicule(identite.vehicleId));
      for (const point of points) {
        expect(etat.lastPosition ? memeInstant(etat.lastPosition.recordedAt, point.recordedAt) : false).toBe(false);
      }
    });

    await test.step('Étape 3 : après la saisie (valeurs d’essai), le même lot, sous la même clé, passe : rien n’avait été mémorisé', async () => {
      exigerPileLocale(lireConfig());
      const saisie = await admin.modifierParametresSuivi(PARAMETRES_DE_SUIVI_D_ESSAI);
      expect(saisie.statut, JSON.stringify(saisie.corps)).toBe(200);
      const relue = await admin.lireParametresSuivi();
      expect(relue.statut).toBe(200);
      expect(relue.corps).toEqual(PARAMETRES_DE_SUIVI_D_ESSAI);

      const envoi = await api.envoyerPositions(service.id, points, cle);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.rejouee).toBe(false);
      expect(envoi.corps.acceptedCount).toBe(2);
      expect(envoi.corps.duplicateCount).toBe(0);
      expect(envoi.corps.rejected).toEqual([]);
      // La réponse rappelle les cadences saisies (PositionBatchResult).
      expect(envoi.corps.reportingIntervals).toEqual(PARAMETRES_DE_SUIVI_D_ESSAI.reportingIntervals);
    });
  });

  test('G2-5.1 · un tricycle : positions du chauffeur en service, trames VEHICLE_POSITION pour les quatre rôles du back-office, refusées au passager et au chauffeur, dernier relevé lu par la route de flotte [L1-TRK-01, ADR 0043 et 0044, websocket.md 3.1]', async ({
    scene,
  }, testInfo) => {
    const admin = scene.client('admin-test');
    const { parametres } = await garantirParametresDeSuivi(admin);

    // Abonnements avant le premier envoi : le courtier ne rejoue rien.
    const admises = await Promise.all(
      ROLES_ADMIS.map(async (compte) => {
        const session = await scene.ouvrirStomp(compte);
        await session.abonner(FLEET_POSITIONS);
        return { compte, session };
      }),
    );
    const { identite, api, service } = await scene.chauffeur();
    await attendreAgeDuService(service);

    const lot1 = construirePoints(
      scene.decor.depart.point,
      instantsEspaces(Date.now() - 100, 3, 400, debutDuService(service)),
    );
    const dernier1 = lot1[lot1.length - 1] as PointPosition;

    await test.step('Étape 2 : le chauffeur envoie trois points ; le lot est accepté, rappelle les cadences en vigueur', async () => {
      const envoi = await api.envoyerPositions(service.id, lot1);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.corps.acceptedCount).toBe(3);
      expect(envoi.corps.offDutyCount).toBe(0);
      expect(envoi.corps.duplicateCount).toBe(0);
      expect(envoi.corps.rejected).toEqual([]);
      expect(envoi.corps.reportingIntervals).toEqual(parametres.reportingIntervals);
    });

    await test.step('Étape 3 : un message VEHICLE_POSITION par véhicule, avec le point le plus récent du lot, pour chaque rôle admis, en moins de 10 s', async () => {
      for (const { compte, session } of admises) {
        const trame = await trameAttendue(session, identite.vehicleId, dernier1.recordedAt);
        expect(trame.destination, compte).toBe(FLEET_POSITIONS);
        const d = donnees(trame);
        expect(d.driverId, compte).toBe(identite.driverId);
        expect(d.shiftId, compte).toBe(service.id);
        expect(d.availability, compte).toBe('AVAILABLE');
        expect(d.currentRideId ?? null, compte).toBeNull();
        expect(d.position.source, compte).toBe('TABLET');
        expect(d.position.point.lat).toBeCloseTo(dernier1.point.lat, 6);
        expect(d.position.point.lng).toBeCloseTo(dernier1.point.lng, 6);
        expect(d.position.speedMetersPerSecond).toBe(4.5);
        expect(d.position.headingDegrees).toBe(90);
        expect(d.position.accuracyMeters).toBe(8);
        expect(d.receivedAt, compte).toBeTruthy();
        // Minimisation (websocket.md 3.1) : ni plaque, ni prénom, ni nom du chauffeur dans le message.
        const brut = JSON.stringify(trame.data);
        for (const interdit of ['plateNumber', 'firstName', 'lastName', 'silent']) {
          expect.soft(brut.includes(`"${interdit}"`), `${compte} : « ${interdit} » absent du message`).toBe(false);
        }
        for (const objet of ['vehicle', 'driver']) {
          expect.soft(Object.keys(d), `${compte} : objet « ${objet} » absent du message`).not.toContain(objet);
        }

        // Un seul message pour ce lot (un par véhicule), même s'il portait trois points.
        const duLot = session.messages.filter(
          (m) => m.type === 'VEHICLE_POSITION' && m.data['vehicleId'] === identite.vehicleId,
        );
        expect(duLot.length, `${compte} : messages du véhicule pour le lot`).toBe(1);

        // Écart entre l'heure de mesure et la réception par le client d'essai (L1-TRK-01 : moins de 10 s).
        const ecart = ecartMs(d.position.recordedAt, trame.recuA);
        testInfo.annotations.push({ type: `ecart-mesure-reception-${compte}`, description: `${ecart} ms` });
        expect(ecart, `${compte} : écart mesure-réception`).toBeLessThan(10_000);
      }
    });

    await test.step('Étape 3 (suite) : le dernier relevé lu par la route de flotte est celui du dernier point, avec le chauffeur et le service', async () => {
      const etat = etatDuVehicule(await scene.operateur.lireEtatVehicule(identite.vehicleId));
      expect(etat.vehicle.id).toBe(identite.vehicleId);
      expect(etat.availability).toBe('AVAILABLE');
      expect(etat.shiftId).toBe(service.id);
      expect(etat.driver?.id).toBe(identite.driverId);
      expect(etat.driver?.firstName).toBeTruthy();
      expect(etat.currentRideId ?? null).toBeNull();
      expect(etat.silent).toBe(false);
      expect(etat.lastPosition).toBeTruthy();
      expect(memeInstant((etat.lastPosition as PointPosition).recordedAt, dernier1.recordedAt)).toBe(true);
      expect((etat.lastPosition as PointPosition).point.lat).toBeCloseTo(dernier1.point.lat, 6);
      expect((etat.lastPosition as PointPosition).point.lng).toBeCloseTo(dernier1.point.lng, 6);
      expect(etat.receivedAt).toBeTruthy();

      // La même vue dans la liste de la flotte, pour chaque rôle admis.
      for (const compte of ROLES_ADMIS) {
        const flotte = await scene.client(compte).lireFlotte();
        expect(flotte.statut, `${compte} : ${JSON.stringify(flotte.corps)}`).toBe(200);
        const ligne = flotte.corps.items.find((e) => e.vehicle.id === identite.vehicleId);
        expect(ligne, `${compte} : le véhicule est dans la flotte`).toBeDefined();
        expect(memeInstant((ligne?.lastPosition as PointPosition).recordedAt, dernier1.recordedAt)).toBe(true);
      }
    });

    await test.step('Étape 3 (suite) : un second lot, plus récent, met à jour la position ; les rôles admis reçoivent la nouvelle trame', async () => {
      const lot2 = construirePoints(scene.decor.arrivee.point, [Date.now() - 100]);
      const point2 = lot2[0] as PointPosition;
      const envoi = await api.envoyerPositions(service.id, lot2);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.corps.acceptedCount).toBe(1);
      for (const { compte, session } of admises) {
        const trame = await trameAttendue(session, identite.vehicleId, point2.recordedAt);
        expect(donnees(trame).position.point.lat, compte).toBeCloseTo(point2.point.lat, 6);
      }
      const etat = etatDuVehicule(await scene.operateur.lireEtatVehicule(identite.vehicleId));
      expect(memeInstant((etat.lastPosition as PointPosition).recordedAt, point2.recordedAt)).toBe(true);
    });

    await test.step('Rôles refusés : le chauffeur et le passager reçoivent ERROR FORBIDDEN à l’abonnement, et 403 à la route de flotte', async () => {
      const chauffeur = await scene.ouvrirStompChauffeur();
      await chauffeur.abonner(FLEET_POSITIONS, 250);
      expect((await chauffeur.attendreErreur()).message).toBe('FORBIDDEN');
      expect(chauffeur.messages).toHaveLength(0);

      const passager = await scene.ouvrirStomp('passager-test');
      await passager.abonner(FLEET_POSITIONS, 250);
      expect((await passager.attendreErreur()).message).toBe('FORBIDDEN');
      expect(passager.messages).toHaveLength(0);

      const flotteChauffeur = await api.lireFlotte();
      expect(flotteChauffeur.statut, JSON.stringify(flotteChauffeur.corps)).toBe(403);
      const etatChauffeur = await api.lireEtatVehicule(identite.vehicleId);
      expect(etatChauffeur.statut, JSON.stringify(etatChauffeur.corps)).toBe(403);
      const flottePassager = await scene.client('passager-test').lireFlotte();
      expect(flottePassager.statut, JSON.stringify(flottePassager.corps)).toBe(403);
      const etatPassager = await scene.client('passager-test').lireEtatVehicule(identite.vehicleId);
      expect(etatPassager.statut).toBe(403);
    });
  });

  test('G2-5.1 (refus de l’envoi) · un compte du back-office ne peut pas envoyer de positions ; service inconnu : 404 ; sans service : refusé [contrat submitPositions]', async ({
    scene,
  }) => {
    await garantirParametresDeSuivi(scene.client('admin-test'));
    const { api } = await scene.chauffeurHorsService();
    const points = construirePoints(scene.decor.depart.point, [Date.now() - 1_000]);

    await test.step('Opérateur : 403 (rôles admis : DRIVER et TABLET)', async () => {
      const envoi = await scene.operateur.envoyerPositions(randomUUID(), points);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(403);
    });

    await test.step('Chauffeur, service inconnu : 404 RESOURCE_NOT_FOUND, sans révéler la raison', async () => {
      const envoi = await api.envoyerPositions(randomUUID(), points);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(404);
      expect(envoi.code).toBe('RESOURCE_NOT_FOUND');
    });

    await test.step('Chauffeur, sans service dans le lot : refusé (le contrat rend `shiftId` obligatoire avec le rôle DRIVER)', async () => {
      // Le contrat ne fixe pas le code : on vérifie seulement un refus du client (4xx), jamais un succès ni un 5xx.
      const envoi = await api.envoyerPositions(undefined, points);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBeGreaterThanOrEqual(400);
      expect(envoi.statut).toBeLessThan(500);
    });
  });

  test('G2-5.3 · coupure réseau : lot gardé puis renvoyé, accepté une seule fois, rejeu à clé identique, clé différente, points rejetés avec leur motif, position en direct inchangée [L1-TRK-01, contrat submitPositions]', async ({
    scene,
  }) => {
    const admin = scene.client('admin-test');
    const { parametres } = await garantirParametresDeSuivi(admin);
    const stomp = await scene.ouvrirStomp('operateur-test');
    await stomp.abonner(FLEET_POSITIONS);
    const { identite, api, service } = await scene.chauffeur();
    await attendreAgeDuService(service);

    const maintenant = Date.now();
    const debut = debutDuService(service);
    // Points « récents » envoyés tout de suite, puis points mesurés plus tôt, restés en file pendant la coupure.
    const recents = construirePoints(scene.decor.depart.point, [maintenant - 500, maintenant - 100]);
    const enFile = construirePoints(scene.decor.arrivee.point, instantsEspaces(maintenant - 900, 4, 200, debut));
    const dernierRecent = recents[recents.length - 1] as PointPosition;

    await test.step('Étape 0 : les points récents passent et deviennent la position en direct', async () => {
      const envoi = await api.envoyerPositions(service.id, recents);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.corps.acceptedCount).toBe(2);
      await trameAttendue(stomp, identite.vehicleId, dernierRecent.recordedAt);
    });

    const cle1 = nouvelleCle();
    let reponseInitiale: ResultatLot | undefined;
    await test.step('Étapes 1 et 2 : réseau rétabli, le lot en file est envoyé : accepté, mais pas diffusé comme position en direct (plus ancien que la dernière position)', async () => {
      const envoi = await api.envoyerPositions(service.id, enFile, cle1);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.rejouee).toBe(false);
      expect(envoi.corps.acceptedCount).toBe(4);
      expect(envoi.corps.offDutyCount).toBe(0);
      expect(envoi.corps.duplicateCount).toBe(0);
      expect(envoi.corps.rejected).toEqual([]);
      expect(envoi.corps.reportingIntervals).toEqual(parametres.reportingIntervals);
      reponseInitiale = envoi.corps;

      // websocket.md 3.1 : les points anciens renvoyés après une coupure sont stockés mais pas diffusés.
      await pause(1_500);
      for (const point of enFile) {
        expect(trameDeLInstant(stomp, identite.vehicleId, point.recordedAt), point.recordedAt).toBeUndefined();
      }
      const etat = etatDuVehicule(await scene.operateur.lireEtatVehicule(identite.vehicleId));
      expect(memeInstant((etat.lastPosition as PointPosition).recordedAt, dernierRecent.recordedAt)).toBe(true);
    });

    await test.step('Étape 3a : le même lot, sous la même clé : réponse d’origine, Idempotent-Replayed, rien de plus enregistré', async () => {
      const rejeu = await api.envoyerPositions(service.id, enFile, cle1);
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(200);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps).toEqual(reponseInitiale);
    });

    await test.step('Étape 3b : le même lot, sous une autre clé : aucun point accepté, quatre doublons, sans erreur', async () => {
      const envoi = await api.envoyerPositions(service.id, enFile, nouvelleCle());
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.rejouee).toBe(false);
      expect(envoi.corps.acceptedCount).toBe(0);
      expect(envoi.corps.duplicateCount).toBe(4);
      expect(envoi.corps.rejected).toEqual([]);
    });

    await test.step('Même clé, lot différent : 422 IDEMPOTENCY_KEY_REUSED', async () => {
      const autre = construirePoints(scene.decor.depart.point, [maintenant - 1_000]);
      const envoi = await api.envoyerPositions(service.id, autre, cle1);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(422);
      expect(envoi.code).toBe('IDEMPOTENCY_KEY_REUSED');
    });

    await test.step('Lot mêlé : un doublon, un nouveau point, un point daté du futur (rejeté avec son rang et son motif)', async () => {
      const nouveau = construirePoints(scene.decor.depart.point, [maintenant - 700])[0] as PointPosition;
      const futur = construirePoints(scene.decor.depart.point, [Date.now() + 3_600_000])[0] as PointPosition;
      const lot = [enFile[0] as PointPosition, nouveau, futur];
      const envoi = await api.envoyerPositions(service.id, lot);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.corps.acceptedCount).toBe(1);
      expect(envoi.corps.duplicateCount).toBe(1);
      expect(envoi.corps.rejected).toEqual([{ index: 2, reason: 'TIMESTAMP_IN_FUTURE' }]);
    });

    await test.step('Aucune seconde position en direct pour ces envois, et la dernière position n’a pas bougé', async () => {
      const etat = etatDuVehicule(await scene.operateur.lireEtatVehicule(identite.vehicleId));
      expect(memeInstant((etat.lastPosition as PointPosition).recordedAt, dernierRecent.recordedAt)).toBe(true);
      const diffusees = stomp.messages.filter(
        (m) => m.type === 'VEHICLE_POSITION' && m.data['vehicleId'] === identite.vehicleId,
      );
      expect(diffusees).toHaveLength(1);
    });
  });

  test('G2-5.3 (lot trop grand) · taille maximale paramétrée : 422 POSITION_BATCH_TOO_LARGE, rien d’enregistré, puis les mêmes points en lots plus petits sous de nouvelles clés [contrat submitPositions]', async ({
    scene,
  }) => {
    const { parametres } = await garantirParametresDeSuivi(scene.client('admin-test'));
    const max = parametres.maxBatchSize;
    test.skip(max > 200, `Taille maximale d’un lot de ${max} : trop grande pour un essai (valeur saisie hors scénario).`);
    const { api, service } = await scene.chauffeur();
    await attendreAgeDuService(service);
    const debut = debutDuService(service);

    // max + 1 points distincts, mesurés juste après le début du service (tous dans sa période, tous passés).
    const instants = Array.from({ length: max + 1 }, (_, rang) => debut + 1 + rang * 5);
    const points = construirePoints(scene.decor.depart.point, instants);
    const cle = nouvelleCle();

    await test.step('Un lot d’un point de plus que le maximum est refusé en entier', async () => {
      const envoi = await api.envoyerPositions(service.id, points, cle);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(422);
      expect(envoi.code).toBe('POSITION_BATCH_TOO_LARGE');
    });

    await test.step('Le rejeu à clé identique rend le même refus (erreur métier mémorisée avec la clé)', async () => {
      const rejeu = await api.envoyerPositions(service.id, points, cle);
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(422);
      expect(rejeu.code).toBe('POSITION_BATCH_TOO_LARGE');
      expect.soft(rejeu.rejouee, 'Idempotent-Replayed sur un refus mémorisé').toBe(true);
    });

    await test.step('Un lot de la taille maximale exactement passe, le point restant passe dans un second lot : rien n’avait été enregistré par le refus', async () => {
      const premier = await api.envoyerPositions(service.id, points.slice(0, max), nouvelleCle());
      expect(premier.statut, JSON.stringify(premier.corps)).toBe(200);
      expect(premier.corps.acceptedCount).toBe(max);
      expect(premier.corps.duplicateCount).toBe(0);
      const second = await api.envoyerPositions(service.id, points.slice(max), nouvelleCle());
      expect(second.statut, JSON.stringify(second.corps)).toBe(200);
      expect(second.corps.acceptedCount).toBe(1);
      expect(second.corps.duplicateCount).toBe(0);
    });
  });

  test('G2-5.4 · hors service : les points de service restés en file sont acceptés après la fermeture, un point mesuré hors service est refusé, la position en direct reste celle du dernier service [ADR 0043, 0064, 0065, contrat submitPositions]', async ({
    scene,
  }) => {
    await garantirParametresDeSuivi(scene.client('admin-test'));
    const stomp = await scene.ouvrirStomp('operateur-test');
    await stomp.abonner(FLEET_POSITIONS);
    const { identite, api, service } = await scene.chauffeur();
    await attendreAgeDuService(service);

    const avant = construirePoints(scene.decor.depart.point, [Date.now() - 900, Date.now() - 500]);
    const dernierAvant = avant[avant.length - 1] as PointPosition;
    let enFile: PointPosition[] = [];
    let recap: { endedAt: string; cashHandoverId: string | null } | undefined;

    await test.step('Préparation : deux points envoyés en service, puis deux points mesurés en service, gardés sur le téléphone', async () => {
      const envoi = await api.envoyerPositions(service.id, avant);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.corps.acceptedCount).toBe(2);
      await trameAttendue(stomp, identite.vehicleId, dernierAvant.recordedAt);

      const t = Date.now();
      enFile = construirePoints(scene.decor.arrivee.point, [t - 150, t - 100]);
    });
    const dernierEnFile = enFile[enFile.length - 1] as PointPosition;

    await test.step('Étape 1 : le service est fermé', async () => {
      const fermeture = await api.fermerService(service.id, service.startOdometerKm);
      expect(fermeture.statut, JSON.stringify(fermeture.corps)).toBe(200);
      expect(fermeture.corps.shift.endedAt).toBeTruthy();
      recap = {
        endedAt: fermeture.corps.shift.endedAt as string,
        cashHandoverId: fermeture.corps.cashHandoverId,
      };
      // Les points gardés ont été mesurés avant la fermeture.
      expect(Date.parse(recap.endedAt)).toBeGreaterThan(Date.parse(dernierEnFile.recordedAt));
    });

    await test.step('Étape 2 : le véhicule est hors service, il garde la dernière position de son dernier service (ADR 0043, point 1)', async () => {
      const etat = etatDuVehicule(await scene.operateur.lireEtatVehicule(identite.vehicleId));
      expect(etat.availability).toBe('OFF_DUTY');
      expect(etat.shiftId ?? null).toBeNull();
      expect(etat.driver ?? null).toBeNull();
      expect(memeInstant((etat.lastPosition as PointPosition).recordedAt, dernierAvant.recordedAt)).toBe(true);
    });

    await test.step('Étape 3 : après la fermeture, les points mesurés pendant le service sont acceptés (le critère est l’heure de la mesure, ADR 0065 décision 1)', async () => {
      const envoi = await api.envoyerPositions(service.id, enFile);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.corps.acceptedCount).toBe(2);
      expect(envoi.corps.offDutyCount).toBe(0);
      expect(envoi.corps.rejected).toEqual([]);

      // websocket.md 3.1 : message `OFF_DUTY`, plus récent que la dernière position en service connue.
      const trame = await trameAttendue(stomp, identite.vehicleId, dernierEnFile.recordedAt);
      const d = donnees(trame);
      expect(d.availability).toBe('OFF_DUTY');
      expect(d.driverId ?? null).toBeNull();
      expect(d.shiftId ?? null).toBeNull();
      expect(d.currentRideId ?? null).toBeNull();

      const etat = etatDuVehicule(await scene.operateur.lireEtatVehicule(identite.vehicleId));
      expect(etat.availability).toBe('OFF_DUTY');
      expect(memeInstant((etat.lastPosition as PointPosition).recordedAt, dernierEnFile.recordedAt)).toBe(true);
    });

    await test.step('Étape 4 : un point mesuré après la fermeture est rejeté (OUTSIDE_SHIFT_PERIOD), non conservé, non diffusé', async () => {
      const finDeService = Date.parse((recap as { endedAt: string }).endedAt);
      const reste = finDeService + 1_200 - Date.now();
      if (reste > 0) {
        await pause(reste);
      }
      const horsService = construirePoints(scene.decor.depart.point, [Date.now() - 300]);
      expect(Date.parse((horsService[0] as PointPosition).recordedAt)).toBeGreaterThan(finDeService);
      const envoi = await api.envoyerPositions(service.id, horsService);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.corps.acceptedCount).toBe(0);
      expect(envoi.corps.offDutyCount).toBe(0);
      expect(envoi.corps.rejected).toEqual([{ index: 0, reason: 'OUTSIDE_SHIFT_PERIOD' }]);

      await pause(1_500);
      expect(trameDeLInstant(stomp, identite.vehicleId, (horsService[0] as PointPosition).recordedAt)).toBeUndefined();
      const etat = etatDuVehicule(await scene.operateur.lireEtatVehicule(identite.vehicleId));
      expect(memeInstant((etat.lastPosition as PointPosition).recordedAt, dernierEnFile.recordedAt)).toBe(true);
    });

    // Nettoyage : la remise du service sans course (montant nul) est validée, comme dans les scénarios de caisse.
    if (recap?.cashHandoverId) {
      await scene.client('gestionnaire-test').validerRemise(recap.cashHandoverId, 0);
    }
  });
});
