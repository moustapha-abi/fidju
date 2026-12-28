import { nouvelleCle, type ClientApi } from '../outils/api';
import { attendreJusqua, pause } from '../outils/attente';
import { lireConfig } from '../outils/config';
import { commanderEtAttendreOperateur } from '../outils/course-passager';
import { FauxLAfricaMobile } from '../outils/faux-sms';
import { expect, test, type Scene, type SceneChauffeur } from '../outils/fixtures';
import { lireJournalDepuis, tailleJournal } from '../outils/journal-coeur';
import { envoisPush, smsDeSecours } from '../outils/journal-notifications';
import { exigerPileDeDeveloppement } from '../outils/keycloak-admin';

/**
 * Critère de sortie G2 n° 2, notifications des étapes d'une course de l'app : G2-2.13, partie SMS de secours côté API
 * (catalogue `tests/e2e/README.md`, sections 4 et 6.23 ; L1-NOT-01, issue #372).
 *
 * Règle du cœur (`RideStepPush`, `RideStepSms`) : `ACCEPTEE`, `SUR_PLACE` et `TERMINEE` sont poussées aux installations
 * du passager ; quand aucun envoi n'est accepté, `ACCEPTEE` et `SUR_PLACE` seulement passent au SMS de secours, envoyé au
 * numéro du compte dans l'annuaire du cœur.
 *
 * **Limite.** `passager-test` est un compte du royaume de développement sans ligne dans l'annuaire du cœur (seule la
 * connexion par code SMS en crée une) : le cœur décide le SMS de secours, puis n'envoie rien faute de numéro. Ce
 * scénario prouve donc le déclenchement, étape par étape, et l'absence d'envoi ; il ne prouve NI le texte, NI
 * l'expéditeur, NI la remise à la passerelle du SMS de secours.
 *
 * Faux fournisseurs seulement : push `fake` du profil `dev`, SMS vers le bouchon local (`outils/faux-sms.ts`). Aucun
 * compte, client Keycloak ni numéro ajouté. Pile exigée : celle de `.github/workflows/e2e.yml`, avec le journal du cœur
 * (`FIDJU_E2E_JOURNAL_COEUR`).
 *
 * Preuves : JRN-API (passager, opérateur, chauffeur), lignes du journal du cœur (sans numéro, texte ni jeton).
 */

/** Installation d'essai, toujours la même : un essai interrompu la laisse, le passage suivant la retire d'abord. */
const INSTALLATION = 'e2e00000-0000-4000-8000-000000000213';
const APPAREILS = `/api/v1/notifications/devices/${INSTALLATION}`;

/** Attente avant de conclure qu'aucune ligne de plus n'arrive : la notification suit la transition. */
const DELAI_SANS_NOTIFICATION_MS = 3_000;

/** Textes des SMS d'étape du cœur (`notification/sms-messages.properties`) : ils ne doivent pas être journalisés. */
const TEXTES_SMS = [
  'Course acceptee. Votre chauffeur est en route.',
  'Votre tricycle est sur place. Rejoignez-le au point de prise en charge.',
];

interface Releve {
  push: ReturnType<typeof envoisPush>;
  sms: ReturnType<typeof smsDeSecours>;
}

/**
 * Mène une course en espèces de l'app jusqu'à `PAYEE` et contrôle, après chaque transition, le nombre d'envois push et
 * de SMS de secours journalisés pour elle. `secours` : vrai si le passager n'est pas joignable par push.
 */
async function jouerLesEtapes(options: {
  scene: Scene;
  chauffeur: SceneChauffeur;
  passager: ClientApi;
  journal: () => string;
  secours: boolean;
}): Promise<{ rideId: string; releve: Releve }> {
  const { scene, chauffeur, passager, journal, secours } = options;
  const { operateur, decor } = scene;
  const { api, identite } = chauffeur;
  const course = await commanderEtAttendreOperateur({
    passager,
    operateur,
    chauffeur: api,
    decor,
    suivre: scene.suivre,
  });
  const releve = (): Releve => ({ push: envoisPush(journal(), course.id), sms: smsDeSecours(journal(), course.id) });

  /** Attend les lignes attendues, puis vérifie qu'il n'en arrive pas d'autres. */
  const controler = async (etape: string, push: number, statutsSms: string[]): Promise<void> => {
    const sms = secours ? statutsSms : [];
    await attendreJusqua(`${push} envoi(s) push et ${sms.length} SMS de secours après ${etape}`, () => {
      const lu = releve();
      return lu.push.length >= push && lu.sms.length >= sms.length ? true : undefined;
    });
    await pause(DELAI_SANS_NOTIFICATION_MS);
    const lu = releve();
    expect(lu.push.length, `envois push après ${etape}`).toBe(push);
    expect(
      lu.sms.map((ligne) => ligne.statut),
      `SMS de secours après ${etape}`,
    ).toEqual(sms);
  };

  await test.step('RECHERCHE puis DISPATCH_OPERATEUR : ni push ni SMS de secours', async () => {
    await controler('la bascule chez l\'opérateur', 0, []);
  });

  await test.step('ACCEPTEE : un envoi ; rejeu de l\'attribution : rien de plus', async () => {
    const cle = nouvelleCle();
    const attribution = await operateur.attribuerCourse(course.id, identite.driverId, cle);
    expect(attribution.statut, JSON.stringify(attribution.corps)).toBe(200);
    await controler('ACCEPTEE', 1, ['ACCEPTEE']);
    expect((await operateur.attribuerCourse(course.id, identite.driverId, cle)).rejouee).toBe(true);
    await controler('le rejeu de l\'attribution', 1, ['ACCEPTEE']);
  });

  await test.step('SUR_PLACE : un envoi de plus ; rejeu de l\'arrivée : rien de plus', async () => {
    const cle = nouvelleCle();
    const arrivee = await api.signalerArrivee(course.id, cle);
    expect(arrivee.statut, JSON.stringify(arrivee.corps)).toBe(200);
    await controler('SUR_PLACE', 2, ['ACCEPTEE', 'SUR_PLACE']);
    expect((await api.signalerArrivee(course.id, cle)).rejouee).toBe(true);
    await controler('le rejeu de l\'arrivée', 2, ['ACCEPTEE', 'SUR_PLACE']);
  });

  await test.step('EN_COURSE : ni push ni SMS', async () => {
    const depart = await api.demarrerCourse(course.id);
    expect(depart.statut, JSON.stringify(depart.corps)).toBe(200);
    await controler('EN_COURSE', 2, ['ACCEPTEE', 'SUR_PLACE']);
  });

  await test.step('TERMINEE : un push, aucun SMS ; PAYEE : ni push ni SMS', async () => {
    const fin = await api.terminerCourse(course.id);
    expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
    await controler('TERMINEE', 3, ['ACCEPTEE', 'SUR_PLACE']);
    const especes = await api.encaisserEspeces(course.id, fin.corps.amountDueXof);
    expect(especes.statut, JSON.stringify(especes.corps)).toBe(201);
    expect((await operateur.lireCourse(course.id)).corps.status).toBe('PAYEE');
    await controler('PAYEE', 3, ['ACCEPTEE', 'SUR_PLACE']);
  });

  return { rideId: course.id, releve: releve() };
}

test.describe.serial('Critère 2 — SMS de secours des étapes d\'une course de l\'app', () => {
  let sms: FauxLAfricaMobile | undefined;

  test.beforeAll(async () => {
    const config = lireConfig();
    if (process.env['CI']) {
      expect(config.journalCoeur, 'FIDJU_E2E_JOURNAL_COEUR est exigé en CI').toBeTruthy();
    }
    // Avant le bouchon et toute écriture : pile de développement seulement.
    await exigerPileDeDeveloppement(config);
    sms = await FauxLAfricaMobile.demarrer(config.smsBouchonPort);
  });

  test.afterAll(async () => {
    await sms?.arreter();
  });

  test('G2-2.13 · passager sans jeton push : SMS de secours déclenché à ACCEPTEE et SUR_PLACE seulement, rien n\'est parti faute de numéro [L1-NOT-01, registerPushDevice, unregisterPushDevice, createPassengerRide, assignRideManually, markRideArrived, startRide, completeRide, recordCashPayment]', async ({
    scene,
  }, testInfo) => {
    const chemin = lireConfig().journalCoeur;
    test.skip(!chemin, 'journal du cœur (FIDJU_E2E_JOURNAL_COEUR absent) : rien à constater sans lui');
    test.setTimeout(150_000);
    const passager = scene.client('passager-test');
    const chauffeur = await scene.chauffeur();
    const retrait = await passager.requete('DELETE', APPAREILS);
    expect(retrait.statut, `unregisterPushDevice : ${JSON.stringify(retrait.corps)}`).toBe(204);
    const depuis = tailleJournal(chemin as string);
    const journal = (): string => lireJournalDepuis(chemin as string, depuis);

    const { rideId, releve } = await jouerLesEtapes({ scene, chauffeur, passager, journal, secours: true });

    expect(
      releve.push.map((envoi) => [envoi.installations, envoi.envoyees]),
      'aucune installation du passager de test',
    ).toEqual([
      [0, 0],
      [0, 0],
      [0, 0],
    ]);
    expect(releve.sms.map((ligne) => ligne.issue)).toEqual([
      'compte du passager inconnu, rien envoyé',
      'compte du passager inconnu, rien envoyé',
    ]);
    expect(sms?.nombreAutresMessages(), 'aucun SMS reçu par le bouchon').toBe(0);
    for (const texte of TEXTES_SMS) {
      expect(journal().includes(texte), 'texte d\'un SMS présent au journal du cœur').toBe(false);
    }

    testInfo.annotations.push({
      type: 'non joué',
      description: 'texte, expéditeur et remise du SMS de secours : passager-test n\'a pas de numéro dans l\'annuaire',
    });
    await testInfo.attach('JRN-CŒUR (notifications de la course)', {
      body: JSON.stringify({ rideId, ...releve }, null, 2),
      contentType: 'application/json',
    });
  });

  test('G2-2.13 · passager joignable par push (faux fournisseur) : aucun SMS de secours, jeton absent du journal [L1-NOT-01, registerPushDevice, unregisterPushDevice]', async ({
    scene,
  }, testInfo) => {
    const chemin = lireConfig().journalCoeur;
    test.skip(!chemin, 'journal du cœur (FIDJU_E2E_JOURNAL_COEUR absent) : rien à constater sans lui');
    test.setTimeout(150_000);
    const passager = scene.client('passager-test');
    const chauffeur = await scene.chauffeur();
    const jeton = `jeton-push-fictif-e2e-${nouvelleCle()}`;
    const depuis = tailleJournal(chemin as string);
    const journal = (): string => lireJournalDepuis(chemin as string, depuis);

    try {
      const enregistrement = await passager.put(APPAREILS, { platform: 'ANDROID', app: 'PASSENGER', pushToken: jeton });
      expect(enregistrement.statut, `registerPushDevice : ${JSON.stringify(enregistrement.corps)}`).toBe(200);

      const { rideId, releve } = await jouerLesEtapes({ scene, chauffeur, passager, journal, secours: false });

      expect(releve.push.map((envoi) => [envoi.installations, envoi.envoyees])).toEqual([
        [1, 1],
        [1, 1],
        [1, 1],
      ]);
      expect(sms?.nombreAutresMessages(), 'aucun SMS reçu par le bouchon').toBe(0);
      expect(journal().includes(jeton), 'jeton push présent au journal du cœur').toBe(false);
      await testInfo.attach('JRN-CŒUR (notifications de la course)', {
        body: JSON.stringify({ rideId, ...releve }, null, 2),
        contentType: 'application/json',
      });
    } finally {
      const retrait = await passager.requete('DELETE', APPAREILS);
      expect(retrait.statut, `unregisterPushDevice : ${JSON.stringify(retrait.corps)}`).toBe(204);
    }
  });
});
