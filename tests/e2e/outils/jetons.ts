import { lireConfig, type Config } from './config';

/** Comptes de test de la pile de développement (`infra/README.md`, « Comptes de test »). */
export type CompteTest =
  | 'operateur-test'
  | 'support-test'
  | 'admin-test'
  | 'gestionnaire-test'
  | 'passager-test';

interface JetonEnCache {
  accessToken: string;
  /** Instant d'expiration, en millisecondes depuis l'époque. */
  expireA: number;
}

const cache = new Map<string, JetonEnCache>();

/** Marge avant l'expiration au-delà de laquelle un jeton en cache est jugé trop court pour être réutilisé. */
const MARGE_MS = 60_000;

/**
 * Adresse du point d'obtention des jetons du royaume.
 */
export function adresseJetons(config: Config): string {
  return `${config.keycloakUrl}/realms/${config.realm}/protocol/openid-connect/token`;
}

/**
 * Corps de la demande de jeton par mot de passe (client de développement `fidju-dev-cli`). Séparé pour être contrôlé
 * sans serveur ; le mot de passe n'est jamais journalisé.
 */
export function corpsDemandeJeton(config: Config, compte: string, clientId: string = config.clientId): URLSearchParams {
  if (!config.testUsersPassword) {
    throw new Error(
      'Variable FIDJU_KC_TEST_USERS_PASSWORD absente : exporter le mot de passe de développement des comptes de test ' +
        "(valeur publique de infra/.env.example, voir infra/README.md, « Comptes de test »).",
    );
  }
  return new URLSearchParams({
    grant_type: 'password',
    client_id: clientId,
    username: compte,
    password: config.testUsersPassword,
  });
}

/**
 * Jeton d'accès d'un compte de test, obtenu par le client `fidju-dev-cli` puis gardé en mémoire du processus jusqu'à
 * peu avant son expiration.
 */
export async function jetonDe(compte: CompteTest, config: Config = lireConfig()): Promise<string> {
  return jetonParMotDePasse(compte, config.clientId, config);
}

/**
 * Jeton d'accès d'un utilisateur du royaume de développement par connexion directe (mot de passe) auprès d'un client
 * donné. Sert au chauffeur de test, dont le jeton doit venir d'un client `fidju-tablette-<tabletId>` (préalable P2).
 */
export async function jetonParMotDePasse(
  compte: string,
  clientId: string,
  config: Config = lireConfig(),
): Promise<string> {
  const cle = `${config.keycloakUrl}|${config.realm}|${clientId}|${compte}`;
  const enCache = cache.get(cle);
  if (enCache && enCache.expireA - Date.now() > MARGE_MS) {
    return enCache.accessToken;
  }
  const reponse = await fetch(adresseJetons(config), {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: corpsDemandeJeton(config, compte, clientId),
  });
  if (!reponse.ok) {
    // Le corps de l'erreur Keycloak ne contient ni mot de passe ni jeton ; on le garde pour le diagnostic.
    const detail = await reponse.text().catch(() => '');
    throw new Error(`Jeton refusé pour ${compte} (client ${clientId}) par ${adresseJetons(config)} : HTTP ${reponse.status} ${detail}`);
  }
  const corps = (await reponse.json()) as { access_token?: string; expires_in?: number };
  if (!corps.access_token) {
    throw new Error(`Réponse Keycloak sans access_token pour ${compte}.`);
  }
  cache.set(cle, {
    accessToken: corps.access_token,
    expireA: Date.now() + (corps.expires_in ?? 300) * 1000,
  });
  return corps.access_token;
}

/** Vide le cache (tests des utilitaires). */
export function viderCacheJetons(): void {
  cache.clear();
}
