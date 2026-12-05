import { nouvelleCle, type Course } from '../outils/api';
import { attendreJusqua, pause } from '../outils/attente';
import { expect, test } from '../outils/fixtures';
import { numeroFictif } from '../donnees/numeros-fictifs';

/**
 * Critère de sortie G2 n° 3 : course saisie par l'opérateur (catalogue `tests/e2e/README.md`, section 4).
 *
 * Première tranche, par l'API et STOMP, sur la pile de développement. Seules les parties qui n'ont pas besoin du
 * chauffeur sont jouées : le préalable P2 (identité du chauffeur par script) n'existe pas encore. Les parties qui en
 * dépendent sont déclarées en `test.skip` avec leur motif, pour rester visibles dans le rapport.
 *
 * Chaque test attache ses preuves au rapport : JRN-API (échanges HTTP sans jeton) et TRAMES (trames STOMP reçues).
 */

const FLEET_RIDES = '/topic/fleet/rides';

/** Attend que la course passe au statut donné (la bascule en `DISPATCH_OPERATEUR` suit la création, après commit). */
async function attendreStatut(
  operateur: { lireCourse: (id: string) => Promise<{ statut: number; corps: Course }> },
  rideId: string,
  statut: string,
): Promise<Course> {
  return attendreJusqua(`la course ${rideId} au statut ${statut}`, async () => {
    const reponse = await operateur.lireCourse(rideId);
    return reponse.statut === 200 && reponse.corps.status === statut ? reponse.corps : undefined;
  });
}

test.describe('Critère 3 — course saisie par l\'opérateur', () => {
  test('G2-3.1 (étapes 1 et 2) · saisie opérateur : tarif lu, course créée, file sans chauffeur, trames temps réel [L1-RID-02, ADR 0007, websocket.md 3.2]', async ({
    scene,
  }) => {
    const { operateur } = scene;

    // L'opérateur est abonné avant la saisie : les trames de la création ne sont pas perdues.
    const stomp = await scene.ouvrirStomp('operateur-test');
    await stomp.abonner(FLEET_RIDES);

    await test.step('Étape 1 : le tarif unique s\'affiche avant validation (jamais une valeur écrite en dur)', async () => {
      const tarif = await operateur.lireTarif();
      expect(tarif.statut).toBe(200);
      expect(tarif.corps.currency).toBe('XOF');
      expect(Number.isInteger(tarif.corps.priceXof)).toBe(true);
      expect(tarif.corps.priceXof).toBeGreaterThan(0);

      const estimation = await operateur.creerEstimation({
        pickup: scene.decor.depart.point,
        dropoff: scene.decor.arrivee.point,
        customerPhone: numeroFictif(),
      });
      expect(estimation.statut, JSON.stringify(estimation.corps)).toBe(201);
      expect(estimation.corps.priceXof).toBe(tarif.corps.priceXof);
      expect(estimation.corps.fareId).toBe(tarif.corps.id);
      expect(estimation.corps.discountXof).toBe(0);
      expect(estimation.corps.amountDueXof).toBe(tarif.corps.priceXof);
      expect(Date.parse(estimation.corps.expiresAt)).toBeGreaterThan(Date.now());
    });

    const { course, estimation } = await scene.creerCourse();
    const tarif = await operateur.lireTarif();

    await test.step('Étape 2 : la course est créée au prix du tarif, puis passe chez l\'opérateur', async () => {
      // Réponse de la création : `RECHERCHE` (la bascule suit la création, après validation de la transaction ;
      // `RideService`, documentation de `createOperatorRide`).
      expect(course.status).toBe('RECHERCHE');
      expect(course.origin).toBe('OPERATEUR');
      expect(course.paymentMethod).toBe('CASH');
      expect(course.announcedPriceXof).toBe(tarif.corps.priceXof);
      expect(course.amountDueXof).toBe(estimation.amountDueXof);
      expect(course.revision).toBeGreaterThanOrEqual(1);

      // Paramètres d'attribution jamais saisis : bascule aussitôt chez l'opérateur (ADR 0039, point 2 ; G2-2.5).
      const enAttente = await attendreStatut(operateur, course.id, 'DISPATCH_OPERATEUR');
      expect(enAttente.revision).toBeGreaterThan(course.revision);

      const file = await operateur.listerDemandesSansChauffeur();
      const dansLaFile = file.find((c) => c.id === course.id);
      expect(dansLaFile, 'la course doit figurer dans « Demandes sans chauffeur »').toBeDefined();
      expect(dansLaFile?.status).toBe('DISPATCH_OPERATEUR');
    });

    await test.step('Étape 2 (suite) : trames RIDE_STATUS_CHANGED sur /topic/fleet/rides', async () => {
      const versRecherche = await stomp.attendreMessage(
        'RIDE_STATUS_CHANGED vers RECHERCHE',
        (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === course.id && m.data['toStatus'] === 'RECHERCHE',
      );
      const versDispatch = await stomp.attendreMessage(
        'RIDE_STATUS_CHANGED vers DISPATCH_OPERATEUR',
        (m) =>
          m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === course.id && m.data['toStatus'] === 'DISPATCH_OPERATEUR',
      );
      for (const trame of [versRecherche, versDispatch]) {
        expect(trame.destination).toBe(FLEET_RIDES);
        expect(trame.messageId).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/);
        expect(Number.isInteger(trame.data['revision'])).toBe(true);
        // Règle de fusion (websocket.md, section 2) : `ride.revision` reprend `revision`, et `ride.status` le statut cible.
        const ride = trame.data['ride'] as { id: string; revision: number; status: string };
        expect(ride.id).toBe(course.id);
        expect(ride.revision).toBe(trame.data['revision']);
        expect(ride.status).toBe(trame.data['toStatus']);
      }
      expect(versDispatch.data['fromStatus']).toBe('RECHERCHE');
      // La bascule est une action du système (L1-DSP-02 ; catalogue G2-2.4).
      expect((versDispatch.data['actor'] as { role?: string } | undefined)?.role).toBe('SYSTEM');
      expect(versDispatch.data['revision'] as number).toBeGreaterThan(versRecherche.data['revision'] as number);
      expect(versDispatch.messageId).not.toBe(versRecherche.messageId);
    });
  });

  test.skip('G2-3.1 (étapes 3 à 5) · attribution, cycle chauffeur, encaissement — dépend de P2 (identité du chauffeur par script, #402, #484, #396) [L1-RID-02, L1-DSP-02]', async () => {
    // Non joué : `assignRideManually`, `markRideArrived`, `startRide`, `completeRide` et `recordCashPayment` exigent un
    // jeton `DRIVER` issu d'un client `fidju-tablette-<tabletId>` (catalogue, préalable P2). À écrire quand le
    // préalable existe.
  });

  test('G2-3.3 (étape 3) · double validation : même clé et même corps, une seule course ; même clé et autre corps, 422 [Idempotence du contrat, ADR 0069]', async ({
    scene,
  }) => {
    const { operateur } = scene;
    const client = numeroFictif();
    const avant = (await operateur.parcourirPages<Course>('/api/v1/rides', { customerPhone: client })).length;

    const estimation = await operateur.creerEstimation({
      pickup: scene.decor.depart.point,
      dropoff: scene.decor.arrivee.point,
      customerPhone: client,
    });
    expect(estimation.statut, JSON.stringify(estimation.corps)).toBe(201);
    const corps = {
      priceEstimateId: estimation.corps.id,
      customerPhone: client,
      customerName: 'Client fictif e2e',
      customerLanguage: 'fr' as const,
      pickup: scene.decor.depart,
      dropoff: scene.decor.arrivee,
      paymentMethod: 'CASH' as const,
    };
    const cle = nouvelleCle();

    const premiere = await operateur.creerCourseOperateur(corps, cle);
    expect(premiere.statut, JSON.stringify(premiere.corps)).toBe(201);
    expect(premiere.rejouee).toBe(false);
    scene.suivre(premiere.corps.id);

    await test.step('Même clé, même corps (double clic) : réponse d\'origine rejouée, aucune seconde course', async () => {
      const rejeu = await operateur.creerCourseOperateur(corps, cle);
      expect(rejeu.statut).toBe(201);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.id).toBe(premiere.corps.id);
      expect(rejeu.corps).toEqual(premiere.corps);

      // Une seule course créée pour ce client, malgré les deux envois.
      const apres = await operateur.parcourirPages<Course>('/api/v1/rides', { customerPhone: client });
      expect(apres.length).toBe(avant + 1);
    });

    await test.step('Même clé, autre corps : 422 IDEMPOTENCY_KEY_REUSED, rien n\'est traité', async () => {
      const autre = await operateur.creerCourseOperateur({ ...corps, note: 'Corps différent, même clé' }, cle);
      expect(autre.statut).toBe(422);
      expect(autre.code).toBe('IDEMPOTENCY_KEY_REUSED');
      expect(autre.rejouee).toBe(false);

      const apres = await operateur.parcourirPages<Course>('/api/v1/rides', { customerPhone: client });
      expect(apres.length).toBe(avant + 1);
    });
  });

  test('G2-3.4 (étapes 1 et 2) · annulation par l\'opérateur avec motif, relue au détail [ADR 0046, cancelRide]', async ({
    scene,
  }) => {
    const { operateur } = scene;
    const stomp = await scene.ouvrirStomp('operateur-test');
    await stomp.abonner(FLEET_RIDES);

    const { course } = await scene.creerCourse();
    await attendreStatut(operateur, course.id, 'DISPATCH_OPERATEUR');

    const motif = 'Client injoignable (essai e2e)';
    const cle = nouvelleCle();

    await test.step('Étape 1 : annuler une course en DISPATCH_OPERATEUR avec un motif', async () => {
      const annulation = await operateur.annulerCourse(course.id, motif, cle);
      expect(annulation.statut, JSON.stringify(annulation.corps)).toBe(200);
      expect(annulation.corps.status).toBe('ANNULEE');

      // Un renvoi avec la même clé rend la réponse d'origine (idempotence).
      const rejeu = await operateur.annulerCourse(course.id, motif, cle);
      expect(rejeu.statut).toBe(200);
      expect(rejeu.rejouee).toBe(true);
    });

    await test.step('Étape 2 : relire la course au détail (getRide)', async () => {
      const detail = await operateur.lireCourse(course.id);
      expect(detail.statut).toBe(200);
      expect(detail.corps.status).toBe('ANNULEE');
      expect(detail.corps.cancellation?.reason).toBe(motif);
      expect(detail.corps.cancellation?.cancelledBy.role).toBe('OPERATOR');
      expect(detail.corps.cancellation?.fromStatus).toBe('DISPATCH_OPERATEUR');
      expect(detail.corps.cancellation?.cancelledAt).toBeTruthy();

      const file = await operateur.listerDemandesSansChauffeur();
      expect(file.find((c) => c.id === course.id)).toBeUndefined();
    });

    await test.step('Trame RIDE_STATUS_CHANGED vers ANNULEE sur /topic/fleet/rides', async () => {
      const trame = await stomp.attendreMessage(
        'RIDE_STATUS_CHANGED vers ANNULEE',
        (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === course.id && m.data['toStatus'] === 'ANNULEE',
      );
      expect(trame.data['fromStatus']).toBe('DISPATCH_OPERATEUR');
    });

    await test.step('Annuler une seconde fois avec une autre clé : 409 RIDE_NOT_CANCELLABLE', async () => {
      const seconde = await operateur.annulerCourse(course.id, motif);
      expect(seconde.statut).toBe(409);
      expect(seconde.code).toBe('RIDE_NOT_CANCELLABLE');
    });
  });

  test.skip('G2-3.4 (étape 3) · annuler une course déjà prise en charge : RIDE_NOT_CANCELLABLE — dépend de P2 (attribution à un chauffeur) [ADR 0046]', async () => {
    // Non joué : une course `EN_COURSE` s'obtient par `assignRideManually` puis `startRide`, donc par un chauffeur
    // identifié (préalable P2). Le `409 RIDE_NOT_CANCELLABLE` sur une course déjà annulée est couvert ci-dessus, mais il
    // ne remplace pas le cas « après la prise en charge ».
  });

  test('G2-3.4 (étape 4) · /topic/fleet/rides : refusé à l\'administrateur (ERROR FORBIDDEN), admis au support [websocket.md 3.2, contrat 3.7.0]', async ({
    scene,
  }) => {
    await test.step('Administrateur : SUBSCRIBE refusé par une trame ERROR FORBIDDEN, aucun message reçu', async () => {
      const admin = await scene.ouvrirStomp('admin-test');
      await admin.abonner(FLEET_RIDES, 250);
      const erreur = await admin.attendreErreur();
      expect(erreur.message).toBe('FORBIDDEN');
      await pause(500);
      expect(admin.messages).toHaveLength(0);
    });

    await test.step('Support : abonnement admis (pas d\'ERROR) et les trames des courses arrivent', async () => {
      const support = await scene.ouvrirStomp('support-test');
      await support.abonner(FLEET_RIDES);
      expect(support.erreurs).toHaveLength(0);

      // Preuve positive : une course créée par l'opérateur parvient au support abonné.
      const { course } = await scene.creerCourse();
      const trame = await support.attendreMessage(
        'une trame RIDE_STATUS_CHANGED de la course créée',
        (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === course.id,
      );
      expect(trame.destination).toBe(FLEET_RIDES);
      expect(support.erreurs).toHaveLength(0);
    });
  });

});
