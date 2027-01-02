import { createServer, type IncomingHttpHeaders, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { expect, test } from '@playwright/test';
import {
  CHEMIN_WEBHOOK_WAVE,
  corpsEchecWave,
  corpsSuccesWave,
  envoyerNotificationWave,
  signatureWave,
  type EchangeWave,
} from '../outils/wave-webhook';

/**
 * Contrôle de l'outil de notification Wave (G2-2.6), sans pile : un faux serveur local. Ces tests ne prouvent rien du
 * produit ; ils évitent qu'une erreur d'outil passe pour une anomalie.
 */

const SECRET = 'secret-factice-du-test';
/** Calculé à part : `openssl dgst -sha256 -hmac` de « 1700000000 » suivi du corps `{"id":"evt-1"}`. */
const ATTENDU = 'dd1534e956d0843c89e7bf766277d2860581a188b442d5bc3c244108c372f050';

test.describe('Notification Wave', () => {
  test('signature : HMAC-SHA256 de l\'horodatage suivi du corps brut, secret sans blancs de bord', () => {
    expect(signatureWave('{"id":"evt-1"}', SECRET, 1_700_000_000)).toBe(`t=1700000000,v1=${ATTENDU}`);
    expect(signatureWave('{"id":"evt-1"}', ` ${SECRET}\n`, 1_700_000_000)).toBe(`t=1700000000,v1=${ATTENDU}`);
    expect(signatureWave('{"id":"evt-2"}', SECRET, 1_700_000_000)).not.toContain(ATTENDU);
  });

  test('corps : format supposé par le cœur, montant en texte, champs fictifs du payeur ajoutés', () => {
    const corps = corpsSuccesWave({
      evenement: 'evt-1',
      session: 'cos-1',
      montantXof: 500,
      transaction: 'tx-1',
      payeur: { payer_name: 'payeur-fictif' },
    });
    expect(JSON.parse(corps)).toEqual({
      id: 'evt-1',
      type: 'checkout.session.completed',
      data: {
        id: 'cos-1',
        payment_status: 'succeeded',
        amount: '500',
        currency: 'XOF',
        transaction_id: 'tx-1',
        payer_name: 'payeur-fictif',
      },
    });
  });

  test('corps d\'échec : type payment_failed, code dans last_payment_error', () => {
    expect(JSON.parse(corpsEchecWave({ evenement: 'evt-1', session: 'cos-1', code: 'insufficient-funds' }))).toEqual({
      id: 'evt-1',
      type: 'checkout.session.payment_failed',
      data: { id: 'cos-1', last_payment_error: { code: 'insufficient-funds' } },
    });
  });

  test.describe('envoi', () => {
    let serveur: Server;
    let recus: Array<{ url: string | undefined; entetes: IncomingHttpHeaders; corps: string }>;

    test.beforeEach(async () => {
      recus = [];
      serveur = createServer((req, res) => {
        const morceaux: Buffer[] = [];
        req.on('data', (morceau: Buffer) => morceaux.push(morceau));
        req.on('end', () => {
          recus.push({ url: req.url, entetes: req.headers, corps: Buffer.concat(morceaux).toString('utf8') });
          const signee = req.headers['wave-signature'] !== undefined;
          res.writeHead(signee ? 200 : 401, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify(signee ? { received: true, duplicate: false } : { code: 'WEBHOOK_SIGNATURE_INVALID' }));
        });
      });
      await new Promise<void>((pret) => serveur.listen(0, '127.0.0.1', pret));
    });

    test.afterEach(async () => {
      await new Promise((ferme) => serveur.close(ferme));
    });

    test('corps envoyé tel quel et sans jeton ; l\'échange gardé ne porte ni signature ni secret', async () => {
      const url = `http://127.0.0.1:${(serveur.address() as AddressInfo).port}`;
      const config = { apiUrl: url, keycloakUrl: url };
      const journal: EchangeWave[] = [];
      const corps = '{ "id" : "evt-é" }';
      const signature = signatureWave(corps, SECRET);

      const admise = await envoyerNotificationWave(corps, signature, journal, config);
      const refusee = await envoyerNotificationWave(corps, undefined, journal, config);

      expect([admise.statut, admise.corps.duplicate, admise.code]).toEqual([200, false, undefined]);
      expect([refusee.statut, refusee.code]).toEqual([401, 'WEBHOOK_SIGNATURE_INVALID']);
      expect(recus.map((r) => [r.url, r.corps])).toEqual([
        [CHEMIN_WEBHOOK_WAVE, corps],
        [CHEMIN_WEBHOOK_WAVE, corps],
      ]);
      expect(recus[0]?.entetes['wave-signature']).toBe(signature);
      expect(recus[0]?.entetes['authorization']).toBeUndefined();
      const garde = JSON.stringify(journal);
      expect(garde.includes(SECRET)).toBe(false);
      expect(garde.includes(signature.split('v1=')[1] as string)).toBe(false);
    });
  });
});
