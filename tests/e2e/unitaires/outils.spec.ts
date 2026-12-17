import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import { expect, test } from '@playwright/test';
import { WebSocketServer } from 'ws';
import { ClientApi, codeProbleme, construireEntetes } from '../outils/api';
import { attendreJusqua } from '../outils/attente';
import { lireConfig, wsUrlDepuis, type Config } from '../outils/config';
import { corpsDemandeJeton, viderCacheJetons } from '../outils/jetons';
import { decoderMessage, ErreurStomp, SessionStomp } from '../outils/stomp';
import {
  destinationDeSecours,
  lieuHorsZone,
  pointDansPolygone,
  pointsDeSecoursDansZone,
  pointDansUneZone,
  type Polygone,
  type Zone,
} from '../outils/zone';
import { MOTIF_NUMERO, NUMEROS_FICTIFS } from '../donnees/numeros-fictifs';

/**
 * Contrôle des utilitaires, sans pile : un faux serveur HTTP (Keycloak et cœur) et un faux serveur STOMP en local.
 * Ces tests ne prouvent rien du cœur ; ils évitent qu'une erreur d'outil passe pour une anomalie du produit.
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const MOT_DE_PASSE_FICTIF = 'mot-de-passe-de-test-unitaire';

function configDe(port: number): Config {
  return lireConfig({
    FIDJU_E2E_API_URL: `http://127.0.0.1:${port}`,
    FIDJU_E2E_KEYCLOAK_URL: `http://127.0.0.1:${port}`,
    FIDJU_KC_TEST_USERS_PASSWORD: MOT_DE_PASSE_FICTIF,
  });
}

test.describe('configuration', () => {
  test('valeurs par défaut de la pile de développement', () => {
    const config = lireConfig({});
    expect(config.apiUrl).toBe('http://localhost:8080');
    expect(config.wsUrl).toBe('ws://localhost:8080/ws');
    expect(config.keycloakUrl).toBe('http://localhost:8180');
    expect(config.realm).toBe('fidju');
    expect(config.clientId).toBe('fidju-dev-cli');
    expect(config.testUsersPassword).toBeUndefined();
    expect(config.createServiceAreaIfMissing).toBe(true);
  });

  test('adresse STOMP déduite de l\'adresse du cœur, https devient wss', () => {
    expect(wsUrlDepuis('https://recette.fidju.sn/')).toBe('wss://recette.fidju.sn/ws');
    expect(lireConfig({ FIDJU_E2E_API_URL: 'http://core:8080/', FIDJU_E2E_WS_URL: 'ws://autre/ws' }).wsUrl).toBe('ws://autre/ws');
  });

  test('la demande de jeton exige le mot de passe de l\'environnement et ne l\'écrit nulle part ailleurs', () => {
    expect(() => corpsDemandeJeton(lireConfig({}), 'operateur-test')).toThrow(/FIDJU_KC_TEST_USERS_PASSWORD/);
    const corps = corpsDemandeJeton(configDe(1), 'operateur-test');
    expect(corps.get('grant_type')).toBe('password');
    expect(corps.get('client_id')).toBe('fidju-dev-cli');
    expect(corps.get('username')).toBe('operateur-test');
    expect(corps.get('password')).toBe(MOT_DE_PASSE_FICTIF);
  });
});

test.describe('données fictives', () => {
  test('tous les numéros respectent le motif du contrat et sont distincts', () => {
    expect(NUMEROS_FICTIFS.length).toBeGreaterThan(1);
    for (const numero of NUMEROS_FICTIFS) {
      expect(numero).toMatch(MOTIF_NUMERO);
    }
    expect(new Set(NUMEROS_FICTIFS).size).toBe(NUMEROS_FICTIFS.length);
  });
});

test.describe('géométrie de la zone', () => {
  const carre: Polygone = {
    type: 'Polygon',
    coordinates: [
      [
        [-16.3, 12.5],
        [-16.3, 12.6],
        [-16.2, 12.6],
        [-16.2, 12.5],
        [-16.3, 12.5],
      ],
    ],
  };

  test('point dedans et dehors', () => {
    expect(pointDansPolygone({ lat: 12.55, lng: -16.25 }, carre)).toBe(true);
    expect(pointDansPolygone({ lat: 12.7, lng: -16.25 }, carre)).toBe(false);
    expect(pointDansPolygone({ lat: 12.55, lng: -15.9 }, carre)).toBe(false);
  });

  test('points de secours : deux points distincts dans la zone', () => {
    const zone: Zone = { id: 'z', name: 'z', type: 'SERVICE', geometry: carre };
    const points = pointsDeSecoursDansZone(zone);
    expect(points).toBeDefined();
    const [a, b] = points as [{ lat: number; lng: number }, { lat: number; lng: number }];
    expect(a).not.toEqual(b);
    expect(pointDansPolygone(a, carre)).toBe(true);
    expect(pointDansPolygone(b, carre)).toBe(true);
  });

  test('lieu hors zone : hors de toutes les zones, y compris à deux zones côte à côte, jamais écrit en dur', () => {
    const zone: Zone = { id: 'z', name: 'z', type: 'SERVICE', geometry: carre };
    const voisine: Zone = {
      id: 'v',
      name: 'v',
      type: 'SERVICE',
      geometry: {
        type: 'Polygon',
        coordinates: [
          [
            [-16.2, 12.5],
            [-16.2, 12.6],
            [-16.1, 12.6],
            [-16.1, 12.5],
            [-16.2, 12.5],
          ],
        ],
      },
    };
    for (const zones of [[zone], [zone, voisine]]) {
      const lieu = lieuHorsZone(zones);
      expect(lieu).toBeDefined();
      expect(pointDansUneZone((lieu as { point: { lat: number; lng: number } }).point, zones)).toBe(false);
      expect(Math.abs((lieu as { point: { lat: number } }).point.lat)).toBeLessThanOrEqual(90);
    }
    expect(lieuHorsZone([])).toBeUndefined();
  });
});

test.describe('en-têtes et attente', () => {
  test('toute écriture porte une Idempotency-Key UUID, une lecture n\'en porte pas', () => {
    const ecriture = construireEntetes({ jeton: 'jeton', cle: 'abc', avecCorps: true });
    expect(ecriture['Idempotency-Key']).toBe('abc');
    expect(ecriture['Authorization']).toBe('Bearer jeton');
    expect(ecriture['Content-Type']).toBe('application/json');
    const lecture = construireEntetes({ jeton: 'jeton', avecCorps: false });
    expect(lecture['Idempotency-Key']).toBeUndefined();
    expect(lecture['Content-Type']).toBeUndefined();
  });

  test('code du problème lu dans un corps application/problem+json', () => {
    expect(codeProbleme({ status: 422, code: 'IDEMPOTENCY_KEY_REUSED' })).toBe('IDEMPOTENCY_KEY_REUSED');
    expect(codeProbleme({ status: 500 })).toBeUndefined();
    expect(codeProbleme('texte')).toBeUndefined();
  });

  test('attendreJusqua rend la valeur dès qu\'elle existe, et nomme ce qui manque en cas de dépassement', async () => {
    let appels = 0;
    const valeur = await attendreJusqua('une valeur', () => (++appels >= 3 ? 'ok' : undefined), { intervalleMs: 5 });
    expect(valeur).toBe('ok');
    await expect(attendreJusqua('rien du tout', () => undefined, { delaiMs: 50, intervalleMs: 10 })).rejects.toThrow(/rien du tout/);
  });
});

test.describe('client HTTP et jetons, contre un faux serveur', () => {
  let serveur: Server;
  let port: number;
  const requetes: Array<{ methode: string; url: string; entetes: IncomingMessage['headers']; corps: string }> = [];

  test.beforeAll(async () => {
    serveur = createServer((req: IncomingMessage, res: ServerResponse) => {
      const morceaux: Buffer[] = [];
      req.on('data', (morceau: Buffer) => morceaux.push(morceau));
      req.on('end', () => {
        const corps = Buffer.concat(morceaux).toString('utf8');
        requetes.push({ methode: req.method ?? '', url: req.url ?? '', entetes: req.headers, corps });
        if (req.url?.startsWith('/realms/fidju/protocol/openid-connect/token')) {
          res.setHeader('Content-Type', 'application/json');
          res.end(JSON.stringify({ access_token: 'jeton-factice', expires_in: 300 }));
        } else if (req.url === '/api/v1/ecriture') {
          res.statusCode = 422;
          res.setHeader('Content-Type', 'application/problem+json');
          res.setHeader('Idempotent-Replayed', 'true');
          res.end(JSON.stringify({ status: 422, code: 'IDEMPOTENCY_KEY_REUSED' }));
        } else {
          res.setHeader('Content-Type', 'application/json');
          res.end(JSON.stringify({ items: [{ id: 'a' }], nextCursor: null }));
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
    requetes.length = 0;
    viderCacheJetons();
  });

  test('écriture : Idempotency-Key UUID, jeton en en-tête, jeton absent du journal, rejeu et code lus', async () => {
    const client = new ClientApi('operateur-test', configDe(port));
    const reponse = await client.post('/api/v1/ecriture', { a: 1 });
    expect(reponse.statut).toBe(422);
    expect(reponse.rejouee).toBe(true);
    expect(reponse.code).toBe('IDEMPOTENCY_KEY_REUSED');

    const appel = requetes.find((r) => r.url === '/api/v1/ecriture');
    expect(appel?.entetes['authorization']).toBe('Bearer jeton-factice');
    expect(String(appel?.entetes['idempotency-key'])).toMatch(UUID);
    expect(appel?.corps).toBe('{"a":1}');

    const jeton = requetes.find((r) => r.url.startsWith('/realms/'));
    expect(jeton?.corps).toContain('client_id=fidju-dev-cli');
    expect(jeton?.corps).toContain('username=operateur-test');

    const journal = JSON.stringify(client.journal);
    expect(journal).not.toContain('jeton-factice');
    expect(journal).not.toContain(MOT_DE_PASSE_FICTIF);
    expect(client.journal[0]?.enTeteRequete['Idempotency-Key']).toMatch(UUID);
  });

  test('lecture sans clé, jeton réutilisé depuis le cache, pagination par curseur', async () => {
    const client = new ClientApi('operateur-test', configDe(port));
    const elements = await client.parcourirPages<{ id: string }>('/api/v1/liste');
    expect(elements).toEqual([{ id: 'a' }]);
    await client.get('/api/v1/liste');
    expect(requetes.filter((r) => r.url.startsWith('/realms/'))).toHaveLength(1);
    const lecture = requetes.find((r) => r.url.startsWith('/api/v1/liste'));
    expect(lecture?.entetes['idempotency-key']).toBeUndefined();
    expect(lecture?.url).toContain('limit=100');
  });
});

test.describe('STOMP, contre un faux serveur', () => {
  interface TrameClient {
    commande: string;
    entetes: Record<string, string>;
  }

  function lireTrame(texte: string): TrameClient {
    const [tete = ''] = texte.split('\n\n');
    const [commande = '', ...lignes] = tete.split('\n');
    const entetes: Record<string, string> = {};
    for (const ligne of lignes) {
      const separateur = ligne.indexOf(':');
      if (separateur > 0) {
        entetes[ligne.slice(0, separateur)] = ligne.slice(separateur + 1);
      }
    }
    return { commande, entetes };
  }

  function trame(commande: string, entetes: Record<string, string>, corps = ''): string {
    const lignes = Object.entries(entetes).map(([nom, valeur]) => `${nom}:${valeur}`);
    return `${commande}\n${lignes.join('\n')}\n\n${corps}\0`;
  }

  let serveur: WebSocketServer;
  let url: string;
  const connexions: TrameClient[] = [];

  test.beforeAll(async () => {
    serveur = new WebSocketServer({ port: 0, host: '127.0.0.1', handleProtocols: (protocoles) => (protocoles.has('v12.stomp') ? 'v12.stomp' : false) });
    await new Promise<void>((resolve) => serveur.on('listening', () => resolve()));
    url = `ws://127.0.0.1:${(serveur.address() as AddressInfo).port}/ws`;
    serveur.on('connection', (socket) => {
      let jeton = '';
      socket.on('message', (donnees) => {
        const recu = lireTrame(donnees.toString('utf8'));
        if (recu.commande === 'CONNECT' || recu.commande === 'STOMP') {
          connexions.push(recu);
          jeton = recu.entetes['Authorization'] ?? '';
          if (jeton === 'Bearer valide' || jeton === 'Bearer admin') {
            socket.send(trame('CONNECTED', { version: '1.2', 'heart-beat': '0,0' }));
          } else {
            socket.send(trame('ERROR', { message: 'UNAUTHENTICATED' }));
            socket.close();
          }
        } else if (recu.commande === 'SUBSCRIBE') {
          if (jeton === 'Bearer admin') {
            socket.send(trame('ERROR', { message: 'FORBIDDEN' }));
            socket.close();
            return;
          }
          const enveloppe = {
            type: 'RIDE_STATUS_CHANGED',
            messageId: '0192b6f4-9d31-7b55-82ef-6d3fa01b8e43',
            sentAt: '2026-12-05T09:10:00Z',
            data: { rideId: 'r1', toStatus: 'RECHERCHE', revision: 2 },
          };
          socket.send(
            trame(
              'MESSAGE',
              {
                destination: recu.entetes['destination'] ?? '',
                subscription: recu.entetes['id'] ?? '',
                'message-id': '1',
                'content-type': 'application/json',
              },
              JSON.stringify(enveloppe),
            ),
          );
        }
      });
    });
  });

  test.afterAll(async () => {
    await new Promise<void>((resolve) => serveur.close(() => resolve()));
  });

  test('décodage de l\'enveloppe commune', () => {
    const message = decoderMessage('/topic/fleet/rides', '{"type":"RIDE_UPDATED","messageId":"m","sentAt":"s","data":{"rideId":"r"}}');
    expect(message.type).toBe('RIDE_UPDATED');
    expect(message.data['rideId']).toBe('r');
  });

  test('CONNECT porte Authorization: Bearer, l\'abonnement reçoit les messages décodés', async () => {
    const session = await SessionStomp.ouvrir('valide', { wsUrl: url });
    try {
      await session.abonner('/topic/fleet/rides', 50);
      const message = await session.attendreMessage('RIDE_STATUS_CHANGED', (m) => m.type === 'RIDE_STATUS_CHANGED');
      expect(message.destination).toBe('/topic/fleet/rides');
      expect(message.data['toStatus']).toBe('RECHERCHE');
      expect(connexions.at(-1)?.entetes['Authorization']).toBe('Bearer valide');
      expect(connexions.at(-1)?.entetes['accept-version']).toContain('1.2');
    } finally {
      await session.fermer();
    }
  });

  test('jeton refusé au CONNECT : ErreurStomp avec le code du contrat', async () => {
    const echec = SessionStomp.ouvrir('invalide', { wsUrl: url });
    await expect(echec).rejects.toBeInstanceOf(ErreurStomp);
    await expect(echec).rejects.toMatchObject({ code: 'UNAUTHENTICATED' });
  });

  test('abonnement refusé : trame ERROR FORBIDDEN conservée, aucun message', async () => {
    const session = await SessionStomp.ouvrir('admin', { wsUrl: url });
    try {
      await session.abonner('/topic/fleet/rides', 50);
      const erreur = await session.attendreErreur();
      expect(erreur.message).toBe('FORBIDDEN');
      expect(session.messages).toHaveLength(0);
    } finally {
      await session.fermer();
    }
  });
});

test.describe('destination de secours du nettoyage', () => {
  const decor = {
    zones: [],
    zoneCreee: false,
    depart: { point: { lat: 12.55, lng: -16.27 }, label: 'Départ' },
    arrivee: { point: { lat: 12.56, lng: -16.28 }, label: 'Arrivée' },
  };

  test('course hélée sans destination : l\'arrivée du décor est fournie', () => {
    expect(destinationDeSecours({ dropoff: null }, decor)).toEqual(decor.arrivee);
    expect(destinationDeSecours({}, decor)).toEqual(decor.arrivee);
  });

  test('course qui a déjà une destination : rien n\'est ajouté', () => {
    expect(destinationDeSecours({ dropoff: { point: { lat: 12.57, lng: -16.29 } } }, decor)).toBeUndefined();
  });
});
