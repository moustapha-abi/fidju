/**
 * Configuration des scénarios, lue dans l'environnement. Les valeurs par défaut sont celles de la pile de
 * développement (`infra/docker-compose.yml`, `backend/README.md`) : cœur sur le port 8080, Keycloak sur le port 8180.
 * Aucun mot de passe n'est écrit dans le dépôt : `FIDJU_KC_TEST_USERS_PASSWORD` est obligatoire pour obtenir un jeton.
 */

export interface Config {
  /** Adresse du cœur, sans barre finale. */
  apiUrl: string;
  /** Adresse du point de connexion STOMP (WebSocket natif, sans SockJS). */
  wsUrl: string;
  /** Adresse de Keycloak, sans barre finale ni chemin de royaume. */
  keycloakUrl: string;
  realm: string;
  /** Client de développement qui accepte la connexion directe par mot de passe (`infra/README.md`). */
  clientId: string;
  /** Mot de passe commun des comptes de test, ou `undefined` s'il n'est pas défini. */
  testUsersPassword: string | undefined;
  /** Crée une zone de service d'essai si la base n'en contient aucune. */
  createServiceAreaIfMissing: boolean;
  /** Compte administrateur du royaume `master` de Keycloak de développement (préparation du chauffeur, préalable P2). */
  kcAdminUser: string;
  /** Mot de passe de ce compte, ou `undefined` : l'utilitaire le cherche alors dans `infra/.env.example` (valeur publique). */
  kcAdminPassword: string | undefined;
  /**
   * Pause de détection de la tablette silencieuse, en secondes : intervalle entre deux passes du cœur
   * (`fidju.tracking.silent-tablet-check-interval`, 30 s par défaut, valeur technique). Les scénarios de l'alerte
   * attendent « délai saisi + cette pause » ; si la pile de développement règle une autre valeur, la donner ici
   * (`FIDJU_E2E_SILENT_CHECK_SECONDS`) pour ne pas conclure trop tôt.
   */
  silentTabletCheckSeconds: number;
  /**
   * Port du bouchon local de l'API de LAfricaMobile (`outils/faux-sms.ts`), sur `127.0.0.1`. Le cœur est lancé avec
   * l'adresse `http://127.0.0.1:<port>/` (`FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_API_URL`) : même valeur des deux côtés.
   */
  smsBouchonPort: number;
  /**
   * Chemin du journal du cœur (`FIDJU_E2E_JOURNAL_COEUR`), si le scénario de connexion du passager peut le relire pour
   * y chercher un jeton, un code ou un numéro. Absent : cette partie du critère 5 n'est pas jouée et le rapport le dit.
   */
  journalCoeur: string | undefined;
  /**
   * Secret d'essai de la notification serveur de Wave (`FIDJU_PAYMENT_WAVE_WEBHOOK_SECRET`, même variable et même
   * valeur que le cœur), pour signer les notifications d'essai. La CI le tire à chaque exécution. Aucune valeur par
   * défaut : absent, le scénario ne peut rien signer et le cœur refuse toute notification. Jamais affiché ni joint.
   */
  waveWebhookSecret: string | undefined;
}

function sansBarreFinale(valeur: string): string {
  return valeur.replace(/\/+$/, '');
}

function booleen(valeur: string | undefined, parDefaut: boolean): boolean {
  if (valeur === undefined || valeur.trim() === '') {
    return parDefaut;
  }
  return ['1', 'true', 'oui', 'yes'].includes(valeur.trim().toLowerCase());
}

function entierPositif(valeur: string | undefined, parDefaut: number): number {
  const lu = Number(valeur);
  return valeur !== undefined && Number.isInteger(lu) && lu > 0 ? lu : parDefaut;
}

/** Déduit l'adresse STOMP de l'adresse du cœur : `http://hôte:port` devient `ws://hôte:port/ws`. */
export function wsUrlDepuis(apiUrl: string): string {
  return sansBarreFinale(apiUrl).replace(/^http/i, 'ws') + '/ws';
}

export function lireConfig(env: NodeJS.ProcessEnv = process.env): Config {
  const apiUrl = sansBarreFinale(env['FIDJU_E2E_API_URL'] ?? 'http://localhost:8080');
  return {
    apiUrl,
    wsUrl: env['FIDJU_E2E_WS_URL'] ?? wsUrlDepuis(apiUrl),
    keycloakUrl: sansBarreFinale(env['FIDJU_E2E_KEYCLOAK_URL'] ?? 'http://localhost:8180'),
    realm: env['FIDJU_E2E_REALM'] ?? 'fidju',
    clientId: env['FIDJU_E2E_CLIENT_ID'] ?? 'fidju-dev-cli',
    testUsersPassword: env['FIDJU_KC_TEST_USERS_PASSWORD'],
    createServiceAreaIfMissing: booleen(env['FIDJU_E2E_CREATE_SERVICE_AREA'], true),
    kcAdminUser: env['FIDJU_E2E_KC_ADMIN_USER'] ?? 'admin',
    kcAdminPassword: env['FIDJU_E2E_KC_ADMIN_PASSWORD'],
    silentTabletCheckSeconds: entierPositif(env['FIDJU_E2E_SILENT_CHECK_SECONDS'], 30),
    smsBouchonPort: entierPositif(env['FIDJU_E2E_SMS_STUB_PORT'], 18090),
    journalCoeur: env['FIDJU_E2E_JOURNAL_COEUR'] || undefined,
    waveWebhookSecret: env['FIDJU_PAYMENT_WAVE_WEBHOOK_SECRET'] || undefined,
  };
}
