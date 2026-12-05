import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { Config } from './config';

/**
 * Administration du Keycloak de DÉVELOPPEMENT par son API REST, pour le préalable P2 (identité du chauffeur par
 * script, `tests/e2e/README.md`). Rien n'est écrit dans `infra/keycloak/realm-fidju.json` : le client de tablette du
 * chauffeur de test est créé à l'exécution.
 *
 * Garde-fou : cet outil refuse tout Keycloak qui n'est pas sur la machine locale ou dans la pile de développement
 * (`localhost`, `127.0.0.1`, `[::1]`, `keycloak`). Il ne doit jamais toucher le royaume de recette.
 */

const HOTES_DE_DEVELOPPEMENT = new Set(['localhost', '127.0.0.1', '[::1]', '::1', 'keycloak']);

/**
 * Valeur de développement publique de `KC_BOOTSTRAP_ADMIN_PASSWORD`, documentée dans `infra/README.md` (section
 * « Comptes de test »). Dernier recours, si ni l'environnement ni `infra/.env.example` ne la donnent.
 */
const MOT_DE_PASSE_ADMIN_DE_DEVELOPPEMENT_DOCUMENTE = 'dev-keycloak-admin';

/** Refuse un Keycloak qui n'est pas celui de la pile de développement. */
export function exigerKeycloakDeDeveloppement(keycloakUrl: string): void {
  let hote: string;
  try {
    hote = new URL(keycloakUrl).hostname.toLowerCase();
  } catch {
    throw new Error(`Adresse Keycloak illisible : ${keycloakUrl}`);
  }
  if (!HOTES_DE_DEVELOPPEMENT.has(hote)) {
    throw new Error(
      `Préparation du chauffeur refusée : ${hote} n'est pas un Keycloak de développement (localhost, 127.0.0.1, ` +
        'keycloak). Cet outil crée un client à connexion directe par mot de passe, réglage interdit en recette.',
    );
  }
}

/** Valeur d'une variable dans le texte d'un fichier `.env` (`NOM=valeur`, guillemets facultatifs, `#` pour un commentaire). */
export function lireVariableEnv(contenu: string, nom: string): string | undefined {
  for (const ligne of contenu.split(/\r?\n/)) {
    const nette = ligne.trim();
    if (nette === '' || nette.startsWith('#')) {
      continue;
    }
    const sansExport = nette.replace(/^export\s+/, '');
    const egal = sansExport.indexOf('=');
    if (egal < 0 || sansExport.slice(0, egal).trim() !== nom) {
      continue;
    }
    let valeur = sansExport.slice(egal + 1).trim();
    if ((valeur.startsWith('"') && valeur.endsWith('"')) || (valeur.startsWith("'") && valeur.endsWith("'"))) {
      valeur = valeur.slice(1, -1);
    } else {
      valeur = valeur.replace(/\s+#.*$/, '');
    }
    return valeur === '' ? undefined : valeur;
  }
  return undefined;
}

/**
 * Mot de passe du compte `admin` du royaume `master` de la pile de développement : variable d'environnement, sinon
 * `KC_BOOTSTRAP_ADMIN_PASSWORD` de `infra/.env.example` (valeur publique, la même que la pile lit), sinon la valeur
 * documentée dans `infra/README.md`.
 */
export function motDePasseAdminKeycloak(
  config: Pick<Config, 'kcAdminPassword'>,
  lireFichier: () => string | undefined = lireEnvExemple,
): string {
  if (config.kcAdminPassword) {
    return config.kcAdminPassword;
  }
  const contenu = lireFichier();
  const depuisFichier = contenu === undefined ? undefined : lireVariableEnv(contenu, 'KC_BOOTSTRAP_ADMIN_PASSWORD');
  return depuisFichier ?? MOT_DE_PASSE_ADMIN_DE_DEVELOPPEMENT_DOCUMENTE;
}

function lireEnvExemple(): string | undefined {
  try {
    return readFileSync(resolve(__dirname, '..', '..', '..', 'infra', '.env.example'), 'utf8');
  } catch {
    return undefined;
  }
}

/** Représentation d'un client public de tablette, à connexion directe (compte de test du chauffeur). */
export function representationClientTablette(clientId: string): Record<string, unknown> {
  return {
    clientId,
    name: `Tablette de test ${clientId.replace(/^fidju-tablette-/, '')}`,
    description:
      'DÉVELOPPEMENT UNIQUEMENT. Client créé par les scénarios de bout en bout (tests/e2e) pour jouer le chauffeur ' +
      "par script : connexion directe par mot de passe. Absent de la recette et de la production.",
    enabled: true,
    protocol: 'openid-connect',
    publicClient: true,
    standardFlowEnabled: false,
    implicitFlowEnabled: false,
    directAccessGrantsEnabled: true,
    serviceAccountsEnabled: false,
    frontchannelLogout: false,
    fullScopeAllowed: true,
    protocolMappers: [representationMappeurAudience()],
  };
}

/** Mappeur d'audience `fidju-backend`, le même que celui des clients du royaume (`infra/keycloak/realm-fidju.json`). */
export function representationMappeurAudience(): Record<string, unknown> {
  return {
    name: 'audience-fidju-backend',
    protocol: 'openid-connect',
    protocolMapper: 'oidc-audience-mapper',
    consentRequired: false,
    config: {
      'included.client.audience': 'fidju-backend',
      'id.token.claim': 'false',
      'access.token.claim': 'true',
      'introspection.token.claim': 'true',
    },
  };
}

/** Utilisateur à garantir dans Keycloak : l'identifiant est celui de l'annuaire du cœur. */
export interface UtilisateurKeycloak {
  id: string;
  username: string;
  firstName: string;
  lastName: string;
  email: string;
  password: string;
  roles: string[];
}

/**
 * Corps de l'import partiel qui crée un utilisateur AVEC l'identifiant voulu (la création simple par
 * `POST /users` ne garantit pas de conserver l'identifiant). Le mot de passe est définitif (non temporaire) et aucune
 * action requise n'est posée, sinon le compte répondrait « Account is not fully set up ».
 */
export function corpsImportPartielUtilisateur(utilisateur: UtilisateurKeycloak): Record<string, unknown> {
  return {
    ifResourceExists: 'FAIL',
    users: [
      {
        id: utilisateur.id,
        username: utilisateur.username,
        firstName: utilisateur.firstName,
        lastName: utilisateur.lastName,
        email: utilisateur.email,
        emailVerified: true,
        enabled: true,
        requiredActions: [],
        credentials: [{ type: 'password', value: utilisateur.password, temporary: false }],
        realmRoles: utilisateur.roles,
      },
    ],
  };
}

interface ClientKeycloak {
  id: string;
  clientId: string;
  publicClient?: boolean;
  directAccessGrantsEnabled?: boolean;
  enabled?: boolean;
  protocolMappers?: Array<{ name: string }>;
}

interface UtilisateurExistant {
  id: string;
  username: string;
  enabled?: boolean;
  emailVerified?: boolean;
  requiredActions?: string[];
  [autre: string]: unknown;
}

interface RoleKeycloak {
  id: string;
  name: string;
}

/** Client de l'API d'administration du royaume. Les mots de passe et jetons n'entrent dans aucune trace. */
export class AdminKeycloak {
  /** Ce qui a été fait, une ligne par geste (sans secret), joint aux preuves. */
  readonly traces: string[] = [];

  private constructor(
    private readonly config: Config,
    private jeton: string,
  ) {}

  /** Ouvre une session administrateur sur le royaume `master` (client `admin-cli`). */
  static async ouvrir(config: Config, lireFichier?: () => string | undefined): Promise<AdminKeycloak> {
    exigerKeycloakDeDeveloppement(config.keycloakUrl);
    const reponse = await fetch(`${config.keycloakUrl}/realms/master/protocol/openid-connect/token`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({
        grant_type: 'password',
        client_id: 'admin-cli',
        username: config.kcAdminUser,
        password: motDePasseAdminKeycloak(config, lireFichier),
      }),
    });
    if (!reponse.ok) {
      throw new Error(
        `Connexion administrateur refusée par Keycloak (${config.keycloakUrl}, royaume master, compte ` +
          `${config.kcAdminUser}) : HTTP ${reponse.status}. Définir FIDJU_E2E_KC_ADMIN_PASSWORD si la pile n'utilise pas ` +
          'la valeur de infra/.env.example.',
      );
    }
    const corps = (await reponse.json()) as { access_token?: string };
    if (!corps.access_token) {
      throw new Error('Réponse Keycloak sans access_token pour le compte administrateur.');
    }
    return new AdminKeycloak(config, corps.access_token);
  }

  private url(chemin: string): string {
    return `${this.config.keycloakUrl}/admin/realms/${this.config.realm}${chemin}`;
  }

  private async appeler(
    methode: string,
    chemin: string,
    corps?: unknown,
    attendus: number[] = [200, 201, 204],
  ): Promise<{ statut: number; corps: unknown }> {
    const reponse = await fetch(this.url(chemin), {
      method: methode,
      headers: {
        Authorization: `Bearer ${this.jeton}`,
        Accept: 'application/json',
        ...(corps === undefined ? {} : { 'Content-Type': 'application/json' }),
      },
      body: corps === undefined ? undefined : JSON.stringify(corps),
    });
    const texte = await reponse.text();
    let contenu: unknown = undefined;
    if (texte.length > 0) {
      try {
        contenu = JSON.parse(texte);
      } catch {
        contenu = texte;
      }
    }
    if (!attendus.includes(reponse.status)) {
      // Le corps d'erreur de Keycloak ne reprend ni mot de passe ni jeton ; la requête n'est pas recopiée.
      throw new Error(`Keycloak ${methode} ${chemin} : HTTP ${reponse.status} ${typeof contenu === 'string' ? contenu : JSON.stringify(contenu ?? '')}`);
    }
    return { statut: reponse.status, corps: contenu };
  }

  /**
   * Garantit le client `fidju-tablette-<tabletId>` : créé s'il n'existe pas, sinon remis en état (public, connexion
   * directe autorisée, mappeur d'audience présent). Idempotent.
   */
  async garantirClientTablette(clientId: string): Promise<void> {
    const trouves = (await this.appeler('GET', `/clients?clientId=${encodeURIComponent(clientId)}`)).corps as ClientKeycloak[];
    const existant = trouves.find((client) => client.clientId === clientId);
    if (!existant) {
      await this.appeler('POST', '/clients', representationClientTablette(clientId), [201]);
      this.traces.push(`client ${clientId} : créé`);
      return;
    }
    const complet = (await this.appeler('GET', `/clients/${existant.id}`)).corps as ClientKeycloak & Record<string, unknown>;
    let modifie = false;
    if (complet.publicClient !== true || complet.directAccessGrantsEnabled !== true || complet.enabled !== true) {
      await this.appeler('PUT', `/clients/${existant.id}`, {
        ...complet,
        enabled: true,
        publicClient: true,
        directAccessGrantsEnabled: true,
      });
      this.traces.push(`client ${clientId} : remis en état (public, connexion directe)`);
      modifie = true;
    }
    if (!(complet.protocolMappers ?? []).some((mappeur) => mappeur.name === 'audience-fidju-backend')) {
      await this.appeler('POST', `/clients/${existant.id}/protocol-mappers/models`, representationMappeurAudience(), [201]);
      this.traces.push(`client ${clientId} : mappeur d'audience ajouté`);
      modifie = true;
    }
    if (!modifie) {
      this.traces.push(`client ${clientId} : déjà conforme`);
    }
  }

  /** Utilisateur de ce nom (comparaison exacte, sans tenir compte de la casse), ou `undefined`. */
  async trouverUtilisateur(username: string): Promise<UtilisateurExistant | undefined> {
    const trouves = (
      await this.appeler('GET', `/users?username=${encodeURIComponent(username)}&exact=true`)
    ).corps as UtilisateurExistant[];
    return trouves.find((utilisateur) => utilisateur.username.toLowerCase() === username.toLowerCase());
  }

  /**
   * Garantit l'utilisateur avec l'identifiant de l'annuaire du cœur : créé par import partiel s'il n'existe pas ;
   * supprimé puis recréé s'il existe sous un autre identifiant (compte d'une base précédente) ; sinon remis en état
   * (actif, sans action requise, mot de passe, rôles). Idempotent.
   */
  async garantirUtilisateur(utilisateur: UtilisateurKeycloak): Promise<void> {
    let existant = await this.trouverUtilisateur(utilisateur.username);
    if (existant && existant.id !== utilisateur.id) {
      await this.appeler('DELETE', `/users/${existant.id}`);
      this.traces.push(`utilisateur ${utilisateur.username} : ancien compte (autre identifiant) supprimé`);
      existant = undefined;
    }
    if (!existant) {
      await this.appeler('POST', '/partialImport', corpsImportPartielUtilisateur(utilisateur), [200]);
      const cree = await this.trouverUtilisateur(utilisateur.username);
      if (!cree || cree.id !== utilisateur.id) {
        throw new Error(
          `Keycloak n'a pas conservé l'identifiant ${utilisateur.id} pour ${utilisateur.username} : ` +
            'le jeton du chauffeur ne serait pas reconnu par l\'annuaire du cœur.',
        );
      }
      this.traces.push(`utilisateur ${utilisateur.username} : créé avec l'identifiant de l'annuaire`);
    } else {
      await this.appeler('PUT', `/users/${existant.id}`, {
        username: existant.username,
        firstName: utilisateur.firstName,
        lastName: utilisateur.lastName,
        email: utilisateur.email,
        emailVerified: true,
        enabled: true,
        requiredActions: [],
      });
      this.traces.push(`utilisateur ${utilisateur.username} : remis en état`);
    }
    await this.appeler('PUT', `/users/${utilisateur.id}/reset-password`, {
      type: 'password',
      value: utilisateur.password,
      temporary: false,
    });
    await this.garantirRoles(utilisateur.id, utilisateur.roles);
  }

  private async garantirRoles(userId: string, noms: string[]): Promise<void> {
    const attribues = (await this.appeler('GET', `/users/${userId}/role-mappings/realm`)).corps as RoleKeycloak[];
    const manquants: RoleKeycloak[] = [];
    for (const nom of noms) {
      if (attribues.some((role) => role.name === nom)) {
        continue;
      }
      manquants.push((await this.appeler('GET', `/roles/${encodeURIComponent(nom)}`)).corps as RoleKeycloak);
    }
    if (manquants.length > 0) {
      await this.appeler('POST', `/users/${userId}/role-mappings/realm`, manquants);
      this.traces.push(`rôles attribués : ${manquants.map((role) => role.name).join(', ')}`);
    }
  }
}
