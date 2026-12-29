import { nouvelleCle, type Course, type Proposition, type ReponseApi } from '../outils/api';
import { attendreJusqua, pause } from '../outils/attente';
import { DELAI_DE_REPONSE_LONG_SECONDES, saisirParametresDAttribution } from '../outils/attribution';
import { lireConfig } from '../outils/config';
import { expect, test, type CourseDeTest, type Scene, type SceneChauffeur } from '../outils/fixtures';
import { cheminsAvecNumero } from '../outils/numero-client';
import { construirePoints, garantirParametresDeSuivi, instantsEspaces } from '../outils/positions';
import { type SessionStomp } from '../outils/stomp';
import { attendreAgeDuService } from '../outils/tablette-silencieuse';

/**
 * Critère de sortie G2 n° 3, scénario G2-3.6 : le numéro du client d'une course saisie par l'opérateur est rendu au
 * chauffeur pendant la course, puis ne l'est plus une fois la course `PAYEE`, ni par REST ni en temps réel (ADR 0019 ;
 * contrat, `getRide` et `acceptDispatchOffer` ; `websocket.md`, section 3.4). Demande de l'agent `conformite` (#510).
 *
 * Les sources concordent sur `ACCEPTEE` et `SUR_PLACE` (numéro rendu) et sur `PAYEE` (numéro absent). Elles se
 * contredisent sur `EN_COURSE` et `TERMINEE` : voir le test `fixme` en fin de fichier. Le premier test ne juge pas ces
 * deux états, il note seulement ce que le cœur rend.
 *
 * Ce fichier passe après les scénarios qui exigent des paramètres d'attribution « jamais saisis » : il les saisit.
 *
 * Données : numéro de client fictif (`donnees/numeros-fictifs.ts`), lieux de la zone, position GPS fictive.
 *
 * Preuves : JRN-API (opérateur, administrateur, chauffeur) et TRAMES (chauffeur).
 */

const FILE_DES_PROPOSITIONS = '/user/queue/dispatch/offers';
const ATTENTE_PROPOSITION_MS = 15_000;

interface CourseAcceptee {
  saisie: CourseDeTest;
  rideId: string;
  numero: string;
  chauffeur: SceneChauffeur;
  stomp: SessionStomp;
  proposition: Proposition;
  cleAcceptation: string;
  acceptee: ReponseApi<Course>;
}

/** Course saisie par l'opérateur, proposée au tricycle du préalable P2 et acceptée par son chauffeur (comme G2-3.5). */
async function courseSaisieAcceptee(scene: Scene): Promise<CourseAcceptee> {
  await saisirParametresDAttribution(scene.client('admin-test'), DELAI_DE_REPONSE_LONG_SECONDES, lireConfig());
  await garantirParametresDeSuivi(scene.client('admin-test'));
  const chauffeur = await scene.chauffeur();
  const { api, service } = chauffeur;

  const debut = await attendreAgeDuService(service);
  const points = construirePoints(scene.decor.depart.point, instantsEspaces(Date.now() - 100, 1, 400, debut));
  const envoi = await api.envoyerPositions(service.id, points);
  expect(envoi.statut, `submitPositions : ${JSON.stringify(envoi.corps)}`).toBe(200);

  const stomp = await scene.ouvrirStompChauffeur();
  await stomp.abonner(FILE_DES_PROPOSITIONS);

  const saisie = await scene.creerCourse();
  const rideId = saisie.course.id;
  const proposition = await attendreJusqua(
    `une proposition pour la course ${rideId}`,
    async () => {
      const lue = await api.lirePropositionCourante();
      return lue.statut === 200 && lue.corps?.rideId === rideId ? lue.corps : undefined;
    },
    { delaiMs: ATTENTE_PROPOSITION_MS },
  );

  const cleAcceptation = nouvelleCle();
  const acceptee = await api.accepterProposition(proposition.id, cleAcceptation);
  expect(acceptee.statut, JSON.stringify(acceptee.corps)).toBe(200);
  expect(acceptee.corps.status).toBe('ACCEPTEE');

  return {
    saisie,
    rideId,
    numero: saisie.corps.customerPhone,
    chauffeur,
    stomp,
    proposition,
    cleAcceptation,
    acceptee,
  };
}

test.describe('Critère 3 — numéro du client vu par le chauffeur', () => {
  test('G2-3.6 · le numéro est rendu au chauffeur en ACCEPTEE et SUR_PLACE, puis absent de tout ce qu\'il lit et reçoit après PAYEE [L1-RID-02, ADR 0019, getRide, websocket.md 3.4]', async ({
    scene,
  }, testInfo) => {
    const { operateur } = scene;
    const { rideId, numero, chauffeur, stomp, proposition, cleAcceptation, acceptee } = await courseSaisieAcceptee(scene);
    const { api, service } = chauffeur;
    const statut = `/topic/rides/${rideId}/status`;
    await stomp.abonner(statut);

    const sansNumero = (lecture: string, corps: unknown): void => {
      expect(cheminsAvecNumero(corps, numero), `numéro du client dans ${lecture}`).toEqual([]);
    };
    const cleArrivee = nouvelleCle();
    let prixDu = 0;

    await test.step('Témoin positif en ACCEPTEE : la réponse d\'acceptation et getRide portent le numéro', async () => {
      expect(acceptee.corps.passenger?.phoneNumber).toBe(numero);
      const vue = await api.lireCourse(rideId);
      expect(vue.statut, JSON.stringify(vue.corps)).toBe(200);
      expect(vue.corps.passenger?.phoneNumber).toBe(numero);
      // La proposition, avant l'acceptation, ne le portait pas (websocket.md 3.6).
      sansNumero('la proposition lue par REST', proposition);
      const offre = await stomp.attendreMessage(
        'DISPATCH_OFFER de la course',
        (m) => m.type === 'DISPATCH_OFFER' && (m.data['offer'] as Proposition | undefined)?.rideId === rideId,
      );
      sansNumero('le message DISPATCH_OFFER', offre.data);
    });

    await test.step('Témoin positif en SUR_PLACE : réponse REST et message temps réel du chauffeur', async () => {
      const arrivee = await api.signalerArrivee(rideId, cleArrivee);
      expect(arrivee.statut, JSON.stringify(arrivee.corps)).toBe(200);
      expect(arrivee.corps.status).toBe('SUR_PLACE');
      expect(arrivee.corps.passenger?.phoneNumber).toBe(numero);
      const message = await stomp.attendreMessage(
        'RIDE_STATUS_CHANGED vers SUR_PLACE',
        (m) => m.destination === statut && m.type === 'RIDE_STATUS_CHANGED' && m.data['toStatus'] === 'SUR_PLACE',
      );
      expect((message.data['ride'] as Course).passenger?.phoneNumber).toBe(numero);
    });

    await test.step('EN_COURSE puis TERMINEE : rendu noté, non jugé (sources en désaccord, test fixme)', async () => {
      const depart = await api.demarrerCourse(rideId);
      expect(depart.statut, JSON.stringify(depart.corps)).toBe(200);
      const fin = await api.terminerCourse(rideId);
      expect(fin.statut, JSON.stringify(fin.corps)).toBe(200);
      expect(fin.corps.status).toBe('TERMINEE');
      prixDu = fin.corps.amountDueXof;
      for (const reponse of [depart, fin]) {
        testInfo.annotations.push({
          type: 'numero-rendu-au-chauffeur',
          description: `${reponse.corps.status} : ${reponse.corps.passenger?.phoneNumber ? 'rendu' : 'absent'}`,
        });
      }
    });

    await test.step('Encaissement en espèces : course PAYEE, réponses du paiement sans le numéro', async () => {
      const encaissement = await api.encaisserEspeces(rideId, prixDu);
      expect(encaissement.statut, JSON.stringify(encaissement.corps)).toBe(201);
      sansNumero('recordCashPayment', encaissement.corps);
      sansNumero('getPayment', (await api.lirePaiement(encaissement.corps.id)).corps);
      sansNumero('listRidePayments', (await api.listerPaiementsCourse(rideId)).corps);
    });

    await test.step('REST après PAYEE : getRide, listRides, journal, rejeux de l\'acceptation et de l\'arrivée', async () => {
      const vue = await api.lireCourse(rideId);
      expect(vue.statut, JSON.stringify(vue.corps)).toBe(200);
      expect(vue.corps.status).toBe('PAYEE');
      expect(vue.corps.passenger?.phoneNumber ?? null).toBeNull();
      sansNumero('getRide', vue.corps);

      const liste = await api.parcourirPages<Course>('/api/v1/rides', { shiftId: service.id });
      expect(liste.map((c) => c.id), 'la course doit être dans la liste du chauffeur').toContain(rideId);
      sansNumero('listRides', liste);

      const journal = await api.listerEvenementsCourse(rideId);
      expect(journal.statut, JSON.stringify(journal.corps)).toBe(200);
      sansNumero('listRideEvents', journal.corps);

      // Les réponses mémorisées avec leur clé portaient le numéro : le rejeu ne doit pas le rendre (ADR 0019).
      const rejeuAcceptation = await api.accepterProposition(proposition.id, cleAcceptation);
      expect(rejeuAcceptation.statut, JSON.stringify(rejeuAcceptation.corps)).toBe(200);
      expect(rejeuAcceptation.rejouee).toBe(true);
      sansNumero('le rejeu de acceptDispatchOffer', rejeuAcceptation.corps);

      const rejeuArrivee = await api.signalerArrivee(rideId, cleArrivee);
      expect(rejeuArrivee.statut, JSON.stringify(rejeuArrivee.corps)).toBe(200);
      expect(rejeuArrivee.rejouee).toBe(true);
      expect(rejeuArrivee.corps.status, 'corps mémorisé de l\'arrivée').toBe('SUR_PLACE');
      sansNumero('le rejeu de markRideArrived', rejeuArrivee.corps);
    });

    await test.step('Temps réel après PAYEE : PAYMENT_RECEIVED et RIDE_STATUS_CHANGED arrivent sans le numéro', async () => {
      for (const type of ['PAYMENT_RECEIVED', 'RIDE_STATUS_CHANGED']) {
        const message = await stomp.attendreMessage(
          `${type} de la course payée`,
          (m) => m.destination === statut && m.type === type && (m.data['ride'] as Course).status === 'PAYEE',
        );
        const course = message.data['ride'] as Course;
        expect(course.passenger?.phoneNumber ?? null).toBeNull();
      }
      await pause(1_500);
      const apresPaiement = stomp.messages.filter(
        (m) => (m.data['ride'] as Course | undefined)?.id === rideId && (m.data['ride'] as Course).status === 'PAYEE',
      );
      expect(apresPaiement.length).toBeGreaterThanOrEqual(2);
      sansNumero('les messages reçus après PAYEE', apresPaiement.map((m) => m.data));
    });

    await test.step('Après la fermeture du service : récapitulatif, remise et course sans le numéro', async () => {
      const fermeture = await api.fermerService(service.id, service.startOdometerKm);
      expect(fermeture.statut, JSON.stringify(fermeture.corps)).toBe(200);
      sansNumero('closeShift', fermeture.corps);
      const remise = await api.lireRemise(fermeture.corps.cashHandoverId as string);
      expect(remise.statut, JSON.stringify(remise.corps)).toBe(200);
      sansNumero('getCashHandover', remise.corps);
      const vue = await api.lireCourse(rideId);
      expect(vue.statut, JSON.stringify(vue.corps)).toBe(200);
      sansNumero('getRide après la fermeture du service', vue.corps);
    });

    await test.step('Témoin : le numéro est toujours en base, l\'opérateur le relit (ADR 0061, décision 8)', async () => {
      const vue = await operateur.lireCourse(rideId);
      expect(vue.statut, JSON.stringify(vue.corps)).toBe(200);
      expect(vue.corps.passenger?.phoneNumber).toBe(numero);
    });
  });

  // Écart entre les sources, à trancher hors de ce scénario (CLAUDE.md : ne pas arbitrer seul).
  // - contrat, description de `getRide`, schéma `PassengerSummary` et `websocket.md` 3.4 : numéro visible du chauffeur de
  //   `ACCEPTEE` à `TERMINEE` ;
  // - ADR 0019 (conséquences) et contrat, `acceptDispatchOffer` : de `ACCEPTEE` à `SUR_PLACE` seulement.
  // Le cœur suit l'ADR 0019 (`RideRules.driverSeesCustomerPhone`). L'alignement du contrat sur l'ADR est suivi par
  // l'issue #26 (constat B9 : numéro du client visible du chauffeur jusqu'à `SUR_PLACE`).
  // Le corps du test suit la lecture du contrat (`getRide`) : il ne doit pas être activé tel quel avant cet alignement,
  // car l'ADR prime. Après l'alignement, il est à réécrire pour attendre le numéro absent dans ces deux états.
  test.fixme('G2-3.6 (EN_COURSE, TERMINEE) · numéro rendu au chauffeur selon getRide ; le cœur suit l\'ADR 0019 et le masque [contrat en désaccord avec l\'ADR 0019]', async ({
    scene,
  }) => {
    const { rideId, numero, chauffeur } = await courseSaisieAcceptee(scene);
    const { api } = chauffeur;
    expect((await api.signalerArrivee(rideId)).statut).toBe(200);
    expect((await api.demarrerCourse(rideId)).statut).toBe(200);
    expect((await api.lireCourse(rideId)).corps.passenger?.phoneNumber).toBe(numero);
    expect((await api.terminerCourse(rideId)).statut).toBe(200);
    expect((await api.lireCourse(rideId)).corps.passenger?.phoneNumber).toBe(numero);
  });
});
