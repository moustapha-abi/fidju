import { createHmac } from 'node:crypto';
import { codeProbleme } from './api';
import { lireConfig, type Config } from './config';
import { exigerPileLocale } from './positions';

/**
 * Notification serveur de Wave jouée par les scénarios (`receiveWaveWebhook`, L1-PAY-02), sur la pile de développement
 * seulement, avec le secret d'essai (`waveWebhookSecret`).
 *
 * Le format (en-tête `Wave-Signature: t=<secondes>,v1=<hex>`, HMAC-SHA256 de l'horodatage suivi du corps brut, noms des
 * champs) est **celui que le cœur suppose** (`backend/README.md`, « Notification serveur de Wave ») : il n'est pas
 * prouvé contre Wave réel (compte marchand non ouvert, L0-H3, #12).
 *
 * Le secret ne sert qu'à calculer la signature : ni lui ni la signature ne sont gardés dans les échanges rendus, et
 * aucun message d'erreur ne les porte.
 */

export const CHEMIN_WEBHOOK_WAVE = '/api/v1/payments/webhooks/wave';
export const EN_TETE_SIGNATURE_WAVE = 'Wave-Signature';

/** Valeur de l'en-tête de signature pour ce corps brut, à l'horodatage donné (secondes depuis 1970). */
export function signatureWave(corps: string, secret: string, horodatage: number = Math.floor(Date.now() / 1000)): string {
  // Le cœur retire les blancs autour du secret configuré : même règle ici.
  const v1 = createHmac('sha256', secret.trim()).update(`${horodatage}${corps}`, 'utf8').digest('hex');
  return `t=${horodatage},v1=${v1}`;
}

export interface SuccesWave {
  /** Identifiant de l'événement : la clé du traitement unique. */
  evenement: string;
  /** Référence de la session (`Payment.providerReference`). */
  session: string;
  montantXof: number;
  transaction: string;
  /** Champs fictifs sur le payeur, que le cœur ne doit ni lire, ni garder, ni rendre. */
  payeur?: Record<string, string>;
}

/** Corps brut d'un succès de paiement, au format supposé par le cœur. */
export function corpsSuccesWave(succes: SuccesWave): string {
  return JSON.stringify({
    id: succes.evenement,
    type: 'checkout.session.completed',
    data: {
      id: succes.session,
      payment_status: 'succeeded',
      amount: String(succes.montantXof),
      currency: 'XOF',
      transaction_id: succes.transaction,
      ...(succes.payeur ?? {}),
    },
  });
}

export interface EchecWave {
  /** Identifiant de l'événement : la clé du traitement unique. */
  evenement: string;
  /** Référence de la session (`Payment.providerReference`). */
  session: string;
  /** Code de `last_payment_error` (liste du cœur, `backend/README.md`), rendu dans `Payment.failureReason`. */
  code: string;
}

/** Corps brut d'un échec de paiement (`checkout.session.payment_failed`), au format supposé par le cœur. */
export function corpsEchecWave(echec: EchecWave): string {
  return JSON.stringify({
    id: echec.evenement,
    type: 'checkout.session.payment_failed',
    data: { id: echec.session, last_payment_error: { code: echec.code } },
  });
}

/** Échange avec `receiveWaveWebhook`, joint en preuve (JRN-WAVE) : sans l'en-tête de signature. */
export interface EchangeWave {
  horodatage: string;
  signature: 'absente' | 'présente (non recopiée)';
  corpsRequete: string;
  statut: number;
  corpsReponse: unknown;
}

export interface ReponseWave {
  statut: number;
  corps: { received?: boolean; duplicate?: boolean; code?: string };
  code: string | undefined;
}

/**
 * Envoie le corps tel quel (la signature porte sur ses octets), sans jeton, avec la signature donnée ou sans en-tête de
 * signature (`undefined`). L'échange est ajouté à `journal`.
 */
export async function envoyerNotificationWave(
  corps: string,
  signature: string | undefined,
  journal: EchangeWave[],
  config: Pick<Config, 'apiUrl' | 'keycloakUrl'> = lireConfig(),
): Promise<ReponseWave> {
  // Une notification acceptée écrit un paiement : pile de développement seulement.
  exigerPileLocale(config);
  const reponse = await fetch(`${config.apiUrl}${CHEMIN_WEBHOOK_WAVE}`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...(signature === undefined ? {} : { [EN_TETE_SIGNATURE_WAVE]: signature }),
    },
    body: corps,
  });
  const texte = await reponse.text();
  let lu: unknown = texte;
  try {
    lu = JSON.parse(texte);
  } catch {
    // Corps non JSON : gardé tel quel pour le diagnostic.
  }
  journal.push({
    horodatage: new Date().toISOString(),
    signature: signature === undefined ? 'absente' : 'présente (non recopiée)',
    corpsRequete: corps,
    statut: reponse.status,
    corpsReponse: lu,
  });
  return {
    statut: reponse.status,
    corps: (lu && typeof lu === 'object' ? lu : {}) as ReponseWave['corps'],
    code: reponse.ok ? undefined : codeProbleme(lu),
  };
}
