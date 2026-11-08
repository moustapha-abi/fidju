import { DOCUMENT } from '@angular/common';
import { DestroyRef, inject, Injectable, InjectionToken, signal } from '@angular/core';
import { Observable, Subject, Subscription } from 'rxjs';

import { APP_LOCATION } from '../auth/app-location';
import { AuthService } from '../auth/auth.service';
import { BackofficeRole } from '../auth/roles';
import {
  realtimeUrl,
  STOMP_CLIENT_FACTORY,
  StompClientLike,
  StompSubscriptionLike,
} from './stomp-client';

/** Courses en direct du back-office (`docs/api/websocket.md`, section 3.2). */
export const FLEET_RIDES_TOPIC = '/topic/fleet/rides';

/**
 * Rôles admis à s'abonner, par destination : ceux que le cœur accepte (`StompAccessInterceptor`,
 * PR #241). `ADMIN` n'est pas admis sur `/topic/fleet/rides` : le cœur le refuse (`FORBIDDEN`,
 * puis fermeture), comme il refuse `listRides` et `getRide` à ce rôle. Sans rôle admis pour aucune
 * destination demandée, le service n'ouvre aucune connexion. Ce n'est qu'un confort : le cœur
 * reste la seule garantie.
 */
export const REALTIME_DESTINATION_ROLES: Readonly<Record<string, readonly BackofficeRole[]>> = {
  [FLEET_RIDES_TOPIC]: ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'],
};

/**
 * Mode des mises à jour, vu des pages :
 * - `pending` : première connexion en cours (la page garde son repli tant qu'il n'y a pas mieux) ;
 * - `live` : session ouverte et abonnée, les changements sont poussés ;
 * - `fallback` : pas de session depuis plus de `downGraceMs`, refus du serveur, ou aucun rôle admis.
 */
export type RealtimeMode = 'pending' | 'live' | 'fallback';

/** Enveloppe commune des messages (`websocket.md`, section 2). */
export interface RealtimeEnvelope {
  readonly type: string;
  readonly messageId: string;
  readonly sentAt: string;
  readonly data: Record<string, unknown>;
}

/** Délais de reconnexion (valeurs de configuration de l'application, `websocket.md`, section 5). */
export interface RealtimeTiming {
  /** Délai avant la première nouvelle tentative, en millisecondes ; il double ensuite. */
  readonly firstRetryMs: number;
  /** Plafond du délai entre deux tentatives, en millisecondes. */
  readonly maxRetryMs: number;
  /**
   * Coupure tolérée avant de passer en mode `fallback`, en millisecondes : une reconnexion rapide
   * (fin de validité du jeton, `TOKEN_EXPIRED`) ne fait pas basculer l'affichage.
   */
  readonly downGraceMs: number;
  /** Tirage dans [0, 1) de la part aléatoire du délai (remplacé dans les tests). */
  readonly random: () => number;
}

export const REALTIME_TIMING = new InjectionToken<RealtimeTiming>('REALTIME_TIMING', {
  providedIn: 'root',
  factory: () => ({
    firstRetryMs: 1_000,
    maxRetryMs: 30_000,
    downGraceMs: 5_000,
    random: Math.random,
  }),
});

/** Nombre d'identifiants de messages gardés pour écarter un doublon (règle 1 de la section 2). */
const SEEN_MESSAGES_LIMIT = 500;

/**
 * Codes de refus du cœur après lesquels aucune nouvelle tentative n'est faite : un nouvel essai
 * reçoit le même refus (`websocket.md`, sections 1, 4 et 5). La page reste en repli.
 */
const FINAL_REFUSALS = new Set([
  'FORBIDDEN',
  'ACCOUNT_DISABLED',
  'TABLET_IDENTITY_REQUIRED',
  'TABLET_REVOKED',
]);

/** Refus `UNAUTHENTICATED` consécutifs, jeton relu à chaque fois, avant d'abandonner. */
const UNAUTHENTICATED_LIMIT = 2;

type Listener = (message: RealtimeEnvelope) => void;

/**
 * Connexion STOMP du back-office au cœur (`docs/api/websocket.md`) : une seule session pour toutes
 * les pages, ouverte au premier abonnement et fermée au dernier désabonnement.
 *
 * - **Adresse** : `/ws` sur l'origine de la page (`wss://` en HTTPS), WebSocket natif, STOMP 1.2,
 *   battements de cœur 10 s / 10 s.
 * - **Jeton** : jeton d'accès du service d'authentification, relu à chaque tentative et posé dans
 *   la trame `CONNECT` (`Authorization: Bearer …`), jamais dans l'URL.
 * - **Reconnexion** : délai croissant (double à chaque échec) avec une part aléatoire, plafonné ;
 *   tentative immédiate au retour du réseau (`online`). `TOKEN_EXPIRED` : nouveau `CONNECT` aussitôt
 *   avec le jeton du moment (renouvelé 30 s avant l'expiration par le client OIDC), puis délai
 *   croissant si le refus se répète. `UNAUTHENTICATED` deux fois de suite, `FORBIDDEN`,
 *   `ACCOUNT_DISABLED` : plus de tentative tant que la page reste ouverte.
 * - **Messages** : enveloppe vérifiée, doublons écartés par `messageId` ; un corps illisible est
 *   ignoré. Rien n'est écrit dans la console : ni jeton, ni trame, ni contenu.
 */
@Injectable({ providedIn: 'root' })
export class RealtimeService {
  private readonly auth = inject(AuthService);
  private readonly factory = inject(STOMP_CLIENT_FACTORY);
  private readonly timing = inject(REALTIME_TIMING);
  private readonly url = realtimeUrl(inject(APP_LOCATION).origin);

  private readonly modeState = signal<RealtimeMode>('pending');
  /** Mode des mises à jour (voir `RealtimeMode`). */
  readonly mode = this.modeState.asReadonly();

  private readonly sessions = new Subject<void>();
  /**
   * Émet à chaque session ouverte et abonnée : première connexion et chaque reconnexion. Les pages
   * y relisent leurs données par REST (resynchronisation, section 5, étape 5).
   */
  readonly connected: Observable<void> = this.sessions.asObservable();

  private readonly listeners = new Map<string, Set<Listener>>();
  private readonly subscriptions = new Map<string, StompSubscriptionLike>();
  private readonly seen = new Set<string>();

  private client: StompClientLike | null = null;
  /** Trame `CONNECTED` reçue pour le client en cours. */
  private session = false;
  private tokenRequest?: Subscription;
  /** Numéro de la tentative en cours : les rappels d'une tentative abandonnée sont ignorés. */
  private generation = 0;
  /** Tentative en cours (lecture du jeton ou client lancé), session ouverte ou attente. */
  private running = false;
  private retryTimer: ReturnType<typeof setTimeout> | undefined;
  private graceTimer: ReturnType<typeof setTimeout> | undefined;
  private failures = 0;
  private unauthenticated = 0;
  /** Une reconnexion immédiate après `TOKEN_EXPIRED` a déjà été tentée, sans session depuis. */
  private expiredRetried = false;
  private refused = false;

  constructor() {
    const view = inject(DOCUMENT).defaultView;
    const online = () => this.retryNow();
    view?.addEventListener('online', online);
    inject(DestroyRef).onDestroy(() => {
      view?.removeEventListener('online', online);
      this.shutdown();
    });
  }

  /**
   * Messages d'une destination. La connexion s'ouvre au premier abonné et se ferme au départ du
   * dernier. Sans rôle admis pour la destination, rien n'est reçu et aucune connexion n'est ouverte.
   */
  watch(destination: string): Observable<RealtimeEnvelope> {
    return new Observable<RealtimeEnvelope>((subscriber) => {
      const listener: Listener = (message) => subscriber.next(message);
      let set = this.listeners.get(destination);
      if (!set) {
        set = new Set();
        this.listeners.set(destination, set);
      }
      set.add(listener);
      this.start();
      if (this.allowed(destination)) {
        this.subscribeTo(destination);
      }
      return () => {
        const current = this.listeners.get(destination);
        current?.delete(listener);
        if (current && current.size === 0) {
          this.listeners.delete(destination);
          this.subscriptions.get(destination)?.unsubscribe();
          this.subscriptions.delete(destination);
        }
        if (this.listeners.size === 0) {
          this.shutdown();
        }
      };
    });
  }

  private allowed(destination: string): boolean {
    return this.auth.hasAnyRole(REALTIME_DESTINATION_ROLES[destination] ?? []);
  }

  private wanted(): string[] {
    return Array.from(this.listeners.keys()).filter((destination) => this.allowed(destination));
  }

  /** Première ouverture : sans destination admise, mode `fallback` et aucune connexion. */
  private start(): void {
    if (this.wanted().length === 0) {
      if (!this.running) {
        this.modeState.set('fallback');
      }
      return;
    }
    if (this.running || this.refused) {
      return;
    }
    this.running = true;
    this.modeState.set('pending');
    this.startGrace();
    this.open();
  }

  /** Une tentative : jeton relu, puis nouveau client STOMP. */
  private open(): void {
    this.retryTimer = undefined;
    const attempt = ++this.generation;
    this.tokenRequest?.unsubscribe();
    this.tokenRequest = this.auth.accessToken().subscribe({
      next: (token) => {
        if (attempt !== this.generation) {
          return;
        }
        if (!token || this.auth.status() !== 'authenticated') {
          this.retryLater();
          return;
        }
        this.launch(attempt, token);
      },
      error: () => {
        if (attempt === this.generation) {
          this.retryLater();
        }
      },
    });
  }

  private launch(attempt: number, accessToken: string): void {
    let refusal: string | null = null;
    const client = this.factory({
      url: this.url,
      accessToken,
      onConnected: () => {
        if (attempt === this.generation) {
          this.sessionOpened();
        }
      },
      onRefused: (code) => {
        refusal = code;
      },
      onClosed: () => {
        if (attempt === this.generation) {
          this.closed(refusal);
        }
      },
    });
    this.client = client;
    client.activate();
  }

  private sessionOpened(): void {
    this.session = true;
    this.failures = 0;
    this.unauthenticated = 0;
    this.expiredRetried = false;
    this.subscriptions.clear();
    for (const destination of this.wanted()) {
      this.subscribeTo(destination);
    }
    this.clearGrace();
    this.modeState.set('live');
    this.sessions.next();
  }

  private subscribeTo(destination: string): void {
    if (!this.client || !this.session || this.subscriptions.has(destination)) {
      return;
    }
    this.subscriptions.set(
      destination,
      this.client.subscribe(destination, (body) => this.deliver(destination, body)),
    );
  }

  private deliver(destination: string, body: string): void {
    const message = parseEnvelope(body);
    if (!message || this.seen.has(message.messageId)) {
      return;
    }
    this.seen.add(message.messageId);
    if (this.seen.size > SEEN_MESSAGES_LIMIT) {
      const oldest = this.seen.values().next().value;
      if (oldest !== undefined) {
        this.seen.delete(oldest);
      }
    }
    for (const listener of Array.from(this.listeners.get(destination) ?? [])) {
      listener(message);
    }
  }

  /** WebSocket fermé : nouvelle tentative selon le code reçu dans la trame `ERROR`. */
  private closed(code: string | null): void {
    this.session = false;
    this.client?.deactivate();
    this.client = null;
    this.subscriptions.clear();
    if (this.modeState() === 'live') {
      this.startGrace();
    }
    if (code !== null && FINAL_REFUSALS.has(code)) {
      this.refuse();
      return;
    }
    if (code === 'UNAUTHENTICATED') {
      this.unauthenticated += 1;
      if (this.unauthenticated >= UNAUTHENTICATED_LIMIT) {
        this.refuse();
        return;
      }
    }
    if (code === 'TOKEN_EXPIRED' && !this.expiredRetried) {
      this.expiredRetried = true;
      this.open();
      return;
    }
    this.retryLater();
  }

  /** Refus définitif : repli tout de suite, plus de tentative tant que la page reste ouverte. */
  private refuse(): void {
    this.refused = true;
    this.running = false;
    this.generation += 1;
    this.clearGrace();
    this.clearRetry();
    this.modeState.set('fallback');
  }

  /** Délai croissant avec une part aléatoire : entre la moitié et la totalité du palier. */
  private retryLater(): void {
    const step = Math.min(this.timing.maxRetryMs, this.timing.firstRetryMs * 2 ** this.failures);
    const delay = Math.round(step / 2 + (this.timing.random() * step) / 2);
    this.failures += 1;
    this.clearRetry();
    this.retryTimer = setTimeout(() => this.open(), delay);
  }

  /** Retour du réseau : la tentative en attente part aussitôt. */
  private retryNow(): void {
    if (this.retryTimer !== undefined) {
      this.clearRetry();
      this.open();
    }
  }

  private startGrace(): void {
    if (this.graceTimer !== undefined) {
      return;
    }
    this.graceTimer = setTimeout(() => {
      this.graceTimer = undefined;
      this.modeState.set('fallback');
    }, this.timing.downGraceMs);
  }

  private clearGrace(): void {
    if (this.graceTimer !== undefined) {
      clearTimeout(this.graceTimer);
      this.graceTimer = undefined;
    }
  }

  private clearRetry(): void {
    if (this.retryTimer !== undefined) {
      clearTimeout(this.retryTimer);
      this.retryTimer = undefined;
    }
  }

  /** Plus aucun abonné : session fermée, minuteurs arrêtés, état remis à zéro. */
  private shutdown(): void {
    this.generation += 1;
    this.session = false;
    this.tokenRequest?.unsubscribe();
    this.tokenRequest = undefined;
    this.client?.deactivate();
    this.client = null;
    this.subscriptions.clear();
    this.clearRetry();
    this.clearGrace();
    this.running = false;
    this.refused = false;
    this.failures = 0;
    this.unauthenticated = 0;
    this.expiredRetried = false;
    this.modeState.set('pending');
  }
}

/** Enveloppe de la section 2, ou `null` si le corps n'en est pas une. */
export function parseEnvelope(body: string): RealtimeEnvelope | null {
  let value: unknown;
  try {
    value = JSON.parse(body);
  } catch {
    return null;
  }
  if (value === null || typeof value !== 'object') {
    return null;
  }
  const { type, messageId, sentAt, data } = value as Record<string, unknown>;
  if (
    typeof type !== 'string' ||
    typeof messageId !== 'string' ||
    messageId === '' ||
    typeof sentAt !== 'string' ||
    data === null ||
    typeof data !== 'object' ||
    Array.isArray(data)
  ) {
    return null;
  }
  return { type, messageId, sentAt, data: data as Record<string, unknown> };
}
