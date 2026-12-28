import { type Course, type Proposition } from '../outils/api';
import { attendreJusqua } from '../outils/attente';
import {
  DELAI_DE_REPONSE_LONG_SECONDES,
  RAYON_D_ESSAI_METRES,
  saisirParametresDAttribution,
  TENTATIVES_D_ESSAI,
} from '../outils/attribution';
import { lireConfig } from '../outils/config';
import { expect, test } from '../outils/fixtures';
import { construirePoints, garantirParametresDeSuivi, instantsEspaces } from '../outils/positions';
import { type MessageTempsReel } from '../outils/stomp';
import { attendreAgeDuService } from '../outils/tablette-silencieuse';

/**
 * Critère de sortie G2 n° 3, scénario G2-3.5 : une course saisie par l'opérateur suit le même cycle que celle de l'app,
 * attribution automatique comprise (L1-RID-02, L1-DSP-01 ; contrat, `createOperatorRide`). G2-3.1 joue la même course
 * par l'attribution à la main, et G2-2.3 l'attribution automatique pour une course de l'app seulement.
 *
 * Par l'API et STOMP, avec le seul tricycle du préalable P2, posé au point de départ avant la saisie. Ce fichier
 * s'appelle `g2-8-6-…` pour passer après les scénarios qui exigent des paramètres d'attribution « jamais saisis » : il
 * les saisit (valeurs d'essai, sans règle métier, `outils/attribution.ts`) et ils ne s'effacent pas.
 *
 * Données : numéro de client fictif (`donnees/numeros-fictifs.ts`), lieux de la zone, position GPS fictive.
 *
 * Preuves : JRN-API (opérateur, administrateur, chauffeur) et TRAMES (`/topic/fleet/rides`).
 */

const FLEET_RIDES = '/topic/fleet/rides';
const ATTENTE_PROPOSITION_MS = 15_000;

test.describe('Critère 3 — course saisie par l\'opérateur, attribution automatique', () => {
  test('G2-3.5 · la course saisie est proposée au tricycle, acceptée, menée jusqu\'à PAYEE, sans passer chez l\'opérateur [L1-RID-02, L1-DSP-01]', async ({
    scene,
  }, testInfo) => {
    const { operateur } = scene;
    await saisirParametresDAttribution(scene.client('admin-test'), DELAI_DE_REPONSE_LONG_SECONDES, lireConfig());
    testInfo.annotations.push({
      type: 'parametres-d-essai',
      description: `rayon ${RAYON_D_ESSAI_METRES} m, réponse ${DELAI_DE_REPONSE_LONG_SECONDES} s, ${TENTATIVES_D_ESSAI} tentatives : valeurs d'essai, sans règle métier`,
    });
    await garantirParametresDeSuivi(scene.client('admin-test'));
    const chauffeur = await scene.chauffeur();
    const { identite, api, service } = chauffeur;

    await test.step('Préparation : le tricycle en service envoie une position au point de départ', async () => {
      const debut = await attendreAgeDuService(service);
      const points = construirePoints(scene.decor.depart.point, instantsEspaces(Date.now() - 100, 1, 400, debut));
      const envoi = await api.envoyerPositions(service.id, points);
      expect(envoi.statut, `submitPositions : ${JSON.stringify(envoi.corps)}`).toBe(200);
      expect(envoi.corps.acceptedCount).toBe(1);
    });

    const flotte = await scene.ouvrirStomp('operateur-test');
    await flotte.abonner(FLEET_RIDES);

    const saisie = await scene.creerCourse();
    const rideId = saisie.course.id;
    expect(saisie.course.status).toBe('RECHERCHE');
    expect(saisie.course.origin).toBe('OPERATEUR');

    let proposition!: Proposition;
    await test.step('La course saisie est proposée au tricycle, sans le numéro ni le nom du client', async () => {
      proposition = await attendreJusqua(
        `une proposition pour la course ${rideId}`,
        async () => {
          const lue = await api.lirePropositionCourante();
          return lue.statut === 200 && lue.corps?.rideId === rideId ? lue.corps : undefined;
        },
        { delaiMs: ATTENTE_PROPOSITION_MS },
      );
      expect(proposition.status).toBe('PENDING');
      expect(proposition.attempt).toBe(1);
      expect(proposition.paymentMethod).toBe('CASH');
      expect(proposition.announcedPriceXof).toBe(saisie.course.announcedPriceXof);
      // Ni le numéro ni le nom du client dans la proposition (websocket.md 3.6, minimisation), comme en G2-2.3.
      const cles = Object.keys(proposition);
      for (const interdite of ['customerPhone', 'customerName', 'passenger', 'phone']) {
        expect(cles, `la proposition ne porte pas « ${interdite} »`).not.toContain(interdite);
      }
      const texte = JSON.stringify(proposition);
      expect(texte, 'numéro du client dans la proposition').not.toContain(saisie.corps.customerPhone.slice(1));
      expect(texte, 'numéro national du client dans la proposition').not.toContain(saisie.corps.customerPhone.slice(-9));
      expect(texte, 'nom du client dans la proposition').not.toContain(saisie.corps.customerName as string);
    });

    await test.step('Le chauffeur accepte puis mène la course : arrivée, démarrage, fin, encaissement en espèces', async () => {
      const acceptee = await api.accepterProposition(proposition.id);
      expect(acceptee.statut, JSON.stringify(acceptee.corps)).toBe(200);
      expect(acceptee.corps.status).toBe('ACCEPTEE');

      const attribuee = await operateur.lireCourse(rideId);
      expect(attribuee.corps.driver?.id).toBe(identite.driverId);
      expect(attribuee.corps.vehicle?.id).toBe(identite.vehicleId);
      expect(attribuee.corps.shiftId).toBe(service.id);

      const arrivee = await api.signalerArrivee(rideId);
      expect(arrivee.statut, JSON.stringify(arrivee.corps)).toBe(200);
      expect(arrivee.corps.status).toBe('SUR_PLACE');
      const depart = await api.demarrerCourse(rideId);
      expect(depart.statut, JSON.stringify(depart.corps)).toBe(200);
      expect(depart.corps.status).toBe('EN_COURSE');
      const fin = await api.terminerCourse(rideId);
      expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
      expect(fin.corps.status).toBe('TERMINEE');
      expect(fin.corps.amountDueXof).toBe(saisie.course.amountDueXof);

      const encaissement = await api.encaisserEspeces(rideId, fin.corps.amountDueXof);
      expect(encaissement.statut, JSON.stringify(encaissement.corps)).toBe(201);
      expect(encaissement.corps.status).toBe('SUCCEEDED');

      const lue = await operateur.lireCourse(rideId);
      expect(lue.corps.status).toBe('PAYEE');
      expect(lue.corps.finalPriceXof).toBe(fin.corps.amountDueXof);
      const enAttente = await operateur.listerDemandesSansChauffeur();
      expect(enAttente.map((c) => c.id)).not.toContain(rideId);
    });

    await test.step('Journal et trames : aucun passage par DISPATCH_OPERATEUR, chaque étape avec son auteur', async () => {
      const journal = await operateur.listerEvenementsCourse(rideId);
      expect(journal.statut, JSON.stringify(journal.corps)).toBe(200);
      expect(journal.corps.items.map((e) => [e.toStatus, e.actor.role])).toEqual([
        ['DEMANDEE', 'OPERATOR'],
        ['RECHERCHE', 'SYSTEM'],
        ['ACCEPTEE', 'DRIVER'],
        ['SUR_PLACE', 'DRIVER'],
        ['EN_COURSE', 'DRIVER'],
        ['TERMINEE', 'DRIVER'],
        ['PAYEE', 'DRIVER'],
      ]);

      const cycle = ['RECHERCHE', 'ACCEPTEE', 'SUR_PLACE', 'EN_COURSE', 'TERMINEE', 'PAYEE'];
      const trames: MessageTempsReel[] = [];
      for (const cible of cycle) {
        trames.push(
          await flotte.attendreMessage(
            `RIDE_STATUS_CHANGED vers ${cible}`,
            (m) => m.type === 'RIDE_STATUS_CHANGED' && m.data['rideId'] === rideId && m.data['toStatus'] === cible,
          ),
        );
      }
      const revisions = trames.map((t) => t.data['revision'] as number);
      expect(revisions).toEqual([...new Set(revisions)].sort((a, b) => a - b));
      expect((trames[trames.length - 1]?.data['ride'] as Course).status).toBe('PAYEE');
      expect(
        flotte.messages.filter((m) => m.data['rideId'] === rideId && m.data['toStatus'] === 'DISPATCH_OPERATEUR'),
      ).toEqual([]);
    });
  });
});
