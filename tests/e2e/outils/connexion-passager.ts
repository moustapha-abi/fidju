import { randomUUID } from 'node:crypto';
import { codeProbleme } from './api';
import { lireConfig, type Config } from './config';
import { masquerNumero } from '../donnees/numeros-fictifs';

/**
 * Client de la connexion du passager (L1-ACC-01, #671) : `requestOtp`, `verifyOtp`, renouvellement du jeton auprès de
 * Keycloak et lectures authentifiées du cœur.
 *
 * Tout ce qui est gardé en preuve (JRN-API) passe par `masquerCorps` : numéros réduits à l'indicatif et aux deux
 * derniers chiffres, codes, jetons d'accès, de renouvellement et d'identité remplacés. Aucun en-tête de requête n'est
 * gardé (ni `Authorization`, ni formulaire du renouvellement). Un jeton ou un ticket reconnu à sa forme (JWT) est masqué
 * où qu'il soit. L'objectif du critère 5 de #671 : aucun jeton, code, ticket ni numéro complet dans les rapports.
 */

/** Client public de l'app passager (ADR 0086). */
export const CLIENT_PASSAGER = 'fidju-passenger-app';

/** Forme d'un JWT compact (jeton ou ticket) : trois segments Base64url, les deux premiers commencent par `eyJ`. */
export const MOTIF_JWT = /eyJ[A-Za-z0-9_-]+\.eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]*/g;

const MOTIF_NUMERO_COMPLET = /\+221[0-9]{9}/g;
const CLES_DE_JETON = new Set(['accessToken', 'refreshToken', 'idToken', 'access_token', 'refresh_token', 'id_token']);
const CLES_DE_NUMERO = new Set(['phoneNumber', 'customerPhone', 'contactPhoneNumber']);
const MOTIF_CODE_SMS = /^[0-9]{4,8}$/;
const MASQUE_JETON = '[jeton masqué]';

/** Copie d'un corps JSON sans secret : voir le commentaire du fichier. Ne modifie pas son argument. */
export function masquerCorps(valeur: unknown): unknown {
  if (typeof valeur === 'string') {
    return valeur.replace(MOTIF_JWT, MASQUE_JETON).replace(MOTIF_NUMERO_COMPLET, (numero) => masquerNumero(numero));
  }
  if (Array.isArray(valeur)) {
    return valeur.map((element) => masquerCorps(element));
  }
  if (valeur !== null && typeof valeur === 'object') {
    const copie: Record<string, unknown> = {};
    for (const [cle, contenu] of Object.entries(valeur)) {
      if (CLES_DE_JETON.has(cle)) {
        copie[cle] = contenu === null || contenu === undefined ? contenu : MASQUE_JETON;
      } else if (cle === 'code') {
        // Un code SMS (chiffres) est masqué ; un code d'erreur textuel (OTP_LOCKED, RATE_LIMITED...) reste lisible.
        copie[cle] = typeof contenu === 'string' && MOTIF_CODE_SMS.test(contenu) ? `[code masqué, ${contenu.length} chiffres]` : masquerCorps(contenu);
      } else if (CLES_DE_NUMERO.has(cle) && typeof contenu === 'string') {
        copie[cle] = masquerNumero(contenu);
      } else {
        copie[cle] = masquerCorps(contenu);
      }
    }
    return copie;
  }
  return valeur;
}

/** Valeurs secrètes connues du test, à ne retrouver dans aucune preuve ni aucun journal. */
export interface Secrets {
  codes: string[];
  jetons: string[];
  numeros: string[];
}

/** Une catégorie trouvée et son nombre d'occurrences : jamais la valeur. */
export interface Fuite {
  categorie: 'code' | 'jeton' | 'numero' | 'forme-de-jeton';
  occurrences: number;
}

function compter(texte: string, aiguille: string): number {
  let total = 0;
  for (let debut = texte.indexOf(aiguille); debut >= 0; debut = texte.indexOf(aiguille, debut + aiguille.length)) {
    total++;
  }
  return total;
}

/**
 * Cherche dans un texte (rapport, journal du cœur) les secrets connus et tout ce qui a la forme d'un jeton ou d'un
 * ticket. Un code n'est cherché que seul (ni précédé ni suivi d'un chiffre ou d'une lettre), pour ne pas le confondre
 * avec un nombre plus long. Rend des compteurs par catégorie, jamais une valeur.
 */
export function chercherFuites(texte: string, secrets: Secrets): Fuite[] {
  const fuites: Fuite[] = [];
  const ajouter = (categorie: Fuite['categorie'], occurrences: number): void => {
    if (occurrences > 0) {
      fuites.push({ categorie, occurrences });
    }
  };
  ajouter(
    'code',
    secrets.codes.reduce((total, code) => {
      const motif = new RegExp(`(?<![0-9A-Za-z])${code.replace(/[^0-9]/g, '')}(?![0-9A-Za-z])`, 'g');
      return total + (texte.match(motif)?.length ?? 0);
    }, 0),
  );
  ajouter(
    'jeton',
    secrets.jetons.reduce((total, jeton) => total + (jeton.length >= 20 ? compter(texte, jeton) : 0), 0),
  );
  ajouter(
    'numero',
    // Les chiffres seuls (sans « + ») : ils se trouvent aussi dans la forme complète, qui n'est donc pas comptée deux fois.
    secrets.numeros.reduce((total, numero) => total + compter(texte, numero.replace(/^\+/, '')), 0),
  );
  ajouter('forme-de-jeton', texte.match(MOTIF_JWT)?.length ?? 0);
  return fuites;
}

/** Un échange gardé en preuve, sans secret. */
export interface EchangeMasque {
  horodatage: string;
  methode: string;
  chemin: string;
  corpsRequete?: unknown;
  statut: number;
  retryAfterSecondes?: number;
  corpsReponse?: unknown;
}

export interface Reponse<T = unknown> {
  statut: number;
  corps: T;
  /** Code métier d'un `application/problem+json` (`OTP_INVALID`, `OTP_LOCKED`, ...). */
  code: string | undefined;
  retryAfterSecondes: number | undefined;
}

/** Corps de `requestOtp` en réponse (`OtpRequestCreated`). */
export interface DemandeCode {
  otpRequestId: string;
  expiresAt: string;
  resendAvailableAt: string;
}

/** Corps de `verifyOtp` en réponse (`TokenResponse`). */
export interface Jetons {
  accessToken: string;
  refreshToken: string;
  idToken?: string | null;
  tokenType: string;
  expiresIn: number;
  refreshExpiresIn: number;
  userId: string;
  newAccount: boolean;
}

/** Réponse du point de jeton de Keycloak au renouvellement (noms de champs OIDC). */
export interface JetonsRenouveles {
  access_token: string;
  refresh_token: string;
  token_type: string;
  expires_in: number;
  refresh_expires_in: number;
}

/** Profil du passager (`UserProfile`), extrait. */
export interface Profil {
  id: string;
  phoneNumber: string;
  roles: string[];
  language: string;
}

/** Extrait de `getMyProfile` et de `listRides` utile au scénario. */
export interface PageDeCourses {
  items?: unknown[];
}

export class ClientConnexionPassager {
  readonly journal: EchangeMasque[] = [];
  /** Appels faits à `verifyOtp`, quel qu'en soit le résultat : ils comptent tous dans la limite par adresse IP (ADR 0090). */
  verifications = 0;

  constructor(private readonly config: Config = lireConfig()) {}

  /** `requestOtp` : route publique, avec une clé d'idempotence (`IdempotencyKeyRequired`). */
  demanderCode(numero: string): Promise<Reponse<DemandeCode>> {
    return this.appeler<DemandeCode>('POST', `${this.config.apiUrl}/api/v1/auth/otp/requests`, {
      json: { phoneNumber: numero, language: 'fr' },
      entetes: { 'Idempotency-Key': randomUUID() },
    });
  }

  /** `verifyOtp` : route publique, sans clé d'idempotence (choix délibéré du contrat). */
  verifierCode(otpRequestId: string, numero: string, code: string): Promise<Reponse<Jetons>> {
    this.verifications++;
    return this.appeler<Jetons>('POST', `${this.config.apiUrl}/api/v1/auth/otp/verifications`, {
      json: { otpRequestId, phoneNumber: numero, code },
    });
  }

  /**
   * Renouvellement par Keycloak (ADR 0086) : `grant_type=refresh_token` avec le client public de l'app passager. Le
   * formulaire porte le jeton de renouvellement : il n'est pas gardé en preuve.
   */
  renouveler(refreshToken: string): Promise<Reponse<JetonsRenouveles>> {
    return this.appeler<JetonsRenouveles>(
      'POST',
      `${this.config.keycloakUrl}/realms/${this.config.realm}/protocol/openid-connect/token`,
      {
        formulaire: new URLSearchParams({ grant_type: 'refresh_token', client_id: CLIENT_PASSAGER, refresh_token: refreshToken }),
      },
    );
  }

  /** Lecture authentifiée du cœur (jeton d'accès du passager), ou sans jeton si `jeton` est absent. */
  lire<T = unknown>(chemin: string, jeton?: string): Promise<Reponse<T>> {
    return this.appeler<T>('GET', `${this.config.apiUrl}${chemin}`, { jeton });
  }

  private async appeler<T>(
    methode: string,
    url: string,
    options: { json?: unknown; formulaire?: URLSearchParams; entetes?: Record<string, string>; jeton?: string },
  ): Promise<Reponse<T>> {
    const entetes: Record<string, string> = { Accept: 'application/json, application/problem+json', ...options.entetes };
    let corps: string | undefined;
    if (options.json !== undefined) {
      entetes['Content-Type'] = 'application/json';
      corps = JSON.stringify(options.json);
    } else if (options.formulaire) {
      entetes['Content-Type'] = 'application/x-www-form-urlencoded';
      corps = options.formulaire.toString();
    }
    if (options.jeton) {
      entetes['Authorization'] = `Bearer ${options.jeton}`;
    }
    const reponse = await fetch(url, { method: methode, headers: entetes, body: corps });
    const texte = await reponse.text();
    let contenu: unknown = undefined;
    if (texte.length > 0) {
      try {
        contenu = JSON.parse(texte);
      } catch {
        // Un corps qui n'est pas du JSON n'est jamais gardé tel quel : il pourrait porter un secret.
        contenu = '[corps non JSON]';
      }
    }
    const retryAfter = Number(reponse.headers.get('retry-after'));
    const retryAfterSecondes = reponse.headers.has('retry-after') && Number.isFinite(retryAfter) ? retryAfter : undefined;
    this.journal.push({
      horodatage: new Date().toISOString(),
      methode,
      chemin: url.replace(/^https?:\/\/[^/]+/, ''),
      // Seul un corps JSON de la requête est gardé (masqué) ; jamais le formulaire du renouvellement.
      ...(options.json === undefined ? {} : { corpsRequete: masquerCorps(options.json) }),
      statut: reponse.status,
      ...(retryAfterSecondes === undefined ? {} : { retryAfterSecondes }),
      corpsReponse: masquerCorps(contenu),
    });
    return {
      statut: reponse.status,
      corps: contenu as T,
      code: reponse.ok ? undefined : codeProbleme(contenu) ?? erreurOidc(contenu),
      retryAfterSecondes,
    };
  }
}

/** Code d'erreur d'un point de jeton OIDC (`{"error":"invalid_grant"}`), pour distinguer un refus de Keycloak d'un refus du cœur. */
function erreurOidc(contenu: unknown): string | undefined {
  if (contenu && typeof contenu === 'object' && 'error' in contenu) {
    const erreur = (contenu as { error?: unknown }).error;
    return typeof erreur === 'string' ? erreur : undefined;
  }
  return undefined;
}

/** Un code de la même longueur que `code` et différent de lui (le code faux des refus). */
export function codeDifferent(code: string): string {
  const longueur = code.length;
  const suivant = (Number(code) + 1) % 10 ** longueur;
  return String(suivant).padStart(longueur, '0');
}
