import { clearLoginTransients, SplitSecurityStorage } from './split-security-storage';

const KEY = 'fidju-backoffice';
const SESSION_KEY = `fidju.oidc.login.${KEY}`;

function blob(entries: Record<string, unknown>): string {
  return JSON.stringify(entries);
}

function browserStorageContents(): string {
  const all: string[] = [];
  for (const storage of [sessionStorage, localStorage]) {
    for (let index = 0; index < storage.length; index++) {
      const name = storage.key(index) ?? '';
      all.push(name, storage.getItem(name) ?? '');
    }
  }
  return all.join('\n');
}

describe('Stockage des jetons', () => {
  beforeEach(() => {
    sessionStorage.clear();
    localStorage.clear();
  });

  it('garde les jetons en mémoire, jamais dans le stockage du navigateur', () => {
    const storage = new SplitSecurityStorage();
    const value = blob({
      authnResult: { access_token: 'jeton-acces', refresh_token: 'jeton-rafraichissement' },
      authzData: 'jeton-acces',
      authStateControl: '',
    });

    storage.write(KEY, value);

    expect(storage.read(KEY)).toBe(value);
    expect(browserStorageContents()).not.toContain('jeton');
    expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
  });

  it('ne recopie que l’état, le nonce, le vérificateur PKCE et les adresses de Keycloak pendant une connexion', () => {
    const storage = new SplitSecurityStorage();
    storage.write(
      KEY,
      blob({
        authStateControl: 'etat',
        authNonce: 'nonce',
        codeVerifier: 'verificateur',
        authWellKnownEndPoints: { tokenEndpoint: 'https://exemple/token' },
        reusable_refresh_token: 'jeton-rafraichissement',
      }),
    );

    expect(JSON.parse(sessionStorage.getItem(SESSION_KEY) ?? '{}')).toEqual({
      authStateControl: 'etat',
      authNonce: 'nonce',
      codeVerifier: 'verificateur',
      authWellKnownEndPoints: { tokenEndpoint: 'https://exemple/token' },
    });
    expect(browserStorageContents()).not.toContain('jeton');
  });

  it('retrouve la connexion en cours après la redirection (nouvelle page, mémoire vide)', () => {
    new SplitSecurityStorage().write(
      KEY,
      blob({ authStateControl: 'etat', authNonce: 'nonce', codeVerifier: 'verificateur' }),
    );

    const afterRedirect = new SplitSecurityStorage();

    expect(JSON.parse(afterRedirect.read(KEY) ?? '{}')).toEqual({
      authStateControl: 'etat',
      authNonce: 'nonce',
      codeVerifier: 'verificateur',
    });
  });

  it('efface la copie de connexion dès que l’état est consommé', () => {
    const storage = new SplitSecurityStorage();
    storage.write(KEY, blob({ authStateControl: 'etat', codeVerifier: 'verificateur' }));

    storage.write(KEY, blob({ authStateControl: '', codeVerifier: 'verificateur' }));

    expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
    expect(new SplitSecurityStorage().read(KEY)).toBeNull();
  });

  it('oublie tout à la suppression et au nettoyage', () => {
    const storage = new SplitSecurityStorage();
    storage.write(KEY, blob({ authStateControl: 'etat', authzData: 'jeton' }));

    storage.remove(KEY);
    expect(storage.read(KEY)).toBeNull();
    expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();

    storage.write(KEY, blob({ authStateControl: 'etat' }));
    storage.clear();
    expect(storage.read(KEY)).toBeNull();
    expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
  });

  it('efface toutes les copies de connexion, et elles seules', () => {
    sessionStorage.setItem(SESSION_KEY, '{}');
    sessionStorage.setItem('fidju.oidc.login.autre', '{}');
    sessionStorage.setItem('autre.cle', 'garde');

    clearLoginTransients();

    expect(sessionStorage.length).toBe(1);
    expect(sessionStorage.getItem('autre.cle')).toBe('garde');
  });

  it('ignore une valeur illisible sans la recopier', () => {
    const storage = new SplitSecurityStorage();
    storage.write(KEY, 'pas du JSON');

    expect(storage.read(KEY)).toBe('pas du JSON');
    expect(sessionStorage.getItem(SESSION_KEY)).toBeNull();
  });
});
