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

/** Royaume de la pile de développement : le seul où l'outil écrit. */
export const ROYAUME_DE_DEVELOPPEMENT = 'fidju';

/** Port de Keycloak dans la pile de développement (`infra/docker-compose.yml`, `FIDJU_KEYCLOAK_PORT`). */
const PORT_KEYCLOAK_DE_DEVELOPPEMENT = '8180';

/**
 * Refuse une adresse qui n'est pas celle d'un service de la pile de développement : hôte local ou `keycloak`, et AUCUN
 * chemin. `http://localhost:8180/auth` est le tunnel SSH vers la console Keycloak de la recette
 * (`infra/recette/README.md`) : un hôte local ne suffit donc pas à prouver qu'on est en développement.
 */
export function exigerAdresseDeDeveloppement(adresse: string, nom = 'Keycloak'): void {
  let url: URL;
  try {
    url = new URL(adresse);
  } catch {
    throw new Error(`Adresse ${nom} illisible : ${adresse}`);
  }
  const hote = url.hostname.toLowerCase();
  if (!HOTES_DE_DEVELOPPEMENT.has(hote)) {
    throw new Error(
      `Préparation du chauffeur refusée : ${hote} n'est pas un ${nom} de développement (localhost, 127.0.0.1, ` +
        'keycloak). Cet outil crée un client à connexion directe par mot de passe, réglage interdit en recette.',
    );
  }
  if (url.pathname !== '' && url.pathname !== '/') {
    throw new Error(
      `Préparation du chauffeur refusée : l'adresse ${nom} porte le chemin ${url.pathname}. Un ${nom} de développement ` +
        "n'en a pas ; un chemin comme /auth désigne la recette (tunnel vers sa console).",
    );
  }
}

/** Refuse un Keycloak qui n'est pas celui de la pile de développement (hôte et chemin). */
export function exigerKeycloakDeDeveloppement(keycloakUrl: string): void {
  exigerAdresseDeDeveloppement(keycloakUrl, 'Keycloak');
}

/** Refuse tout royaume autre que `fidju`. */
export function exigerRoyaumeDeDeveloppement(realm: string): void {
  if (realm !== ROYAUME_DE_DEVELOPPEMENT) {
    throw new Error(
      `Préparation du chauffeur refusée : royaume ${realm} (FIDJU_E2E_REALM), seul « ${ROYAUME_DE_DEVELOPPEMENT} » est admis.`,
    );
  }
}

/**
 * Refuse un émetteur OIDC qui n'est pas exactement celui de la pile de développement : hôte autorisé, port 8180, chemin
 * `/realms/fidju`, sans `/auth`, sans paramètres.
 */
export function exigerEmetteurDeDeveloppement(emetteur: unknown): void {
  let url: URL | undefined;
  try {
    url = typeof emetteur === 'string' ? new URL(emetteur) : undefined;
  } catch {
    url = undefined;
  }
  const conforme =
    url !== undefined &&
    url.protocol === 'http:' &&
    HOTES_DE_DEVELOPPEMENT.has(url.hostname.toLowerCase()) &&
    url.port === PORT_KEYCLOAK_DE_DEVELOPPEMENT &&
    url.pathname === `/realms/${ROYAUME_DE_DEVELOPPEMENT}` &&
    url.search === '' &&
    url.hash === '';
  if (!conforme) {
    throw new Error(
      `Préparation du chauffeur refusée : l'émetteur OIDC annoncé (${String(emetteur)}) n'est pas celui de la pile de ` +
        `développement (http://<localhost, 127.0.0.1, [::1] ou keycloak>:${PORT_KEYCLOAK_DE_DEVELOPPEMENT}/realms/${ROYAUME_DE_DEVELOPPEMENT}).`,
    );
  }
}

/**
 * Contrôle complet, à faire AVANT toute écriture (cœur ou Keycloak) : adresses du cœur et de Keycloak sans chemin, sur
 * un hôte de développement ; royaume `fidju` ; émetteur annoncé par la découverte OIDC du royaume égal à celui de la
 * pile de développement.
 */
export async function exigerPileDeDeveloppement(config: Pick<Config, 'apiUrl' | 'keycloakUrl' | 'realm'>): Promise<void> {
  exigerAdresseDeDeveloppement(config.apiUrl, 'cœur');
  exigerKeycloakDeDeveloppement(config.keycloakUrl);
  exigerRoyaumeDeDeveloppement(config.realm);
  const reponse = await fetch(`${config.keycloakUrl}/realms/${config.realm}/.well-known/openid-configuration`);
  if (!reponse.ok) {
    throw new Error(`Découverte OIDC du royaume ${config.realm} impossible : HTTP ${reponse.status}.`);
  }
  const corps = (await reponse.json()) as { issuer?: unknown };
  exigerEmetteurDeDeveloppement(corps.issuer);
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
 * Mot de passe du compte `admin` du royaume `master` de la pile de développement : `FIDJU_E2E_KC_ADMIN_PASSWORD`, sinon
 * `KC_BOOTSTRAP_ADMIN_PASSWORD` de `infra/.env.example` (jamais celle de l'environnement : ce nom porte aussi le secret de recette) (valeur publique, la même que la pile lit), sinon la valeur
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
    // ADR 0055 : portée des rôles restreinte ; le rôle DRIVER est ajouté par un mappage de portée (voir garantirClientTablette).
    fullScopeAllowed: false,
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

/** Attribut du profil utilisateur de Keycloak (extrait : nom et exigence). */
export interface AttributProfil {
  name: string;
  required?: unknown;
  [autre: string]: unknown;
}

/** Profil utilisateur déclaratif d'un royaume (`GET /users/profile`). */
export interface ProfilUtilisateur {
  attributes: AttributProfil[];
  [autre: string]: unknown;
}

/**
 * Profil utilisateur de la RECETTE, lu dans `infra/recette/keycloak/demarrer.sh` (fonction `fidju_profil`, document JSON
 * du `kc update users/profile`) : prénom, nom et adresse facultatifs, parce que le cœur crée le compte d'un passager sans
 * aucun des trois. On lit le script plutôt que de recopier le document, pour suivre la recette sans dérive.
 */
export function profilDeLaRecette(script: string): ProfilUtilisateur {
  const debut = /kc update users\/profile -r fidju -f - >\/dev\/null <<'JSON'\r?\n/.exec(script);
  if (!debut) {
    throw new Error('Profil utilisateur introuvable dans demarrer.sh : la commande « kc update users/profile » a changé.');
  }
  const apres = script.slice(debut.index + debut[0].length);
  const fin = apres.search(/^JSON\s*$/m);
  if (fin < 0) {
    throw new Error('Profil utilisateur de demarrer.sh : fin du document JSON introuvable.');
  }
  const profil = JSON.parse(apres.slice(0, fin)) as ProfilUtilisateur;
  if (!Array.isArray(profil.attributes) || profil.attributes.length === 0) {
    throw new Error('Profil utilisateur de demarrer.sh : aucun attribut.');
  }
  return profil;
}

/** Noms des attributs que le profil déclare obligatoires (pour tout contexte, utilisateur ou administrateur). */
export function attributsObligatoires(profil: ProfilUtilisateur): string[] {
  return profil.attributes.filter((attribut) => attribut.required !== undefined && attribut.required !== null).map((attribut) => attribut.name);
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
    private readonly lireFichier?: () => string | undefined,
  ) {}

  /** Ouvre une session administrateur sur le royaume `master` (client `admin-cli`). */
  static async ouvrir(config: Config, lireFichier?: () => string | undefined): Promise<AdminKeycloak> {
    exigerKeycloakDeDeveloppement(config.keycloakUrl);
    return new AdminKeycloak(config, await AdminKeycloak.obtenirJeton(config, lireFichier), lireFichier);
  }

  private static async obtenirJeton(config: Config, lireFichier?: () => string | undefined): Promise<string> {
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
    return corps.access_token;
  }

  private url(chemin: string): string {
    return `${this.config.keycloakUrl}/admin/realms/${this.config.realm}${chemin}`;
  }

  /**
   * Appel à l'API d'administration. Le jeton du royaume `master` ne dure que 60 s (valeur par défaut de Keycloak) :
   * sur un `401`, la session est rouverte et la requête rejouée une seule fois. Un `401` n'a rien exécuté, le rejeu est
   * donc sûr aussi pour une écriture.
   */
  private async appeler(
    methode: string,
    chemin: string,
    corps?: unknown,
    attendus: number[] = [200, 201, 204],
  ): Promise<{ statut: number; corps: unknown }> {
    const envoyer = (): Promise<Response> =>
      fetch(this.url(chemin), {
        method: methode,
        headers: {
          Authorization: `Bearer ${this.jeton}`,
          Accept: 'application/json',
          ...(corps === undefined ? {} : { 'Content-Type': 'application/json' }),
        },
        body: corps === undefined ? undefined : JSON.stringify(corps),
      });
    let reponse = await envoyer();
    if (reponse.status === 401) {
      await reponse.text();
      this.jeton = await AdminKeycloak.obtenirJeton(this.config, this.lireFichier);
      this.traces.push('session administrateur rouverte (jeton refusé)');
      reponse = await envoyer();
    }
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
  async garantirClientTablette(clientId: string, roles: string[] = ['DRIVER']): Promise<void> {
    const trouves = (await this.appeler('GET', `/clients?clientId=${encodeURIComponent(clientId)}`)).corps as ClientKeycloak[];
    let existant = trouves.find((client) => client.clientId === clientId);
    let modifie = false;
    if (!existant) {
      await this.appeler('POST', '/clients', representationClientTablette(clientId), [201]);
      this.traces.push(`client ${clientId} : créé`);
      modifie = true;
      const apres = (await this.appeler('GET', `/clients?clientId=${encodeURIComponent(clientId)}`)).corps as ClientKeycloak[];
      existant = apres.find((client) => client.clientId === clientId);
      if (!existant) {
        throw new Error(`Client ${clientId} introuvable juste après sa création.`);
      }
    }
    const complet = (await this.appeler('GET', `/clients/${existant.id}`)).corps as ClientKeycloak & Record<string, unknown>;
    if (
      complet.publicClient !== true ||
      complet.directAccessGrantsEnabled !== true ||
      complet.enabled !== true ||
      complet['fullScopeAllowed'] !== false
    ) {
      await this.appeler('PUT', `/clients/${existant.id}`, {
        ...complet,
        enabled: true,
        publicClient: true,
        directAccessGrantsEnabled: true,
        fullScopeAllowed: false,
      });
      this.traces.push(`client ${clientId} : remis en état (public, connexion directe, portée restreinte)`);
      modifie = true;
    }
    if (!(complet.protocolMappers ?? []).some((mappeur) => mappeur.name === 'audience-fidju-backend')) {
      await this.appeler('POST', `/clients/${existant.id}/protocol-mappers/models`, representationMappeurAudience(), [201]);
      this.traces.push(`client ${clientId} : mappeur d'audience ajouté`);
      modifie = true;
    }
    // Portée restreinte : seuls les rôles mappés au client peuvent figurer dans ses jetons.
    const mappes = (await this.appeler('GET', `/clients/${existant.id}/scope-mappings/realm`)).corps as RoleKeycloak[];
    const manquants: RoleKeycloak[] = [];
    for (const nom of roles) {
      if (!mappes.some((role) => role.name === nom)) {
        manquants.push((await this.appeler('GET', `/roles/${encodeURIComponent(nom)}`)).corps as RoleKeycloak);
      }
    }
    if (manquants.length > 0) {
      await this.appeler('POST', `/clients/${existant.id}/scope-mappings/realm`, manquants);
      this.traces.push(`client ${clientId} : rôles de portée ajoutés (${manquants.map((role) => role.name).join(', ')})`);
      modifie = true;
    }
    if (!modifie) {
      this.traces.push(`client ${clientId} : déjà conforme`);
    }
  }

  /**
   * Raccourcit la durée du jeton d'accès d'un client (attribut `access.token.lifespan`, en secondes). Réservé à un
   * client de tablette jetable
   * (`scenarios/l1-sec-01-jetons-refuses.spec.ts`) : les clients partagés par les scénarios ne sont pas modifiés.
   */
  async raccourcirJetonDAcces(clientId: string, secondes: number): Promise<void> {
    const client = await this.trouverClient(clientId);
    const complet = (await this.appeler('GET', `/clients/${client.id}`)).corps as Record<string, unknown>;
    await this.appeler('PUT', `/clients/${client.id}`, {
      ...complet,
      attributes: { ...(complet['attributes'] as Record<string, string> | undefined), 'access.token.lifespan': String(secondes) },
    });
    this.traces.push(`client ${clientId} : jeton d'accès raccourci à ${secondes} s`);
  }

  /** Supprime un client (nettoyage d'un client jetable). */
  async supprimerClient(clientId: string): Promise<void> {
    const client = await this.trouverClient(clientId);
    await this.appeler('DELETE', `/clients/${client.id}`);
    this.traces.push(`client ${clientId} : supprimé`);
  }

  private async trouverClient(clientId: string): Promise<ClientKeycloak> {
    const trouves = (await this.appeler('GET', `/clients?clientId=${encodeURIComponent(clientId)}`)).corps as ClientKeycloak[];
    const client = trouves.find((candidat) => candidat.clientId === clientId);
    if (!client) {
      throw new Error(`Client ${clientId} introuvable dans le royaume de développement.`);
    }
    return client;
  }

  /**
   * Nombre d'utilisateurs auxquels le rôle de royaume est attribué directement (lecture seule). Sert à prouver qu'une
   * seconde connexion du même numéro ne crée pas de second compte : le nom d'utilisateur d'un passager est opaque
   * (ADR 0086), on ne le retrouve pas par son numéro. Aucun nom ni identifiant n'est rendu.
   */
  async compterUtilisateursDuRole(nom: string): Promise<number> {
    const page = 200;
    let total = 0;
    for (let debut = 0; ; debut += page) {
      const lus = (
        await this.appeler('GET', `/roles/${encodeURIComponent(nom)}/users?first=${debut}&max=${page}`)
      ).corps as unknown[];
      total += lus.length;
      if (lus.length < page) {
        return total;
      }
    }
  }

  /** Profil utilisateur déclaratif du royaume de développement (`GET /users/profile`). */
  async lireProfilUtilisateur(): Promise<ProfilUtilisateur> {
    return (await this.appeler('GET', '/users/profile')).corps as ProfilUtilisateur;
  }

  /**
   * Remplace le profil utilisateur du royaume de DÉVELOPPEMENT (`PUT /users/profile`). Refus de tout autre royaume.
   * Sert à donner à la pile de développement le profil de la recette, où le prénom et le nom du passager sont
   * facultatifs (voir `profilDeLaRecette`).
   */
  async remplacerProfilUtilisateur(profil: ProfilUtilisateur): Promise<void> {
    exigerRoyaumeDeDeveloppement(this.config.realm);
    await this.appeler('PUT', '/users/profile', profil, [200, 204]);
    this.traces.push('profil utilisateur du royaume remplacé par celui de la recette');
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
