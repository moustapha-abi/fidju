import { ClientApi, type CompteResume, type Echange, type Tablette, type Vehicule } from './api';
import { lireConfig, type Config } from './config';
import { jetonParMotDePasse } from './jetons';
import { AdminKeycloak, exigerPileDeDeveloppement } from './keycloak-admin';
import { NUMEROS_CHAUFFEURS_FICTIFS } from '../donnees/numeros-fictifs';

/**
 * Préalable P2 : un chauffeur identifié par script sur la pile de développement (`tests/e2e/README.md`, P2).
 *
 * Le cœur refuse un jeton `DRIVER` qui ne vient pas d'un client `fidju-tablette-<tabletId>` (`403
 * TABLET_IDENTITY_REQUIRED`, `backend/README.md`, « Tablette appelante »). La préparation, rejouable, garantit donc :
 *
 * 1. un véhicule et une tablette fictifs, associés (`createVehicle`, `createTablet`, `assignTabletToVehicle`, par
 *    `gestionnaire-test`) ;
 * 2. un compte chauffeur dans l'annuaire du cœur (`createUser`, par `admin-test`) ;
 * 3. dans Keycloak de développement (API d'administration, compte `admin` du royaume `master`) : le client public
 *    `fidju-tablette-<tabletId>` à connexion directe, et un utilisateur dont l'identifiant (`sub`) est celui de
 *    l'annuaire du cœur, avec le rôle `DRIVER` et le mot de passe commun des comptes de test.
 *
 * Pourquoi l'identifiant est imposé à Keycloak : le fournisseur d'administration du cœur est `fake` en profil `dev`
 * (`FIDJU_KC_ADMIN_PROVIDER`), il invente un identifiant et ne crée rien dans Keycloak. Le jeton du chauffeur porte le
 * `sub` de Keycloak ; le cœur le cherche dans son annuaire (compte actif, profil chauffeur). On aligne donc Keycloak
 * sur l'annuaire, et non l'inverse. Avec le fournisseur `keycloak`, le compte existe déjà côté Keycloak sous le bon
 * identifiant : la préparation le reconnaît et ne fait que le remettre en état.
 *
 * Aucun secret réel : mot de passe commun des comptes de test (`FIDJU_KC_TEST_USERS_PASSWORD`, valeur publique de
 * `infra/.env.example`), numéros de `donnees/numeros-fictifs.ts`, IMEI et immatriculation fictifs.
 */

/** Valeurs fixes de la préparation : de quoi retrouver les mêmes fiches à chaque exécution. */
export const CHAUFFEUR_DE_TEST = {
  /** IMEI fictif (15 chiffres, `^[0-9]{15}$`) : unique en base, clé de recherche de la tablette. */
  imei: '000000000000101',
  modeleTablette: 'Téléphone de test e2e',
  sim: 'SIM-E2E-0001',
  /** Immatriculation fictive : clé de recherche du véhicule (unique sans tenir compte de la casse). */
  plaque: 'E2E-0001-ZG',
  modeleVehicule: 'Tricycle de test e2e',
  places: 3,
  kilometrageInitial: 1000,
  /** Matricule du chauffeur : identifiant de connexion Keycloak, en minuscules (`fdj-e2e-01`). */
  matricule: 'FDJ-E2E-01',
  permis: 'PERMIS-E2E-01',
  prenom: 'Chauffeur',
  nom: 'Essai e2e',
  courriel: 'fdj-e2e-01@e2e.fidju.invalid',
  telephone: NUMEROS_CHAUFFEURS_FICTIFS[0] as string,
} as const;

/** Fiche fixe d'un chauffeur de test : ce qui permet de retrouver son véhicule, sa tablette et son compte. */
export type FicheChauffeur = { readonly [Cle in keyof typeof CHAUFFEUR_DE_TEST]: (typeof CHAUFFEUR_DE_TEST)[Cle] extends number ? number : string };

/**
 * Second chauffeur de test, pour les scénarios à plusieurs tricycles en service en même temps (G2-2.14) : autre
 * véhicule, autre tablette, autre compte, mêmes garde-fous et même mécanisme (ADR 0079). Le nom de famille est un
 * marqueur distinctif : il permet de vérifier qu'il n'arrive jamais au passager.
 */
export const SECOND_CHAUFFEUR_DE_TEST: FicheChauffeur = {
  imei: '000000000000102',
  modeleTablette: 'Téléphone de test e2e',
  sim: 'SIM-E2E-0002',
  plaque: 'E2E-0002-ZG',
  modeleVehicule: 'Tricycle de test e2e',
  places: 3,
  kilometrageInitial: 1000,
  matricule: 'FDJ-E2E-02',
  permis: 'PERMIS-E2E-02',
  prenom: 'Second',
  nom: 'Nomdefamillefictif',
  courriel: 'fdj-e2e-02@e2e.fidju.invalid',
  telephone: NUMEROS_CHAUFFEURS_FICTIFS[1] as string,
};

/** Identité du chauffeur de test, prête à servir. */
export interface IdentiteChauffeur {
  /** Identifiant du compte dans l'annuaire du cœur, égal au `sub` du jeton Keycloak. */
  driverId: string;
  /** Matricule affiché, `FDJ-E2E-01`. */
  matricule: string;
  /** Identifiant de connexion Keycloak (matricule en minuscules). */
  username: string;
  tabletId: string;
  vehicleId: string;
  /** Client Keycloak émetteur du jeton : `fidju-tablette-<tabletId>`. */
  clientId: string;
}

/** Résultat de la préparation : l'identité, ce qui a été fait, et les échanges avec le cœur (sans jeton). */
export interface PreparationChauffeur {
  identite: IdentiteChauffeur;
  /** Une ligne par constat (créé ou retrouvé), jointe en preuve. */
  traces: string[];
  /** Échanges HTTP avec le cœur, sans jeton ni mot de passe (preuve JRN-API). */
  journal: Echange[];
}

/** Identifiant du client Keycloak d'une tablette (`^fidju-tablette-[a-z0-9-]+$`, UUID en minuscules). */
export function identifiantClientTablette(tabletId: string): string {
  return `fidju-tablette-${tabletId.toLowerCase()}`;
}

/** Véhicule d'immatriculation donnée (sans tenir compte de la casse). */
export function trouverVehicule(vehicules: Vehicule[], plaque: string): Vehicule | undefined {
  return vehicules.find((vehicule) => vehicule.plateNumber.toUpperCase() === plaque.toUpperCase());
}

/** Tablette d'IMEI donné. */
export function trouverTablette(tablettes: Tablette[], imei: string): Tablette | undefined {
  return tablettes.find((tablette) => tablette.imei === imei);
}

/** Compte chauffeur de matricule donné (sans tenir compte de la casse). */
export function trouverChauffeur(comptes: CompteResume[], matricule: string): CompteResume | undefined {
  return comptes.find((compte) => compte.driverProfile?.employeeNumber.toLowerCase() === matricule.toLowerCase());
}

/** Revendications (`claims`) d'un jeton JWT, lues sans vérifier la signature : contrôle de diagnostic seulement. */
export function revendicationsDuJeton(jeton: string): Record<string, unknown> {
  const morceaux = jeton.split('.');
  if (morceaux.length !== 3) {
    throw new Error('Jeton illisible : trois parties attendues.');
  }
  return JSON.parse(Buffer.from(morceaux[1] as string, 'base64url').toString('utf8')) as Record<string, unknown>;
}

/**
 * Contrôle que le jeton du chauffeur est ce que le cœur attend : émis par le client de la tablette, au nom du compte
 * de l'annuaire, avec le rôle `DRIVER` et l'audience `fidju-backend`. Rend la liste des écarts (vide si conforme).
 */
export function ecartsDuJeton(revendications: Record<string, unknown>, identite: IdentiteChauffeur): string[] {
  const ecarts: string[] = [];
  if (revendications['azp'] !== identite.clientId) {
    ecarts.push(`azp attendu ${identite.clientId}, reçu ${String(revendications['azp'])}`);
  }
  if (revendications['sub'] !== identite.driverId) {
    ecarts.push(`sub attendu ${identite.driverId}, reçu ${String(revendications['sub'])}`);
  }
  const roles = (revendications['realm_access'] as { roles?: string[] } | undefined)?.roles ?? [];
  if (!roles.includes('DRIVER')) {
    ecarts.push('rôle DRIVER absent de realm_access.roles');
  }
  const audience = revendications['aud'];
  const audiences = Array.isArray(audience) ? audience : audience === undefined ? [] : [audience];
  if (!audiences.includes('fidju-backend')) {
    ecarts.push('audience fidju-backend absente');
  }
  return ecarts;
}

function exiger(reponse: { statut: number; corps: unknown; code: string | undefined }, attendus: number[], geste: string): void {
  if (!attendus.includes(reponse.statut)) {
    throw new Error(`${geste} : HTTP ${reponse.statut} ${reponse.code ?? ''} ${JSON.stringify(reponse.corps ?? '')}`);
  }
}

/**
 * Prépare le chauffeur de test (voir l'en-tête du fichier). Idempotent : relancée, elle retrouve les mêmes fiches, le
 * même client et le même utilisateur, sans rien dupliquer.
 */
export async function preparerChauffeur(
  config: Config = lireConfig(),
  fiche: FicheChauffeur = CHAUFFEUR_DE_TEST,
): Promise<PreparationChauffeur> {
  if (!config.testUsersPassword) {
    throw new Error('Variable FIDJU_KC_TEST_USERS_PASSWORD absente : elle sert aussi de mot de passe au chauffeur de test.');
  }
  // Avant toute écriture, cœur ou Keycloak : on n'agit que sur la pile de développement.
  await exigerPileDeDeveloppement(config);
  const gestionnaire = new ClientApi('gestionnaire-test', config);
  const admin = new ClientApi('admin-test', config);
  const traces: string[] = [];
  const valeurs = fiche;

  // 1. Véhicule et tablette, associés.
  let vehicule = trouverVehicule(await gestionnaire.listerVehicules(), valeurs.plaque);
  if (vehicule) {
    traces.push(`véhicule ${valeurs.plaque} : retrouvé`);
  } else {
    const creation = await gestionnaire.creerVehicule({
      plateNumber: valeurs.plaque,
      model: valeurs.modeleVehicule,
      seatCapacity: valeurs.places,
      odometerKm: valeurs.kilometrageInitial,
      status: 'ACTIVE',
    });
    exiger(creation, [201], 'createVehicle');
    vehicule = creation.corps;
    traces.push(`véhicule ${valeurs.plaque} : créé`);
  }
  if (vehicule.status !== 'ACTIVE') {
    throw new Error(`Le véhicule ${valeurs.plaque} est ${vehicule.status} : un service ne s'ouvre que sur un véhicule ACTIVE.`);
  }

  let tablette = trouverTablette(await gestionnaire.listerTablettes(), valeurs.imei);
  if (tablette) {
    traces.push('tablette fictive : retrouvée');
  } else {
    const creation = await gestionnaire.creerTablette({
      imei: valeurs.imei,
      model: valeurs.modeleTablette,
      simNumber: valeurs.sim,
    });
    exiger(creation, [201], 'createTablet');
    tablette = creation.corps;
    traces.push('tablette fictive : créée');
  }
  if (tablette.revokedAt) {
    throw new Error(
      `La tablette fictive (IMEI ${valeurs.imei}) est révoquée : une révocation est définitive (revokeTablet), ` +
        'repartir d\'une base de développement neuve.',
    );
  }

  const tabletId = tablette.id;
  if (vehicule.tabletId && vehicule.tabletId !== tabletId) {
    exiger(await gestionnaire.dissocierTablette(vehicule.tabletId), [200, 204], 'unassignTabletFromVehicle (autre tablette)');
    traces.push('véhicule : ancienne tablette dissociée');
  }
  if (tablette.vehicleId && tablette.vehicleId !== vehicule.id) {
    exiger(await gestionnaire.dissocierTablette(tabletId), [200, 204], 'unassignTabletFromVehicle');
    traces.push('tablette : ancien véhicule dissocié');
  }
  if (tablette.vehicleId === vehicule.id) {
    traces.push('association tablette-véhicule : déjà faite');
  } else {
    exiger(await gestionnaire.associerTablette(tabletId, vehicule.id), [200], 'assignTabletToVehicle');
    traces.push('association tablette-véhicule : faite');
  }

  // 2. Compte chauffeur dans l'annuaire du cœur.
  let compte = trouverChauffeur(await admin.listerComptes('DRIVER'), valeurs.matricule);
  if (compte) {
    traces.push(`compte chauffeur ${valeurs.matricule} : retrouvé`);
    if (!compte.enabled) {
      exiger(await admin.activerCompte(compte.id), [200, 204], 'activateUser');
      traces.push(`compte chauffeur ${valeurs.matricule} : réactivé`);
    }
  } else {
    const creation = await admin.creerCompte({
      phoneNumber: valeurs.telephone,
      firstName: valeurs.prenom,
      lastName: valeurs.nom,
      language: 'fr',
      roles: ['DRIVER'],
      driverProfile: { employeeNumber: valeurs.matricule, licenseNumber: valeurs.permis },
    });
    exiger(creation, [201], 'createUser');
    compte = {
      id: creation.corps.id,
      firstName: valeurs.prenom,
      lastName: valeurs.nom,
      roles: ['DRIVER'],
      enabled: true,
    };
    traces.push(`compte chauffeur ${valeurs.matricule} : créé`);
  }

  // 3. Keycloak de développement : client de la tablette, utilisateur sous l'identifiant de l'annuaire.
  const identite: IdentiteChauffeur = {
    driverId: compte.id,
    matricule: valeurs.matricule,
    username: valeurs.matricule.toLowerCase(),
    tabletId,
    vehicleId: vehicule.id,
    clientId: identifiantClientTablette(tabletId),
  };
  const keycloak = await AdminKeycloak.ouvrir(config);
  await keycloak.garantirClientTablette(identite.clientId);
  await keycloak.garantirUtilisateur({
    id: identite.driverId,
    username: identite.username,
    firstName: valeurs.prenom,
    lastName: valeurs.nom,
    email: valeurs.courriel,
    password: config.testUsersPassword,
    roles: ['DRIVER'],
  });
  traces.push(...keycloak.traces.map((trace) => `Keycloak : ${trace}`));

  // 4. Contrôle : le jeton obtenu est celui que le cœur attend.
  const jeton = await jetonChauffeur(identite, config);
  const ecarts = ecartsDuJeton(revendicationsDuJeton(jeton), identite);
  if (ecarts.length > 0) {
    throw new Error(`Le jeton du chauffeur de test n'est pas conforme : ${ecarts.join(' ; ')}.`);
  }
  traces.push(`jeton du chauffeur : client ${identite.clientId}, sub ${identite.driverId}, rôle DRIVER, audience fidju-backend`);

  return { identite, traces, journal: [...gestionnaire.journal, ...admin.journal] };
}

/** Jeton du chauffeur : connexion directe auprès du client `fidju-tablette-<tabletId>` (mis en cache jusqu'à peu avant l'expiration). */
export function jetonChauffeur(identite: IdentiteChauffeur, config: Config = lireConfig()): Promise<string> {
  return jetonParMotDePasse(identite.username, identite.clientId, config);
}

/** Client HTTP du chauffeur : son jeton vient du client de sa tablette, jamais de `fidju-dev-cli`. */
export function clientApiChauffeur(identite: IdentiteChauffeur, config: Config = lireConfig()): ClientApi {
  return new ClientApi(`chauffeur ${identite.matricule}`, config, () => jetonChauffeur(identite, config));
}

const preparations = new Map<string, Promise<PreparationChauffeur>>();

/** Préparation faite une seule fois par processus de test et par chauffeur, au premier scénario qui en a besoin. */
export function preparerChauffeurUneFois(
  config: Config = lireConfig(),
  fiche: FicheChauffeur = CHAUFFEUR_DE_TEST,
): Promise<PreparationChauffeur> {
  let preparation = preparations.get(fiche.matricule);
  if (!preparation) {
    preparation = preparerChauffeur(config, fiche).catch((erreur: unknown) => {
      preparations.delete(fiche.matricule);
      throw erreur;
    });
    preparations.set(fiche.matricule, preparation);
  }
  return preparation;
}
