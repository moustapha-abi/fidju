import { nouvelleCle, type Paiement } from '../outils/api';
import { courseDeCaisse, fermerLeService } from '../outils/caisse';
import { expect, test } from '../outils/fixtures';

/**
 * Critère de sortie G2 n° 7 : remise de caisse saisie, rapprochée, validée (catalogue `tests/e2e/README.md`, section 4).
 *
 * Par l'API, sur la pile de développement, avec le chauffeur de test du préalable P2 (`scene.chauffeur()`). Les courses
 * en espèces sont des courses hélées (`createHailedRide`), le moyen le plus court d'en obtenir : l'origine d'une course
 * n'entre pas dans la remise (ADR 0012). Le gestionnaire valide, l'administrateur consulte.
 *
 * Preuves jointes à chaque test : JRN-API (opérateur, gestionnaire, administrateur, support selon le test),
 * JRN-API (chauffeur) et TRAMES. La trace d'accès aux motifs d'écart n'a aucune route de lecture au lot 1 (contrat,
 * `listCashHandoverPayments`, « Lecture ») : elle ne se prouve pas par l'API, voir README, section 6.5.
 */

test.describe('Critère 7 — remise de caisse', () => {
  test('G2-7.1 · nominal : trois courses en espèces, une non payée exclue, fermeture, remise créée, validation sans écart [ADR 0012, L1-DRV-01, L1-DRV-02]', async ({
    scene,
  }) => {
    const gestionnaire = scene.client('gestionnaire-test');
    const { identite, api, service } = await scene.chauffeur();

    const payees: Awaited<ReturnType<typeof courseDeCaisse>>[] = [];
    let idNonPayee = '';
    await test.step('Étape 1 : trois courses en espèces au prix annoncé, une quatrième terminée mais non payée', async () => {
      for (let i = 0; i < 3; i += 1) {
        payees.push(await courseDeCaisse(api, scene.decor, scene.suivre));
      }
      const nonPayee = await courseDeCaisse(api, scene.decor, scene.suivre, { encaisse: null });
      expect(nonPayee.course.status).toBe('TERMINEE');
      idNonPayee = nonPayee.course.id;
    });
    const dues = payees.map((p) => p.course.amountDueXof);
    const attendu = dues.reduce((somme, du) => somme + du, 0);

    await test.step('Avant fermeture : récapitulatif du service ouvert, sans remise', async () => {
      const recap = await api.lireRecapService(service.id);
      expect(recap.statut, JSON.stringify(recap.corps)).toBe(200);
      expect(recap.corps.cashCollectedXof).toBe(attendu);
      expect(recap.corps.unpaidRideCount).toBe(1);
      expect(recap.corps.ridesByOrigin.HELEE).toBeGreaterThanOrEqual(3);
      expect(recap.corps.cashHandoverId).toBeNull();
    });

    let remiseId = '';
    await test.step('Étapes 2 et 3 : fermeture du service, identifiant de la remise dans le récapitulatif', async () => {
      const recap = await fermerLeService(api, service);
      remiseId = recap.cashHandoverId as string;
      expect(recap.cashCollectedXof).toBe(attendu);
      expect(recap.unpaidRideCount).toBe(1);
      expect(recap.shift.id).toBe(service.id);
    });

    await test.step('Étape 4 : le gestionnaire ouvre la remise (service, chauffeur, véhicule, montant attendu, courses)', async () => {
      const remise = await gestionnaire.lireRemise(remiseId);
      expect(remise.statut, JSON.stringify(remise.corps)).toBe(200);
      // Remise créée automatiquement, en attente de validation, une par service (ADR 0012).
      expect(remise.corps.status).toBe('PENDING_VALIDATION');
      expect(remise.corps.shiftId).toBe(service.id);
      expect(remise.corps.driverId).toBe(identite.driverId);
      expect(remise.corps.vehicle.id).toBe(identite.vehicleId);
      // Montant attendu : somme des montants dus des courses payées en espèces ; la course non payée est exclue.
      expect(remise.corps.cashRideCount).toBe(3);
      expect(remise.corps.expectedAmountXof).toBe(attendu);
      expect(remise.corps.declaredAmountXof).toBe(attendu);
      expect(remise.corps.receivedAmountXof ?? null).toBeNull();

      const encaissements = await gestionnaire.listerEncaissementsRemise(remiseId);
      expect(encaissements.statut, JSON.stringify(encaissements.corps)).toBe(200);
      const items = encaissements.corps.items;
      expect(items.map((e) => e.rideId).sort()).toEqual(payees.map((p) => p.course.id).sort());
      expect(items.map((e) => e.rideId)).not.toContain(idNonPayee);
      expect(items.reduce((somme, e) => somme + e.amountDueXof, 0)).toBe(remise.corps.expectedAmountXof);
      for (const e of items) {
        expect(e.discrepancyXof).toBe(0);
        expect(e.discrepancyReason).toBeNull();
      }

      // La remise est dans la liste du gestionnaire, filtrée sur son statut et sur le chauffeur.
      const attente = await gestionnaire.listerRemises({ status: 'PENDING_VALIDATION', driverId: identite.driverId });
      expect(attente.map((r) => r.id)).toContain(remiseId);
      // Le chauffeur lit la sienne ; l'opérateur n'a aucun accès (x-roles DRIVER, FLEET_MANAGER, ADMIN).
      const vueChauffeur = await api.lireRemise(remiseId);
      expect(vueChauffeur.statut).toBe(200);
      expect(vueChauffeur.corps.expectedAmountXof).toBe(attendu);
      const vueOperateur = await scene.operateur.lireRemise(remiseId);
      expect(vueOperateur.statut).toBe(403);
    });

    await test.step('Étapes 5 et 6 : montant remis égal à l\'attendu, validation sans commentaire', async () => {
      const cle = nouvelleCle();
      const validation = await gestionnaire.validerRemise(remiseId, attendu, undefined, cle);
      expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
      expect(validation.corps.status).toBe('VALIDATED');
      expect(validation.corps.receivedAmountXof).toBe(attendu);
      expect(validation.corps.discrepancyXof).toBe(0);
      expect(validation.corps.validatedBy?.role).toBe('FLEET_MANAGER');
      expect(validation.corps.validatedAt).toBeTruthy();

      // Validation rejouée à clé identique : réponse d'origine, rien de revalidé.
      const rejeu = await gestionnaire.validerRemise(remiseId, attendu, undefined, cle);
      expect(rejeu.statut).toBe(200);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.validatedAt).toBe(validation.corps.validatedAt);
    });
  });

  test('G2-7.1 (variante) · service fermé sans aucune course : la remise est créée quand même, à montant nul [ADR 0012, contrat closeShift]', async ({
    scene,
  }) => {
    const gestionnaire = scene.client('gestionnaire-test');
    const { api, service } = await scene.chauffeur();

    const recap = await fermerLeService(api, service);
    expect(recap.cashCollectedXof).toBe(0);
    expect(recap.rideCount).toBe(0);

    const remise = await gestionnaire.lireRemise(recap.cashHandoverId as string);
    expect(remise.statut, JSON.stringify(remise.corps)).toBe(200);
    expect(remise.corps.status).toBe('PENDING_VALIDATION');
    expect(remise.corps.shiftId).toBe(service.id);
    expect(remise.corps.cashRideCount).toBe(0);
    expect(remise.corps.expectedAmountXof).toBe(0);

    const encaissements = await gestionnaire.listerEncaissementsRemise(remise.corps.id);
    expect(encaissements.statut).toBe(200);
    expect(encaissements.corps.items).toEqual([]);

    // Montant nul, écart nul : validation sans commentaire.
    const validation = await gestionnaire.validerRemise(remise.corps.id, 0);
    expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
    expect(validation.corps.status).toBe('VALIDATED');
    expect(validation.corps.discrepancyXof).toBe(0);
  });

  test('G2-7.2 · remise avec écart : motif exigé à l\'encaissement, commentaire exigé à la validation [L1-PAY-01, L1-DRV-02]', async ({
    scene,
  }) => {
    const gestionnaire = scene.client('gestionnaire-test');
    const { api, service } = await scene.chauffeur();
    const motif = 'Passager sans monnaie, reste non rendu (essai e2e)';

    // Course A : encaissement d'un montant différent du dû.
    const creation = await api.creerCourseHelee(scene.decor.depart.point);
    expect(creation.statut, JSON.stringify(creation.corps)).toBe(201);
    scene.suivre(creation.corps.id);
    const fin = await api.terminerCourse(creation.corps.id, undefined, scene.decor.arrivee);
    expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
    const dueA = fin.corps.amountDueXof;
    const declareA = Math.floor(dueA / 2);
    expect(declareA).not.toBe(dueA);

    await test.step('Étape 1 et 2 : encaissement avec écart sans motif refusé, la course reste TERMINEE', async () => {
      const refus = await api.encaisserEspeces(creation.corps.id, declareA);
      expect(refus.statut, JSON.stringify(refus.corps)).toBe(422);
      expect(refus.code).toBe('CASH_DISCREPANCY_REASON_REQUIRED');
      const relue = await scene.operateur.lireCourse(creation.corps.id);
      expect(relue.corps.status).toBe('TERMINEE');
    });

    let paiementA: Paiement | undefined;
    await test.step('Étape 1 (suite) : avec motif, l\'encaissement est enregistré et le motif est rendu au chauffeur auteur', async () => {
      const ok = await api.encaisserEspeces(creation.corps.id, declareA, undefined, motif);
      expect(ok.statut, JSON.stringify(ok.corps)).toBe(201);
      expect(ok.corps.status).toBe('SUCCEEDED');
      expect(ok.corps.amountXof).toBe(declareA);
      expect(ok.corps.discrepancyReason).toBe(motif);
      paiementA = ok.corps;
      const payee = await scene.operateur.lireCourse(creation.corps.id);
      expect(payee.corps.status).toBe('PAYEE');
      // Le prix final prend la valeur encaissée (contrat, recordCashPayment).
      expect(payee.corps.finalPriceXof).toBe(declareA);
    });

    // Course B : encaissement exact.
    const b = await courseDeCaisse(api, scene.decor, scene.suivre);
    const dueB = b.course.amountDueXof;

    const recap = await fermerLeService(api, service);
    const remiseId = recap.cashHandoverId as string;
    const attendu = dueA + dueB;
    const declare = declareA + dueB;

    await test.step('La remise compte le montant DÛ de chaque course ; le montant déclaré et l\'écart se lisent par encaissement', async () => {
      const remise = await gestionnaire.lireRemise(remiseId);
      expect(remise.corps.cashRideCount).toBe(2);
      expect(remise.corps.expectedAmountXof).toBe(attendu);
      expect(remise.corps.declaredAmountXof).toBe(declare);

      const encaissements = await gestionnaire.listerEncaissementsRemise(remiseId);
      expect(encaissements.statut, JSON.stringify(encaissements.corps)).toBe(200);
      const ligneA = encaissements.corps.items.find((e) => e.rideId === creation.corps.id);
      const ligneB = encaissements.corps.items.find((e) => e.rideId === b.course.id);
      expect(ligneA?.paymentId).toBe(paiementA?.id);
      expect(ligneA?.amountDueXof).toBe(dueA);
      expect(ligneA?.amountXof).toBe(declareA);
      expect(ligneA?.discrepancyXof).toBe(declareA - dueA);
      expect(ligneA?.discrepancyReason).toBe(motif);
      expect(ligneB?.discrepancyXof).toBe(0);
      expect(ligneB?.discrepancyReason).toBeNull();
    });

    await test.step('Étape 3 : montant remis différent de l\'attendu, sans commentaire : refus ; avec commentaire : validé, écart calculé', async () => {
      const sansCommentaire = await gestionnaire.validerRemise(remiseId, declare);
      expect(sansCommentaire.statut, JSON.stringify(sansCommentaire.corps)).toBe(422);
      expect(sansCommentaire.code).toBe('DISCREPANCY_COMMENT_REQUIRED');
      const toujoursEnAttente = await gestionnaire.lireRemise(remiseId);
      expect(toujoursEnAttente.corps.status).toBe('PENDING_VALIDATION');

      const commentaire = 'Manque constaté à la remise, motif du chauffeur confirmé (essai e2e)';
      const validation = await gestionnaire.validerRemise(remiseId, declare, commentaire);
      expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
      expect(validation.corps.status).toBe('VALIDATED');
      expect(validation.corps.receivedAmountXof).toBe(declare);
      // Écart = remis moins attendu, négatif s'il manque (contrat, `validateCashHandover`).
      expect(validation.corps.discrepancyXof).toBe(declare - attendu);
      expect(validation.corps.discrepancyXof).toBeLessThan(0);
      expect(validation.corps.comment).toBe(commentaire);
    });
  });

  test('G2-7.5 · encaissement tardif après validation refusé, seconde validation refusée, rejeu à clé identique [ADR 0012, contrat recordCashPayment et validateCashHandover]', async ({
    scene,
  }) => {
    const gestionnaire = scene.client('gestionnaire-test');
    const { api, service } = await scene.chauffeur();

    const payee = await courseDeCaisse(api, scene.decor, scene.suivre);
    const nonPayee = await courseDeCaisse(api, scene.decor, scene.suivre, { encaisse: null });
    const attendu = payee.course.amountDueXof;

    const recap = await fermerLeService(api, service);
    const remiseId = recap.cashHandoverId as string;

    const cleValidation = nouvelleCle();
    const premiere = await gestionnaire.validerRemise(remiseId, attendu, undefined, cleValidation);
    expect(premiere.statut, JSON.stringify(premiere.corps)).toBe(200);
    expect(premiere.corps.status).toBe('VALIDATED');

    await test.step('Encaissement rejoué après la validation : 409, la course reste non payée', async () => {
      const tardif = await api.encaisserEspeces(nonPayee.course.id, nonPayee.course.amountDueXof);
      expect(tardif.statut, JSON.stringify(tardif.corps)).toBe(409);
      expect(tardif.code).toBe('CASH_HANDOVER_ALREADY_VALIDATED');

      const course = await scene.operateur.lireCourse(nonPayee.course.id);
      expect(course.corps.status).toBe('TERMINEE');
      // Elle reste dans « Courses non payées » (ADR 0012 ; contrat, recordCashPayment).
      const nonPayees = await scene.operateur.listerCoursesNonPayees(service.id);
      expect(nonPayees.map((u) => u.ride.id)).toContain(nonPayee.course.id);

      // La remise validée n'a pas bougé.
      const relue = await gestionnaire.lireRemise(remiseId);
      expect(relue.corps.status).toBe('VALIDATED');
      expect(relue.corps.expectedAmountXof).toBe(attendu);
      expect(relue.corps.cashRideCount).toBe(1);
    });

    await test.step('Seconde validation avec une autre clé : 409 CASH_HANDOVER_ALREADY_VALIDATED', async () => {
      const seconde = await gestionnaire.validerRemise(remiseId, attendu);
      expect(seconde.statut, JSON.stringify(seconde.corps)).toBe(409);
      expect(seconde.code).toBe('CASH_HANDOVER_ALREADY_VALIDATED');
      expect(seconde.rejouee).toBe(false);
    });

    await test.step('Rejeu de la première validation à clé identique : réponse d\'origine', async () => {
      const rejeu = await gestionnaire.validerRemise(remiseId, attendu, undefined, cleValidation);
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(200);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.validatedAt).toBe(premiere.corps.validatedAt);
    });
  });

  test('G2-7.6 · motif d\'écart rendu au chauffeur auteur, au gestionnaire et à l\'administrateur seulement [L1-DRV-02, ADR 0046, ADR 0048, question 40]', async ({
    scene,
  }) => {
    const gestionnaire = scene.client('gestionnaire-test');
    const admin = scene.client('admin-test');
    const support = scene.client('support-test');
    const { api, service } = await scene.chauffeur();
    const motif = 'Reste de monnaie remis au passager, motif e2e confidentiel';

    const creation = await api.creerCourseHelee(scene.decor.depart.point);
    expect(creation.statut, JSON.stringify(creation.corps)).toBe(201);
    scene.suivre(creation.corps.id);
    const fin = await api.terminerCourse(creation.corps.id, undefined, scene.decor.arrivee);
    expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
    const declare = Math.floor(fin.corps.amountDueXof / 2);
    const encaissement = await api.encaisserEspeces(creation.corps.id, declare, undefined, motif);
    expect(encaissement.statut, JSON.stringify(encaissement.corps)).toBe(201);
    const rideId = creation.corps.id;
    const paymentId = encaissement.corps.id;

    // Le motif ne doit jamais apparaître pour ces rôles : ni sous sa clé, ni ailleurs dans le corps.
    const verifierSansMotif = (description: string, corps: unknown): void => {
      expect(JSON.stringify(corps), `${description} ne doit pas contenir le motif`).not.toContain(motif);
    };

    await test.step('getPayment : motif pour le chauffeur auteur, le gestionnaire et l\'administrateur ; absent pour l\'opérateur et le support', async () => {
      for (const [nom, client] of [
        ['chauffeur auteur', api],
        ['gestionnaire', gestionnaire],
        ['administrateur', admin],
      ] as const) {
        const lu = await client.lirePaiement(paymentId);
        expect(lu.statut, `${nom} : ${JSON.stringify(lu.corps)}`).toBe(200);
        expect(lu.corps.discrepancyReason, nom).toBe(motif);
      }
      for (const [nom, client] of [
        ['opérateur', scene.operateur],
        ['support', support],
      ] as const) {
        const lu = await client.lirePaiement(paymentId);
        expect(lu.statut, `${nom} : ${JSON.stringify(lu.corps)}`).toBe(200);
        verifierSansMotif(`getPayment (${nom})`, lu.corps);
        // Le contrat dit « le champ est absent » : un `null` ne fuit rien, mais s'écarte de la lettre du contrat.
        expect.soft(lu.corps, `getPayment (${nom}) : champ absent`).not.toHaveProperty('discrepancyReason');
      }
    });

    await test.step('listRidePayments : même règle, élément par élément', async () => {
      for (const [nom, client] of [
        ['chauffeur auteur', api],
        ['gestionnaire', gestionnaire],
        ['administrateur', admin],
      ] as const) {
        const liste = await client.listerPaiementsCourse(rideId);
        expect(liste.statut, `${nom} : ${JSON.stringify(liste.corps)}`).toBe(200);
        expect(liste.corps.items.find((p) => p.id === paymentId)?.discrepancyReason, nom).toBe(motif);
      }
      for (const [nom, client] of [
        ['opérateur', scene.operateur],
        ['support', support],
      ] as const) {
        const liste = await client.listerPaiementsCourse(rideId);
        expect(liste.statut, `${nom} : ${JSON.stringify(liste.corps)}`).toBe(200);
        expect(liste.corps.items.some((p) => p.id === paymentId), `${nom} voit le paiement`).toBe(true);
        verifierSansMotif(`listRidePayments (${nom})`, liste.corps);
        const element = liste.corps.items.find((p) => p.id === paymentId);
        expect.soft(element, `listRidePayments (${nom}) : champ absent`).not.toHaveProperty('discrepancyReason');
      }
    });

    const recap = await fermerLeService(api, service);
    const remiseId = recap.cashHandoverId as string;

    await test.step('listCashHandoverPayments : réservée au gestionnaire et à l\'administrateur, motif rendu ; 403 aux autres rôles', async () => {
      for (const [nom, client] of [
        ['gestionnaire', gestionnaire],
        ['administrateur', admin],
      ] as const) {
        const liste = await client.listerEncaissementsRemise(remiseId);
        expect(liste.statut, `${nom} : ${JSON.stringify(liste.corps)}`).toBe(200);
        const ligne = liste.corps.items.find((e) => e.paymentId === paymentId);
        expect(ligne?.discrepancyReason, nom).toBe(motif);
        // Aucune donnée du passager dans la vue de caisse : seulement des identifiants et des montants.
        expect(Object.keys(ligne ?? {}).sort()).toEqual(
          ['amountDueXof', 'amountXof', 'collectedAt', 'discrepancyReason', 'discrepancyXof', 'paymentId', 'rideId'].sort(),
        );
      }
      for (const [nom, client] of [
        ['opérateur', scene.operateur],
        ['support', support],
        ['chauffeur', api],
      ] as const) {
        const refus = await client.listerEncaissementsRemise(remiseId);
        expect(refus.statut, `${nom} : ${JSON.stringify(refus.corps)}`).toBe(403);
        verifierSansMotif(`listCashHandoverPayments (${nom})`, refus.corps);
      }
    });

    // La remise est laissée dans un état propre : validée avec commentaire (écart = remis moins attendu).
    const validation = await gestionnaire.validerRemise(remiseId, declare, 'Écart connu (essai e2e)');
    expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
  });

  test('G2-7.7 · fermeture refusée pendant une course, puis acceptée ; seconde fermeture refusée, une seule remise [L1-DRV-01, contrat closeShift]', async ({
    scene,
  }) => {
    const { identite, api, service } = await scene.chauffeur();

    const creation = await api.creerCourseHelee(scene.decor.depart.point);
    expect(creation.statut, JSON.stringify(creation.corps)).toBe(201);
    scene.suivre(creation.corps.id);

    await test.step('Fermeture pendant une course en cours : 409 RIDE_IN_PROGRESS, service resté ouvert, aucune remise', async () => {
      const refus = await api.fermerService(service.id, service.startOdometerKm);
      expect(refus.statut, JSON.stringify(refus.corps)).toBe(409);
      expect(refus.code).toBe('RIDE_IN_PROGRESS');

      const courant = await api.lireServiceCourant();
      expect(courant.statut).toBe(200);
      expect(courant.corps?.id).toBe(service.id);
      const remises = await api.listerRemises({ driverId: identite.driverId });
      expect(remises.filter((r) => r.shiftId === service.id)).toHaveLength(0);
    });

    const fin = await api.terminerCourse(creation.corps.id, undefined, scene.decor.arrivee);
    expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
    const encaissement = await api.encaisserEspeces(creation.corps.id, fin.corps.amountDueXof);
    expect(encaissement.statut, JSON.stringify(encaissement.corps)).toBe(201);

    const cle = nouvelleCle();
    const fermeture = await api.fermerService(service.id, service.startOdometerKm, cle);
    expect(fermeture.statut, JSON.stringify(fermeture.corps)).toBe(200);
    const remiseId = fermeture.corps.cashHandoverId as string;
    expect(remiseId).toBeTruthy();

    await test.step('Seconde fermeture : 409 NO_OPEN_SHIFT ; rejeu de la première à clé identique : réponse d\'origine', async () => {
      const seconde = await api.fermerService(service.id, service.startOdometerKm);
      expect(seconde.statut, JSON.stringify(seconde.corps)).toBe(409);
      expect(seconde.code).toBe('NO_OPEN_SHIFT');

      const rejeu = await api.fermerService(service.id, service.startOdometerKm, cle);
      expect(rejeu.statut, JSON.stringify(rejeu.corps)).toBe(200);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.cashHandoverId).toBe(remiseId);
    });

    await test.step('Une seule remise pour le service (`cash_handovers_shift_uk`, vue par l\'API)', async () => {
      const remises = await api.listerRemises({ driverId: identite.driverId });
      const duService = remises.filter((r) => r.shiftId === service.id);
      expect(duService.map((r) => r.id)).toEqual([remiseId]);
    });

    // Remise laissée propre : validée sans écart.
    const gestionnaire = scene.client('gestionnaire-test');
    const validation = await gestionnaire.validerRemise(remiseId, fin.corps.amountDueXof);
    expect(validation.statut, JSON.stringify(validation.corps)).toBe(200);
  });
});
