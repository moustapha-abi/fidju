import { randomUUID } from 'node:crypto';
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import { expect, test } from '@playwright/test';
import {
  CHAUFFEUR_DE_TEST,
  SECOND_CHAUFFEUR_DE_TEST,
  ecartsDuJeton,
  identifiantClientTablette,
  preparerChauffeur,
  revendicationsDuJeton,
  trouverChauffeur,
  trouverTablette,
  trouverVehicule,
  type IdentiteChauffeur,
} from '../outils/chauffeur';
import { lireConfig, type Config } from '../outils/config';
import { viderCacheJetons } from '../outils/jetons';
import {
  corpsImportPartielUtilisateur,
  exigerEmetteurDeDeveloppement,
  exigerKeycloakDeDeveloppement,
  exigerRoyaumeDeDeveloppement,
  lireVariableEnv,
  motDePasseAdminKeycloak,
  representationClientTablette,
} from '../outils/keycloak-admin';
import { MOTIF_NUMERO, NUMEROS_CHAUFFEURS_FICTIFS, NUMEROS_FICTIFS } from '../donnees/numeros-fictifs';

/**
 * Préalable P2 (identité du chauffeur par script), contrôlé sans pile : un faux serveur HTTP joue à la fois le cœur
 * (flotte, annuaire des comptes) et Keycloak (jetons, administration du royaume). Ces tests ne prouvent rien du vrai
 * cœur ni du vrai Keycloak ; ils vérifient la logique de l'utilitaire (requêtes construites, ordre, idempotence,
 * alignement des identifiants) pour qu'une erreur d'outil ne passe pas pour une anomalie du produit.
 */

const MOT_DE_PASSE_TEST = 'mot-de-passe-de-test-unitaire';
const MOT_DE_PASSE_ADMIN = 'mot-de-passe-admin-unitaire';

interface Etat {
  vehicules: Array<{ id: string; plateNumber: string; model: string; odometerKm: number; status: string; tabletId: string | null }>;
  tablettes: Array<{ id: string; imei: string; vehicleId: string | null; revokedAt: string | null }>;
  comptes: Array<{ id: string; firstName: string; lastName: string; roles: string[]; enabled: boolean; driverProfile: { employeeNumber: string } }>;
  clients: Array<{ id: string; clientId: string; publicClient: boolean; directAccessGrantsEnabled: boolean; enabled: boolean; fullScopeAllowed: boolean; scopeRoles: string[]; protocolMappers: Array<{ name: string }> }>;
  utilisateurs: Array<{ id: string; username: string; password: string; roles: string[]; enabled: boolean }>;
  /** Demandes de jeton reçues : client, compte (jamais le mot de passe). */
  jetons: Array<{ realm: string; clientId: string; username: string }>;
  /** Appels reçus, `METHODE chemin`, pour compter les écritures. */
  appels: string[];
  /** Émetteur annoncé par la découverte OIDC du faux royaume. */
  emetteur: string;
}

function etatVide(): Etat {
  return { vehicules: [], tablettes: [], comptes: [], clients: [], utilisateurs: [], jetons: [], appels: [], emetteur: 'http://localhost:8180/realms/fidju' };
}

function jwt(revendications: Record<string, unknown>): string {
  const encode = (objet: unknown): string => Buffer.from(JSON.stringify(objet)).toString('base64url');
  return `${encode({ alg: 'none' })}.${encode(revendications)}.signature`;
}

test.describe('préalable P2 : chauffeur identifié par script, contre un faux cœur et un faux Keycloak', () => {
  let serveur: Server;
  let port: number;
  let etat: Etat = etatVide();

  function config(extra: Record<string, string> = {}): Config {
    return lireConfig({
      FIDJU_E2E_API_URL: `http://127.0.0.1:${port}`,
      FIDJU_E2E_KEYCLOAK_URL: `http://127.0.0.1:${port}`,
      FIDJU_KC_TEST_USERS_PASSWORD: MOT_DE_PASSE_TEST,
      FIDJU_E2E_KC_ADMIN_PASSWORD: MOT_DE_PASSE_ADMIN,
      ...extra,
    });
  }

  function repondre(res: ServerResponse, statut: number, corps?: unknown): void {
    res.statusCode = statut;
    if (corps !== undefined) {
      res.setHeader('Content-Type', 'application/json');
      res.end(JSON.stringify(corps));
    } else {
      res.end();
    }
  }

  function traiter(req: IncomingMessage, res: ServerResponse, corpsBrut: string): void {
    const url = new URL(req.url ?? '/', 'http://faux');
    const chemin = url.pathname;
    const methode = req.method ?? 'GET';
    etat.appels.push(`${methode} ${chemin}`);
    const json = (): Record<string, unknown> => (corpsBrut ? (JSON.parse(corpsBrut) as Record<string, unknown>) : {});

    if (chemin === '/realms/fidju/.well-known/openid-configuration') {
      return repondre(res, 200, { issuer: etat.emetteur });
    }

    // --- Jetons ---
    const jeton = /^\/realms\/([a-z]+)\/protocol\/openid-connect\/token$/.exec(chemin);
    if (jeton && methode === 'POST') {
      const form = new URLSearchParams(corpsBrut);
      const realm = jeton[1] as string;
      const clientId = form.get('client_id') ?? '';
      const username = form.get('username') ?? '';
      etat.jetons.push({ realm, clientId, username });
      if (realm === 'master') {
        if (clientId !== 'admin-cli' || username !== 'admin' || form.get('password') !== MOT_DE_PASSE_ADMIN) {
          return repondre(res, 401, { error: 'invalid_grant' });
        }
        return repondre(res, 200, { access_token: 'jeton-admin', expires_in: 60 });
      }
      if (form.get('password') !== MOT_DE_PASSE_TEST) {
        return repondre(res, 401, { error: 'invalid_grant' });
      }
      if (clientId === 'fidju-dev-cli') {
        return repondre(res, 200, {
          access_token: jwt({ sub: randomUUID(), azp: clientId, aud: ['fidju-backend'], realm_access: { roles: [] } }),
          expires_in: 300,
        });
      }
      const client = etat.clients.find((c) => c.clientId === clientId);
      const utilisateur = etat.utilisateurs.find((u) => u.username === username.toLowerCase());
      if (!client || !client.directAccessGrantsEnabled || !utilisateur || !utilisateur.enabled) {
        return repondre(res, 401, { error: 'unauthorized_client' });
      }
      return repondre(res, 200, {
        access_token: jwt({
          sub: utilisateur.id,
          azp: clientId,
          aud: client.protocolMappers.some((m) => m.name === 'audience-fidju-backend') ? ['fidju-backend'] : ['account'],
          realm_access: {
            roles: client.fullScopeAllowed ? utilisateur.roles : utilisateur.roles.filter((r) => client.scopeRoles.includes(r)),
          },
        }),
        expires_in: 300,
      });
    }

    // --- Cœur : flotte et annuaire ---
    const page = (items: unknown[]): void => repondre(res, 200, { items, nextCursor: null });
    if (chemin === '/api/v1/vehicles') {
      if (methode === 'GET') return page(etat.vehicules);
      const corps = json();
      if (etat.vehicules.some((v) => v.plateNumber.toUpperCase() === String(corps['plateNumber']).toUpperCase())) {
        return repondre(res, 409, { code: 'PLATE_NUMBER_ALREADY_EXISTS' });
      }
      const vehicule = {
        id: randomUUID(),
        plateNumber: String(corps['plateNumber']),
        model: String(corps['model']),
        odometerKm: Number(corps['odometerKm']),
        status: String(corps['status'] ?? 'ACTIVE'),
        tabletId: null,
      };
      etat.vehicules.push(vehicule);
      return repondre(res, 201, vehicule);
    }
    if (chemin === '/api/v1/tablets') {
      if (methode === 'GET') return page(etat.tablettes);
      const corps = json();
      if (!/^[0-9]{15}$/.test(String(corps['imei']))) {
        return repondre(res, 400, { code: 'VALIDATION_ERROR' });
      }
      const tablette = { id: randomUUID(), imei: String(corps['imei']), vehicleId: null, revokedAt: null };
      etat.tablettes.push(tablette);
      return repondre(res, 201, tablette);
    }
    const association = /^\/api\/v1\/tablets\/([^/]+)\/vehicle$/.exec(chemin);
    if (association) {
      const tablette = etat.tablettes.find((t) => t.id === association[1]);
      if (!tablette) return repondre(res, 404, { code: 'RESOURCE_NOT_FOUND' });
      if (methode === 'DELETE') {
        const vehicule = etat.vehicules.find((v) => v.id === tablette.vehicleId);
        if (vehicule) vehicule.tabletId = null;
        tablette.vehicleId = null;
        return repondre(res, 200, tablette);
      }
      const vehicleId = String(json()['vehicleId']);
      if (tablette.vehicleId && tablette.vehicleId !== vehicleId) {
        return repondre(res, 409, { code: 'TABLET_ALREADY_ASSOCIATED' });
      }
      tablette.vehicleId = vehicleId;
      const vehicule = etat.vehicules.find((v) => v.id === vehicleId);
      if (vehicule) vehicule.tabletId = tablette.id;
      return repondre(res, 200, tablette);
    }
    if (chemin === '/api/v1/admin/users') {
      if (methode === 'GET') {
        return page(etat.comptes.filter((c) => c.roles.includes(url.searchParams.get('role') ?? '')));
      }
      const corps = json();
      const profil = corps['driverProfile'] as { employeeNumber: string };
      if (etat.comptes.some((c) => c.driverProfile.employeeNumber.toLowerCase() === profil.employeeNumber.toLowerCase())) {
        return repondre(res, 409, { code: 'EMPLOYEE_NUMBER_ALREADY_EXISTS' });
      }
      // Faux fournisseur d'administration du cœur : l'identifiant est inventé, rien n'est créé dans Keycloak.
      const compte = {
        id: randomUUID(),
        firstName: String(corps['firstName']),
        lastName: String(corps['lastName']),
        roles: corps['roles'] as string[],
        enabled: true,
        driverProfile: profil,
      };
      etat.comptes.push(compte);
      return repondre(res, 201, { ...compte, phoneNumber: String(corps['phoneNumber']) });
    }
    const activation = /^\/api\/v1\/admin\/users\/([^/]+)\/activate$/.exec(chemin);
    if (activation && methode === 'POST') {
      const compte = etat.comptes.find((c) => c.id === activation[1]);
      if (compte) compte.enabled = true;
      return repondre(res, 200, {});
    }

    // --- Keycloak : administration du royaume `fidju` ---
    const base = '/admin/realms/fidju';
    if (chemin === `${base}/clients`) {
      if (methode === 'GET') {
        return repondre(res, 200, etat.clients.filter((c) => c.clientId === url.searchParams.get('clientId')));
      }
      const corps = json();
      etat.clients.push({
        id: randomUUID(),
        clientId: String(corps['clientId']),
        publicClient: corps['publicClient'] === true,
        directAccessGrantsEnabled: corps['directAccessGrantsEnabled'] === true,
        enabled: corps['enabled'] === true,
        fullScopeAllowed: corps['fullScopeAllowed'] !== false,
        scopeRoles: [],
        protocolMappers: (corps['protocolMappers'] as Array<{ name: string }> | undefined) ?? [],
      });
      return repondre(res, 201);
    }
    const client = /^\/admin\/realms\/fidju\/clients\/([^/]+)(\/protocol-mappers\/models|\/scope-mappings\/realm)?$/.exec(chemin);
    if (client) {
      const existant = etat.clients.find((c) => c.id === client[1]);
      if (!existant) return repondre(res, 404);
      if (client[2] === '/scope-mappings/realm') {
        if (methode === 'GET') return repondre(res, 200, existant.scopeRoles.map((name) => ({ id: name, name })));
        for (const role of JSON.parse(corpsBrut) as Array<{ name: string }>) existant.scopeRoles.push(role.name);
        return repondre(res, 204);
      }
      if (client[2] && methode === 'POST') {
        existant.protocolMappers.push({ name: String(json()['name']) });
        return repondre(res, 201);
      }
      if (methode === 'PUT') {
        Object.assign(existant, json());
        return repondre(res, 204);
      }
      return repondre(res, 200, existant);
    }
    if (chemin === `${base}/users` && methode === 'GET') {
      const nom = (url.searchParams.get('username') ?? '').toLowerCase();
      return repondre(res, 200, etat.utilisateurs.filter((u) => u.username === nom));
    }
    if (chemin === `${base}/partialImport` && methode === 'POST') {
      const corps = json();
      for (const u of corps['users'] as Array<Record<string, unknown>>) {
        const creds = u['credentials'] as Array<{ value: string }>;
        etat.utilisateurs.push({
          id: String(u['id']),
          username: String(u['username']).toLowerCase(),
          password: creds[0]?.value ?? '',
          roles: (u['realmRoles'] as string[] | undefined) ?? [],
          enabled: u['enabled'] === true,
        });
      }
      return repondre(res, 200, { added: 1 });
    }
    const utilisateur = /^\/admin\/realms\/fidju\/users\/([^/]+)(\/reset-password|\/role-mappings\/realm)?$/.exec(chemin);
    if (utilisateur) {
      const existant = etat.utilisateurs.find((u) => u.id === utilisateur[1]);
      if (!existant) return repondre(res, 404);
      if (utilisateur[2] === '/reset-password') {
        existant.password = String(json()['value']);
        return repondre(res, 204);
      }
      if (utilisateur[2] === '/role-mappings/realm') {
        if (methode === 'GET') return repondre(res, 200, existant.roles.map((name) => ({ id: name, name })));
        for (const role of JSON.parse(corpsBrut) as Array<{ name: string }>) existant.roles.push(role.name);
        return repondre(res, 204);
      }
      if (methode === 'DELETE') {
        etat.utilisateurs = etat.utilisateurs.filter((u) => u.id !== existant.id);
        return repondre(res, 204);
      }
      if (methode === 'PUT') {
        existant.enabled = json()['enabled'] === true;
        return repondre(res, 204);
      }
    }
    const role = /^\/admin\/realms\/fidju\/roles\/([A-Z_]+)$/.exec(chemin);
    if (role) {
      return repondre(res, 200, { id: role[1], name: role[1] });
    }
    return repondre(res, 404, { code: 'ROUTE_INCONNUE', chemin, methode });
  }

  test.beforeAll(async () => {
    serveur = createServer((req, res) => {
      const morceaux: Buffer[] = [];
      req.on('data', (morceau: Buffer) => morceaux.push(morceau));
      req.on('end', () => {
        try {
          traiter(req, res, Buffer.concat(morceaux).toString('utf8'));
        } catch (erreur) {
          res.statusCode = 500;
          res.end(String(erreur));
        }
      });
    });
    await new Promise<void>((resolve) => serveur.listen(0, '127.0.0.1', resolve));
    port = (serveur.address() as AddressInfo).port;
  });

  test.afterAll(async () => {
    await new Promise<void>((resolve) => serveur.close(() => resolve()));
  });

  test.beforeEach(() => {
    etat = etatVide();
    viderCacheJetons();
  });

  test('première préparation : véhicule, tablette associée, compte, client et utilisateur Keycloak alignés', async () => {
    const { identite, traces, journal } = await preparerChauffeur(config());

    expect(etat.vehicules).toHaveLength(1);
    expect(etat.tablettes).toHaveLength(1);
    expect(etat.comptes).toHaveLength(1);
    expect(etat.tablettes[0]?.vehicleId).toBe(etat.vehicules[0]?.id);
    expect(etat.vehicules[0]?.tabletId).toBe(etat.tablettes[0]?.id);

    // Client de la tablette : nommé d'après l'identifiant de la tablette, public, connexion directe, audience.
    expect(identite.clientId).toBe(`fidju-tablette-${etat.tablettes[0]?.id}`);
    expect(identite.clientId).toMatch(/^fidju-tablette-[a-z0-9-]+$/);
    const client = etat.clients.find((c) => c.clientId === identite.clientId);
    expect(client?.publicClient).toBe(true);
    expect(client?.directAccessGrantsEnabled).toBe(true);
    expect(client?.protocolMappers.map((m) => m.name)).toContain('audience-fidju-backend');
    // ADR 0055 : portée restreinte, le rôle DRIVER est mappé au client et figure bien dans le jeton.
    expect(client?.fullScopeAllowed).toBe(false);
    expect(client?.scopeRoles).toEqual(['DRIVER']);

    // L'utilisateur Keycloak porte l'identifiant de l'annuaire du cœur, le rôle DRIVER et le mot de passe de test.
    expect(identite.driverId).toBe(etat.comptes[0]?.id);
    expect(etat.utilisateurs).toHaveLength(1);
    expect(etat.utilisateurs[0]?.id).toBe(identite.driverId);
    expect(etat.utilisateurs[0]?.username).toBe('fdj-e2e-01');
    expect(etat.utilisateurs[0]?.roles).toContain('DRIVER');
    expect(etat.utilisateurs[0]?.password).toBe(MOT_DE_PASSE_TEST);

    // Le jeton du chauffeur vient du client de la tablette, jamais de fidju-dev-cli.
    const jetonsChauffeur = etat.jetons.filter((j) => j.realm === 'fidju' && j.username === 'fdj-e2e-01');
    expect(jetonsChauffeur.length).toBeGreaterThan(0);
    expect(jetonsChauffeur.every((j) => j.clientId === identite.clientId)).toBe(true);

    expect(traces.some((t) => t.includes('créé'))).toBe(true);
    // Le journal des échanges avec le cœur ne contient ni jeton ni mot de passe.
    expect(journal.length).toBeGreaterThan(0);
    const texte = JSON.stringify(journal);
    expect(texte).not.toContain(MOT_DE_PASSE_TEST);
    expect(texte).not.toContain('Bearer');
    expect(texte).not.toContain('jeton-admin');
  });

  test('le second chauffeur a son véhicule, sa tablette, son compte et son client, sans toucher au premier (G2-2.14)', async () => {
    const premier = await preparerChauffeur(config());
    const second = await preparerChauffeur(config(), SECOND_CHAUFFEUR_DE_TEST);

    for (const cle of ['driverId', 'tabletId', 'vehicleId', 'clientId', 'username'] as const) {
      expect(second.identite[cle], cle).not.toBe(premier.identite[cle]);
    }
    expect(etat.vehicules).toHaveLength(2);
    expect(etat.tablettes).toHaveLength(2);
    expect(etat.comptes).toHaveLength(2);
    expect(etat.clients).toHaveLength(2);
    expect(etat.utilisateurs).toHaveLength(2);
    expect(etat.tablettes.find((t) => t.id === premier.identite.tabletId)?.vehicleId).toBe(premier.identite.vehicleId);
    expect(etat.tablettes.find((t) => t.id === second.identite.tabletId)?.vehicleId).toBe(second.identite.vehicleId);
  });

  test('relancée, la préparation retrouve tout et ne crée rien de plus (idempotence)', async () => {
    const premiere = await preparerChauffeur(config());
    const apres = {
      vehicules: etat.vehicules.length,
      tablettes: etat.tablettes.length,
      comptes: etat.comptes.length,
      clients: etat.clients.length,
      utilisateurs: etat.utilisateurs.length,
      mappeurs: etat.clients[0]?.protocolMappers.length,
    };
    etat.appels = [];
    viderCacheJetons();

    const seconde = await preparerChauffeur(config());

    expect(seconde.identite).toEqual(premiere.identite);
    expect({
      vehicules: etat.vehicules.length,
      tablettes: etat.tablettes.length,
      comptes: etat.comptes.length,
      clients: etat.clients.length,
      utilisateurs: etat.utilisateurs.length,
      mappeurs: etat.clients[0]?.protocolMappers.length,
    }).toEqual(apres);
    // Aucune création côté cœur ni côté Keycloak à la seconde exécution.
    expect(etat.appels).not.toContain('POST /api/v1/vehicles');
    expect(etat.appels).not.toContain('POST /api/v1/tablets');
    expect(etat.appels).not.toContain('POST /api/v1/admin/users');
    expect(etat.appels).not.toContain('POST /admin/realms/fidju/clients');
    expect(etat.appels).not.toContain('POST /admin/realms/fidju/partialImport');
    expect(seconde.traces.some((t) => t.includes('retrouvé'))).toBe(true);
    expect(seconde.traces.some((t) => t.includes('déjà conforme'))).toBe(true);
  });

  test('cœur redémarré (annuaire fake perdu côté Keycloak, base conservée) : le compte retrouvé est réaligné', async () => {
    const premiere = await preparerChauffeur(config());
    // Un Keycloak neuf : le compte de l'annuaire du cœur reste, l'utilisateur et le client Keycloak ont disparu.
    etat.utilisateurs = [];
    etat.clients = [];
    viderCacheJetons();

    const seconde = await preparerChauffeur(config());

    expect(seconde.identite.driverId).toBe(premiere.identite.driverId);
    expect(etat.comptes).toHaveLength(1);
    expect(etat.utilisateurs.map((u) => u.id)).toEqual([premiere.identite.driverId]);
    expect(etat.clients.map((c) => c.clientId)).toEqual([premiere.identite.clientId]);
  });

  test('un utilisateur Keycloak du même nom mais d\'un autre identifiant est remplacé, pas conservé', async () => {
    etat.utilisateurs.push({ id: randomUUID(), username: 'fdj-e2e-01', password: 'ancien', roles: [], enabled: true });
    const ancienId = etat.utilisateurs[0]?.id;

    const { identite, traces } = await preparerChauffeur(config());

    expect(etat.utilisateurs).toHaveLength(1);
    expect(etat.utilisateurs[0]?.id).toBe(identite.driverId);
    expect(identite.driverId).not.toBe(ancienId);
    expect(traces.some((t) => t.includes('autre identifiant'))).toBe(true);
  });

  test('client existant mal réglé : remis en état (public, connexion directe, audience)', async () => {
    const premiere = await preparerChauffeur(config());
    const client = etat.clients[0];
    expect(client).toBeDefined();
    if (client) {
      client.directAccessGrantsEnabled = false;
      client.fullScopeAllowed = true;
      client.scopeRoles = [];
      client.protocolMappers = [];
    }
    viderCacheJetons();

    await preparerChauffeur(config());

    const apres = etat.clients.find((c) => c.clientId === premiere.identite.clientId);
    expect(apres?.directAccessGrantsEnabled).toBe(true);
    expect(apres?.fullScopeAllowed).toBe(false);
    expect(apres?.scopeRoles).toEqual(['DRIVER']);
    expect(apres?.protocolMappers.map((m) => m.name)).toContain('audience-fidju-backend');
  });

  test('compte chauffeur désactivé : réactivé, pas recréé', async () => {
    await preparerChauffeur(config());
    const compte = etat.comptes[0];
    if (compte) compte.enabled = false;
    viderCacheJetons();

    await preparerChauffeur(config());

    expect(etat.comptes).toHaveLength(1);
    expect(etat.comptes[0]?.enabled).toBe(true);
  });

  test('tablette déjà associée à un autre véhicule : dissociée puis associée au véhicule de test', async () => {
    await preparerChauffeur(config());
    const autre: Etat['vehicules'][number] = { id: randomUUID(), plateNumber: 'AUTRE-1', model: 'x', odometerKm: 0, status: 'ACTIVE', tabletId: null };
    etat.vehicules.push(autre);
    const tablette = etat.tablettes[0];
    const vehiculeDeTest = etat.vehicules[0];
    if (tablette && vehiculeDeTest) {
      vehiculeDeTest.tabletId = null;
      tablette.vehicleId = autre.id;
      autre.tabletId = tablette.id;
    }
    viderCacheJetons();

    await preparerChauffeur(config());

    expect(etat.tablettes[0]?.vehicleId).toBe(vehiculeDeTest?.id);
    expect(autre.tabletId).toBeNull();
  });

  test('tablette révoquée : message explicite, aucune création de client Keycloak', async () => {
    await preparerChauffeur(config());
    const tablette = etat.tablettes[0];
    if (tablette) tablette.revokedAt = '2026-12-01T00:00:00Z';
    etat.clients = [];
    viderCacheJetons();

    await expect(preparerChauffeur(config())).rejects.toThrow(/révoquée/);
    expect(etat.clients).toHaveLength(0);
  });

  test('mot de passe des comptes de test absent : refus avant tout appel', async () => {
    await expect(preparerChauffeur(lireConfig({ FIDJU_E2E_API_URL: `http://127.0.0.1:${port}` }))).rejects.toThrow(
      /FIDJU_KC_TEST_USERS_PASSWORD/,
    );
    expect(etat.appels).toHaveLength(0);
  });

  test('garde-fou : chemin /auth (tunnel vers la recette), royaume autre que fidju, émetteur inattendu : refus avant toute requête d\'écriture', async () => {
    const ecritures = (): string[] => etat.appels.filter((a) => !a.startsWith('GET '));

    // a) Keycloak avec un chemin.
    await expect(preparerChauffeur(config({ FIDJU_E2E_KEYCLOAK_URL: `http://127.0.0.1:${port}/auth` }))).rejects.toThrow(/chemin/);
    // c) royaume autre que fidju.
    await expect(preparerChauffeur(config({ FIDJU_E2E_REALM: 'master' }))).rejects.toThrow(/royaume master/);
    // b) émetteur annoncé qui n'est pas celui de la pile de développement.
    for (const emetteur of [
      'https://recette.fidju.sn/auth/realms/fidju',
      'http://localhost:8180/auth/realms/fidju',
      'http://localhost:8180/realms/master',
      'http://localhost:9999/realms/fidju',
      'http://recette.fidju.sn:8180/realms/fidju',
    ]) {
      etat.emetteur = emetteur;
      await expect(preparerChauffeur(config()), emetteur).rejects.toThrow(/émetteur OIDC/);
    }
    expect(ecritures()).toEqual([]);
    expect(etat.vehicules).toHaveLength(0);
    expect(etat.utilisateurs).toHaveLength(0);
  });

  test('garde-fou : adresse du cœur sur un hôte ou avec un chemin non admis, aucune requête au cœur', async () => {
    await expect(preparerChauffeur(config({ FIDJU_E2E_API_URL: 'https://recette.fidju.sn' }))).rejects.toThrow(/cœur/);
    await expect(preparerChauffeur(config({ FIDJU_E2E_API_URL: `http://127.0.0.1:${port}/api` }))).rejects.toThrow(/chemin/);
    expect(etat.appels.filter((a) => a.includes('/api/v1/'))).toEqual([]);
    expect(etat.appels).toEqual([]);
  });

  test('connexion administrateur refusée : message qui nomme la variable à définir', async () => {
    await expect(preparerChauffeur(config({ FIDJU_E2E_KC_ADMIN_PASSWORD: 'mauvais' }))).rejects.toThrow(
      /FIDJU_E2E_KC_ADMIN_PASSWORD/,
    );
  });
});

test.describe('préalable P2 : fonctions pures', () => {
  const identite: IdentiteChauffeur = {
    driverId: '11111111-1111-4111-8111-111111111111',
    matricule: 'FDJ-E2E-01',
    username: 'fdj-e2e-01',
    tabletId: '22222222-2222-4222-8222-222222222222',
    vehicleId: '33333333-3333-4333-8333-333333333333',
    clientId: 'fidju-tablette-22222222-2222-4222-8222-222222222222',
  };

  test('client de tablette : fidju-tablette- suivi de l\'identifiant en minuscules', () => {
    expect(identifiantClientTablette('AAAAAAAA-1111-4111-8111-111111111111')).toBe(
      'fidju-tablette-aaaaaaaa-1111-4111-8111-111111111111',
    );
  });

  test('recherches par immatriculation, IMEI et matricule, sans tenir compte de la casse quand le cœur n\'en tient pas', () => {
    const vehicules = [{ id: 'v', plateNumber: 'e2e-0001-zg', odometerKm: 1, status: 'ACTIVE' as const }];
    expect(trouverVehicule(vehicules, 'E2E-0001-ZG')?.id).toBe('v');
    expect(trouverVehicule(vehicules, 'AUTRE')).toBeUndefined();
    expect(trouverTablette([{ id: 't', imei: '000000000000101' }], '000000000000101')?.id).toBe('t');
    expect(trouverTablette([{ id: 't', imei: '000000000000101' }], '000000000000102')).toBeUndefined();
    const comptes = [
      { id: 'c', firstName: 'a', lastName: 'b', roles: ['DRIVER'], enabled: true, driverProfile: { employeeNumber: 'fdj-e2e-01' } },
      { id: 'd', firstName: 'a', lastName: 'b', roles: ['ADMIN'], enabled: true, driverProfile: null },
    ];
    expect(trouverChauffeur(comptes, 'FDJ-E2E-01')?.id).toBe('c');
    expect(trouverChauffeur(comptes, 'FDJ-0001')).toBeUndefined();
  });

  test('jeton conforme : aucun écart ; sinon chaque écart est nommé', () => {
    const bon = {
      sub: identite.driverId,
      azp: identite.clientId,
      aud: ['fidju-backend'],
      realm_access: { roles: ['DRIVER'] },
    };
    expect(ecartsDuJeton(bon, identite)).toEqual([]);
    expect(ecartsDuJeton({ ...bon, azp: 'fidju-dev-cli' }, identite).join()).toMatch(/azp/);
    expect(ecartsDuJeton({ ...bon, sub: 'autre' }, identite).join()).toMatch(/sub/);
    expect(ecartsDuJeton({ ...bon, realm_access: { roles: [] } }, identite).join()).toMatch(/DRIVER/);
    expect(ecartsDuJeton({ ...bon, aud: 'account' }, identite).join()).toMatch(/audience/);
    expect(ecartsDuJeton({ ...bon, aud: 'fidju-backend' }, identite)).toEqual([]);
  });

  test('lecture des revendications d\'un jeton, refus d\'un jeton mal formé', () => {
    const jeton = jwt({ sub: 'x', azp: 'y' });
    expect(revendicationsDuJeton(jeton)).toEqual({ sub: 'x', azp: 'y' });
    expect(() => revendicationsDuJeton('pas-un-jeton')).toThrow();
  });

  test('client Keycloak de tablette : public, connexion directe, sans flux de navigateur, audience du cœur', () => {
    const client = representationClientTablette(identite.clientId);
    expect(client['clientId']).toBe(identite.clientId);
    expect(client['publicClient']).toBe(true);
    expect(client['directAccessGrantsEnabled']).toBe(true);
    expect(client['standardFlowEnabled']).toBe(false);
    expect(client['serviceAccountsEnabled']).toBe(false);
    expect(client['fullScopeAllowed']).toBe(false);
    const mappeurs = client['protocolMappers'] as Array<{ protocolMapper: string; config: Record<string, string> }>;
    expect(mappeurs[0]?.protocolMapper).toBe('oidc-audience-mapper');
    expect(mappeurs[0]?.config['included.client.audience']).toBe('fidju-backend');
    expect(mappeurs[0]?.config['access.token.claim']).toBe('true');
  });

  test('import partiel : identifiant imposé, mot de passe définitif, aucune action requise', () => {
    const corps = corpsImportPartielUtilisateur({
      id: identite.driverId,
      username: 'fdj-e2e-01',
      firstName: 'Chauffeur',
      lastName: 'Essai',
      email: 'fdj-e2e-01@e2e.fidju.invalid',
      password: 'secret-de-test',
      roles: ['DRIVER'],
    });
    const utilisateur = (corps['users'] as Array<Record<string, unknown>>)[0] as Record<string, unknown>;
    expect(corps['ifResourceExists']).toBe('FAIL');
    expect(utilisateur['id']).toBe(identite.driverId);
    expect(utilisateur['requiredActions']).toEqual([]);
    expect(utilisateur['enabled']).toBe(true);
    expect(utilisateur['realmRoles']).toEqual(['DRIVER']);
    expect(utilisateur['credentials']).toEqual([{ type: 'password', value: 'secret-de-test', temporary: false }]);
  });

  test('garde-fou : seul un Keycloak de développement est admis', () => {
    for (const adresse of ['http://localhost:8180', 'http://127.0.0.1:8180', 'http://keycloak:8080', 'http://[::1]:8180']) {
      expect(() => exigerKeycloakDeDeveloppement(adresse), adresse).not.toThrow();
    }
    for (const adresse of ['https://recette.fidju.sn', 'https://auth.recette.fidju.sn:8443', 'http://10.0.0.5:8180', 'pas une adresse']) {
      expect(() => exigerKeycloakDeDeveloppement(adresse), adresse).toThrow();
    }
  });

  test('garde-fou : chemin, royaume et émetteur', () => {
    expect(() => exigerKeycloakDeDeveloppement('http://localhost:8180/auth')).toThrow(/chemin/);
    expect(() => exigerKeycloakDeDeveloppement('http://localhost:8180/')).not.toThrow();
    expect(() => exigerRoyaumeDeDeveloppement('fidju')).not.toThrow();
    expect(() => exigerRoyaumeDeDeveloppement('master')).toThrow();
    expect(() => exigerEmetteurDeDeveloppement('http://localhost:8180/realms/fidju')).not.toThrow();
    expect(() => exigerEmetteurDeDeveloppement('http://keycloak:8180/realms/fidju')).not.toThrow();
    expect(() => exigerEmetteurDeDeveloppement('http://localhost:8180/auth/realms/fidju')).toThrow();
    expect(() => exigerEmetteurDeDeveloppement(undefined)).toThrow();
  });

  test('mot de passe administrateur : variable, puis infra/.env.example, puis valeur documentée', () => {
    expect(motDePasseAdminKeycloak({ kcAdminPassword: 'depuis-env' }, () => 'KC_BOOTSTRAP_ADMIN_PASSWORD=fichier')).toBe('depuis-env');
    expect(motDePasseAdminKeycloak({ kcAdminPassword: undefined }, () => '# commentaire\nKC_BOOTSTRAP_ADMIN_PASSWORD="du-fichier"\n')).toBe('du-fichier');
    expect(motDePasseAdminKeycloak({ kcAdminPassword: undefined }, () => undefined)).toBe('dev-keycloak-admin');
    expect(motDePasseAdminKeycloak({ kcAdminPassword: undefined }, () => 'AUTRE=1')).toBe('dev-keycloak-admin');
  });

  test('lecture d\'une variable de fichier .env', () => {
    const contenu = ['# KC_X=commenté', 'A=1', "export B='deux'", 'C=trois # note', 'D=', 'KC_X=vrai'].join('\n');
    expect(lireVariableEnv(contenu, 'A')).toBe('1');
    expect(lireVariableEnv(contenu, 'B')).toBe('deux');
    expect(lireVariableEnv(contenu, 'C')).toBe('trois');
    expect(lireVariableEnv(contenu, 'D')).toBeUndefined();
    expect(lireVariableEnv(contenu, 'KC_X')).toBe('vrai');
    expect(lireVariableEnv(contenu, 'ABSENTE')).toBeUndefined();
  });

  test('données fictives du chauffeur : numéros au format du contrat, distincts de ceux des clients, IMEI sur 15 chiffres', () => {
    for (const numero of NUMEROS_CHAUFFEURS_FICTIFS) {
      expect(numero).toMatch(MOTIF_NUMERO);
      expect(NUMEROS_FICTIFS).not.toContain(numero);
    }
    expect(CHAUFFEUR_DE_TEST.telephone).toMatch(MOTIF_NUMERO);
    expect(CHAUFFEUR_DE_TEST.imei).toMatch(/^[0-9]{15}$/);
    expect(CHAUFFEUR_DE_TEST.matricule.length).toBeLessThanOrEqual(50);
    expect(CHAUFFEUR_DE_TEST.plaque.length).toBeLessThanOrEqual(20);
    expect(CHAUFFEUR_DE_TEST.sim.length).toBeLessThanOrEqual(20);
  });
});
