import { type Alerte, type PointPosition } from '../outils/api';
import { pause } from '../outils/attente';
import { lireConfig } from '../outils/config';
import { expect, test } from '../outils/fixtures';
import { construirePoints, ecartMs, instantsEspaces, memeInstant } from '../outils/positions';
import { type SessionStomp } from '../outils/stomp';
import {
  alerteDeLaTrame,
  attendreAgeDuService,
  attendreAlerteSilencieuse,
  attendreMiseAJour,
  attenteMaxDeDetectionMs,
  DELAI_D_ESSAI_SECONDES,
  fixerDelaiDeTabletteSilencieuse,
  TOPIC_ALERTES,
  tramesDeLAlerte,
} from '../outils/tablette-silencieuse';

/**
 * Critère de sortie G2 n° 6 : tablette éteinte ou déconnectée, alerte au gestionnaire (catalogue
 * `tests/e2e/README.md`, section 4). Partie API et STOMP seulement, avec un seul tricycle (le chauffeur de test du
 * préalable P2) : le téléphone réel éteint ou en mode avion (G2-6.5) n'est pas joué ici (section 6.13 du README).
 * G2-6.4 (délai jamais saisi) est dans `00-base-neuve.spec.ts`, qui doit passer avant tout test qui saisit les
 * paramètres de suivi.
 *
 * Les scénarios fixent `silentTabletThresholdSeconds` à une valeur d'essai courte (`DELAI_D_ESSAI_SECONDES`) le temps
 * du test, puis remettent le délai d'avant. Le silence est réel : aucune position n'est envoyée, et le test attend la
 * passe de détection du cœur (pause de 30 s par défaut, `FIDJU_E2E_SILENT_CHECK_SECONDS` si la pile la règle autrement).
 *
 * Preuves : JRN-API (opérateur, autres comptes, chauffeur) et TRAMES (`/topic/alerts`).
 */

const COMPTES_ADMIS = ['operateur-test', 'gestionnaire-test', 'support-test', 'admin-test'] as const;
type CompteAdmis = (typeof COMPTES_ADMIS)[number];

/** Durée maximale d'un test qui attend une détection : section 6.13 du README. */
const DELAI_DU_TEST_MS = 240_000;

interface SessionDeCompte {
  compte: CompteAdmis;
  session: SessionStomp;
}

function sessionDe(sessions: SessionDeCompte[], compte: CompteAdmis): SessionStomp {
  const trouvee = sessions.find((s) => s.compte === compte);
  if (!trouvee) {
    throw new Error(`Aucune session STOMP pour ${compte}.`);
  }
  return trouvee.session;
}

test.describe('Critère 6 — tablette silencieuse', () => {
  test('G2-6.1 et G2-6.2 · silence pendant un service : alerte TABLET_SILENT avec la dernière position, vue par les quatre rôles ; un doublon ne la ferme pas ; le retour des positions la ferme [L1-TRK-02, contrat 3.18.0, websocket.md 3.3]', async ({
    scene,
  }, testInfo) => {
    test.setTimeout(DELAI_DU_TEST_MS);
    const config = lireConfig();
    const attente = attenteMaxDeDetectionMs(DELAI_D_ESSAI_SECONDES, config);
    const seuilMs = DELAI_D_ESSAI_SECONDES * 1_000;

    // Abonnements avant tout envoi : le courtier ne rejoue rien.
    const sessions: SessionDeCompte[] = await Promise.all(
      COMPTES_ADMIS.map(async (compte) => {
        const session = await scene.ouvrirStomp(compte);
        await session.abonner(TOPIC_ALERTES);
        return { compte, session };
      }),
    );
    const gestionnaire = sessionDe(sessions, 'gestionnaire-test');
    const { identite, api, service } = await scene.chauffeur();
    const debutDuService = await attendreAgeDuService(service);

    const reglage = await fixerDelaiDeTabletteSilencieuse(scene.client('admin-test'), DELAI_D_ESSAI_SECONDES, config);
    testInfo.annotations.push({
      type: 'delai-avant-l-essai',
      description: `${reglage.avant.silentTabletThresholdSeconds} s (remis en fin d'essai)`,
    });

    try {
      const lot = construirePoints(scene.decor.depart.point, instantsEspaces(Date.now() - 100, 3, 400, debutDuService));
      const dernier = lot[lot.length - 1] as PointPosition;
      let derniereReception = '';
      let alerte: Alerte | undefined;

      await test.step('Préparation : le chauffeur envoie quelques positions ; le véhicule n’est pas silencieux', async () => {
        const envoi = await api.envoyerPositions(service.id, lot);
        expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
        expect(envoi.corps.acceptedCount).toBe(3);
        const etat = await scene.operateur.lireEtatVehicule(identite.vehicleId);
        expect(etat.statut, JSON.stringify(etat.corps)).toBe(200);
        expect(etat.corps.silent).toBe(false);
        expect(etat.corps.receivedAt, 'getLatestVehiclePosition doit rendre receivedAt').toBeTruthy();
        derniereReception = etat.corps.receivedAt as string;
      });

      await test.step('Étapes 2 et 3 : le chauffeur se tait ; après le délai saisi et la pause de détection, ALERT_RAISED arrive sur /topic/alerts avec la dernière position connue', async () => {
        const trame = await attendreAlerteSilencieuse(gestionnaire, identite.vehicleId, service.id, attente);
        expect(trame.destination).toBe(TOPIC_ALERTES);
        expect(trame.type).toBe('ALERT_RAISED');
        alerte = alerteDeLaTrame(trame) as Alerte;
        testInfo.annotations.push({
          type: 'attente-de-l-alerte',
          description: `${ecartMs(derniereReception, trame.recuA)} ms entre la dernière réception et la trame`,
        });

        expect(alerte.type).toBe('TABLET_SILENT');
        expect(alerte.status).toBe('OPEN');
        expect(alerte.vehicle?.id).toBe(identite.vehicleId);
        expect(alerte.driver?.id).toBe(identite.driverId);
        expect(alerte.shiftId).toBe(service.id);
        expect(alerte.rideId ?? null).toBeNull();
        expect(alerte.raisedBy ?? null).toBeNull();
        expect(alerte.passenger ?? null, 'passenger est réservé aux alertes SAFETY').toBeNull();
        expect(alerte.acknowledgedAt ?? null).toBeNull();
        expect(alerte.acknowledgedBy ?? null).toBeNull();
        expect(alerte.resolvedAt ?? null).toBeNull();
        // Dernière position connue du service en cours, avec son heure de mesure (websocket.md 3.3).
        expect(alerte.position, 'l’alerte porte la dernière position du service').toBeTruthy();
        expect((alerte.position as PointPosition['point']).lat).toBeCloseTo(dernier.point.lat, 6);
        expect((alerte.position as PointPosition['point']).lng).toBeCloseTo(dernier.point.lng, 6);
        expect(alerte.positionRecordedAt, 'l’alerte porte l’heure de mesure de la position').toBeTruthy();
        expect(memeInstant(alerte.positionRecordedAt as string, dernier.recordedAt)).toBe(true);
        // Le délai est compté depuis la dernière réception par le serveur, et il est dépassé strictement.
        expect(ecartMs(derniereReception, alerte.createdAt), 'createdAt moins la dernière réception').toBeGreaterThanOrEqual(seuilMs);
        expect(ecartMs(derniereReception, trame.recuA)).toBeGreaterThanOrEqual(seuilMs);
      });
      const alerteOuverte = alerte as Alerte;

      await test.step('Les quatre rôles du back-office reçoivent la même alerte, une seule fois', async () => {
        for (const { compte, session } of sessions) {
          const trame = await attendreAlerteSilencieuse(session, identite.vehicleId, service.id, 10_000);
          expect(alerteDeLaTrame(trame)?.id, compte).toBe(alerteOuverte.id);
        }
        await pause(1_000);
        for (const { compte, session } of sessions) {
          expect(tramesDeLAlerte(session, alerteOuverte.id, 'ALERT_RAISED').length, `${compte} : ALERT_RAISED`).toBe(1);
        }
      });

      await test.step('Étape 4 : listAlerts et getAlert rendent l’alerte ouverte ; la flotte signale le véhicule « silencieux »', async () => {
        for (const compte of COMPTES_ADMIS) {
          const client = scene.client(compte);
          const lue = await client.lireAlerte(alerteOuverte.id);
          expect(lue.statut, `${compte} : ${JSON.stringify(lue.corps)}`).toBe(200);
          expect(lue.corps.id, compte).toBe(alerteOuverte.id);
          expect(lue.corps.type, compte).toBe('TABLET_SILENT');
          expect(lue.corps.status, compte).toBe('OPEN');
          expect(lue.corps.passenger ?? null, `${compte} : passenger`).toBeNull();
          expect(lue.corps.shiftId, compte).toBe(service.id);
          expect(memeInstant(lue.corps.positionRecordedAt as string, dernier.recordedAt), compte).toBe(true);

          const liste = await client.listerAlertes({ type: 'TABLET_SILENT', vehicleId: identite.vehicleId });
          expect(liste.statut, `${compte} : ${JSON.stringify(liste.corps)}`).toBe(200);
          const dansLaListe = liste.corps.items.find((a) => a.id === alerteOuverte.id);
          expect(dansLaListe, `${compte} : l’alerte est dans listAlerts`).toBeDefined();
          expect(dansLaListe?.status, compte).toBe('OPEN');
        }
        const ouvertes = await scene.operateur.listerAlertes({ status: 'OPEN', vehicleId: identite.vehicleId });
        expect(ouvertes.statut).toBe(200);
        expect(ouvertes.corps.items.some((a) => a.id === alerteOuverte.id)).toBe(true);

        const etat = await scene.operateur.lireEtatVehicule(identite.vehicleId);
        expect(etat.statut, JSON.stringify(etat.corps)).toBe(200);
        expect(etat.corps.silent).toBe(true);
        const flotte = await scene.operateur.lireFlotte();
        expect(flotte.statut).toBe(200);
        expect(flotte.corps.items.find((e) => e.vehicle.id === identite.vehicleId)?.silent).toBe(true);
      });

      await test.step('G2-6.2 : un lot qui ne contient que des doublons ne ferme pas l’alerte', async () => {
        const envoi = await api.envoyerPositions(service.id, lot);
        expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
        expect(envoi.corps.acceptedCount).toBe(0);
        expect(envoi.corps.duplicateCount).toBe(3);
        await pause(1_500);
        const relue = await scene.operateur.lireAlerte(alerteOuverte.id);
        expect(relue.statut).toBe(200);
        expect(relue.corps.status).toBe('OPEN');
        expect(relue.corps.resolvedAt ?? null).toBeNull();
        expect(tramesDeLAlerte(gestionnaire, alerteOuverte.id, 'ALERT_UPDATED')).toHaveLength(0);
        const etat = await scene.operateur.lireEtatVehicule(identite.vehicleId);
        expect(etat.corps.silent).toBe(true);
      });

      await test.step('G2-6.2 : le chauffeur reprend l’envoi ; l’alerte passe RESOLVED et ALERT_UPDATED est diffusé aux quatre rôles', async () => {
        const nouveau = construirePoints(scene.decor.arrivee.point, [Date.now() - 100]);
        const envoi = await api.envoyerPositions(service.id, nouveau);
        expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
        expect(envoi.corps.acceptedCount).toBe(1);

        for (const { compte, session } of sessions) {
          const trame = await attendreMiseAJour(session, alerteOuverte.id, 'RESOLVED');
          const fermee = alerteDeLaTrame(trame) as Alerte;
          expect(fermee.type, compte).toBe('TABLET_SILENT');
          expect(fermee.passenger ?? null, `${compte} : passenger`).toBeNull();
          expect(fermee.resolvedAt, `${compte} : resolvedAt`).toBeTruthy();
          expect(Date.parse(fermee.resolvedAt as string), compte).toBeGreaterThanOrEqual(Date.parse(fermee.createdAt));
        }
        // Le délai d'essai est remis dès l'alerte fermée : la suite ne doit pas en recréer une.
        await reglage.restaurer();

        const relue = await scene.operateur.lireAlerte(alerteOuverte.id);
        expect(relue.statut).toBe(200);
        expect(relue.corps.status).toBe('RESOLVED');
        expect(relue.corps.resolvedAt).toBeTruthy();
        const ouvertes = await scene.operateur.listerAlertes({ status: 'OPEN', vehicleId: identite.vehicleId });
        expect(ouvertes.corps.items.some((a) => a.id === alerteOuverte.id)).toBe(false);
        const fermees = await scene.operateur.listerAlertes({ status: 'RESOLVED', vehicleId: identite.vehicleId });
        expect(fermees.corps.items.some((a) => a.id === alerteOuverte.id)).toBe(true);
        const etat = await scene.operateur.lireEtatVehicule(identite.vehicleId);
        expect(etat.corps.silent).toBe(false);
      });
    } finally {
      await reglage.restaurer();
    }
  });

  test('G2-6.2 et G2-6.3 · la fermeture du service ne ferme pas l’alerte ; accusé de réception du gestionnaire avec commentaire, second accusé refusé, support et chauffeur refusés ; un nouveau service la ferme au retour des positions [contrat acknowledgeAlert]', async ({
    scene,
  }, testInfo) => {
    test.setTimeout(DELAI_DU_TEST_MS);
    const config = lireConfig();
    const attente = attenteMaxDeDetectionMs(DELAI_D_ESSAI_SECONDES, config);

    const sessions: SessionDeCompte[] = await Promise.all(
      (['operateur-test', 'gestionnaire-test'] as const).map(async (compte) => {
        const session = await scene.ouvrirStomp(compte);
        await session.abonner(TOPIC_ALERTES);
        return { compte, session };
      }),
    );
    const gestionnaire = sessionDe(sessions, 'gestionnaire-test');
    const { identite, api, service } = await scene.chauffeur();
    const debutDuService = await attendreAgeDuService(service);
    const gestionnaireApi = scene.client('gestionnaire-test');

    const reglage = await fixerDelaiDeTabletteSilencieuse(scene.client('admin-test'), DELAI_D_ESSAI_SECONDES, config);
    testInfo.annotations.push({
      type: 'delai-avant-l-essai',
      description: `${reglage.avant.silentTabletThresholdSeconds} s (remis en fin d'essai)`,
    });

    const remises: string[] = [];
    try {
      const lot = construirePoints(scene.decor.depart.point, instantsEspaces(Date.now() - 100, 2, 400, debutDuService));
      const envoi = await api.envoyerPositions(service.id, lot);
      expect(envoi.statut, JSON.stringify(envoi.corps)).toBe(200);
      expect(envoi.corps.acceptedCount).toBe(2);

      const trame = await attendreAlerteSilencieuse(gestionnaire, identite.vehicleId, service.id, attente);
      const alerte = alerteDeLaTrame(trame) as Alerte;
      expect(alerte.status).toBe('OPEN');

      await test.step('G2-6.2 : la fermeture du service ne ferme pas l’alerte', async () => {
        const fermeture = await api.fermerService(service.id, service.startOdometerKm);
        expect(fermeture.statut, JSON.stringify(fermeture.corps)).toBe(200);
        if (fermeture.corps.cashHandoverId) {
          remises.push(fermeture.corps.cashHandoverId);
        }
        // Le délai d'essai n'a plus d'utilité : plus aucun service ouvert à surveiller.
        await reglage.restaurer();

        const relue = await scene.operateur.lireAlerte(alerte.id);
        expect(relue.statut, JSON.stringify(relue.corps)).toBe(200);
        expect(relue.corps.status).toBe('OPEN');
        expect(relue.corps.resolvedAt ?? null).toBeNull();
      });

      await test.step('G2-6.3 : le chauffeur et le passager ne lisent pas l’alerte (403) ; le support, le chauffeur et le passager ne peuvent pas l’accuser (403) ; elle reste OPEN', async () => {
        const lueChauffeur = await api.lireAlerte(alerte.id);
        expect(lueChauffeur.statut, JSON.stringify(lueChauffeur.corps)).toBe(403);
        const passager = scene.client('passager-test');
        const luePassager = await passager.lireAlerte(alerte.id);
        expect(luePassager.statut, JSON.stringify(luePassager.corps)).toBe(403);
        const accusePassager = await passager.accuserAlerte(alerte.id);
        expect(accusePassager.statut, JSON.stringify(accusePassager.corps)).toBe(403);
        const support = await scene.client('support-test').accuserAlerte(alerte.id, 'Essai du support');
        expect(support.statut, JSON.stringify(support.corps)).toBe(403);
        const chauffeur = await api.accuserAlerte(alerte.id);
        expect(chauffeur.statut, JSON.stringify(chauffeur.corps)).toBe(403);
        const relue = await scene.operateur.lireAlerte(alerte.id);
        expect(relue.corps.status).toBe('OPEN');
        expect(relue.corps.acknowledgedAt ?? null).toBeNull();
      });

      const commentaire = 'Chauffeur joint par téléphone, vérification en cours (essai e2e)';
      let accusee: Alerte | undefined;
      await test.step('G2-6.3 : le gestionnaire accuse l’alerte avec un commentaire ; auteur et heure serveur journalisés', async () => {
        const avant = Date.now();
        const accuse = await gestionnaireApi.accuserAlerte(alerte.id, commentaire);
        const apres = Date.now();
        expect(accuse.statut, JSON.stringify(accuse.corps)).toBe(200);
        accusee = accuse.corps;
        expect(accusee.id).toBe(alerte.id);
        expect(accusee.status).toBe('ACKNOWLEDGED');
        expect(accusee.acknowledgementComment).toBe(commentaire);
        expect(accusee.acknowledgedBy?.role).toBe('FLEET_MANAGER');
        expect(accusee.acknowledgedBy?.userId, 'acknowledgedBy.userId').toBeTruthy();
        expect(accusee.acknowledgedAt, 'acknowledgedAt').toBeTruthy();
        // Heure du serveur (même horloge que la machine d'essai sur la pile de développement, tolérance de 5 s).
        const heure = Date.parse(accusee.acknowledgedAt as string);
        expect(heure).toBeGreaterThanOrEqual(avant - 5_000);
        expect(heure).toBeLessThanOrEqual(apres + 5_000);
        expect(accusee.resolvedAt ?? null).toBeNull();

        for (const { compte, session } of sessions) {
          const mise = await attendreMiseAJour(session, alerte.id, 'ACKNOWLEDGED');
          expect(alerteDeLaTrame(mise)?.acknowledgedBy?.role, compte).toBe('FLEET_MANAGER');
          // `passenger` est réservé aux alertes SAFETY : nul aussi dans la trame de l'accusé (L1-QA-01, #510).
          expect(alerteDeLaTrame(mise)?.passenger ?? null, `${compte} : passenger (ACKNOWLEDGED)`).toBeNull();
        }
      });
      const alerteAccusee = accusee as Alerte;

      await test.step('G2-6.3 : un second accusé répond 409 ALERT_ALREADY_ACKNOWLEDGED et ne change rien', async () => {
        const second = await gestionnaireApi.accuserAlerte(alerte.id, 'Second accusé');
        expect(second.statut, JSON.stringify(second.corps)).toBe(409);
        expect(second.code).toBe('ALERT_ALREADY_ACKNOWLEDGED');
        const autreRole = await scene.operateur.accuserAlerte(alerte.id);
        expect(autreRole.statut, JSON.stringify(autreRole.corps)).toBe(409);
        expect(autreRole.code).toBe('ALERT_ALREADY_ACKNOWLEDGED');

        const relue = await scene.operateur.lireAlerte(alerte.id);
        expect(relue.corps.status).toBe('ACKNOWLEDGED');
        expect(relue.corps.acknowledgementComment).toBe(commentaire);
        expect(memeInstant(relue.corps.acknowledgedAt as string, alerteAccusee.acknowledgedAt as string)).toBe(true);
        const accusees = await scene.operateur.listerAlertes({ status: 'ACKNOWLEDGED', vehicleId: identite.vehicleId });
        expect(accusees.corps.items.some((a) => a.id === alerte.id)).toBe(true);
        const ouvertes = await scene.operateur.listerAlertes({ status: 'OPEN', vehicleId: identite.vehicleId });
        expect(ouvertes.corps.items.some((a) => a.id === alerte.id)).toBe(false);
      });

      await test.step('G2-6.2 : un nouveau service du même véhicule, dès sa première position, ferme l’alerte accusée', async () => {
        const ouverture = await api.ouvrirService(service.startOdometerKm);
        expect(ouverture.statut, `openShift : ${JSON.stringify(ouverture.corps)}`).toBe(201);
        const second = ouverture.corps;
        try {
          const debut = await attendreAgeDuService(second);
          const point = construirePoints(scene.decor.depart.point, [Math.max(Date.now() - 100, debut)]);
          const envoiRetour = await api.envoyerPositions(second.id, point);
          expect(envoiRetour.statut, JSON.stringify(envoiRetour.corps)).toBe(200);
          expect(envoiRetour.corps.acceptedCount).toBe(1);
          const mise = await attendreMiseAJour(gestionnaire, alerte.id, 'RESOLVED');
          expect(alerteDeLaTrame(mise)?.resolvedAt).toBeTruthy();
          const relue = await scene.operateur.lireAlerte(alerte.id);
          expect(relue.corps.status).toBe('RESOLVED');
          // L'accusé reste lisible après la fermeture.
          expect(relue.corps.acknowledgementComment).toBe(commentaire);
          const etat = await scene.operateur.lireEtatVehicule(identite.vehicleId);
          expect(etat.corps.silent).toBe(false);
        } finally {
          const fermeture = await api.fermerService(second.id, second.startOdometerKm);
          if (fermeture.statut === 200 && fermeture.corps.cashHandoverId) {
            remises.push(fermeture.corps.cashHandoverId);
          }
        }
      });
    } finally {
      await reglage.restaurer();
      // Nettoyage : les remises de ces services sans course (montant nul) sont validées, comme dans les scénarios de caisse.
      for (const remise of remises) {
        await gestionnaireApi.validerRemise(remise, 0);
      }
    }
  });

  test('G2-6.3 · abonnement à /topic/alerts : admis pour l’opérateur, le gestionnaire, le support et l’administrateur ; refusé au chauffeur et au passager ; listAlerts refusé aux mêmes [websocket.md 3.3 et 4]', async ({
    scene,
  }) => {
    await test.step('Abonnements admis : aucune trame ERROR', async () => {
      const admises = await Promise.all(
        COMPTES_ADMIS.map(async (compte) => {
          const session = await scene.ouvrirStomp(compte);
          await session.abonner(TOPIC_ALERTES, 1_000);
          return { compte, session };
        }),
      );
      for (const { compte, session } of admises) {
        expect(session.erreurs, `${compte} : trames ERROR`).toHaveLength(0);
      }
    });

    await test.step('Abonnements refusés : ERROR FORBIDDEN au chauffeur et au passager', async () => {
      const chauffeur = await scene.ouvrirStompChauffeur();
      await chauffeur.abonner(TOPIC_ALERTES, 250);
      expect((await chauffeur.attendreErreur()).message).toBe('FORBIDDEN');
      expect(chauffeur.messages).toHaveLength(0);

      const passager = await scene.ouvrirStomp('passager-test');
      await passager.abonner(TOPIC_ALERTES, 250);
      expect((await passager.attendreErreur()).message).toBe('FORBIDDEN');
      expect(passager.messages).toHaveLength(0);
    });

    await test.step('listAlerts : 200 pour les quatre rôles du back-office, 403 au chauffeur et au passager', async () => {
      for (const compte of COMPTES_ADMIS) {
        const liste = await scene.client(compte).listerAlertes({ type: 'TABLET_SILENT' });
        expect(liste.statut, `${compte} : ${JSON.stringify(liste.corps)}`).toBe(200);
      }
      const { api } = await scene.chauffeurHorsService();
      const chauffeur = await api.listerAlertes();
      expect(chauffeur.statut, JSON.stringify(chauffeur.corps)).toBe(403);
      const passager = await scene.client('passager-test').listerAlertes();
      expect(passager.statut, JSON.stringify(passager.corps)).toBe(403);
    });
  });
});
