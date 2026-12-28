import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { expect, test } from '@playwright/test';
import { ClientApi } from '../outils/api';
import { lireConfig } from '../outils/config';
import { libererPassager } from '../outils/attribution';

/**
 * Contrôle de `libererPassager` (G2-2.1, G2-2.9, G2-2.11), sans pile : un faux cœur local. Ces tests ne prouvent rien
 * du produit ; ils évitent qu'une erreur d'outil passe pour une anomalie.
 */

interface CourseFausse {
  id: string;
  status: string;
  amountDueXof: number;
  paymentMethod: string;
}

test.describe('libererPassager', () => {
  let serveur: Server;
  let requetes: string[];
  let courses: CourseFausse[];

  test.beforeEach(async () => {
    requetes = [];
    courses = [];
    serveur = createServer((req, res) => {
      requetes.push(`${req.method} ${req.url}`);
      req.resume();
      req.on('end', () => {
        res.setHeader('content-type', 'application/json');
        const url = new URL(req.url ?? '/', 'http://127.0.0.1');
        if (req.method === 'GET' && url.pathname === '/api/v1/rides') {
          const statut = url.searchParams.get('status');
          res.end(JSON.stringify({ items: courses.filter((c) => c.status === statut), nextCursor: null }));
          return;
        }
        const annulation = /^\/api\/v1\/rides\/([^/]+)\/cancel$/.exec(url.pathname);
        if (annulation) {
          const course = courses.find((c) => c.id === annulation[1]);
          if (course && ['TERMINEE', 'EN_COURSE'].includes(course.status)) {
            res.statusCode = 409;
            res.setHeader('content-type', 'application/problem+json');
            res.end(JSON.stringify({ code: 'RIDE_NOT_CANCELLABLE' }));
            return;
          }
          res.end(JSON.stringify({ id: annulation[1], status: 'ANNULEE' }));
          return;
        }
        const fin = /^\/api\/v1\/rides\/([^/]+)\/complete$/.exec(url.pathname);
        if (fin) {
          const course = courses.find((c) => c.id === fin[1]);
          res.end(JSON.stringify({ ...course, status: 'TERMINEE' }));
          return;
        }
        if (url.pathname === '/api/v1/payments/cash') {
          res.statusCode = 201;
          res.end('{}');
          return;
        }
        res.statusCode = 404;
        res.end('{}');
      });
    });
    await new Promise<void>((resolve) => serveur.listen(0, '127.0.0.1', resolve));
  });

  test.afterEach(async () => {
    await new Promise<void>((resolve) => serveur.close(() => resolve()));
  });

  function client(compte: string): ClientApi {
    const port = (serveur.address() as AddressInfo).port;
    const config = lireConfig({
      FIDJU_E2E_API_URL: `http://127.0.0.1:${port}`,
      FIDJU_E2E_KEYCLOAK_URL: `http://127.0.0.1:${port}`,
      FIDJU_KC_TEST_USERS_PASSWORD: 'mot-de-passe-de-test-unitaire',
    });
    return new ClientApi(compte, config, () => Promise.resolve('jeton-fictif'));
  }

  test('course annulable : annulée, le chauffeur n\'est pas sollicité', async () => {
    courses = [{ id: 'a', status: 'DISPATCH_OPERATEUR', amountDueXof: 500, paymentMethod: 'CASH' }];
    await libererPassager(client('passager-test'), client('operateur-test'), client('chauffeur'));
    expect(requetes.filter((r) => r.includes('/cancel'))).toHaveLength(1);
    expect(requetes.some((r) => r.includes('/payments/cash') || r.includes('/complete'))).toBe(false);
  });

  test('course TERMINEE non annulable : encaissée par le chauffeur, sans fin de course', async () => {
    courses = [{ id: 'b', status: 'TERMINEE', amountDueXof: 500, paymentMethod: 'CASH' }];
    await libererPassager(client('passager-test'), client('operateur-test'), client('chauffeur'));
    expect(requetes.some((r) => r.includes('/complete'))).toBe(false);
    expect(requetes.filter((r) => r.includes('/payments/cash'))).toHaveLength(1);
  });

  test('course TERMINEE prévue en Wave : encaissée aussi en espèces (repli, G2-2.7)', async () => {
    courses = [{ id: 'w', status: 'TERMINEE', amountDueXof: 500, paymentMethod: 'WAVE' }];
    await libererPassager(client('passager-test'), client('operateur-test'), client('chauffeur'));
    expect(requetes.filter((r) => r.includes('/payments/cash'))).toHaveLength(1);
  });

  test('course EN_COURSE non annulable : terminée puis encaissée', async () => {
    courses = [{ id: 'c', status: 'EN_COURSE', amountDueXof: 500, paymentMethod: 'CASH' }];
    await libererPassager(client('passager-test'), client('operateur-test'), client('chauffeur'));
    expect(requetes.filter((r) => r.includes('/complete'))).toHaveLength(1);
    expect(requetes.filter((r) => r.includes('/payments/cash'))).toHaveLength(1);
  });

  test('sans client de chauffeur : l\'erreur d\'annulation est ignorée, rien n\'est encaissé', async () => {
    courses = [{ id: 'd', status: 'TERMINEE', amountDueXof: 500, paymentMethod: 'CASH' }];
    await libererPassager(client('passager-test'), client('operateur-test'));
    expect(requetes.some((r) => r.includes('/payments/cash'))).toBe(false);
  });
});
