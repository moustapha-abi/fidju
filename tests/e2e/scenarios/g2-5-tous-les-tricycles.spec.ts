import { type Alerte, type ClientApi, type EtatVehicule, type ParametresSuivi, type PointPosition } from '../outils/api';
import { pause } from '../outils/attente';
import { attendreStatutCourse } from '../outils/attribution';
import { lireConfig } from '../outils/config';
import { expect, test, type SceneChauffeur } from '../outils/fixtures';
import { FICHES_DE_LA_FLOTTE, planDesEnvois, TAILLE_DE_LA_FLOTTE } from '../outils/flotte';
import { viderCacheJetons } from '../outils/jetons';
import { construirePoints, garantirParametresDeSuivi, memeInstant } from '../outils/positions';
import { type SessionStomp } from '../outils/stomp';
import {
  alerteDeLaTrame,
  attendreAgeDuService,
  attendreMiseAJour,
  attenteMaxDeDetectionMs,
  fixerDelaiDeTabletteSilencieuse,
  TOPIC_ALERTES,
} from '../outils/tablette-silencieuse';

/**
 * Critère de sortie G2 n° 5, « les 8 tricycles remontent leur position pendant tout le service » : G2-5.2, partie API et
 * STOMP (catalogue `tests/e2e/README.md`, section 4 ; section 6.27). Huit services ouverts en même temps, positions aux
 * cadences en vigueur, dont un tricycle en course. Le délai de la tablette silencieuse est ramené juste au-dessus de la
 * cadence au repos, pour que l'absence d'alerte ait un sens, puis remis. En fin de service un seul tricycle se tait :
 * son alerte prouve que la détection tournait, et qu'elle ne vise que lui.
 *
 * Non joué : la carte (lisibilité, captures), les téléphones réels et le terrain (G2-5.6).
 */

const FLEET_POSITIONS = '/topic/fleet/positions';
/** Périodes au repos couvertes par le service d'essai : 90 s avec les cadences d'essai (30 s au repos, 10 s en course). */
const PERIODES_AU_REPOS = 3;
/** Au-delà, le service d'essai serait trop long pour la CI : le scénario se saute avec son motif. */
const CADENCE_AU_REPOS_MAX_SECONDES = 60;
/** Marge du délai de tablette silencieuse au-dessus de la cadence au repos. */
const MARGE_DU_DELAI_SECONDES = 15;
/** Rang (à partir de 0) du tricycle en course, et de celui qui se tait à la fin. */
const RANG_EN_COURSE = 0;
const RANG_QUI_SE_TAIT = TAILLE_DE_LA_FLOTTE - 1;

/** Positions acceptées, par rang de tricycle, dans l’ordre d’envoi. */
type Envois = Map<number, PointPosition[]>;

/** Paramètres à remettre tant que le délai d'essai peut être en vigueur. */
let aRemettre: { admin: ClientApi; parametres: ParametresSuivi } | undefined;

/** Remet le délai d'avant l'essai. Sans effet après un succès ; une remise sans `200` fait échouer le test. */
async function remettreLeDelai(): Promise<void> {
  if (!aRemettre) {
    return;
  }
  const { admin, parametres } = aRemettre;
  let issue: number | string;
  try {
    issue = (await admin.modifierParametresSuivi(parametres)).statut;
  } catch (erreur) {
    issue = erreur instanceof Error ? erreur.message : 'erreur inconnue';
  }
  if (issue === 200) {
    aRemettre = undefined;
    return;
  }
  const description = `délai de tablette silencieuse non remis à ${parametres.silentTabletThresholdSeconds} s (updateTrackingSettings : ${issue})`;
  test.info().annotations.push({ type: 'delai-non-remis', description });
  expect.soft(issue, description).toBe(200);
}

test.describe('Critère 5 — les huit tricycles ensemble', () => {
  // Tourne aussi quand le test dépasse son délai, ce qu'un `finally` dans le test ne garantit pas.
  test.afterEach(async () => {
    await remettreLeDelai();
  });

  test('G2-5.2 · huit services ouverts, positions aux cadences en vigueur : huit repères à jour, aucun grisé ni alerte parasite ; un seul tricycle qui se tait est le seul signalé [L1-TRK-01, L1-TRK-02, ADR 0061]', async ({
    scene,
  }, testInfo) => {
    const config = lireConfig();
    const admin = scene.client('admin-test');
    const { parametres } = await garantirParametresDeSuivi(admin, config);
    const cadences = parametres.reportingIntervals;
    test.skip(
      cadences.idleSeconds > CADENCE_AU_REPOS_MAX_SECONDES || cadences.idleSeconds < cadences.onRideSeconds,
      `Cadences en vigueur (${cadences.idleSeconds} s au repos, ${cadences.onRideSeconds} s en course) : hors de ce que ce service d’essai sait jouer.`,
    );
    const delaiSilenceSecondes = cadences.idleSeconds + MARGE_DU_DELAI_SECONDES;
    const plan = planDesEnvois(cadences, TAILLE_DE_LA_FLOTTE, RANG_EN_COURSE, PERIODES_AU_REPOS);
    const dureeDuServiceMs = (plan.pas.length - 1) * plan.pasSecondes * 1000;
    const attenteAlerteMs = attenteMaxDeDetectionMs(delaiSilenceSecondes, config);
    // Préparation de huit chauffeurs, service d'essai, attente de l'alerte témoin.
    test.setTimeout(120_000 + dureeDuServiceMs + attenteAlerteMs);
    testInfo.annotations.push({
      type: 'service-d-essai',
      description: `${dureeDuServiceMs / 1000} s ; repos ${cadences.idleSeconds} s, course ${cadences.onRideSeconds} s ; délai de silence ${delaiSilenceSecondes} s`,
    });

    const flotte: SceneChauffeur[] = [];
    for (const fiche of FICHES_DE_LA_FLOTTE) {
      flotte.push(await scene.chauffeurDeFlotte(fiche));
    }
    const vehicules = flotte.map((membre) => membre.identite.vehicleId);
    expect(new Set(vehicules).size, 'huit véhicules distincts').toBe(TAILLE_DE_LA_FLOTTE);

    // La course est créée et attribuée avant tout envoi de position : sans position, aucun tricycle n'est candidat.
    const enCourse = flotte[RANG_EN_COURSE] as SceneChauffeur;
    const { course } = await scene.creerCourse();
    await test.step('Préalable : un tricycle en course (attribution manuelle, arrivée, démarrage)', async () => {
      // La course est rendue en RECHERCHE ; le cœur la bascule chez l'opérateur après la création, sans la faire attendre.
      await attendreStatutCourse(scene.operateur, course.id, 'DISPATCH_OPERATEUR');
      const attribution = await scene.operateur.attribuerCourse(course.id, enCourse.identite.driverId);
      expect(attribution.statut, JSON.stringify(attribution.corps)).toBe(200);
      const arrivee = await enCourse.api.signalerArrivee(course.id);
      expect(arrivee.statut, JSON.stringify(arrivee.corps)).toBe(200);
      const depart = await enCourse.api.demarrerCourse(course.id);
      expect(depart.statut, JSON.stringify(depart.corps)).toBe(200);
      expect(depart.corps.status).toBe('EN_COURSE');
    });

    const debuts: number[] = [];
    for (const { service } of flotte) {
      debuts.push(await attendreAgeDuService(service));
    }

    // Jetons neufs avant les abonnements : la session STOMP est fermée à l'expiration du jeton (300 s en développement).
    viderCacheJetons();
    const positions = await scene.ouvrirStomp('operateur-test');
    await positions.abonner(FLEET_POSITIONS);
    const alertes = await scene.ouvrirStomp('gestionnaire-test');
    await alertes.abonner(TOPIC_ALERTES);

    const envois: Envois = new Map();
    const envoyer = async (rang: number): Promise<void> => {
      const { api, service } = flotte[rang] as SceneChauffeur;
      // Un lieu par tricycle, à une vingtaine de mètres du voisin, qui avance d'un envoi à l'autre.
      const precedents = envois.get(rang) ?? [];
      const lieu = {
        lat: scene.decor.depart.point.lat + rang * 0.0002,
        lng: scene.decor.depart.point.lng + precedents.length * 0.00002,
      };
      const lot = construirePoints(lieu, [Math.max(Date.now() - 100, debuts[rang] as number)]);
      const reponse = await api.envoyerPositions(service.id, lot);
      expect(reponse.statut, `tricycle ${rang + 1} : ${JSON.stringify(reponse.corps)}`).toBe(200);
      expect(reponse.corps.acceptedCount, `tricycle ${rang + 1}`).toBe(1);
      expect(reponse.corps.rejected, `tricycle ${rang + 1}`).toEqual([]);
      envois.set(rang, [...precedents, lot[0] as PointPosition]);
    };

    const alertesSilence = (rang: number): Alerte[] =>
      alertes.messages
        .map(alerteDeLaTrame)
        .filter(
          (alerte): alerte is Alerte =>
            alerte?.type === 'TABLET_SILENT' && alerte.shiftId === (flotte[rang] as SceneChauffeur).service.id,
        );

    const controlerLaFlotte = async (moment: string): Promise<void> => {
      const vue = await scene.operateur.lireFlotte();
      expect(vue.statut, JSON.stringify(vue.corps)).toBe(200);
      for (let rang = 0; rang < TAILLE_DE_LA_FLOTTE; rang++) {
        const repere = vue.corps.items.find((e: EtatVehicule) => e.vehicle.id === vehicules[rang]);
        const libelle = `${moment}, tricycle ${rang + 1}`;
        expect(repere, `${libelle} : présent sur la flotte`).toBeDefined();
        expect(repere?.availability, libelle).toBe(rang === RANG_EN_COURSE ? 'ON_RIDE' : 'AVAILABLE');
        expect(repere?.shiftId, libelle).toBe((flotte[rang] as SceneChauffeur).service.id);
        expect(repere?.silent, `${libelle} : non grisé`).toBe(false);
        const derniere = envois.get(rang)?.at(-1) as PointPosition;
        expect(
          memeInstant((repere?.lastPosition as PointPosition).recordedAt, derniere.recordedAt),
          `${libelle} : dernière position envoyée`,
        ).toBe(true);
      }
    };

    // Premier envoi des huit avant de raccourcir le délai : aucun service n'est alors sans position.
    const debutDuPlan = Date.now();
    for (const rang of plan.pas[0] as number[]) {
      await envoyer(rang);
    }
    // Enregistré avant l'écriture : un dépassement pendant celle-ci laisse de quoi remettre.
    aRemettre = { admin, parametres };
    await fixerDelaiDeTabletteSilencieuse(admin, delaiSilenceSecondes, config);
    try {
      await test.step('Début du service : huit repères', async () => {
        await controlerLaFlotte('début');
      });

      await test.step('Pendant le service : chaque tricycle envoie à sa cadence, la flotte reste à jour', async () => {
        const milieu = Math.floor(plan.pas.length / 2);
        for (let numero = 1; numero < plan.pas.length; numero++) {
          await pause(Math.max(0, debutDuPlan + numero * plan.pasSecondes * 1000 - Date.now()));
          for (const rang of plan.pas[numero] as number[]) {
            await envoyer(rang);
          }
          if (numero === milieu) {
            await controlerLaFlotte('milieu');
          }
        }
        await controlerLaFlotte('fin');
      });

      await test.step('Comptage des trames : une par position envoyée, pour chaque tricycle', async () => {
        for (let rang = 0; rang < TAILLE_DE_LA_FLOTTE; rang++) {
          for (const point of envois.get(rang) as PointPosition[]) {
            await attendreTrame(positions, vehicules[rang] as string, point.recordedAt);
          }
        }
        testInfo.annotations.push({
          type: 'positions-envoyees',
          description: flotte.map((_, rang) => `tricycle ${rang + 1} : ${envois.get(rang)?.length}`).join(' ; '),
        });
      });

      await test.step('Aucune alerte TABLET_SILENT parasite pendant le service', async () => {
        for (let rang = 0; rang < TAILLE_DE_LA_FLOTTE; rang++) {
          expect(alertesSilence(rang), `tricycle ${rang + 1}`).toEqual([]);
        }
      });

      await test.step('Témoin : un seul tricycle se tait, seul lui est signalé et grisé', async () => {
        const autres = vehicules.map((_, rang) => rang).filter((rang) => rang !== RANG_QUI_SE_TAIT);
        const limite = Date.now() + attenteAlerteMs;
        let prochainEnvoi = Date.now();
        while (alertesSilence(RANG_QUI_SE_TAIT).length === 0 && Date.now() < limite) {
          if (Date.now() >= prochainEnvoi) {
            prochainEnvoi = Date.now() + plan.pasSecondes * 1000;
            for (const rang of autres) {
              await envoyer(rang);
            }
          }
          await pause(500);
        }
        const alerte = alertesSilence(RANG_QUI_SE_TAIT)[0];
        expect(alerte, `alerte TABLET_SILENT du tricycle ${RANG_QUI_SE_TAIT + 1}`).toBeDefined();
        expect(alerte?.vehicle?.id).toBe(vehicules[RANG_QUI_SE_TAIT]);

        const vue = await scene.operateur.lireFlotte();
        expect(vue.statut).toBe(200);
        for (let rang = 0; rang < TAILLE_DE_LA_FLOTTE; rang++) {
          const repere = vue.corps.items.find((e: EtatVehicule) => e.vehicle.id === vehicules[rang]);
          expect(repere?.silent, `tricycle ${rang + 1}`).toBe(rang === RANG_QUI_SE_TAIT);
          if (rang !== RANG_QUI_SE_TAIT) {
            expect(alertesSilence(rang), `tricycle ${rang + 1}`).toEqual([]);
          }
        }

        // Le tricycle reprend : son alerte se ferme, la base ne garde pas d'alerte ouverte.
        await envoyer(RANG_QUI_SE_TAIT);
        await attendreMiseAJour(alertes, (alerte as Alerte).id, 'RESOLVED');
      });
    } finally {
      await remettreLeDelai();
    }

    expect(positions.erreurs, 'session des positions sans trame ERROR').toEqual([]);
    expect(alertes.erreurs, 'session des alertes sans trame ERROR').toEqual([]);
  });
});

/** Attend la trame `VEHICLE_POSITION` du véhicule pour la mesure donnée. */
async function attendreTrame(session: SessionStomp, vehicleId: string, recordedAt: string): Promise<void> {
  await session.attendreMessage(
    `VEHICLE_POSITION du véhicule ${vehicleId} pour la mesure de ${recordedAt}`,
    (m) =>
      m.type === 'VEHICLE_POSITION' &&
      m.data['vehicleId'] === vehicleId &&
      memeInstant((m.data['position'] as PointPosition).recordedAt, recordedAt),
  );
}
