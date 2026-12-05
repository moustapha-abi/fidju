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

  constructor(
    private readonly compte: CompteTest,
    private readonly config: Config = lireConfig(),
  ) {}

  async requete<T = unknown>(
    methode: string,
    chemin: string,
    options: { corps?: unknown; cle?: string; requete?: Record<string, string | number> } = {},
  ): Promise<ReponseApi<T>> {
    const jeton = await jetonDe(this.compte, this.config);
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

    const reponse = await fetch(url, {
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
