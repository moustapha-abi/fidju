import { Injectable } from '@angular/core';
import { AbstractSecurityStorage } from 'angular-auth-oidc-client';

/**
 * Entrées de la bibliothèque qui doivent survivre à l'aller-retour vers Keycloak : sans elles,
 * le code d'autorisation reçu au retour ne peut pas être échangé (vérificateur PKCE, adresses
 * publiées par Keycloak) ni contrôlé (état, nonce). Aucune n'est un jeton.
 */
export const LOGIN_TRANSIENT_KEYS = [
  'codeVerifier',
  'authStateControl',
  'authNonce',
  'authWellKnownEndPoints',
] as const;

type StoredEntries = Record<string, unknown>;

/**
 * Stockage de `angular-auth-oidc-client` qui garde les jetons en mémoire.
 *
 * La bibliothèque range toutes ses données dans un seul objet JSON par configuration. Cet objet
 * complet (jetons d'accès, d'identité et de rafraîchissement compris) ne vit qu'en mémoire : il
 * disparaît au rechargement de la page ou à la fermeture de l'onglet, et n'est jamais écrit dans
 * `localStorage` ni `sessionStorage`. Seules les entrées de `LOGIN_TRANSIENT_KEYS` sont recopiées
 * dans `sessionStorage`, et seulement pendant une connexion en cours (état non vide), pour
 * traverser la redirection vers Keycloak.
 *
 * Conséquence : un rechargement de la page relance la connexion. Tant que la session Keycloak
 * est ouverte, le retour est immédiat, sans nouvelle saisie du mot de passe.
 */
@Injectable()
export class SplitSecurityStorage implements AbstractSecurityStorage {
  private readonly memory = new Map<string, string>();

  read(key: string): string | null {
    return this.memory.get(key) ?? this.readTransient(key);
  }

  write(key: string, value: string): void {
    this.memory.set(key, value);
    this.writeTransient(key, value);
  }

  remove(key: string): void {
    this.memory.delete(key);
    this.removeTransient(key);
  }

  clear(): void {
    this.memory.clear();
    clearLoginTransients();
  }

  private writeTransient(key: string, value: string): void {
    const entries = parse(value);
    const state = entries?.['authStateControl'];
    if (!entries || typeof state !== 'string' || state === '') {
      this.removeTransient(key);
      return;
    }
    const transient: StoredEntries = {};
    for (const name of LOGIN_TRANSIENT_KEYS) {
      if (entries[name] !== undefined && entries[name] !== null) {
        transient[name] = entries[name];
      }
    }
    safeSession((storage) => storage.setItem(transientKey(key), JSON.stringify(transient)));
  }

  private readTransient(key: string): string | null {
    return safeSession((storage) => storage.getItem(transientKey(key))) ?? null;
  }

  private removeTransient(key: string): void {
    safeSession((storage) => storage.removeItem(transientKey(key)));
  }
}

const TRANSIENT_PREFIX = 'fidju.oidc.login.';

function transientKey(key: string): string {
  return `${TRANSIENT_PREFIX}${key}`;
}

/**
 * Efface de `sessionStorage` toute copie de connexion en cours (`fidju.oidc.login.*`), par
 * exemple après un retour de Keycloak refusé : l'état non vide d'une tentative avortée n'y
 * reste pas.
 */
export function clearLoginTransients(): void {
  safeSession((storage) => {
    const keys: string[] = [];
    for (let index = 0; index < storage.length; index++) {
      const key = storage.key(index);
      if (key?.startsWith(TRANSIENT_PREFIX)) {
        keys.push(key);
      }
    }
    for (const key of keys) {
      storage.removeItem(key);
    }
  });
}

function parse(value: string): StoredEntries | null {
  try {
    const parsed: unknown = JSON.parse(value);
    return parsed !== null && typeof parsed === 'object' ? (parsed as StoredEntries) : null;
  } catch {
    return null;
  }
}

/** `sessionStorage` peut être absent ou refusé (navigation privée stricte) : on s'en passe. */
function safeSession<T>(action: (storage: Storage) => T): T | undefined {
  try {
    return typeof sessionStorage === 'undefined' ? undefined : action(sessionStorage);
  } catch {
    return undefined;
  }
}
