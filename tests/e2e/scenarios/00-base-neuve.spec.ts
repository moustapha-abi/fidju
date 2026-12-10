import { lireConfig } from '../outils/config';
import { pause } from '../outils/attente';
import { expect, test } from '../outils/fixtures';
import { attenteDUnePasseMs, attendreAgeDuService } from '../outils/tablette-silencieuse';

/**
 * Scénarios qui ne se jouent que sur une base neuve : les paramètres de suivi, une fois saisis, ne s'effacent pas
 * (contrat, `updateTrackingSettings`).
 *
 * **Ce fichier passe en premier.** Playwright joue les fichiers d'un projet dans l'ordre alphabétique de leur chemin,
 * un seul processus à la fois (`playwright.config.ts`) : `00-base-neuve.spec.ts` précède `g2-3-…` à `g2-7-…`. Il ne
 * saisit AUCUN paramètre de suivi, pour laisser la base neuve à G2-5.5 (`g2-5-positions.spec.ts`, premier test de son
 * fichier), qui saisit les valeurs d'essai. Les deux scénarios « base neuve » restent ainsi jouables dans la même
 * exécution sur la pile neuve de la CI. Sur une base de développement déjà utilisée, les deux se sautent avec leur
 * motif.
 *
 * Preuves : JRN-API.
 */
test.describe('Base neuve (paramètres de suivi jamais saisis)', () => {
  test('G2-6.4 · délai de la tablette silencieuse jamais saisi : service ouvert sans position, aucune alerte, véhicule non silencieux [L1-TRK-02, contrat 3.18.0, issue #202 question 1]', async ({
    scene,
  }, testInfo) => {
    const config = lireConfig();
    test.setTimeout(attenteDUnePasseMs(config) + 90_000);

    const admin = scene.client('admin-test');
    const avant = await admin.lireParametresSuivi();
    test.skip(
      avant.statut === 200,
      'Paramètres de suivi déjà saisis sur cette base : l’état « délai jamais saisi » ne revient pas (contrat, updateTrackingSettings). Scénario rejouable sur base neuve seulement.',
    );
    expect(avant.statut, JSON.stringify(avant.corps)).toBe(404);
    expect(avant.code).toBe('TRACKING_SETTINGS_NOT_SET');

    const { identite, service } = await scene.chauffeur();
    await attendreAgeDuService(service);

    await test.step('Le service reste ouvert sans aucune position pendant une pause de détection entière', async () => {
      const attente = attenteDUnePasseMs(config);
      testInfo.annotations.push({ type: 'attente-sans-position', description: `${attente} ms` });
      await pause(attente);
    });

    await test.step('Aucune alerte TABLET_SILENT pour ce service ; getLatestVehiclePosition : silent à false', async () => {
      for (const compte of ['operateur-test', 'gestionnaire-test'] as const) {
        const liste = await scene.client(compte).listerAlertes({ type: 'TABLET_SILENT', vehicleId: identite.vehicleId });
        expect(liste.statut, `${compte} : ${JSON.stringify(liste.corps)}`).toBe(200);
        expect(
          liste.corps.items.filter((a) => a.shiftId === service.id),
          `${compte} : alertes TABLET_SILENT du service`,
        ).toEqual([]);
      }
      const etat = await scene.operateur.lireEtatVehicule(identite.vehicleId);
      expect(etat.statut, JSON.stringify(etat.corps)).toBe(200);
      expect(etat.corps.silent).toBe(false);
      expect(etat.corps.shiftId).toBe(service.id);

      // Les paramètres n'ont pas été touchés par le scénario : l'état « jamais saisis » est intact pour G2-5.5.
      const apres = await admin.lireParametresSuivi();
      expect(apres.statut, JSON.stringify(apres.corps)).toBe(404);
    });
  });
});
