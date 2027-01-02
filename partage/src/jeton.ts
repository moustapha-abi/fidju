/* Le jeton est placé après « # » (ADR 0097, choix 2A) : le navigateur n'envoie jamais cette partie. */

/** Bornes du paramètre `shareToken` au contrat (`getSharedRide`). */
export const JETON_MIN = 16;
export const JETON_MAX = 128;

/** Jeton porté par le fragment de l'adresse, ou `null` si l'adresse est vide ou incomplète. */
export function lireJeton(fragment: string): string | null {
  const jeton = fragment.replace(/^#/, '').trim();
  return jeton.length >= JETON_MIN && jeton.length <= JETON_MAX ? jeton : null;
}
