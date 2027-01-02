import { createSign, generateKeyPairSync, randomInt } from 'node:crypto';

/**
 * Aides des scénarios de refus (L1-SEC-01, partie 3) : jetons fabriqués par le test, contrôle d'un corps de refus,
 * identifiants d'une tablette jetable, nettoyage de fin de cas. Rien ici ne parle au réseau.
 */

/** Propriétés du schéma `Problem` du contrat, sans `errors` : un refus d'accès n'a aucun champ à nommer. */
const PROPRIETES_DU_REFUS = new Set(['type', 'title', 'status', 'detail', 'instance', 'code', 'traceId']);

/**
 * Écarts d'un corps de refus (vide si conforme) : seules les propriétés de `Problem`, et aucune des valeurs à taire.
 * Les écarts ne recopient jamais une valeur.
 */
export function ecartsDuRefus(corps: unknown, aTaire: readonly string[] = []): string[] {
  if (typeof corps !== 'object' || corps === null || Array.isArray(corps)) {
    return ['le corps n\'est pas un objet Problem'];
  }
  const ecarts = Object.keys(corps)
    .filter((nom) => !PROPRIETES_DU_REFUS.has(nom))
    .map((nom) => `propriété hors du schéma Problem : ${nom}`);
  const texte = JSON.stringify(corps).toLowerCase();
  aTaire.forEach((valeur, rang) => {
    if (valeur && texte.includes(valeur.toLowerCase())) {
      ecarts.push(`donnée à taire n° ${rang + 1} présente dans le corps`);
    }
  });
  return ecarts;
}

const enBase64Url = (valeur: unknown): string => Buffer.from(JSON.stringify(valeur)).toString('base64url');

/**
 * Jeton RS256 signé par une clé tirée pour l'occasion, que personne ne publie : les revendications sont celles du jeton
 * modèle, remplacées par `remplacees`. L'identifiant de clé (`kid`) est celui du modèle.
 */
export function jetonSigneParUneAutreCle(modele: string, remplacees: Record<string, unknown> = {}): string {
  const [enTete, revendications] = morceaux(modele);
  const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const signe = `${enTete}.${enBase64Url({ ...lire(revendications), ...remplacees })}`;
  return `${signe}.${createSign('RSA-SHA256').update(signe).sign(privateKey).toString('base64url')}`;
}

/** Jeton modèle dont les revendications sont modifiées, signature d'origine gardée. */
export function jetonAltere(modele: string, remplacees: Record<string, unknown>): string {
  const [enTete, revendications, signature] = morceaux(modele);
  return `${enTete}.${enBase64Url({ ...lire(revendications), ...remplacees })}.${signature}`;
}

/** Mêmes revendications, annoncées sans signature (`alg: none`). */
export function jetonSansSignature(modele: string): string {
  const [, revendications] = morceaux(modele);
  return `${enBase64Url({ alg: 'none', typ: 'JWT' })}.${revendications}.`;
}

function morceaux(jeton: string): [string, string, string] {
  const parties = jeton.split('.');
  if (parties.length !== 3) {
    throw new Error('Jeton illisible : trois parties attendues.');
  }
  return parties as [string, string, string];
}

function lire(partie: string): Record<string, unknown> {
  return JSON.parse(Buffer.from(partie, 'base64url').toString('utf8')) as Record<string, unknown>;
}

/** IMEI fictif à 15 chiffres, préfixé `99` : une tablette neuve à chaque exécution (une révocation est définitive). */
export function imeiJetable(): string {
  return `99${Array.from({ length: 13 }, () => randomInt(10)).join('')}`;
}

/**
 * Joue `corps` puis `nettoyer`, que le corps réussisse ou non. Si le corps échoue, c'est son échec qui est rendu : une
 * erreur du nettoyage n'est alors que signalée. Si le corps réussit, une erreur du nettoyage fait échouer le cas.
 */
export async function avecNettoyage(corps: () => Promise<void>, nettoyer: () => Promise<void>): Promise<void> {
  try {
    await corps();
  } catch (echec) {
    try {
      await nettoyer();
    } catch (erreur) {
      console.warn(`Nettoyage en échec après l'échec du cas : ${String(erreur)}`);
    }
    throw echec;
  }
  await nettoyer();
}
