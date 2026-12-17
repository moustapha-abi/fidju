import { nouvelleCle, type Course } from '../outils/api';
import { attendreStatutCourse, libererPassager } from '../outils/attribution';
import { attribuerEtTerminer, commanderEtAttendreOperateur, tenterDeCommander } from '../outils/course-passager';
import { expect, test } from '../outils/fixtures';
import { lieuHorsZone } from '../outils/zone';

/**
 * Critère de sortie G2 n° 2, scénarios G2-2.9 (rejeu de la commande) et G2-2.11 (refus de commander), partie API
 * (catalogue `tests/e2e/README.md`, section 4 ; L1-RID-01, ADR 0061 décision 4, ADR 0069, ADR 0071 A).
 *
 * Un passager de test (`passager-test`, jeton par `fidju-dev-cli`) et un seul tricycle (préalable P2). Ce fichier s'appelle
 * `g2-8-1-…` : il suit `g2-8-0-course-complete-notee.spec.ts` et précède `g2-8-attribution-parametres-saisis.spec.ts`
 * (ordre alphabétique, un seul processus). Mêmes règles d'ordre que le premier : aucun paramètre d'attribution n'est
 * saisi, aucune position n'est envoyée avant une commande (un tricycle sans position n'est jamais candidat, la course passe
 * chez l'opérateur sans proposition), le passager est libéré en début de scénario et ne garde aucune course ouverte à la fin
 * (courses non payées encaissées, autres annulées, `outils/fixtures.ts`).
 *
 * Preuves : JRN-API (passager, opérateur, chauffeur).
 */

test.describe('Critère 2 — rejeu de la commande et refus de commander', () => {
  test('G2-2.9 · réseau coupé pendant la commande : le rejeu avec la même clé rend la réponse d\'origine, une seule course [L1-RID-01, ADR 0069, createPassengerRide]', async ({
    scene,
  }) => {
    const { operateur, decor } = scene;
    const passager = scene.client('passager-test');
    await libererPassager(passager, operateur);
    const avant = await passager.parcourirPages<Course>('/api/v1/rides');

    const estimation = await passager.creerEstimation({
      pickup: decor.depart.point,
      dropoff: decor.arrivee.point,
    });
    expect(estimation.statut, JSON.stringify(estimation.corps)).toBe(201);
    const corps = {
      priceEstimateId: estimation.corps.id,
      pickup: decor.depart,
      dropoff: decor.arrivee,
      paymentMethod: 'CASH' as const,
    };
    const cle = nouvelleCle();

    const premiere = await passager.creerCoursePassager(corps, cle);
    expect(premiere.statut, JSON.stringify(premiere.corps)).toBe(201);
    expect(premiere.rejouee).toBe(false);
    scene.suivre(premiere.corps.id);

    await test.step('Rejeu aussitôt (la réponse s\'est perdue) : le même corps, Idempotent-Replayed, aucun 409', async () => {
      const rejeu = await passager.creerCoursePassager(corps, cle);
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(201);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps).toEqual(premiere.corps);
    });

    await test.step('Rejeu après la bascule chez l\'opérateur : toujours la réponse d\'origine, pas l\'état actuel', async () => {
      const actuelle = await attendreStatutCourse(operateur, premiere.corps.id, 'DISPATCH_OPERATEUR');
      expect(actuelle.status).toBe('DISPATCH_OPERATEUR');
      const rejeu = await passager.creerCoursePassager(corps, cle);
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(201);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.status).toBe('RECHERCHE');
      expect(rejeu.corps.id).toBe(premiere.corps.id);
    });

    await test.step('Même clé, autre corps : 422 IDEMPOTENCY_KEY_REUSED, rien n\'est créé', async () => {
      const autre = await passager.creerCoursePassager({ ...corps, paymentMethod: 'WAVE' }, cle);
      expect(autre.statut, JSON.stringify(autre.corps)).toBe(422);
      expect(autre.code).toBe('IDEMPOTENCY_KEY_REUSED');
      expect(autre.rejouee).toBe(false);
    });

    await test.step('Une seule course créée pour le compte, malgré les trois envois', async () => {
      const apres = await passager.parcourirPages<Course>('/api/v1/rides');
      expect(apres.length).toBe(avant.length + 1);
      expect(apres.filter((c) => c.id === premiere.corps.id)).toHaveLength(1);
    });
  });

  test('G2-2.11 · refus de commander : hors zone, course déjà ouverte, course TERMINEE impayée ; PAYEE et ANNULEE ne bloquent pas [L1-RID-01, ADR 0061 décision 4, ADR 0069, ADR 0071 A, createPassengerRide, createPriceEstimate]', async ({
    scene,
  }) => {
    test.setTimeout(120_000);
    const { operateur, decor } = scene;
    const passager = scene.client('passager-test');
    const chauffeur = await scene.chauffeur();
    const { api, identite } = chauffeur;
    await libererPassager(passager, operateur, api);
    const nombreDeCourses = async (): Promise<number> =>
      (await passager.parcourirPages<Course>('/api/v1/rides')).length;
    const depart = await nombreDeCourses();

    await test.step('Étape 1 : destination ou départ hors de la zone lue : 422 OUTSIDE_SERVICE_AREA dès l\'estimation', async () => {
      const dehors = lieuHorsZone(decor.zones);
      expect(dehors, 'un lieu hors de la zone de service, calculé depuis les zones lues').toBeDefined();
      for (const [pickup, dropoff] of [
        [decor.depart.point, dehors?.point],
        [dehors?.point, decor.arrivee.point],
      ] as const) {
        const refus = await passager.creerEstimation({
          pickup: pickup as NonNullable<typeof pickup>,
          dropoff: dropoff as NonNullable<typeof dropoff>,
        });
        expect(refus.statut, JSON.stringify(refus.corps)).toBe(422);
        expect(refus.code).toBe('OUTSIDE_SERVICE_AREA');
      }
    });

    await test.step('Étape 2 : appel forcé avec une arrivée hors zone : le cœur refuse, aucune course, refus mémorisé avec la clé', async () => {
      const dehors = lieuHorsZone(decor.zones) as NonNullable<ReturnType<typeof lieuHorsZone>>;
      const forcee = await tenterDeCommander(passager, decor, { dropoff: dehors });
      expect(forcee.reponse.statut, JSON.stringify(forcee.reponse.corps)).toBe(422);
      expect(forcee.reponse.code).toBe('OUTSIDE_SERVICE_AREA');
      expect(await nombreDeCourses(), 'aucune course créée').toBe(depart);

      const rejeu = await passager.creerCoursePassager(
        {
          priceEstimateId: forcee.estimationId,
          pickup: decor.depart,
          dropoff: dehors,
          paymentMethod: 'CASH',
        },
        forcee.cle,
      );
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(422);
      expect(rejeu.code).toBe('OUTSIDE_SERVICE_AREA');
      expect(rejeu.rejouee, 'le refus métier est mémorisé avec la clé').toBe(true);
    });

    const ouverte = await commanderEtAttendreOperateur({
      passager,
      operateur,
      chauffeur: api,
      decor,
      suivre: scene.suivre,
    });
    const passengerId = (await passager.lireCourse(ouverte.id)).corps.passenger?.id as string;
    expect(passengerId).toBeTruthy();

    const refuserCommande = async (raison: string): Promise<void> => {
      const refus = await tenterDeCommander(passager, decor);
      expect(refus.reponse.statut, `${raison} : ${JSON.stringify(refus.reponse.corps)}`).toBe(409);
      expect(refus.reponse.code).toBe('PASSENGER_RIDE_ALREADY_OPEN');
      // Le corps d'erreur ne porte ni identifiant de course ni identifiant de compte (contrat, createPassengerRide).
      const texte = JSON.stringify(refus.reponse.corps);
      expect(texte).not.toContain(ouverte.id);
      expect(texte).not.toContain(passengerId);
      expect(await nombreDeCourses(), `${raison} : aucune course créée`).toBe(depart + 1);
    };

    await test.step('Étape 3 : avec une course ouverte (chez l\'opérateur), une autre commande, autre clé : 409 PASSENGER_RIDE_ALREADY_OPEN', async () => {
      await refuserCommande('course en DISPATCH_OPERATEUR');
      const rejeu = await tenterDeCommander(passager, decor);
      expect(rejeu.reponse.statut).toBe(409);
      const meme = await passager.creerCoursePassager(
        {
          priceEstimateId: rejeu.estimationId,
          pickup: decor.depart,
          dropoff: decor.arrivee,
          paymentMethod: 'CASH',
        },
        rejeu.cle,
      );
      expect(meme.statut).toBe(409);
      expect(meme.rejouee, 'le refus est mémorisé avec la clé').toBe(true);
    });

    await test.step('Étape 4 : course TERMINEE, pas encore payée : elle est ouverte, 409, et le passager la retrouve par listRides', async () => {
      await attribuerEtTerminer({ operateur, chauffeur: api, driverId: identite.driverId, rideId: ouverte.id });
      await refuserCommande('course TERMINEE impayée');
      const terminees = await passager.get<{ items: Course[] }>('/api/v1/rides', { status: 'TERMINEE', limit: 100 });
      expect(terminees.statut, JSON.stringify(terminees.corps)).toBe(200);
      expect(terminees.corps.items.some((c) => c.id === ouverte.id)).toBe(true);
    });

    await test.step('Étape 4 (suite) : une course PAYEE ne bloque pas, une course ANNULEE non plus', async () => {
      const encaissement = await api.encaisserEspeces(ouverte.id, ouverte.amountDueXof);
      expect(encaissement.statut, JSON.stringify(encaissement.corps)).toBe(201);
      expect((await operateur.lireCourse(ouverte.id)).corps.status).toBe('PAYEE');

      const apresPaiement = await tenterDeCommander(passager, decor);
      expect(apresPaiement.reponse.statut, JSON.stringify(apresPaiement.reponse.corps)).toBe(201);
      expect(apresPaiement.reponse.corps.status).toBe('RECHERCHE');
      scene.suivre(apresPaiement.reponse.corps.id);
      await attendreStatutCourse(operateur, apresPaiement.reponse.corps.id, 'DISPATCH_OPERATEUR');

      const annulation = await operateur.annulerCourse(apresPaiement.reponse.corps.id, 'Annulation d\'essai (e2e)');
      expect(annulation.statut, JSON.stringify(annulation.corps)).toBe(200);
      expect(annulation.corps.status).toBe('ANNULEE');

      // ADR 0084, décision 3 : le motif de l'opérateur est absent de la vue du passager, le rôle de l'auteur est rendu.
      const motif = 'Annulation d\'essai (e2e)';
      const vuePassager = await passager.lireCourse(apresPaiement.reponse.corps.id);
      expect(vuePassager.statut, JSON.stringify(vuePassager.corps)).toBe(200);
      expect(vuePassager.corps.cancellation?.cancelledBy.role).toBe('OPERATOR');
      expect(Object.keys(vuePassager.corps.cancellation ?? {}), 'getRide : motif absent pour le passager').not.toContain('reason');
      expect(JSON.stringify(vuePassager.corps)).not.toContain(motif);
      const journalPassager = await passager.listerEvenementsCourse(apresPaiement.reponse.corps.id);
      expect(journalPassager.statut, JSON.stringify(journalPassager.corps)).toBe(200);
      const evenementAnnulation = journalPassager.corps.items.find((e) => e.toStatus === 'ANNULEE');
      expect(evenementAnnulation?.actor.role, 'listRideEvents : le rôle de l\'auteur est rendu').toBe('OPERATOR');
      expect(JSON.stringify(journalPassager.corps), 'listRideEvents : motif absent pour le passager').not.toContain(motif);
      // Le back-office, lui, garde le motif.
      expect(annulation.corps.cancellation?.reason).toBe(motif);

      const apresAnnulation = await tenterDeCommander(passager, decor);
      expect(apresAnnulation.reponse.statut, JSON.stringify(apresAnnulation.reponse.corps)).toBe(201);
      scene.suivre(apresAnnulation.reponse.corps.id);
      await attendreStatutCourse(operateur, apresAnnulation.reponse.corps.id, 'DISPATCH_OPERATEUR');
    });

    await test.step('Non joué : la levée du blocage d\'une course impayée par l\'opérateur ou l\'administrateur (ADR 0075)', async () => {
      test.info().annotations.push({
        type: 'non-joue',
        description:
          'Levée du blocage d\'une course TERMINEE impayée (ADR 0075) : aucune opération au contrat, liste des motifs à saisir par le titulaire ; contrôle sur la zone en cache de l\'app avant tout envoi : appareil.',
      });
    });
  });
});
