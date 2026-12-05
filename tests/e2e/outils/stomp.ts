import { Client, type IFrame, type IStompSocket } from '@stomp/stompjs';
import WebSocket from 'ws';
import { attendreJusqua, pause } from './attente';
import { lireConfig } from './config';

/** Message du serveur, déjà décodé selon l'enveloppe de `docs/api/websocket.md`, section 2. */
export interface MessageTempsReel {
  destination: string;
  /** Instant de réception par le client de test (ISO 8601, UTC). */
  recuA: string;
  type: string;
  messageId: string;
  sentAt: string;
  data: Record<string, unknown>;
}

/** Trame `ERROR` reçue : `message` porte le code du contrat (`FORBIDDEN`, `UNAUTHENTICATED`, ...). */
export interface TrameErreur {
  recuA: string;
  message: string;
  entetes: Record<string, string>;
}

export class ErreurStomp extends Error {
  constructor(
    readonly code: string,
    readonly entetes: Record<string, string>,
  ) {
    super(`Trame STOMP ERROR : ${code}`);
    this.name = 'ErreurStomp';
  }
}

/** Décode le corps d'un message STOMP au format d'enveloppe commun. Lève une erreur si ce n'est pas du JSON. */
export function decoderMessage(destination: string, corps: string, recuA = new Date().toISOString()): MessageTempsReel {
  const brut = JSON.parse(corps) as Record<string, unknown>;
  return {
    destination,
    recuA,
    type: String(brut['type'] ?? ''),
    messageId: String(brut['messageId'] ?? ''),
    sentAt: String(brut['sentAt'] ?? ''),
    data: (brut['data'] ?? {}) as Record<string, unknown>,
  };
}

/**
 * Session STOMP sur le WebSocket natif `/ws` du cœur (STOMP 1.2, sans repli SockJS, `docs/api/websocket.md`, section
 * 1). Le jeton est présenté dans l'en-tête `Authorization` de la trame `CONNECT`, jamais dans l'adresse. Les clients ne
 * font que s'abonner : aucune méthode d'envoi n'est offerte.
 */
export class SessionStomp {
  readonly messages: MessageTempsReel[] = [];
  readonly erreurs: TrameErreur[] = [];
  private fermee = false;

  private constructor(private readonly client: Client) {}

  /**
   * Ouvre la session. Lève `ErreurStomp` si le serveur répond `ERROR` au `CONNECT` (jeton refusé), ou une erreur
   * ordinaire si la connexion ne s'établit pas dans le délai.
   */
  static ouvrir(
    jeton: string,
    options: { wsUrl?: string; delaiMs?: number } = {},
  ): Promise<SessionStomp> {
    const url = options.wsUrl ?? lireConfig().wsUrl;
    const delaiMs = options.delaiMs ?? 10_000;
    return new Promise<SessionStomp>((resolve, reject) => {
      let session: SessionStomp | undefined;
      let connecte = false;
      const client = new Client({
        // Sous-protocole STOMP 1.2 demandé explicitement ; `ws` ne pose pas d'en-tête Origin, comme une app mobile.
        webSocketFactory: () => new WebSocket(url, ['v12.stomp']) as unknown as IStompSocket,
        connectHeaders: { Authorization: `Bearer ${jeton}` },
        reconnectDelay: 0,
        heartbeatIncoming: 0,
        heartbeatOutgoing: 0,
        connectionTimeout: delaiMs,
        onConnect: () => {
          connecte = true;
          resolve(session as SessionStomp);
        },
        onStompError: (trame: IFrame) => {
          const erreur = {
            recuA: new Date().toISOString(),
            message: trame.headers['message'] ?? '',
            entetes: { ...trame.headers },
          };
          if (session) {
            session.erreurs.push(erreur);
          }
          if (!connecte) {
            reject(new ErreurStomp(erreur.message, erreur.entetes));
          }
        },
        onWebSocketError: (evenement) => {
          if (!connecte) {
            reject(new Error(`Connexion WebSocket impossible vers ${url} : ${String((evenement as { message?: string }).message ?? evenement)}`));
          }
        },
        onWebSocketClose: () => {
          if (!connecte) {
            reject(new Error(`WebSocket fermé avant la fin du CONNECT vers ${url}.`));
          }
        },
      });
      session = new SessionStomp(client);
      client.activate();
    });
  }

  /**
   * Abonne la session à une destination ; chaque message reçu est ajouté à `messages`.
   *
   * Le cœur n'accuse pas réception d'un `SUBSCRIBE` accepté (le courtier simple de Spring ne répond pas : seul un refus
   * produit une trame `ERROR`). Pour qu'un message publié juste après ne soit pas perdu, la méthode laisse
   * `stabilisationMs` au serveur pour enregistrer l'abonnement avant de rendre la main. Un refus arrive pendant ce
   * délai ou juste après : il se lit par `attendreErreur`.
   */
  async abonner(destination: string, stabilisationMs = 750): Promise<void> {
    this.client.subscribe(destination, (message) => {
      try {
        this.messages.push(decoderMessage(destination, message.body));
      } catch {
        // Un corps qui n'est pas du JSON est un écart au contrat : on le garde visible pour le diagnostic.
        this.messages.push({
          destination,
          recuA: new Date().toISOString(),
          type: 'CORPS_ILLISIBLE',
          messageId: '',
          sentAt: '',
          data: { corps: message.body },
        });
      }
    });
    await pause(stabilisationMs);
  }

  /** Attend un message qui satisfait `predicat` (les messages déjà reçus comptent). */
  attendreMessage(
    description: string,
    predicat: (message: MessageTempsReel) => boolean,
    delaiMs = 10_000,
  ): Promise<MessageTempsReel> {
    return attendreJusqua(description, () => this.messages.find(predicat), { delaiMs, intervalleMs: 50 });
  }

  /** Attend la première trame `ERROR` reçue sur cette session. */
  attendreErreur(delaiMs = 10_000): Promise<TrameErreur> {
    return attendreJusqua('une trame STOMP ERROR', () => this.erreurs[0], { delaiMs, intervalleMs: 50 });
  }

  async fermer(): Promise<void> {
    if (this.fermee) {
      return;
    }
    this.fermee = true;
    try {
      await this.client.deactivate({ force: true });
    } catch {
      // Fermeture au mieux : la session a pu être fermée par le serveur après une trame ERROR.
    }
  }
}
