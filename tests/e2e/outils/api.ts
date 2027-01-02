import { randomUUID } from 'node:crypto';
import { lireConfig, type Config } from './config';
import { jetonDe, type CompteTest } from './jetons';

/** Point WGS84 du contrat (`Point`). */
export interface Point {
  lat: number;
  lng: number;
}

/** Lieu du contrat (`Place`). */
export interface Lieu {
  point: Point;
  label?: string | null;
  landmarkId?: string | null;
}

export type StatutCourse =
  | 'DEMANDEE'
  | 'RECHERCHE'
  | 'DISPATCH_OPERATEUR'
  | 'ACCEPTEE'
  | 'SUR_PLACE'
  | 'EN_COURSE'
  | 'TERMINEE'
  | 'PAYEE'
  | 'ANNULEE';

/** Extrait du schéma `Ride` utile aux scénarios. */
export interface Course {
  id: string;
  origin: string;
  status: StatutCourse;
  version: number;
  revision: number;
  announcedPriceXof: number;
  discountXof: number;
  amountDueXof: number;
  paymentMethod: string;
  /** Chauffeur de la course : `averageRating` (ADR 0033) n'est servi qu'au passager, de `ACCEPTEE` à `EN_COURSE`. */
  driver?: { id: string; firstName?: string; lastName?: string | null; averageRating?: number | null } | null;
  vehicle?: { id: string } | null;
  shiftId?: string | null;
  /**
   * Client de la course : jamais `passenger.id` dans la vue du chauffeur (ADR 0069, décision 3). Nom et numéro : ceux
   * saisis par l'opérateur ; le numéro n'est rendu au chauffeur que pendant une partie de la course (ADR 0019).
   */
  passenger?: { id?: string | null; displayName?: string | null; phoneNumber?: string | null } | null;
  /** Destination (`Place`), `null` ou absente pour une course hélée dont la destination n'est pas encore donnée. */
  dropoff?: Lieu | null;
  finalPriceXof?: number | null;
  paymentStatus?: string | null;
  paidAt?: string | null;
  /** Total remboursé : servi au passager seulement, clé absente des autres vues (contrat 3.39.0). */
  refundedAmountXof?: number;
  cancellation?: {
    cancelledBy: { role: string; userId?: string | null };
    reason?: string;
    fromStatus?: StatutCourse;
    cancelledAt: string;
  } | null;
}

export interface Tarif {
  id: string;
  priceXof: number;
  currency: string;
}

export interface Estimation {
  id: string;
  priceXof: number;
  currency: string;
  fareId: string;
  discountXof: number;
  amountDueXof: number;
  expiresAt: string;
}

/** Un échange HTTP, tel que joint comme preuve JRN-API : jamais de jeton ni de mot de passe. */
export interface Echange {
  horodatage: string;
  compte: string;
  methode: string;
  chemin: string;
  enTeteRequete: Record<string, string>;
  corpsRequete?: unknown;
  statut: number;
  enTeteReponse: Record<string, string>;
  corpsReponse?: unknown;
}

export interface ReponseApi<T = unknown> {
  statut: number;
  corps: T;
  /** `true` si la réponse porte `Idempotent-Replayed: true`. */
  rejouee: boolean;
  /** Code métier du problème (`application/problem+json`), absent pour une réponse de succès. */
  code: string | undefined;
}

export function nouvelleCle(): string {
  return randomUUID();
}

/** Code métier d'un corps `application/problem+json`, ou `undefined`. */
export function codeProbleme(corps: unknown): string | undefined {
  if (corps && typeof corps === 'object' && 'code' in corps) {
    const code = (corps as { code?: unknown }).code;
    return typeof code === 'string' ? code : undefined;
  }
  return undefined;
}

/** En-têtes d'une requête : jeton, clé d'idempotence sur toute écriture, corps JSON. */
export function construireEntetes(options: {
  jeton?: string;
  cle?: string;
  avecCorps: boolean;
}): Record<string, string> {
  const entetes: Record<string, string> = { Accept: 'application/json, application/problem+json' };
  if (options.jeton) {
    entetes['Authorization'] = `Bearer ${options.jeton}`;
  }
  if (options.cle) {
    entetes['Idempotency-Key'] = options.cle;
  }
  if (options.avecCorps) {
    entetes['Content-Type'] = 'application/json';
  }
  return entetes;
}

const METHODES_ECRITURE = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);

/**
 * Client HTTP du cœur pour un compte de test. Toute écriture porte une `Idempotency-Key` UUID (générée si l'appelant
 * n'en donne pas). Chaque échange est gardé dans `journal` sans le jeton.
 */
export class ClientApi {
  readonly journal: Echange[] = [];

  /**
   * @param compte nom du compte, tel qu'il figure au journal (jamais un jeton)
   * @param fournisseurJeton obtient le jeton ; par défaut, celui du compte de test par `fidju-dev-cli`. Le chauffeur de
   *     test passe ici son jeton d'un client `fidju-tablette-<tabletId>` (préalable P2).
   * @param envoi envoi HTTP ; les scénarios du journal du cœur y passent une adresse source témoin
   */
  constructor(
    private readonly compte: string,
    private readonly config: Config = lireConfig(),
    private readonly fournisseurJeton: () => Promise<string> = () => jetonDe(compte as CompteTest, config),
    private readonly envoi: typeof fetch = fetch,
  ) {}

  async requete<T = unknown>(
    methode: string,
    chemin: string,
    options: { corps?: unknown; cle?: string; requete?: Record<string, string | number> } = {},
  ): Promise<ReponseApi<T>> {
    const jeton = await this.fournisseurJeton();
    const ecriture = METHODES_ECRITURE.has(methode);
    const cle = options.cle ?? (ecriture ? nouvelleCle() : undefined);
    const enTetes = construireEntetes({ jeton, cle, avecCorps: options.corps !== undefined });

    let url = `${this.config.apiUrl}${chemin}`;
    if (options.requete && Object.keys(options.requete).length > 0) {
      const parametres = new URLSearchParams();
      for (const [nom, valeur] of Object.entries(options.requete)) {
        parametres.set(nom, String(valeur));
      }
      url += `?${parametres.toString()}`;
    }

    const reponse = await this.envoi(url, {
      method: methode,
      headers: enTetes,
      body: options.corps === undefined ? undefined : JSON.stringify(options.corps),
    });
    const texte = await reponse.text();
    let corps: unknown = undefined;
    if (texte.length > 0) {
      try {
        corps = JSON.parse(texte);
      } catch {
        corps = texte;
      }
    }

    const { Authorization: _jeton, ...enTetesSansJeton } = enTetes;
    const enTeteReponse: Record<string, string> = {};
    for (const nom of ['content-type', 'idempotent-replayed', 'retry-after']) {
      const valeur = reponse.headers.get(nom);
      if (valeur !== null) {
        enTeteReponse[nom] = valeur;
      }
    }
    this.journal.push({
      horodatage: new Date().toISOString(),
      compte: this.compte,
      methode,
      chemin: url.slice(this.config.apiUrl.length),
      enTeteRequete: enTetesSansJeton,
      corpsRequete: options.corps,
      statut: reponse.status,
      enTeteReponse,
      corpsReponse: corps,
    });

    return {
      statut: reponse.status,
      corps: corps as T,
      rejouee: reponse.headers.get('idempotent-replayed') === 'true',
      code: reponse.ok ? undefined : codeProbleme(corps),
    };
  }

  get<T = unknown>(chemin: string, requete?: Record<string, string | number>): Promise<ReponseApi<T>> {
    return this.requete<T>('GET', chemin, { requete });
  }

  post<T = unknown>(chemin: string, corps: unknown, cle?: string): Promise<ReponseApi<T>> {
    return this.requete<T>('POST', chemin, { corps, cle });
  }

  put<T = unknown>(chemin: string, corps: unknown, cle?: string): Promise<ReponseApi<T>> {
    return this.requete<T>('PUT', chemin, { corps, cle });
  }

  // --- Opérations du contrat utilisées par les scénarios (operationId entre parenthèses) ---

  /** `getCurrentFare` */
  lireTarif(): Promise<ReponseApi<Tarif>> {
    return this.get<Tarif>('/api/v1/pricing/fare');
  }

  /** `createPriceEstimate` */
  creerEstimation(corps: {
    pickup: Point;
    dropoff: Point;
    customerPhone?: string;
  }): Promise<ReponseApi<Estimation>> {
    return this.post<Estimation>('/api/v1/pricing/estimates', corps);
  }

  /** `createOperatorRide` */
  creerCourseOperateur(corps: CorpsCourseOperateur, cle?: string): Promise<ReponseApi<Course>> {
    return this.post<Course>('/api/v1/operator/rides', corps, cle);
  }

  /** `getRide` */
  lireCourse(rideId: string): Promise<ReponseApi<Course>> {
    return this.get<Course>(`/api/v1/rides/${rideId}`);
  }

  /** `cancelRide` */
  annulerCourse(rideId: string, motif: string, cle?: string): Promise<ReponseApi<Course>> {
    return this.post<Course>(`/api/v1/rides/${rideId}/cancel`, { reason: motif }, cle);
  }

  /** `listUnassignedRides` : parcourt toutes les pages (100 par page au plus). */
  async listerDemandesSansChauffeur(): Promise<Course[]> {
    return this.parcourirPages<Course>('/api/v1/dispatch/unassigned-rides');
  }

  // --- Flotte, comptes, service et cycle de la course (préalable P2) ---

  /** `listVehicles` */
  listerVehicules(): Promise<Vehicule[]> {
    return this.parcourirPages<Vehicule>('/api/v1/vehicles');
  }

  /** `createVehicle` */
  creerVehicule(corps: CorpsVehicule): Promise<ReponseApi<Vehicule>> {
    return this.post<Vehicule>('/api/v1/vehicles', corps);
  }

  /** `listTablets` */
  listerTablettes(): Promise<Tablette[]> {
    return this.parcourirPages<Tablette>('/api/v1/tablets');
  }

  /** `createTablet` */
  creerTablette(corps: CorpsTablette): Promise<ReponseApi<Tablette>> {
    return this.post<Tablette>('/api/v1/tablets', corps);
  }

  /** `assignTabletToVehicle` */
  associerTablette(tabletId: string, vehicleId: string): Promise<ReponseApi<Tablette>> {
    return this.put<Tablette>(`/api/v1/tablets/${tabletId}/vehicle`, { vehicleId });
  }

  /** `unassignTabletFromVehicle` */
  dissocierTablette(tabletId: string): Promise<ReponseApi<Tablette>> {
    return this.requete<Tablette>('DELETE', `/api/v1/tablets/${tabletId}/vehicle`);
  }

  /** `listUsers` (comptes chauffeurs et back-office) */
  listerComptes(role: string): Promise<CompteResume[]> {
    return this.parcourirPages<CompteResume>('/api/v1/admin/users', { role });
  }

  /** `createUser` */
  creerCompte(corps: CorpsCompte): Promise<ReponseApi<Compte>> {
    return this.post<Compte>('/api/v1/admin/users', corps);
  }

  /** `activateUser` */
  activerCompte(userId: string): Promise<ReponseApi<unknown>> {
    return this.post<unknown>(`/api/v1/admin/users/${userId}/activate`, undefined);
  }

  /** `getCurrentShift` : `corps` est `undefined` (204) quand aucun service n'est ouvert. */
  lireServiceCourant(): Promise<ReponseApi<Service | undefined>> {
    return this.get<Service | undefined>('/api/v1/driver/shifts/current');
  }

  /** `openShift` : le véhicule est celui de la tablette du jeton. */
  ouvrirService(startOdometerKm: number, cle?: string): Promise<ReponseApi<Service>> {
    return this.post<Service>('/api/v1/driver/shifts', { startOdometerKm }, cle);
  }

  /** `closeShift` : le corps de succès est le récapitulatif du service (`ShiftSummary`). */
  fermerService(shiftId: string, endOdometerKm: number, cle?: string): Promise<ReponseApi<RecapService>> {
    return this.post<RecapService>(`/api/v1/driver/shifts/${shiftId}/close`, { endOdometerKm }, cle);
  }

  /** `getShiftSummary` */
  lireRecapService(shiftId: string): Promise<ReponseApi<RecapService>> {
    return this.get<RecapService>(`/api/v1/shifts/${shiftId}/summary`);
  }

  /** `assignRideManually` (opérateur) : `DISPATCH_OPERATEUR` vers `ACCEPTEE`. */
  attribuerCourse(rideId: string, driverId: string, cle?: string): Promise<ReponseApi<Course>> {
    return this.put<Course>(`/api/v1/dispatch/rides/${rideId}/assignment`, { driverId }, cle);
  }

  /** `markRideArrived` (chauffeur) : `ACCEPTEE` vers `SUR_PLACE`. */
  signalerArrivee(rideId: string, cle?: string): Promise<ReponseApi<Course>> {
    return this.post<Course>(`/api/v1/rides/${rideId}/arrive`, {}, cle);
  }

  /** `startRide` (chauffeur) : `SUR_PLACE` vers `EN_COURSE`. */
  demarrerCourse(rideId: string, cle?: string): Promise<ReponseApi<Course>> {
    return this.post<Course>(`/api/v1/rides/${rideId}/start`, {}, cle);
  }

  /** `completeRide` (chauffeur) : `EN_COURSE` vers `TERMINEE`. `dropoff` : destination, exigée pour une course hélée sans destination. */
  terminerCourse(rideId: string, cle?: string, dropoff?: Lieu): Promise<ReponseApi<Course>> {
    return this.post<Course>(`/api/v1/rides/${rideId}/complete`, dropoff ? { dropoff } : {}, cle);
  }

  /** `recordCashPayment` (chauffeur) : `TERMINEE` vers `PAYEE`. `discrepancyReason` : motif d'écart si le montant diffère du dû. */
  encaisserEspeces(
    rideId: string,
    amountXof: number,
    cle?: string,
    discrepancyReason?: string,
  ): Promise<ReponseApi<Paiement>> {
    return this.post<Paiement>(
      '/api/v1/payments/cash',
      { rideId, amountXof, ...(discrepancyReason === undefined ? {} : { discrepancyReason }) },
      cle,
    );
  }

  /** `initiateMobileMoneyPayment` (passager de la course) : session Wave, faux fournisseur sur la pile de développement. */
  initierPaiementWave(rideId: string, cle?: string): Promise<ReponseApi<Paiement>> {
    return this.post<Paiement>('/api/v1/payments/mobile-money', { rideId, provider: 'WAVE' }, cle);
  }

  /** `createHailedRide` (chauffeur) : course hélée créée `EN_COURSE` sur le service ouvert. */
  creerCourseHelee(pickup: Point, dropoff?: Lieu, cle?: string): Promise<ReponseApi<Course>> {
    return this.post<Course>('/api/v1/driver/hailed-rides', { pickup, ...(dropoff ? { dropoff } : {}) }, cle);
  }

  /** `setRideDropoff` (chauffeur) : destination d'une course hélée `EN_COURSE`. */
  definirDestination(rideId: string, dropoff: Lieu, cle?: string): Promise<ReponseApi<Course>> {
    return this.put<Course>(`/api/v1/rides/${rideId}/dropoff`, { dropoff }, cle);
  }

  // --- Remise de caisse (L1-DRV-02, ADR 0012) ---

  /** `listCashHandovers` : parcourt toutes les pages. */
  listerRemises(filtre: Record<string, string> = {}): Promise<RemiseCaisse[]> {
    return this.parcourirPages<RemiseCaisse>('/api/v1/cash-handovers', filtre);
  }

  /** `getCashHandover` */
  lireRemise(cashHandoverId: string): Promise<ReponseApi<RemiseCaisse>> {
    return this.get<RemiseCaisse>(`/api/v1/cash-handovers/${cashHandoverId}`);
  }

  /** `listCashHandoverPayments` : une seule page (100 au plus) ; les scénarios n'ont que quelques courses par remise. */
  listerEncaissementsRemise(cashHandoverId: string): Promise<ReponseApi<{ items: EncaissementRemise[]; nextCursor: string | null }>> {
    return this.get(`/api/v1/cash-handovers/${cashHandoverId}/cash-payments`, { limit: 100 });
  }

  /** `validateCashHandover` (gestionnaire) */
  validerRemise(
    cashHandoverId: string,
    receivedAmountXof: number,
    comment?: string,
    cle?: string,
  ): Promise<ReponseApi<RemiseCaisse>> {
    return this.post<RemiseCaisse>(
      `/api/v1/cash-handovers/${cashHandoverId}/validate`,
      { receivedAmountXof, ...(comment === undefined ? {} : { comment }) },
      cle,
    );
  }

  /** `getPayment` */
  lirePaiement(paymentId: string): Promise<ReponseApi<Paiement>> {
    return this.get<Paiement>(`/api/v1/payments/${paymentId}`);
  }

  /** `createRefund` (support ou administrateur) : remboursement total d'un paiement réussi. */
  rembourser(paymentId: string, corps: CorpsRemboursement, cle?: string): Promise<ReponseApi<Remboursement>> {
    return this.post<Remboursement>(`/api/v1/payments/${paymentId}/refunds`, corps, cle);
  }

  /** `listRefunds` (support ou administrateur) : une page, filtrée par course. */
  listerRemboursements(rideId: string): Promise<ReponseApi<{ items: Remboursement[]; nextCursor: string | null }>> {
    return this.get('/api/v1/refunds', { rideId, limit: 100 });
  }

  /** `getRideReceipt` */
  lireRecu(rideId: string): Promise<ReponseApi<Recu>> {
    return this.get<Recu>(`/api/v1/rides/${rideId}/receipt`);
  }

  /** `listRidePayments` */
  listerPaiementsCourse(rideId: string): Promise<ReponseApi<{ items: Paiement[]; nextCursor: string | null }>> {
    return this.get(`/api/v1/rides/${rideId}/payments`, { limit: 100 });
  }

  /** `listUnpaidRides` : parcourt toutes les pages, filtrées par service. */
  listerCoursesNonPayees(shiftId: string): Promise<Array<{ ride: Course }>> {
    return this.parcourirPages<{ ride: Course }>('/api/v1/payments/unpaid-rides', { shiftId });
  }

  // --- Suivi des positions (L1-TRK-01) ---

  /** `submitPositions` (chauffeur, sous l'identité de sa tablette) : `shiftId` est obligatoire avec le rôle `DRIVER`. */
  envoyerPositions(
    shiftId: string | undefined,
    points: PointPosition[],
    cle?: string,
  ): Promise<ReponseApi<ResultatLot>> {
    return this.post<ResultatLot>('/api/v1/tracking/positions', { ...(shiftId ? { shiftId } : {}), points }, cle);
  }

  /** `listLatestVehiclePositions` : une page (100 au plus), la flotte de test est petite. */
  lireFlotte(): Promise<ReponseApi<{ items: EtatVehicule[]; nextCursor: string | null }>> {
    return this.get('/api/v1/tracking/vehicles/positions/latest', { limit: 100 });
  }

  /** `getLatestVehiclePosition` */
  lireEtatVehicule(vehicleId: string): Promise<ReponseApi<EtatVehicule>> {
    return this.get<EtatVehicule>(`/api/v1/tracking/vehicles/${vehicleId}/positions/latest`);
  }

  /** `getTrackingSettings` : `404 TRACKING_SETTINGS_NOT_SET` tant que rien n'a été saisi. */
  lireParametresSuivi(): Promise<ReponseApi<ParametresSuivi>> {
    return this.get<ParametresSuivi>('/api/v1/admin/tracking/settings');
  }

  /** `updateTrackingSettings` (administrateur) : les cinq valeurs ensemble. */
  modifierParametresSuivi(corps: ParametresSuivi, cle?: string): Promise<ReponseApi<ParametresSuivi>> {
    return this.put<ParametresSuivi>('/api/v1/admin/tracking/settings', corps, cle);
  }

  // --- Alertes (L1-TRK-02) ---

  /** `listAlerts` : une page, filtrée par un type, un statut et un véhicule au plus (le client ne répète pas un paramètre). */
  listerAlertes(
    filtre: { type?: string; status?: string; vehicleId?: string } = {},
  ): Promise<ReponseApi<{ items: Alerte[]; nextCursor: string | null }>> {
    const requete: Record<string, string | number> = { limit: 100 };
    for (const [nom, valeur] of Object.entries(filtre)) {
      if (valeur !== undefined) {
        requete[nom] = valeur;
      }
    }
    return this.get('/api/v1/alerts', requete);
  }

  /** `getAlert` */
  lireAlerte(alertId: string): Promise<ReponseApi<Alerte>> {
    return this.get<Alerte>(`/api/v1/alerts/${alertId}`);
  }

  /** `acknowledgeAlert` : le corps est facultatif ; un commentaire de 1000 caractères au plus. */
  accuserAlerte(alertId: string, commentaire?: string, cle?: string): Promise<ReponseApi<Alerte>> {
    return this.post<Alerte>(
      `/api/v1/alerts/${alertId}/acknowledge`,
      commentaire === undefined ? undefined : { comment: commentaire },
      cle,
    );
  }

  // --- Course de l'app passager et attribution automatique (L1-RID-01, L1-DSP-01, L1-DSP-02) ---

  /** `createPassengerRide` (passager) : course d'origine `APP`, à partir d'une estimation demandée avec son jeton. */
  creerCoursePassager(corps: CorpsCoursePassager, cle?: string): Promise<ReponseApi<Course>> {
    return this.post<Course>('/api/v1/rides', corps, cle);
  }

  /** `listRideEvents` : une page du journal des transitions (100 au plus), par ordre chronologique. */
  listerEvenementsCourse(rideId: string): Promise<ReponseApi<{ items: EvenementCourse[]; nextCursor: string | null }>> {
    return this.get(`/api/v1/rides/${rideId}/events`, { limit: 100 });
  }

  /** `getDispatchSettings` : `404 DISPATCH_SETTINGS_NOT_SET` tant que rien n'a été saisi. */
  lireParametresAttribution(): Promise<ReponseApi<ParametresAttribution>> {
    return this.get<ParametresAttribution>('/api/v1/admin/dispatch/settings');
  }

  /** `updateDispatchSettings` (administrateur) : les trois valeurs ensemble. */
  modifierParametresAttribution(
    corps: ParametresAttribution,
    cle?: string,
  ): Promise<ReponseApi<ParametresAttribution>> {
    return this.put<ParametresAttribution>('/api/v1/admin/dispatch/settings', corps, cle);
  }

  /** `getCurrentDispatchOffer` (chauffeur) : `200` avec la proposition, ou `204` sans corps. */
  lirePropositionCourante(): Promise<ReponseApi<Proposition | undefined>> {
    return this.get<Proposition | undefined>('/api/v1/dispatch/offers/current');
  }

  /** `acceptDispatchOffer` (chauffeur, depuis la tablette du véhicule de la proposition). */
  accepterProposition(offerId: string, cle?: string): Promise<ReponseApi<Course>> {
    return this.post<Course>(`/api/v1/dispatch/offers/${offerId}/accept`, undefined, cle);
  }

  /** `declineDispatchOffer` (chauffeur) : le motif est facultatif et jamais conservé par le cœur. */
  refuserProposition(offerId: string, cle?: string, motif?: string): Promise<ReponseApi<Proposition>> {
    return this.post<Proposition>(
      `/api/v1/dispatch/offers/${offerId}/decline`,
      motif === undefined ? undefined : { reason: motif },
      cle,
    );
  }

  /** `listDrivers` : parcourt toutes les pages. `averageRating` n'y figure que pour le gestionnaire et l'administrateur. */
  listerChauffeurs(): Promise<ChauffeurDeLaListe[]> {
    return this.parcourirPages<ChauffeurDeLaListe>('/api/v1/drivers');
  }

  /** `rateRide` (passager ou chauffeur) : note de 1 à 5, commentaire facultatif. */
  noterCourse(rideId: string, score: number, commentaire?: string, cle?: string): Promise<ReponseApi<Note>> {
    return this.post<Note>(
      '/api/v1/safety/ratings',
      { rideId, score, ...(commentaire === undefined ? {} : { comment: commentaire }) },
      cle,
    );
  }

  /** Parcourt une liste paginée par curseur (`items`, `nextCursor`). */
  async parcourirPages<T>(chemin: string, requete: Record<string, string | number> = {}): Promise<T[]> {
    const resultat: T[] = [];
    let curseur: string | null | undefined;
    for (let page = 0; page < 50; page += 1) {
      const parametres: Record<string, string | number> = { ...requete, limit: 100 };
      if (curseur) {
        parametres['cursor'] = curseur;
      }
      const reponse = await this.get<{ items: T[]; nextCursor: string | null }>(chemin, parametres);
      if (reponse.statut !== 200) {
        throw new Error(`GET ${chemin} : HTTP ${reponse.statut} ${reponse.code ?? ''}`);
      }
      resultat.push(...reponse.corps.items);
      curseur = reponse.corps.nextCursor;
      if (!curseur) {
        return resultat;
      }
    }
    throw new Error(`GET ${chemin} : plus de 50 pages, parcours interrompu.`);
  }
}

/** Extrait du schéma `Rating` (réponse de `rateRide`). */
export interface Note {
  id: string;
  rideId: string;
  rater: { role: string; userId?: string | null };
  /** `null` pour un client sans compte, et dans la vue du chauffeur quand la personne notée est le passager. */
  targetUserId: string | null;
  score: number;
  comment?: string | null;
  createdAt: string;
}

/** Extrait du schéma `Driver` (élément de `listDrivers`). `averageRating` : clé absente pour l'opérateur et le support. */
export interface ChauffeurDeLaListe {
  id: string;
  firstName: string;
  lastName: string;
  averageRating?: number | null;
}

/** Corps de `createPassengerRide` (schéma `PassengerRideCreate`). */
export interface CorpsCoursePassager {
  priceEstimateId: string;
  pickup: Lieu;
  dropoff: Lieu;
  paymentMethod: 'CASH' | 'WAVE';
}

/** Schéma `DispatchSettings` : trois valeurs saisies ensemble, aucune valeur par défaut au contrat. */
export interface ParametresAttribution {
  searchRadiusMeters: number;
  offerTimeoutSeconds: number;
  maxAttempts: number;
}

/** Extrait du schéma `DispatchOffer`. */
export interface Proposition {
  id: string;
  rideId: string;
  status: string;
  attempt: number;
  pickup: Lieu;
  dropoff?: Lieu | null;
  announcedPriceXof?: number | null;
  amountDueXof?: number | null;
  paymentMethod?: string;
  pickupEtaSeconds?: number | null;
  pickupDistanceMeters?: number | null;
  offeredAt: string;
  expiresAt: string;
}

/** Extrait du schéma `RideEvent`. */
export interface EvenementCourse {
  id: string;
  rideId: string;
  sequence: number;
  fromStatus?: StatutCourse | null;
  toStatus: StatutCourse;
  actor: { role: string; userId?: string | null };
  occurredAt: string;
  recordedAt: string;
}

/** Extrait du schéma `Vehicle`. */
export interface Vehicule {
  id: string;
  plateNumber: string;
  odometerKm: number;
  status: 'ACTIVE' | 'MAINTENANCE' | 'RETIRED';
  tabletId?: string | null;
}

/** Corps de `createVehicle` (schéma `VehicleCreate`). */
export interface CorpsVehicule {
  plateNumber: string;
  model: string;
  seatCapacity: number;
  odometerKm: number;
  status?: 'ACTIVE' | 'MAINTENANCE' | 'RETIRED';
}

/** Extrait du schéma `Tablet`. */
export interface Tablette {
  id: string;
  imei: string;
  vehicleId?: string | null;
  revokedAt?: string | null;
}

/** Corps de `createTablet` (schéma `TabletCreate`). */
export interface CorpsTablette {
  imei: string;
  model: string;
  simNumber: string;
  appVersion?: string;
}

/** Élément de `listUsers` (schéma `UserSummary`). */
export interface CompteResume {
  id: string;
  firstName: string;
  lastName: string;
  roles: string[];
  enabled: boolean;
  driverProfile?: { employeeNumber: string } | null;
}

/** Extrait du schéma `User`. */
export interface Compte {
  id: string;
  phoneNumber: string;
  enabled: boolean;
}

/** Corps de `createUser` (schéma `UserCreate`), pour un chauffeur. */
export interface CorpsCompte {
  phoneNumber: string;
  firstName: string;
  lastName: string;
  language?: 'fr';
  roles: Array<'DRIVER'>;
  driverProfile: { employeeNumber: string; licenseNumber: string };
}

/** Extrait du schéma `Shift`. */
export interface Service {
  id: string;
  driverId: string;
  vehicle: { id: string };
  status: string;
  startOdometerKm: number;
  startedAt?: string;
  endedAt?: string | null;
}

/** Extrait du schéma `Payment`. */
export interface Paiement {
  id: string;
  rideId: string;
  method: string;
  status: string;
  amountXof: number;
  amountDueXof?: number | null;
  /** Absent pour le passager, l'opérateur, le support et un autre chauffeur (question 40, contrat 3.5.0). */
  discrepancyReason?: string | null;
  /** Paiement en ligne : canal, session du fournisseur et lien de paiement (jamais dans les messages). */
  channel?: string | null;
  expiresAt?: string | null;
  checkoutUrl?: string | null;
}

/** Corps de `createRefund` (schéma `RefundCreate`). */
export interface CorpsRemboursement {
  amountXof: number;
  reason: string;
  mode: 'PROVIDER' | 'MANUAL';
  manualDetails?: string;
}

/** Extrait du schéma `Refund`. */
export interface Remboursement {
  id: string;
  paymentId: string;
  rideId: string;
  method: string;
  mode: string;
  status: 'PENDING' | 'SUCCEEDED' | 'FAILED' | 'UNCONFIRMED';
  amountXof: number;
  reason: string;
  manualDetails?: string | null;
  providerReference?: string | null;
  failureReason?: string | null;
  unconfirmedReason?: string | null;
  requestedBy: { role: string; userId?: string | null };
  createdAt: string;
  completedAt?: string | null;
}

/** Extrait du schéma `Receipt`. */
export interface Recu {
  rideId: string;
  amountPaidXof: number;
  refundedAmountXof: number;
  refunds: Array<{ amountXof: number; refundedAt: string }>;
  paymentMethod: string;
}

/** Extrait du schéma `ShiftSummary` (réponse de `closeShift` et de `getShiftSummary`). */
export interface RecapService {
  shift: Service;
  rideCount: number;
  ridesByOrigin: { APP: number; OPERATEUR: number; HELEE: number };
  cancelledRideCount: number;
  cashCollectedXof: number;
  mobileMoneyCollectedXof: number;
  unpaidRideCount: number;
  cashHandoverId: string | null;
}

/** Extrait du schéma `CashHandover`. */
export interface RemiseCaisse {
  id: string;
  shiftId: string;
  driverId: string;
  vehicle: { id: string };
  status: 'PENDING_VALIDATION' | 'VALIDATED';
  cashRideCount: number;
  expectedAmountXof: number;
  declaredAmountXof: number;
  receivedAmountXof?: number | null;
  discrepancyXof?: number | null;
  comment?: string | null;
  validatedBy?: { role: string; userId?: string | null } | null;
  validatedAt?: string | null;
  createdAt: string;
}

/** Schéma `CashHandoverPayment` : un encaissement en espèces compté dans une remise. */
export interface EncaissementRemise {
  paymentId: string;
  rideId: string;
  collectedAt: string;
  amountDueXof: number;
  amountXof: number;
  discrepancyXof: number;
  discrepancyReason: string | null;
}

/** Extrait du schéma `PositionPoint`. */
export interface PointPosition {
  recordedAt: string;
  point: Point;
  speedMetersPerSecond?: number | null;
  headingDegrees?: number | null;
  accuracyMeters?: number | null;
  source?: string;
}

/** Schéma `PositionBatchResult`. */
export interface ResultatLot {
  acceptedCount: number;
  offDutyCount: number;
  duplicateCount: number;
  rejected: Array<{ index: number; reason: string }>;
  reportingIntervals?: { idleSeconds: number; onRideSeconds: number; offDutySeconds: number } | null;
  operatingHours?: unknown;
}

/** Schéma `TrackingSettings` : les cinq valeurs sont toujours envoyées ensemble. */
export interface ParametresSuivi {
  reportingIntervals: { idleSeconds: number; onRideSeconds: number; offDutySeconds: number };
  operatingHours: {
    timeZone: 'Africa/Dakar';
    slots: Array<{ daysOfWeek: string[]; opensAt: string; closesAt: string }>;
  };
  offDutyMovementThresholdMeters: number;
  silentTabletThresholdSeconds: number;
  maxBatchSize: number;
}

/** Extrait du schéma `Alert` (champs lus par les scénarios de la tablette silencieuse). */
export interface Alerte {
  id: string;
  type: string;
  status: 'OPEN' | 'ACKNOWLEDGED' | 'RESOLVED';
  vehicle?: { id: string; plateNumber?: string; fleetNumber?: string | null } | null;
  driver?: { id: string; firstName?: string; lastName?: string | null } | null;
  rideId?: string | null;
  shiftId?: string | null;
  position?: Point | null;
  positionRecordedAt?: string | null;
  raisedBy?: unknown;
  /** Réservé aux alertes `SAFETY` : nul pour `TABLET_SILENT`. */
  passenger?: unknown;
  createdAt: string;
  acknowledgedAt?: string | null;
  acknowledgedBy?: { userId?: string | null; role: string } | null;
  acknowledgementComment?: string | null;
  resolvedAt?: string | null;
}

/** Extrait du schéma `VehicleLiveStatus`. */
export interface EtatVehicule {
  vehicle: { id: string; plateNumber: string; fleetNumber?: string | null };
  driver?: { id: string; firstName: string; lastName?: string | null } | null;
  shiftId?: string | null;
  availability: 'OFF_DUTY' | 'AVAILABLE' | 'ON_RIDE';
  currentRideId?: string | null;
  lastPosition?: PointPosition | null;
  receivedAt?: string | null;
  silent: boolean;
}

/** Corps de `createOperatorRide` (schéma `OperatorRideCreate`). */
export interface CorpsCourseOperateur {
  priceEstimateId: string;
  customerPhone: string;
  customerName?: string;
  customerLanguage?: 'fr';
  pickup: Lieu;
  dropoff: Lieu;
  paymentMethod?: 'CASH' | 'WAVE';
  note?: string;
}
