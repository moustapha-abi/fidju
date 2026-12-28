import { readFileSync } from 'node:fs';
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import { resolve } from 'node:path';
import { expect, test } from '@playwright/test';
import {
  ClientConnexionPassager,
  chercherFuites,
  codeDifferent,
  masquerCorps,
  type Secrets,
} from '../outils/connexion-passager';
import { lireConfig, type Config } from '../outils/config';
import { attributsObligatoires, exigerPileDeDeveloppement, profilDeLaRecette } from '../outils/keycloak-admin';
import { codeDuTexte, FauxLAfricaMobile, IDENTIFIANTS_SMS_FACTICES } from '../outils/faux-sms';
import {
  masquerNumero,
  MOTIF_NUMERO,
  NUMEROS_CHAUFFEURS_FICTIFS,
  NUMEROS_CONNEXION_FICTIFS,
  NUMERO_HORS_LISTE_FICTIF,
  NUMEROS_FICTIFS,
  numerosDeConnexion,
  PREFIXE_NUMEROS_CONNEXION,
} from '../donnees/numeros-fictifs';

/**
 * Utilitaires de la connexion du passager (`scenarios/l1-acc-01-connexion-passager.spec.ts`), sans pile : un faux cœur
 * et un faux Keycloak locaux. Ils ne prouvent rien du produit ; ils évitent qu'une erreur d'outil (un masque qui fuit,
 * un bouchon qui accepte tout) passe pour un résultat du scénario.
 */

/** Faux jeton à la forme d'un JWT (trois segments, les deux premiers commencent par `eyJ`), sans valeur réelle. */
const FAUX_JWT = 'eyJhbGciOiJub25lIn0.eyJzdWIiOiJmYXV4In0.c2lnbmF0dXJl';
const NUMERO = `${PREFIXE_NUMEROS_CONNEXION}07`;

function configDe(port: number): Config {
  return lireConfig({
    FIDJU_E2E_API_URL: `http://127.0.0.1:${port}`,
    FIDJU_E2E_KEYCLOAK_URL: `http://127.0.0.1:${port}`,
  });
}

test.describe('numéros de la connexion du passager', () => {
  test('cent numéros distincts au format du contrat, hors des autres listes fictives', () => {
    expect(NUMEROS_CONNEXION_FICTIFS).toHaveLength(100);
    expect(new Set(NUMEROS_CONNEXION_FICTIFS).size).toBe(100);
    for (const numero of NUMEROS_CONNEXION_FICTIFS) {
      expect(MOTIF_NUMERO.test(numero), numero).toBe(true);
      // Neuf chiffres après l'indicatif, le premier est 0 : aucune ligne attribuée.
      expect(numero.startsWith('+2210'), numero).toBe(true);
    }
    const autres = new Set([...NUMEROS_FICTIFS, ...NUMEROS_CHAUFFEURS_FICTIFS]);
    expect(NUMEROS_CONNEXION_FICTIFS.filter((numero) => autres.has(numero))).toEqual([]);
  });

  test('tirage : numéros distincts, pris dans la liste, refus d\'un nombre hors bornes', () => {
    const tires = numerosDeConnexion(4);
    expect(new Set(tires).size).toBe(4);
    expect(tires.every((numero) => NUMEROS_CONNEXION_FICTIFS.includes(numero))).toBe(true);
    // Hasard figé à 0 : toujours le premier de ce qui reste.
    expect(numerosDeConnexion(3, () => 0)).toEqual(NUMEROS_CONNEXION_FICTIFS.slice(0, 3));
    // Hasard figé à presque 1 : toujours le dernier de ce qui reste.
    expect(numerosDeConnexion(2, () => 0.999999)).toEqual([NUMEROS_CONNEXION_FICTIFS[99], NUMEROS_CONNEXION_FICTIFS[98]]);
    expect(numerosDeConnexion(100).length).toBe(100);
    expect(() => numerosDeConnexion(0)).toThrow();
    expect(() => numerosDeConnexion(101)).toThrow();
  });

  test('numéro masqué : indicatif et deux derniers chiffres, jamais le numéro', () => {
    const masque = masquerNumero(NUMERO);
    expect(masque).toBe('+221*******07');
    expect(masque).not.toContain(NUMERO);
    expect(masquerNumero('pas un numéro')).toBe('pas un numéro');
  });

  test('le workflow construit la même liste de numéros que la donnée de test', () => {
    const workflow = readFileSync(resolve(__dirname, '..', '..', '..', '.github', 'workflows', 'e2e.yml'), 'utf8');
    expect(workflow).toContain(PREFIXE_NUMEROS_CONNEXION);
    expect(workflow).toContain('seq 0 99');
    expect(workflow).toContain('%02d');
    // Les numéros fictifs des autres scénarios sont dans la liste fermée, pour que leurs éventuels SMS réussissent.
    expect(NUMEROS_FICTIFS.map((numero) => numero.slice(0, -1))).toEqual(Array(8).fill('+22100000000'));
    expect(workflow).toContain('for chiffre in 1 2 3 4 5 6 7 8; do numeros="${numeros}+22100000000${chiffre},"');
    expect(NUMEROS_CHAUFFEURS_FICTIFS.map((numero) => numero.slice(0, -1))).toEqual(Array(3).fill('+22100000010'));
    expect(workflow).toContain('for chiffre in 1 2 3; do numeros="${numeros}+22100000010${chiffre},"');
  });

  test('le numéro hors liste fictif a le format du contrat et ne figure dans aucune liste donnée au cœur', () => {
    expect(NUMERO_HORS_LISTE_FICTIF).toMatch(MOTIF_NUMERO);
    expect([...NUMEROS_FICTIFS, ...NUMEROS_CHAUFFEURS_FICTIFS, ...NUMEROS_CONNEXION_FICTIFS]).not.toContain(
      NUMERO_HORS_LISTE_FICTIF,
    );
  });

  test('le workflow donne au cœur les identifiants factices que le bouchon exige et le port du bouchon', () => {
    const workflow = readFileSync(resolve(__dirname, '..', '..', '..', '.github', 'workflows', 'e2e.yml'), 'utf8');
    expect(workflow).toContain(`FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_ACCOUNT_ID=${IDENTIFIANTS_SMS_FACTICES.accountid}`);
    expect(workflow).toContain(`FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_PASSWORD=${IDENTIFIANTS_SMS_FACTICES.password}`);
    expect(workflow).toContain(`FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_SENDER=${IDENTIFIANTS_SMS_FACTICES.sender}`);
    expect(workflow).toContain(`FIDJU_E2E_SMS_STUB_PORT: '${lireConfig({}).smsBouchonPort}'`);
    // Le cœur n'appelle que le bouchon local.
    expect(workflow).toContain('FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_API_URL="http://127.0.0.1:${FIDJU_E2E_SMS_STUB_PORT}/"');
    // Limites de verifyOtp de l'ADR 0090.
    expect(workflow).toContain('FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT=60');
    expect(workflow).toContain('FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW=15m');
    expect(workflow).toContain('FIDJU_KC_ADMIN_PROVIDER=keycloak');
  });
});

test.describe('masquage et recherche de fuites', () => {
  const secrets: Secrets = { codes: ['123456'], jetons: [FAUX_JWT, 'jeton-opaque-de-plus-de-vingt-caracteres'], numeros: [NUMERO] };

  test('masquerCorps : jetons, code et numéros masqués, le reste intact, l\'argument non modifié', () => {
    const entree = {
      accessToken: FAUX_JWT,
      refreshToken: FAUX_JWT,
      idToken: null,
      access_token: FAUX_JWT,
      userId: 'b3b0b9a2-0000-4000-8000-000000000001',
      newAccount: true,
      code: '123456',
      phoneNumber: NUMERO,
      detail: `Compte ${NUMERO} refusé avec ${FAUX_JWT}`,
      liste: [{ customerPhone: NUMERO }],
    };
    const copie = JSON.stringify(entree);
    const sortie = masquerCorps(entree);
    const texte = JSON.stringify(sortie);
    expect(JSON.stringify(entree)).toBe(copie);
    expect(texte).not.toContain(FAUX_JWT);
    expect(texte).not.toContain('123456');
    expect(texte).not.toContain(NUMERO);
    expect(chercherFuites(texte, secrets)).toEqual([]);
    const lu = sortie as Record<string, unknown>;
    expect(lu['userId']).toBe(entree.userId);
    expect(lu['newAccount']).toBe(true);
    expect(lu['idToken']).toBeNull();
    expect(lu['code']).toBe('[code masqué, 6 chiffres]');
    expect(lu['phoneNumber']).toBe('+221*******07');
  });

  test('masquerCorps : un code d\'erreur textuel reste lisible, un code à chiffres est masqué', () => {
    for (const code of ['OTP_LOCKED', 'OTP_INVALID', 'OTP_EXPIRED', 'RATE_LIMITED']) {
      expect((masquerCorps({ code }) as Record<string, unknown>)['code']).toBe(code);
    }
    expect((masquerCorps({ code: '1234' }) as Record<string, unknown>)['code']).toBe('[code masqué, 4 chiffres]');
  });

  test('chercherFuites : codes seuls, jetons, numéros avec ou sans +, forme de jeton ; jamais une valeur dans le résultat', () => {
    const texte = [
      'code=123456 fini',
      'nombre 1234567 et x123456y ne comptent pas',
      `jeton ${FAUX_JWT}`,
      `numero ${NUMERO} puis ${NUMERO.slice(1)}`,
      'autre jeton inconnu eyJabc.eyJdef.sig',
    ].join('\n');
    const fuites = chercherFuites(texte, secrets);
    expect(fuites).toEqual([
      { categorie: 'code', occurrences: 1 },
      { categorie: 'jeton', occurrences: 1 },
      { categorie: 'numero', occurrences: 2 },
      { categorie: 'forme-de-jeton', occurrences: 2 },
    ]);
    expect(JSON.stringify(fuites)).not.toContain('123456');
    expect(chercherFuites('rien à signaler, +221*******07, ligne 123', secrets)).toEqual([]);
  });

  test('codeDifferent : même longueur, autre valeur, zéros de tête conservés', () => {
    expect(codeDifferent('123456')).toBe('123457');
    expect(codeDifferent('999999')).toBe('000000');
    expect(codeDifferent('000009')).toBe('000010');
    for (const code of ['0000', '123456', '99999999']) {
      expect(codeDifferent(code)).toHaveLength(code.length);
      expect(codeDifferent(code)).not.toBe(code);
    }
  });
});

test.describe('bouchon de LAfricaMobile', () => {
  const sms = (code: string): string => `Votre code FIDJU : ${code}. Ne le donnez a personne.`;
  const corps = (texte: string, to = NUMERO, identifiants: Record<string, string> = IDENTIFIANTS_SMS_FACTICES): string =>
    JSON.stringify({ ...identifiants, text: texte, to });
  const poster = (faux: FauxLAfricaMobile, contenu: string, methode = 'POST'): Promise<Response> =>
    fetch(`http://127.0.0.1:${faux.portEcoute}/`, {
      method: methode,
      headers: { 'Content-Type': 'application/json' },
      body: methode === 'GET' ? undefined : contenu,
    });

  test('codeDuTexte lit le texte du cœur et rien d\'autre', () => {
    expect(codeDuTexte(sms('123456'))).toBe('123456');
    expect(codeDuTexte(sms('1234'))).toBe('1234');
    expect(codeDuTexte('Votre code FIDJU : 12. Ne le donnez a personne.')).toBeUndefined();
    expect(codeDuTexte('Votre course arrive')).toBeUndefined();
  });

  test('garde le code par numéro, répond un identifiant numérique, ne montre que des numéros masqués', async () => {
    const faux = await FauxLAfricaMobile.demarrer(0);
    try {
      const reponse = await poster(faux, corps(sms('123456')));
      expect(reponse.status).toBe(200);
      expect(await reponse.text()).toMatch(/^[0-9]{1,40}$/);
      await poster(faux, corps(sms('654321')));
      expect(faux.codesRecus(NUMERO)).toEqual(['123456', '654321']);
      expect(await faux.attendreCode(NUMERO, 1, 500)).toBe('654321');
      expect(faux.codesRecus(`${PREFIXE_NUMEROS_CONNEXION}08`)).toEqual([]);
      const resume = JSON.stringify(faux.resume());
      expect(resume).toContain('+221*******07');
      expect(resume).not.toContain(NUMERO);
      expect(resume).not.toContain('123456');
      // Un SMS qui n'est pas un code est accepté et gardé à part : il ne compte pas comme un code.
      expect(faux.messagesRecus(NUMERO)).toEqual([]);
      expect((await poster(faux, corps('Votre course arrive'))).status).toBe(200);
      expect(faux.codesRecus(NUMERO)).toHaveLength(2);
      expect(faux.messagesRecus(NUMERO)).toEqual(['Votre course arrive']);
      expect(await faux.attendreMessages(NUMERO, 1, 500)).toEqual(['Votre course arrive']);
      expect(faux.messagesRecus(`${PREFIXE_NUMEROS_CONNEXION}08`)).toEqual([]);
      const manque = await faux.attendreMessages(NUMERO, 2, 300).then(
        () => '',
        (e: unknown) => (e as Error).message,
      );
      expect(manque).toContain('1 SMS reçu(s) au lieu de 2');
      expect(manque).not.toContain(NUMERO);
    } finally {
      await faux.arreter();
    }
  });

  test('refuse des identifiants autres, des champs en trop ou en moins, un autre JSON, une autre méthode', async () => {
    const faux = await FauxLAfricaMobile.demarrer(0);
    try {
      expect((await poster(faux, corps(sms('111111'), NUMERO, { ...IDENTIFIANTS_SMS_FACTICES, password: 'autre' }))).status).toBe(401);
      expect((await poster(faux, JSON.stringify({ accountid: 'x', text: 'y' }))).status).toBe(400);
      expect((await poster(faux, JSON.stringify({ ...IDENTIFIANTS_SMS_FACTICES, text: 'y', to: NUMERO, ret_url: 'z' }))).status).toBe(400);
      expect((await poster(faux, 'pas du JSON')).status).toBe(400);
      expect((await poster(faux, 'null')).status).toBe(400);
      expect((await poster(faux, '', 'GET')).status).toBe(405);
      expect(faux.refus).toEqual({ identifiants: 1, corps: 4, methode: 1 });
      expect(faux.codesRecus(NUMERO)).toEqual([]);
    } finally {
      await faux.arreter();
    }
  });

  test('attendreCode échoue avec un message qui nomme la configuration du cœur, sans numéro complet', async () => {
    const faux = await FauxLAfricaMobile.demarrer(0);
    try {
      const erreur = await faux.attendreCode(NUMERO, 0, 300).then(
        () => undefined,
        (e: unknown) => (e as Error).message,
      );
      expect(erreur).toContain('FIDJU_NOTIFICATION_SMS_PROVIDER=lafricamobile');
      expect(erreur).toContain('+221*******07');
      expect(erreur).not.toContain(NUMERO);
    } finally {
      await faux.arreter();
    }
  });
});

test.describe('client de la connexion du passager', () => {
  interface Vue {
    methode: string;
    chemin: string;
    entetes: IncomingMessage['headers'];
    corps: string;
  }

  /** Faux cœur et faux Keycloak sur un même port : répond selon le chemin et garde ce qu'il a reçu. */
  async function avecFauxServeur<T>(
    repondre: (vue: Vue, reponse: ServerResponse) => void,
    action: (config: Config, vues: Vue[]) => Promise<T>,
  ): Promise<T> {
    const vues: Vue[] = [];
    const serveur: Server = createServer((requete, reponse) => {
      const morceaux: Buffer[] = [];
      requete.on('data', (morceau: Buffer) => morceaux.push(morceau));
      requete.on('end', () => {
        const vue = {
          methode: requete.method ?? '',
          chemin: requete.url ?? '',
          entetes: requete.headers,
          corps: Buffer.concat(morceaux).toString('utf8'),
        };
        vues.push(vue);
        repondre(vue, reponse);
      });
    });
    await new Promise<void>((resolveur) => serveur.listen(0, '127.0.0.1', resolveur));
    try {
      return await action(configDe((serveur.address() as AddressInfo).port), vues);
    } finally {
      serveur.closeAllConnections();
      await new Promise<void>((resolveur) => serveur.close(() => resolveur()));
    }
  }

  test('requestOtp et verifyOtp : routes publiques, clé d\'idempotence seulement sur la demande, journal sans secret', async () => {
    await avecFauxServeur(
      (vue, reponse) => {
        reponse.setHeader('Content-Type', vue.chemin.endsWith('/requests') ? 'application/json' : 'application/problem+json');
        if (vue.chemin.endsWith('/requests')) {
          reponse.writeHead(202);
          reponse.end(JSON.stringify({ otpRequestId: 'b3b0b9a2-0000-4000-8000-000000000001', expiresAt: 'x', resendAvailableAt: 'y' }));
        } else {
          reponse.writeHead(429, { 'Retry-After': '900' });
          reponse.end(JSON.stringify({ code: 'OTP_LOCKED', status: 429, detail: `numéro ${NUMERO}` }));
        }
      },
      async (config, vues) => {
        const client = new ClientConnexionPassager(config);
        const demande = await client.demanderCode(NUMERO);
        expect(demande.statut).toBe(202);
        expect(client.verifications).toBe(0);
        const verification = await client.verifierCode(demande.corps.otpRequestId, NUMERO, '123456');
        expect(verification.statut).toBe(429);
        expect(verification.code).toBe('OTP_LOCKED');
        expect(verification.retryAfterSecondes).toBe(900);
        expect(client.verifications).toBe(1);

        const [vueDemande, vueVerification] = vues;
        expect(vueDemande?.chemin).toBe('/api/v1/auth/otp/requests');
        expect(vueDemande?.entetes['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/);
        expect(vueDemande?.entetes['authorization']).toBeUndefined();
        expect(JSON.parse(vueDemande?.corps ?? '{}')).toEqual({ phoneNumber: NUMERO, language: 'fr' });
        expect(vueVerification?.chemin).toBe('/api/v1/auth/otp/verifications');
        expect(vueVerification?.entetes['idempotency-key']).toBeUndefined();
        expect(JSON.parse(vueVerification?.corps ?? '{}')).toEqual({
          otpRequestId: 'b3b0b9a2-0000-4000-8000-000000000001',
          phoneNumber: NUMERO,
          code: '123456',
        });

        const journal = JSON.stringify(client.journal);
        expect(journal).not.toContain(NUMERO);
        expect(journal).not.toContain('123456');
        expect(journal).toContain('+221*******07');
        expect(journal).toContain('"retryAfterSecondes":900');
      },
    );
  });

  test('renouvellement et lecture : formulaire du client public, jeton en en-tête, rien de cela dans le journal', async () => {
    await avecFauxServeur(
      (vue, reponse) => {
        reponse.setHeader('Content-Type', 'application/json');
        if (vue.chemin.includes('/protocol/openid-connect/token')) {
          reponse.writeHead(200);
          reponse.end(
            JSON.stringify({ access_token: FAUX_JWT, refresh_token: FAUX_JWT, token_type: 'Bearer', expires_in: 300, refresh_expires_in: 2592000 }),
          );
        } else if (vue.entetes['authorization']) {
          reponse.writeHead(200);
          reponse.end(JSON.stringify({ id: 'x', phoneNumber: NUMERO, roles: ['PASSENGER'], language: 'fr' }));
        } else {
          reponse.writeHead(401);
          reponse.end('texte qui n\'est pas du JSON et porte ' + FAUX_JWT);
        }
      },
      async (config, vues) => {
        const client = new ClientConnexionPassager(config);
        const renouvelle = await client.renouveler('jeton-de-renouvellement-factice');
        expect(renouvelle.statut).toBe(200);
        expect(renouvelle.corps.access_token).toBe(FAUX_JWT);
        const profil = await client.lire('/api/v1/me', FAUX_JWT);
        expect(profil.statut).toBe(200);
        const sansJeton = await client.lire('/api/v1/me');
        expect(sansJeton.statut).toBe(401);
        expect(sansJeton.retryAfterSecondes).toBeUndefined();

        const formulaire = new URLSearchParams(vues[0]?.corps);
        expect(vues[0]?.chemin).toBe('/realms/fidju/protocol/openid-connect/token');
        expect(Object.fromEntries(formulaire)).toEqual({
          grant_type: 'refresh_token',
          client_id: 'fidju-passenger-app',
          refresh_token: 'jeton-de-renouvellement-factice',
        });
        expect(vues[1]?.entetes['authorization']).toBe(`Bearer ${FAUX_JWT}`);
        expect(vues[2]?.entetes['authorization']).toBeUndefined();

        const journal = JSON.stringify(client.journal);
        expect(journal).not.toContain(FAUX_JWT);
        expect(journal).not.toContain('jeton-de-renouvellement-factice');
        expect(journal).not.toContain(NUMERO);
        expect(journal).toContain('[corps non JSON]');
        expect(chercherFuites(journal, { codes: [], jetons: [FAUX_JWT], numeros: [NUMERO] })).toEqual([]);
      },
    );
  });

  test('refus OIDC : l\'erreur du point de jeton est rendue comme code', async () => {
    await avecFauxServeur(
      (_vue, reponse) => {
        reponse.writeHead(400, { 'Content-Type': 'application/json' });
        reponse.end(JSON.stringify({ error: 'invalid_grant', error_description: 'Token is not active' }));
      },
      async (config) => {
        const reponse = await new ClientConnexionPassager(config).renouveler('x');
        expect(reponse.statut).toBe(400);
        expect(reponse.code).toBe('invalid_grant');
      },
    );
  });
});

test.describe('profil utilisateur de la recette', () => {
  test('lu dans demarrer.sh : prénom, nom et adresse facultatifs, nom d\'utilisateur déclaré', () => {
    const script = readFileSync(resolve(__dirname, '..', '..', '..', 'infra', 'recette', 'keycloak', 'demarrer.sh'), 'utf8');
    const profil = profilDeLaRecette(script);
    expect(profil.attributes.map((attribut) => attribut.name)).toEqual(['username', 'email', 'firstName', 'lastName']);
    expect(attributsObligatoires(profil)).toEqual([]);
  });

  test('un script sans la commande, ou sans fin de document, est refusé', () => {
    expect(() => profilDeLaRecette('echo rien')).toThrow(/introuvable/);
    expect(() => profilDeLaRecette("kc update users/profile -r fidju -f - >/dev/null <<'JSON'\n{}\n")).toThrow(/fin du document/);
    expect(() => profilDeLaRecette("kc update users/profile -r fidju -f - >/dev/null <<'JSON'\n{\"attributes\": []}\nJSON\n")).toThrow(/aucun attribut/);
  });

  test('attributsObligatoires : les attributs qui déclarent une exigence', () => {
    expect(
      attributsObligatoires({
        attributes: [{ name: 'username', required: { roles: ['user'] } }, { name: 'email' }, { name: 'firstName', required: null }],
      }),
    ).toEqual(['username']);
  });
});

test.describe('garde-fou du scénario de connexion du passager', () => {
  const scenario = readFileSync(resolve(__dirname, '..', 'scenarios', 'l1-acc-01-connexion-passager.spec.ts'), 'utf8');

  test('beforeAll appelle exigerPileDeDeveloppement(config) en première instruction, avant le bouchon SMS et la connexion administrateur', () => {
    const debut = scenario.indexOf('test.beforeAll(async () => {');
    expect(debut).toBeGreaterThan(0);
    const corps = scenario.slice(debut + 'test.beforeAll(async () => {'.length);
    // Première instruction, commentaires exclus.
    const premiere = corps
      .split('\n')
      .map((ligne) => ligne.trim())
      .find((ligne) => ligne !== '' && !ligne.startsWith('//'));
    expect(premiere).toBe('await exigerPileDeDeveloppement(config);');
    expect(corps.indexOf('exigerPileDeDeveloppement(config)')).toBeLessThan(corps.indexOf('FauxLAfricaMobile.demarrer'));
    expect(corps.indexOf('exigerPileDeDeveloppement(config)')).toBeLessThan(corps.indexOf('AdminKeycloak.ouvrir'));
  });

  test('refus, sans aucune requête, d\'un cœur distant et d\'un Keycloak en /auth', async () => {
    let requetes = 0;
    const serveur = createServer((_req, res) => {
      requetes++;
      res.statusCode = 500;
      res.end();
    });
    await new Promise<void>((ok) => serveur.listen(0, '127.0.0.1', ok));
    const port = (serveur.address() as AddressInfo).port;
    try {
      const local = `http://127.0.0.1:${port}`;
      await expect(
        exigerPileDeDeveloppement(lireConfig({ FIDJU_E2E_API_URL: 'https://recette.fidju.sn', FIDJU_E2E_KEYCLOAK_URL: local })),
      ).rejects.toThrow(/cœur/);
      await expect(
        exigerPileDeDeveloppement(lireConfig({ FIDJU_E2E_API_URL: local, FIDJU_E2E_KEYCLOAK_URL: `${local}/auth` })),
      ).rejects.toThrow(/chemin/);
      await expect(
        exigerPileDeDeveloppement(lireConfig({ FIDJU_E2E_API_URL: local, FIDJU_E2E_KEYCLOAK_URL: 'https://recette.fidju.sn/auth' })),
      ).rejects.toThrow();
      expect(requetes).toBe(0);
    } finally {
      await new Promise<void>((ok) => serveur.close(() => ok()));
    }
  });
});
