import { nouvelleCle, type Course } from '../outils/api';
import { expect, test } from '../outils/fixtures';
import { type MessageTempsReel } from '../outils/stomp';

/**
 * Critère de sortie G2 n° 4 : course hélée démarrée et encaissée depuis la tablette (catalogue `tests/e2e/README.md`,
 * section 4). Partie API seulement : le bouton unique et la file locale du téléphone ne sont pas joués ici.
 *
 * Le chauffeur est celui du préalable P2 (`scene.chauffeur()` : service ouvert sur le véhicule de sa tablette).
 * Preuves : JRN-API (opérateur), JRN-API (chauffeur), TRAMES (`/topic/fleet/rides`).
 */

const FLEET_RIDES = '/topic/fleet/rides';

test.describe('Critère 4 — course hélée', () => {
  test('G2-4.1 · un geste, course EN_COURSE au tarif unique, destination sans effet sur le prix, fin de course, encaissement en espèces [L1-RID-03, ADR 0007, createHailedRide]', async ({
    scene,
  }) => {
    const { operateur } = scene;
    const stomp = await scene.ouvrirStomp('operateur-test');
    await stomp.abonner(FLEET_RIDES);
    const { identite, api, service } = await scene.chauffeur();

    const tarif = await operateur.lireTarif();
    expect(tarif.statut, JSON.stringify(tarif.corps)).toBe(200);
    const prix = tarif.corps.priceXof;
    expect(prix).toBeGreaterThan(0);

    let course: Course | undefined;
    const cleCreation = nouvelleCle();
    await test.step('Étape 1 : le geste crée la course EN_COURSE, origine HELEE, au tarif unique en vigueur', async () => {
      const creation = await api.creerCourseHelee(scene.decor.depart.point, undefined, cleCreation);
      expect(creation.statut, JSON.stringify(creation.corps)).toBe(201);
      course = creation.corps;
      scene.suivre(course.id);
      expect(course.status).toBe('EN_COURSE');
      expect(course.origin).toBe('HELEE');
      // Mode prévu : CASH à la création (contrat, createHailedRide, ADR 0082 décision 3).
      expect(course.paymentMethod).toBe('CASH');
      // Prix annoncé = tarif unique lu avant le geste (ADR 0007), sans réduction.
      expect(course.announcedPriceXof).toBe(prix);
      expect(course.discountXof).toBe(0);
      expect(course.amountDueXof).toBe(prix);
      // Vue du chauffeur : `driver` n'est pas servi (RideViews, schéma Ride : « servi au back-office seulement,
      // toujours null pour le passager et le chauffeur », ADR 0033 décisions ouvertes). Null ou clé absente : les
      // deux sont acceptés par le contrat (`driver` nullable).
      expect(course.driver ?? null).toBeNull();
      // `vehicle` et `shiftId` sont servis au chauffeur (`shiftId` n'est masqué qu'au passager).
      expect(course.vehicle?.id).toBe(identite.vehicleId);
      expect(course.shiftId).toBe(service.id);
      // Le chauffeur de la course se vérifie sur la vue du back-office (RideViews, `RideDrivers`).
      const vueOperateur = await operateur.lireCourse(course.id);
      expect(vueOperateur.statut, JSON.stringify(vueOperateur.corps)).toBe(200);
      expect(vueOperateur.corps.driver?.id).toBe(identite.driverId);
      expect(vueOperateur.corps.vehicle?.id).toBe(identite.vehicleId);

      // Geste rejoué (même clé) : la même course, aucune seconde création.
      const rejeu = await api.creerCourseHelee(scene.decor.depart.point, undefined, cleCreation);
      expect(rejeu.statut).toBe(201);
      expect(rejeu.rejouee).toBe(true);
      expect(rejeu.corps.id).toBe(course.id);

      // Une course active : un second geste est refusé (contrat, createHailedRide : RIDE_IN_PROGRESS).
      const second = await api.creerCourseHelee(scene.decor.depart.point);
      expect(second.statut, JSON.stringify(second.corps)).toBe(409);
      expect(second.code).toBe('RIDE_IN_PROGRESS');
    });
    const rideId = (course as Course).id;

    await test.step('Étape 2 : la course apparaît en direct au back-office (RIDE_STATUS_CHANGED, fromStatus null)', async () => {
      const trame = await stomp.attendreMessage(
        'RIDE_STATUS_CHANGED vers EN_COURSE (course hélée)',
        (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === rideId && m.data['toStatus'] === 'EN_COURSE',
      );
      expect(trame.destination).toBe(FLEET_RIDES);
      expect(trame.data['origin']).toBe('HELEE');
      expect(trame.data['fromStatus']).toBeNull();
      expect((trame.data['actor'] as { role?: string } | undefined)?.role).toBe('DRIVER');
      const ride = trame.data['ride'] as { id: string; status: string; origin: string };
      expect(ride.id).toBe(rideId);
      expect(ride.origin).toBe('HELEE');

      // Le back-office la retrouve aussi par le détail.
      const detail = await operateur.lireCourse(rideId);
      expect(detail.statut).toBe(200);
      expect(detail.corps.status).toBe('EN_COURSE');
      expect(detail.corps.origin).toBe('HELEE');
    });

    await test.step('Étape 3 : la destination saisie en cours de course ne change pas le prix', async () => {
      const destination = await api.definirDestination(rideId, scene.decor.arrivee);
      expect(destination.statut, JSON.stringify(destination.corps)).toBe(200);
      expect(destination.corps.status).toBe('EN_COURSE');
      expect(destination.corps.announcedPriceXof).toBe(prix);
      expect(destination.corps.amountDueXof).toBe(prix);
      await stomp.attendreMessage(
        'RIDE_UPDATED (destination)',
        (m) =>
          m.type === 'RIDE_UPDATED' &&
          m.data['rideId'] === rideId &&
          Array.isArray(m.data['changes']) &&
          (m.data['changes'] as string[]).includes('dropoff'),
      );
    });

    await test.step('Étapes 4 et 5 : fin de course, puis encaissement en espèces : PAYEE au prix annoncé', async () => {
      const fin = await api.terminerCourse(rideId);
      expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
      expect(fin.corps.status).toBe('TERMINEE');
      expect(fin.corps.announcedPriceXof).toBe(prix);
      expect(fin.corps.amountDueXof).toBe(prix);

      const encaissement = await api.encaisserEspeces(rideId, prix);
      expect(encaissement.statut, JSON.stringify(encaissement.corps)).toBe(201);
      expect(encaissement.corps.status).toBe('SUCCEEDED');
      expect(encaissement.corps.amountXof).toBe(prix);

      const detail = await operateur.lireCourse(rideId);
      expect(detail.corps.status).toBe('PAYEE');
      expect(detail.corps.finalPriceXof).toBe(prix);
      // Course hélée : aucun compte passager (backend/README.md, « Position du chauffeur pour le passager »).
      expect(detail.corps.origin).toBe('HELEE');
    });

    await test.step('Trames : EN_COURSE, TERMINEE, PAYEE, révisions croissantes', async () => {
      const cycle = ['EN_COURSE', 'TERMINEE', 'PAYEE'];
      const trames: MessageTempsReel[] = [];
      for (const statut of cycle) {
        trames.push(
          await stomp.attendreMessage(
            `RIDE_STATUS_CHANGED vers ${statut}`,
            (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === rideId && m.data['toStatus'] === statut,
          ),
        );
      }
      trames.forEach((trame, index) => {
        if (index > 0) {
          expect(trame.data['fromStatus']).toBe(cycle[index - 1]);
          expect(trame.data['revision'] as number).toBeGreaterThan(trames[index - 1]?.data['revision'] as number);
        }
      });
    });
  });

  test('G2-4.1 (variante) · destination donnée seulement à la fin : exigée par la fin de course, et sans effet sur le prix [L1-RID-03, contrat completeRide]', async ({
    scene,
  }) => {
    const { operateur } = scene;
    const { api } = await scene.chauffeur();
    const tarif = await operateur.lireTarif();
    expect(tarif.statut).toBe(200);
    const prix = tarif.corps.priceXof;

    // Départ et destination inversés par rapport au premier scénario : un autre trajet, le même prix.
    const creation = await api.creerCourseHelee(scene.decor.arrivee.point);
    expect(creation.statut, JSON.stringify(creation.corps)).toBe(201);
    scene.suivre(creation.corps.id);
    expect(creation.corps.announcedPriceXof).toBe(prix);

    // Course hélée sans destination : la fin de course l'exige (contrat, completeRide).
    const sansDestination = await api.terminerCourse(creation.corps.id);
    expect(sansDestination.statut, JSON.stringify(sansDestination.corps)).toBe(422);
    expect(sansDestination.code).toBe('DROPOFF_REQUIRED');
    const toujoursEnCours = await operateur.lireCourse(creation.corps.id);
    expect(toujoursEnCours.corps.status).toBe('EN_COURSE');

    const fin = await api.terminerCourse(creation.corps.id, undefined, scene.decor.depart);
    expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
    expect(fin.corps.status).toBe('TERMINEE');
    expect(fin.corps.announcedPriceXof).toBe(prix);
    expect(fin.corps.amountDueXof).toBe(prix);

    // Une destination ne se renseigne plus une fois la course terminée (contrat, setRideDropoff).
    const tardive = await api.definirDestination(creation.corps.id, scene.decor.arrivee);
    expect(tardive.statut, JSON.stringify(tardive.corps)).toBe(409);
    expect(tardive.code).toBe('DROPOFF_NOT_EDITABLE');

    const encaissement = await api.encaisserEspeces(creation.corps.id, prix);
    expect(encaissement.statut, JSON.stringify(encaissement.corps)).toBe(201);
    const detail = await operateur.lireCourse(creation.corps.id);
    expect(detail.corps.status).toBe('PAYEE');
    expect(detail.corps.finalPriceXof).toBe(prix);
  });

  test('G2-4.2 · refus sans service ouvert : 409 NO_OPEN_SHIFT, aucune course créée [contrat createHailedRide, backend/README.md « Tablette appelante »]', async ({
    scene,
  }) => {
    const { identite, api } = await scene.chauffeurHorsService();

    const service = await api.lireServiceCourant();
    expect(service.statut, 'le chauffeur ne doit avoir aucun service ouvert').toBe(204);

    const avant = await scene.operateur.parcourirPages<Course>('/api/v1/rides', { driverId: identite.driverId });
    const refus = await api.creerCourseHelee(scene.decor.depart.point);
    expect(refus.statut, JSON.stringify(refus.corps)).toBe(409);
    expect(refus.code).toBe('NO_OPEN_SHIFT');

    const apres = await scene.operateur.parcourirPages<Course>('/api/v1/rides', { driverId: identite.driverId });
    expect(apres.length).toBe(avant.length);
  });
});
