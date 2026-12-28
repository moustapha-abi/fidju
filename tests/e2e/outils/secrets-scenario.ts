import { appendFileSync, writeFileSync } from 'node:fs';

/**
 * Fichier des secrets exacts du scénario de la connexion du passager (L1-ACC-01, critère 5 de #671).
 *
 * Le scénario y écrit chaque code SMS et chaque jeton, dès qu'il l'a, pour que le contrôle de fuite du workflow
 * (`controle-fuites.cjs --secrets`) les cherche lui-même, même si le dernier test du scénario (« critère 5 ») est sauté
 * ou échoue. Format, une ligne par secret : `debut` (écrite en premier), `code <valeur>`, `jeton <valeur>`.
 *
 * Le fichier est donné par `FIDJU_E2E_SECRETS_FICHIER`. Le workflow le crée sous `RUNNER_TEMP`, hors des dossiers
 * déposés en artefact, en droits `0600`. Il n'est jamais joint ni affiché ; le contrôle le supprime après lecture.
 * Sans la variable, hors CI, rien n'est écrit (essai local) ; en CI, son absence est une erreur.
 */
export const VARIABLE_FICHIER_SECRETS = 'FIDJU_E2E_SECRETS_FICHIER';

export type CategorieSecret = 'code' | 'jeton';

export class FichierDesSecrets {
  private constructor(private readonly chemin: string | undefined) {}

  /** Ouvre le fichier (en CI, la variable est exigée) et y écrit la marque de début. */
  static ouvrir(env: NodeJS.ProcessEnv = process.env): FichierDesSecrets {
    const chemin = env[VARIABLE_FICHIER_SECRETS] || undefined;
    if (chemin === undefined) {
      if (env['CI']) {
        throw new Error(
          `${VARIABLE_FICHIER_SECRETS} est exigé en CI : le contrôle de fuite du workflow cherche les codes et les jetons exacts (critère 5).`,
        );
      }
      return new FichierDesSecrets(undefined);
    }
    // `flag: 'a'` : le fichier créé par le workflow (0600) garde ses droits ; créé ici, il est en 0600.
    writeFileSync(chemin, 'debut\n', { flag: 'a', mode: 0o600 });
    return new FichierDesSecrets(chemin);
  }

  /** Écrit un secret (ligne complète d'un seul appel). Une valeur avec espace ou saut de ligne est refusée. */
  noter(categorie: CategorieSecret, valeur: string): void {
    if (this.chemin === undefined) {
      return;
    }
    if (!/^\S+$/.test(valeur)) {
      throw new Error(`Secret à noter : valeur vide ou avec un espace (catégorie ${categorie}).`);
    }
    appendFileSync(this.chemin, `${categorie} ${valeur}\n`, { mode: 0o600 });
  }
}
