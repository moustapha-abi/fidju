import { InjectionToken } from '@angular/core';
import { Client } from '@stomp/stompjs';

/** Battements de cœur STOMP, en millisecondes : valeurs du cœur (`realtime.heartbeat`, 10 s et 10 s). */
export const STOMP_HEARTBEAT_MS = 10_000;

/** Délai d'établissement d'une connexion au-delà duquel la tentative est abandonnée, en millisecondes. */
export const STOMP_CONNECTION_TIMEOUT_MS = 10_000;

/** Options d'une tentative de connexion : une tentative, un client, un jeton. */
export interface StompClientOptions {
  /** Adresse `ws://…/ws` ou `wss://…/ws`, sans aucun paramètre (jamais le jeton dans l'URL). */
  readonly url: string;
  /** Jeton d'accès, posé dans l'en-tête `Authorization` de la trame `CONNECT` seulement. */
  readonly accessToken: string;
  /** Trame `CONNECTED` reçue : la session est ouverte. */
  readonly onConnected: () => void;
  /** Trame `ERROR` : code de l'en-tête `message` (`TOKEN_EXPIRED`, `FORBIDDEN`…), ou `null`. */
  readonly onRefused: (code: string | null) => void;
  /** WebSocket fermé, pour quelque raison que ce soit (refus, coupure, battements perdus). */
  readonly onClosed: () => void;
}

/** Abonnement à une destination. */
export interface StompSubscriptionLike {
  unsubscribe(): void;
}

/** Ce que le service temps réel utilise d'un client STOMP : de quoi le simuler dans les tests. */
export interface StompClientLike {
  activate(): void;
  deactivate(): void;
  /** `body` : corps texte de la trame `MESSAGE`. */
  subscribe(destination: string, onMessage: (body: string) => void): StompSubscriptionLike;
}

export type StompClientFactory = (options: StompClientOptions) => StompClientLike;

/**
 * Client STOMP de `@stomp/stompjs`, une instance par tentative : aucune reconnexion automatique de
 * la bibliothèque (`reconnectDelay: 0`), le service temps réel la mène lui-même avec un jeton frais.
 * Journal de la bibliothèque coupé (`debug` vide) : ni trame, ni jeton, ni contenu dans la console.
 */
export function stompjsClientFactory(options: StompClientOptions): StompClientLike {
  const client = new Client({
    brokerURL: options.url,
    connectHeaders: { Authorization: `Bearer ${options.accessToken}` },
    heartbeatIncoming: STOMP_HEARTBEAT_MS,
    heartbeatOutgoing: STOMP_HEARTBEAT_MS,
    connectionTimeout: STOMP_CONNECTION_TIMEOUT_MS,
    reconnectDelay: 0,
    discardWebsocketOnCommFailure: true,
    debug: () => undefined,
    onConnect: () => options.onConnected(),
    onStompError: (frame) => options.onRefused(frame.headers['message'] ?? null),
    onWebSocketClose: () => options.onClosed(),
  });
  return {
    activate: () => client.activate(),
    deactivate: () => void client.deactivate().catch(() => undefined),
    subscribe: (destination, onMessage) =>
      client.subscribe(destination, (message) => {
        // Une exception du rappel remonterait à la bibliothèque, qui l'écrit dans la console avec
        // la trame : elle est arrêtée ici, sans aucun journal, et la session reste ouverte.
        try {
          onMessage(message.body);
        } catch {
          // Ignorée : aucun journal.
        }
      }),
  };
}

/** Fabrique des clients STOMP ; les tests la remplacent par un faux client, sans réseau. */
export const STOMP_CLIENT_FACTORY = new InjectionToken<StompClientFactory>('STOMP_CLIENT_FACTORY', {
  providedIn: 'root',
  factory: () => stompjsClientFactory,
});

/**
 * Adresse du point de connexion `/ws` sur l'origine de la page : `wss://` en HTTPS (recette,
 * production), `ws://` en HTTP (poste de développement, relayé par `proxy.conf.json`).
 */
export function realtimeUrl(origin: string): string {
  return `${origin.replace(/^http/, 'ws')}/ws`;
}
