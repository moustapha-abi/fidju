import { lireConfig, type Config } from './config';
import { jetonParMotDePasse } from './jetons';
import { AdminKeycloak, exigerPileDeDeveloppement, type UtilisateurKeycloak } from './keycloak-admin';

/**
 * Second passager de la pile de développement, pour les scénarios où deux passagers commandent en même temps
 * (G2-2.14). Le royaume de développement ne livre qu'un passager (`passager-test`) : celui-ci est créé à l'exécution,
 * comme l'utilisateur du chauffeur de test, avec les mêmes garde-fous (ADR 0079 : pile de développement seulement). Il
 * obtient son jeton par le client `fidju-dev-cli`, déjà présent dans le royaume : aucun client n'est créé ni modifié.
 * Aucun compte n'est créé dans le cœur (il lit l'identité du passager dans le `sub` du jeton), aucun numéro de
 * téléphone, aucune donnée réelle.
 */
export const SECOND_PASSAGER = {
  /** Identifiant fixe et fictif : le même à chaque exécution. */
  id: '00000000-0000-4000-8000-00000000e2e2',
  username: 'passager-e2e-02',
  firstName: 'Passager',
  lastName: 'Essai deux',
  email: 'passager-e2e-02@e2e.fidju.invalid',
} as const;

/** Crée ou remet en état le second passager (idempotent). */
export async function preparerSecondPassager(config: Config = lireConfig()): Promise<void> {
  if (!config.testUsersPassword) {
    throw new Error('Variable FIDJU_KC_TEST_USERS_PASSWORD absente : elle sert aussi de mot de passe au second passager.');
  }
  // Avant toute écriture : on n'agit que sur la pile de développement.
  await exigerPileDeDeveloppement(config);
  const keycloak = await AdminKeycloak.ouvrir(config);
  const utilisateur: UtilisateurKeycloak = {
    ...SECOND_PASSAGER,
    password: config.testUsersPassword,
    roles: ['PASSENGER'],
  };
  await keycloak.garantirUtilisateur(utilisateur);
}

let preparation: Promise<void> | undefined;

/** Préparation faite une seule fois par processus de test. */
export function preparerSecondPassagerUneFois(config: Config = lireConfig()): Promise<void> {
  if (!preparation) {
    preparation = preparerSecondPassager(config).catch((erreur: unknown) => {
      preparation = undefined;
      throw erreur;
    });
  }
  return preparation;
}

export function jetonSecondPassager(config: Config = lireConfig()): Promise<string> {
  return jetonParMotDePasse(SECOND_PASSAGER.username, config.clientId, config);
}
