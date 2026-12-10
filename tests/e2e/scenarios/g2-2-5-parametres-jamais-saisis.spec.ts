import { attendreStatutCourse, commanderCoursePassager, libererPassager } from '../outils/attribution';
import { expect, test } from '../outils/fixtures';

/**
 * Critère de sortie G2 n° 2, scénario G2-2.5 : paramètres d'attribution jamais saisis (catalogue
 * `tests/e2e/README.md`, section 4 ; ADR 0039, point 2 ; ADR 0063, décision 5).
 *
 * Par l'API et STOMP, avec une course commandée par le passager de test (`createPassengerRide`), un tricycle en service
 * (préalable P2) et aucun paramètre d'attribution en base. Un paramètre saisi ne s'efface pas (contrat,
 * `updateDispatchSettings`) : le scénario se saute sur une base où ils existent déjà. Il passe avant tout fichier qui
 * les saisit (`g2-8-attribution-parametres-saisis.spec.ts` s'exécute en dernier, l'ordre est alphabétique).
 *
 * Preuves : JRN-API (opérateur, administrateur, passager, chauffeur), TRAMES (`/topic/fleet/rides`).
 */

const FLEET_RIDES = '/topic/fleet/rides';

test.describe('Critère 2 — attribution sans paramètres saisis', () => {
  test('G2-2.5 · paramètres jamais saisis : lecture 404, la course du passager passe aussitôt chez l\'opérateur, auteur SYSTEM, sans proposition au chauffeur [ADR 0039 point 2, ADR 0063 décision 5, L1-DSP-02]', async ({
    scene,
  }) => {
    const { operateur } = scene;
    const admin = scene.client('admin-test');
    const passager = scene.client('passager-test');

    const avant = await admin.lireParametresAttribution();
    test.skip(
      avant.statut === 200,
      "Paramètres d'attribution déjà saisis sur cette base : l'état « jamais saisis » ne revient pas (contrat, updateDispatchSettings). Scénario rejouable sur base neuve seulement.",
    );

    await test.step('Lecture : 404 DISPATCH_SETTINGS_NOT_SET pour l\'administrateur et pour l\'opérateur', async () => {
      expect(avant.statut, JSON.stringify(avant.corps)).toBe(404);
      expect(avant.code).toBe('DISPATCH_SETTINGS_NOT_SET');
      const parOperateur = await operateur.lireParametresAttribution();
      expect(parOperateur.statut, JSON.stringify(parOperateur.corps)).toBe(404);
      expect(parOperateur.code).toBe('DISPATCH_SETTINGS_NOT_SET');
    });

    // Un tricycle disponible : en service, véhicule actif, sans course (préalable P2).
    const { api: chauffeur, identite, service } = await scene.chauffeur();
    expect(service.id).toBeTruthy();
    expect(identite.driverId).toBeTruthy();

    const stomp = await scene.ouvrirStomp('operateur-test');
    await stomp.abonner(FLEET_RIDES);

    await libererPassager(passager, operateur);
    const tarif = await operateur.lireTarif();
    expect(tarif.statut).toBe(200);

    const commandee = await commanderCoursePassager(passager, scene.decor);
    scene.suivre(commandee.id);

    await test.step('Commande : course d\'origine APP au prix du tarif, `RECHERCHE` à la création', async () => {
      expect(commandee.origin).toBe('APP');
      expect(commandee.status).toBe('RECHERCHE');
      expect(commandee.paymentMethod).toBe('CASH');
      expect(commandee.announcedPriceXof).toBe(tarif.corps.priceXof);
      expect(commandee.discountXof).toBe(0);
      expect(commandee.amountDueXof).toBe(tarif.corps.priceXof);
    });

    await test.step('Bascule aussitôt chez l\'opérateur, sans attendre un délai de réponse', async () => {
      const enAttente = await attendreStatutCourse(operateur, commandee.id, 'DISPATCH_OPERATEUR');
      expect(enAttente.revision).toBeGreaterThan(commandee.revision);
      expect(enAttente.driver ?? null, 'aucun chauffeur attribué').toBeNull();

      const file = await operateur.listerDemandesSansChauffeur();
      expect(
        file.some((c) => c.id === commandee.id && c.status === 'DISPATCH_OPERATEUR'),
        'la course doit figurer dans « Demandes sans chauffeur »',
      ).toBe(true);

      // Le passager lit sa propre course au même statut (l'app lui affiche l'attente, issue #611).
      const vueDuPassager = await passager.lireCourse(commandee.id);
      expect(vueDuPassager.statut, JSON.stringify(vueDuPassager.corps)).toBe(200);
      expect(vueDuPassager.corps.status).toBe('DISPATCH_OPERATEUR');
    });

    await test.step('Trames RIDE_STATUS_CHANGED : RECHERCHE puis DISPATCH_OPERATEUR, auteur SYSTEM', async () => {
      const versRecherche = await stomp.attendreMessage(
        'RIDE_STATUS_CHANGED vers RECHERCHE',
        (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === commandee.id && m.data['toStatus'] === 'RECHERCHE',
      );
      const versDispatch = await stomp.attendreMessage(
        'RIDE_STATUS_CHANGED vers DISPATCH_OPERATEUR',
        (m) =>
          m.type === 'RIDE_STATUS_CHANGED' &&
          m.data['rideId'] === commandee.id &&
          m.data['toStatus'] === 'DISPATCH_OPERATEUR',
      );
      expect(versDispatch.destination).toBe(FLEET_RIDES);
      expect(versDispatch.data['fromStatus']).toBe('RECHERCHE');
      expect((versDispatch.data['actor'] as { role?: string } | undefined)?.role).toBe('SYSTEM');
      expect(versDispatch.data['revision'] as number).toBeGreaterThan(versRecherche.data['revision'] as number);
    });

    await test.step('Journal des transitions : création par le passager, dernière transition par le système', async () => {
      const journal = await operateur.listerEvenementsCourse(commandee.id);
      expect(journal.statut, JSON.stringify(journal.corps)).toBe(200);
      const evenements = journal.corps.items;
      const statuts = evenements.map((e) => e.toStatus);
      expect(statuts.slice(-2)).toEqual(['RECHERCHE', 'DISPATCH_OPERATEUR']);
      expect(evenements[0]?.actor.role).toBe('PASSENGER');
      const derniere = evenements[evenements.length - 1];
      expect(derniere?.fromStatus).toBe('RECHERCHE');
      expect(derniere?.actor.role).toBe('SYSTEM');
      // Séquence strictement croissante : aucune transition perdue ni dupliquée.
      const sequences = evenements.map((e) => e.sequence);
      expect(sequences).toEqual([...sequences].sort((a, b) => a - b));
      expect(new Set(sequences).size).toBe(sequences.length);
    });

    await test.step('Aucune proposition n\'est faite au chauffeur en service', async () => {
      const courante = await chauffeur.lirePropositionCourante();
      expect(courante.statut, JSON.stringify(courante.corps)).toBe(204);
    });
  });
});
