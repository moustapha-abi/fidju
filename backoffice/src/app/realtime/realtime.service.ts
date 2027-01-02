import { DOCUMENT } from '@angular/common';
import {
  computed,
  DestroyRef,
  inject,
  Injectable,
  InjectionToken,
  Signal,
  signal,
} from '@angular/core';
import { Observable, Subject, Subscription } from 'rxjs';

import { APP_LOCATION } from '../auth/app-location';
import { AuthService } from '../auth/auth.service';
import { BACKOFFICE_ROLES, BackofficeRole } from '../auth/roles';
import {
  realtimeUrl,
  STOMP_CLIENT_FACTORY,
  StompClientLike,
  StompSubscriptionLike,
} from './stomp-client';

/** Courses en direct du back-office (`docs/api/websocket.md`, section 3.2). */
export const FLEET_RIDES_TOPIC = '/topic/fleet/rides';

/** Positions de la flotte, carte « Flotte en direct » (`docs/api/websocket.md`, section 3.1). */
export const FLEET_POSITIONS_TOPIC = '/topic/fleet/positions';

/**
 * Alertes du back-office : tablette silencieuse, sortie de zone, sécurité, entretien dû
 * (`docs/api/websocket.md`, section 3.3).
 */
export const ALERTS_TOPIC = '/topic/alerts';

/**
 * Alertes sur l'activité des chauffeurs, dont les actions gardées sur un téléphone
 * (`docs/api/websocket.md`, section 3.8) : gestionnaire de flotte seul.
 */
export const DRIVER_ACTIVITY_TOPIC = '/topic/alerts/driver-activity';

/**
 * Alertes du dossier chauffeur, permis bientôt expiré (`docs/api/websocket.md`, section 3.7) :
 * gestionnaire de flotte et administrateur.
 */
export const DRIVER_RECORDS_TOPIC = '/topic/alerts/driver-records';

/**
 * Alertes du support : remboursements à vérifier et paiements à rapprocher
 * (`docs/api/websocket.md`, section 3.9) : support seul.
 */
export const ALERT_REFUNDS_TOPIC = '/topic/alerts/refunds';

/**
 * Rôles admis à s'abonner, par destination (`docs/api/websocket.md`, section 4) : ceux que le cœur
 * accepte (`StompAccessInterceptor`, PR #241). `ADMIN` n'est pas admis sur `/topic/fleet/rides` :
 * le cœur le refuse (`FORBIDDEN`, puis fermeture), comme il refuse `listRides` et `getRide` à ce
 * rôle. `/topic/fleet/positions` est ouvert à tout le back-office, comme `listLatestVehiclePositions`
 * (ADR 0043 et 0044, constat C5). `/topic/alerts` l'est aussi, comme `listAlerts` (section 3.3,
 * PR #259). Sans rôle admis pour aucune destination demandée, le service n'ouvre aucune connexion. Ce n'est qu'un confort : le cœur reste la seule garantie.
 */
export const REALTIME_DESTINATION_ROLES: Readonly<Record<string, readonly BackofficeRole[]>> = {
  [FLEET_RIDES_TOPIC]: ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'],
  [FLEET_POSITIONS_TOPIC]: BACKOFFICE_ROLES,
  [ALERTS_TOPIC]: BACKOFFICE_ROLES,
  [DRIVER_ACTIVITY_TOPIC]: ['FLEET_MANAGER'],
  [DRIVER_RECORDS_TOPIC]: ['FLEET_MANAGER', 'ADMIN'],
  [ALERT_REFUNDS_TOPIC]: ['SUPPORT'],
};

/**
 * Statut d'une course, pour le back-office (`docs/api/websocket.md`, sections 3.4 et 4) :
 * `RIDE_STATUS_CHANGED` et `RIDE_UPDATED`, dans le même message que sur `/topic/fleet/rides`. Une
 * destination par course, suivie seulement tant que son détail est ouvert.
 */
export function rideStatusTopic(rideId: string): string {
  return `/topic/rides/${encodeURIComponent(rideId)}/status`;
}

const RIDE_STATUS_TOPIC = /^\/topic\/rides\/[^/]+\/status$/;

/**
 * Rôles admis sur `/topic/rides/{rideId}/status` au back-office (section 4) : comme `getRide`,
 * `ADMIN` est refusé (`FORBIDDEN`, puis fermeture de la session).
 */
export const RIDE_STATUS_ROLES: readonly BackofficeRole[] = [
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
];

function rolesOf(destination: string): readonly BackofficeRole[] {
  if (RIDE_STATUS_TOPIC.test(destination)) {
    return RIDE_STATUS_ROLES;
  }
  return REALTIME_DESTINATION_ROLES[destination] ?? [];
}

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
  /**
   * Délai au bout duquel un abonnement sans refus du serveur est tenu pour accepté, en
   * millisecondes. Tant qu'il court, aucun autre abonnement pas encore accepté n'est envoyé : un
   * refus (`FORBIDDEN`, qui ferme toute la session) désigne ainsi une seule destination.
   */
  readonly subscribeSettleMs: number;
  /** Tirage dans [0, 1) de la part aléatoire du délai (remplacé dans les tests). */
  readonly random: () => number;
}

export const REALTIME_TIMING = new InjectionToken<RealtimeTiming>('REALTIME_TIMING', {
  providedIn: 'root',
  factory: () => ({
    firstRetryMs: 1_000,
    maxRetryMs: 30_000,
    downGraceMs: 5_000,
    subscribeSettleMs: 3_000,
    random: Math.random,
  }),
});

/** Nombre d'identifiants de messages gardés pour écarter un doublon (règle 1 de la section 2). */
const SEEN_MESSAGES_LIMIT = 500;

/**
 * Codes de refus du cœur après lesquels aucune nouvelle tentative n'est faite : un nouvel essai
 * reçoit le même refus (`websocket.md`, sections 1, 4 et 5). La page reste en repli.
 * `ACCOUNT_DISABLED` a son propre traitement (jetons effacés, écran « compte désactivé »).
 */
const FINAL_REFUSALS = new Set(['FORBIDDEN', 'TABLET_IDENTITY_REQUIRED', 'TABLET_REVOKED']);

/**
 * Plafond de courses distinctes dont le refus d'abonnement est traité à part, jusqu'à l'arrêt du
 * service ; au-delà, un `FORBIDDEN` retrouve le comportement global (direct fermé). Côté
 * back-office, une course est bloquée dès son premier refus (cohérent avec `websocket.md`, section 4) :
 * ce plafond compte des courses refusées, pas des refus consécutifs d'une même destination, qui
 * relèvent du plafond de la section 5, étape 8. Les refus reçus pendant l'essai de 3 s entrent aussi
 * dans le compte. Valeur technique provisoire, à confirmer : aucune source du dépôt ne la fixe
 * (`websocket.md`, section 5, étape 8, parle d'un « nombre plafonné » en « valeur de configuration
 * des applications » sans le chiffrer). Ce n'est pas une règle métier.
 */
export const RIDE_REFUSALS_LIMIT = 5;

/** Refus `UNAUTHENTICATED` consécutifs, jeton relu à chaque fois, avant d'abandonner. */
const UNAUTHENTICATED_LIMIT = 2;

type Listener = (message: RealtimeEnvelope) => void;

/**
 * Connexion STOMP du back-office au cœur (`docs/api/websocket.md`) : une seule session pour toutes
 * les pages, ouverte au premier abonnement et fermée au dernier désabonnement.
 *
 * - **Refus d'un abonnement** : le cœur refuse un `SUBSCRIBE` par une trame `ERROR`
 *   (`message:FORBIDDEN`) et ferme toute la session (section 4). Pour qu'un refus ne coupe pas les
 *   autres destinations de la session (une page qui suit `/topic/fleet/positions`, une autre
 *   `/topic/fleet/rides`), une destination pas encore acceptée est abonnée seule : la suivante
 *   attend que `subscribeSettleMs` soit passé sans refus. Un `FORBIDDEN` reçu pendant cet essai
 *   désigne donc cette destination : elle n'est plus abonnée tant qu'elle reste suivie (son mode,
 *   `modeOf`, passe à `fallback` et la page reste en relecture), et la session reprend pour les
 *   autres, avec le délai croissant. Un `FORBIDDEN` arrivé après le délai (réseau lent) est attribué
 *   à une destination de course seulement si elle est la dernière abonnée, sans autre abonnement
 *   depuis, et si `RIDE_REFUSALS_LIMIT` destinations de course n'ont pas déjà été refusées. Tout
 *   autre `FORBIDDEN` (refus du `CONNECT`, destination de flotte ou d'alertes, refus non
 *   attribuable, plafond atteint) reste un refus définitif pour toute la session.
 * - **Adresse** : `/ws` sur l'origine de la page (`wss://` en HTTPS), WebSocket natif, STOMP 1.2,
 *   battements de cœur 10 s / 10 s.
 * - **Jeton** : jeton d'accès du service d'authentification, relu à chaque tentative et posé dans
 *   la trame `CONNECT` (`Authorization: Bearer …`), jamais dans l'URL.
 * - **Reconnexion** : délai croissant (double à chaque échec) avec une part aléatoire, plafonné ;
 *   tentative immédiate au retour du réseau (`online`).
 * - **`TOKEN_EXPIRED`** (rôles modifiés, jeton pas forcément expiré) : un nouveau jeton est demandé
 *   à Keycloak (`AuthService.renewAccessToken`), et le `CONNECT` part avec lui, jamais avec
 *   l'ancien ; puis délai croissant si le refus se répète. Si le renouvellement échoue, ou si le
 *   `CONNECT` qui suit reçoit `UNAUTHENTICATED`, plus de tentative : retour à l'écran de connexion.
 * - **`ACCOUNT_DISABLED`** : jetons effacés, écran « compte désactivé » (`AuthService.markAccountDisabled`),
 *   aucune reconnexion ni redirection automatique : la connexion ne repart qu'au clic.
 * - **Autres refus** : `UNAUTHENTICATED` deux fois de suite, `FORBIDDEN`, `TABLET_REVOKED`,
 *   `TABLET_IDENTITY_REQUIRED` : plus de tentative tant que la page reste ouverte.
 * - **Messages** : enveloppe vérifiée, doublons écartés par destination et `messageId` ; un corps illisible est
 *   ignoré. Rien n'est écrit dans la console : ni jeton, ni trame, ni contenu.
 */
@Injectable({ providedIn: 'root' })
export class RealtimeService {
  private readonly auth = inject(AuthService);
  private readonly factory = inject(STOMP_CLIENT_FACTORY);
  private readonly timing = inject(REALTIME_TIMING);
  private readonly url = realtimeUrl(inject(APP_LOCATION).origin);

  private readonly modeState = signal<RealtimeMode>('pending');
  /**
   * Mode de la session (voir `RealtimeMode`). Une page lit plutôt celui de sa destination
   * (`modeOf`), qui tient compte du rôle et d'un abonnement refusé.
   */
  readonly mode = this.modeState.asReadonly();

  private readonly sessions = new Subject<void>();
  /**
   * Émet à chaque session ouverte et abonnée : première connexion et chaque reconnexion. Une page
   * relit plutôt ses données à l'abonnement de sa destination (`connectedTo`), qui peut attendre
   * son tour dans la session (resynchronisation, section 5, étape 5).
   */
  readonly connected: Observable<void> = this.sessions.asObservable();

  private readonly listeners = new Map<string, Set<Listener>>();
  private readonly subscriptions = new Map<string, StompSubscriptionLike>();
  private readonly seen = new Set<string>();
  /** Sessions de chaque destination : émis après chaque abonnement à la destination. */
  private readonly destinationSessions = new Map<string, Subject<void>>();
  private readonly destinationModes = new Map<string, Signal<RealtimeMode>>();
  /**
   * Destinations abonnées dans la dernière session ouverte : encore comptées pendant le délai
   * toléré d'une coupure (`downGraceMs`), comme le mode de la session.
   */
  private readonly liveDestinations = new Set<string>();
  /** Destinations refusées par le serveur : plus abonnées tant qu'elles restent suivies. */
  private readonly blocked = new Set<string>();
  /** Destinations dont un abonnement a passé `subscribeSettleMs` sans refus. */
  private readonly accepted = new Set<string>();
  /** Destination abonnée à l'essai dans la session en cours (une seule à la fois). */
  private probing: string | null = null;
  /**
   * Destination de course tenue pour acceptée au délai (`subscribeSettleMs`) et seule abonnée
   * depuis : un `FORBIDDEN` tardif (réseau lent) ne peut venir que d'elle. Effacée dès qu'un autre
   * abonnement part, le refus n'étant plus attribuable.
   */
  private lastSettledRide: string | null = null;
  /**
   * Courses distinctes dont l'abonnement a été refusé, essai de 3 s compris, jusqu'à l'arrêt du
   * service (vidée au seul `shutdown`) : base du plafond `RIDE_REFUSALS_LIMIT`.
   */
  private readonly refusedRides = new Set<string>();
  private settleTimer: ReturnType<typeof setTimeout> | undefined;
  /** Relu par les modes des destinations : avance à chaque changement des ensembles ci-dessus. */
  private readonly destinationsChanged = signal(0);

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
  /** Le `CONNECT` en cours porte un jeton obtenu par renouvellement forcé (`TOKEN_EXPIRED`). */
  private connectRenewed = false;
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
          this.forget(destination);
        }
        if (this.listeners.size === 0) {
          this.shutdown();
        }
      };
    });
  }

  /**
   * Mode des mises à jour d'une destination, vu de la page qui la suit : `fallback` si le rôle n'y
   * est pas admis ou si le serveur en a refusé l'abonnement ; `pending` tant que l'abonnement attend
   * son tour dans une session ouverte ; sinon le mode de la session.
   */
  modeOf(destination: string): Signal<RealtimeMode> {
    let mode = this.destinationModes.get(destination);
    if (!mode) {
      mode = computed(() => {
        this.destinationsChanged();
        const session = this.modeState();
        if (!this.allowed(destination) || this.blocked.has(destination)) {
          return 'fallback';
        }
        if (session !== 'live') {
          return session;
        }
        return this.liveDestinations.has(destination) ? 'live' : 'pending';
      });
      this.destinationModes.set(destination, mode);
    }
    return mode;
  }

  /**
   * Émet après chaque abonnement à `destination` dans une session ouverte (première connexion et
   * chaque reconnexion) : la page y relit ses données par REST (section 5, étape 5), sans rien
   * manquer entre l'abonnement et la lecture.
   */
  connectedTo(destination: string): Observable<void> {
    return this.sessionsOf(destination).asObservable();
  }

  private sessionsOf(destination: string): Subject<void> {
    let sessions = this.destinationSessions.get(destination);
    if (!sessions) {
      sessions = new Subject<void>();
      this.destinationSessions.set(destination, sessions);
    }
    return sessions;
  }

  /** Plus aucun abonné pour `destination` : désabonnement, et son état est oublié. */
  private forget(destination: string): void {
    this.subscriptions.get(destination)?.unsubscribe();
    this.subscriptions.delete(destination);
    this.liveDestinations.delete(destination);
    this.blocked.delete(destination);
    this.accepted.delete(destination);
    if (this.lastSettledRide === destination) {
      this.lastSettledRide = null;
    }
    if (RIDE_STATUS_TOPIC.test(destination)) {
      // Une destination par course ouverte : son mode et ses sessions ne sont pas gardés.
      this.destinationModes.delete(destination);
      this.destinationSessions.delete(destination);
    }
    if (this.probing === destination) {
      // L'essai abandonné laisse la place à la destination suivante en attente.
      this.probing = null;
      this.clearSettle();
      this.subscribeWanted();
    }
    this.destinationsChanged.update((value) => value + 1);
  }

  private allowed(destination: string): boolean {
    return this.auth.hasAnyRole(rolesOf(destination));
  }

  /** Destinations suivies, admises pour le rôle et non refusées par le serveur. */
  private wanted(): string[] {
    return Array.from(this.listeners.keys()).filter(
      (destination) => this.allowed(destination) && !this.blocked.has(destination),
    );
  }

  private subscribeWanted(): void {
    for (const destination of this.wanted()) {
      this.subscribeTo(destination);
    }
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
        this.launch(attempt, token, false);
      },
      error: () => {
        if (attempt === this.generation) {
          this.retryLater();
        }
      },
    });
  }

  /**
   * Après `TOKEN_EXPIRED` : jeton renouvelé de force auprès de Keycloak, puis nouveau client. Un
   * renouvellement refusé ramène à l'écran de connexion, sans autre tentative.
   */
  private renewAndOpen(): void {
    this.retryTimer = undefined;
    const attempt = ++this.generation;
    this.tokenRequest?.unsubscribe();
    this.tokenRequest = this.auth.renewAccessToken().subscribe((token) => {
      if (attempt !== this.generation) {
        return;
      }
      if (!token) {
        this.refuse();
        this.auth.signInAgain();
        return;
      }
      this.launch(attempt, token, true);
    });
  }

  private launch(attempt: number, accessToken: string, renewed: boolean): void {
    this.connectRenewed = renewed;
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
    this.connectRenewed = false;
    this.subscriptions.clear();
    this.liveDestinations.clear();
    this.probing = null;
    this.lastSettledRide = null;
    this.clearSettle();
    this.clearGrace();
    this.modeState.set('live');
    this.subscribeWanted();
    this.destinationsChanged.update((value) => value + 1);
    this.sessions.next();
  }

  /**
   * Abonnement à `destination` dans la session ouverte. Une destination déjà acceptée est abonnée
   * aussitôt ; une autre l'est à l'essai, seule (`probing`), puis tenue pour acceptée au bout de
   * `subscribeSettleMs` sans refus ; la suivante attend son tour. Chaque abonnement est signalé à
   * la page (`connectedTo`), qui relit alors ses données.
   */
  private subscribeTo(destination: string): void {
    if (
      !this.client ||
      !this.session ||
      this.subscriptions.has(destination) ||
      this.blocked.has(destination)
    ) {
      return;
    }
    if (!this.accepted.has(destination)) {
      if (this.probing !== null) {
        return;
      }
      this.probing = destination;
      this.startSettle();
    }
    this.lastSettledRide = null;
    this.subscriptions.set(
      destination,
      this.client.subscribe(destination, (body) => this.deliver(destination, body)),
    );
    this.liveDestinations.add(destination);
    this.destinationsChanged.update((value) => value + 1);
    this.sessionsOf(destination).next();
  }

  private startSettle(): void {
    this.clearSettle();
    this.settleTimer = setTimeout(() => {
      this.settleTimer = undefined;
      if (this.probing !== null) {
        this.accepted.add(this.probing);
        this.lastSettledRide = RIDE_STATUS_TOPIC.test(this.probing) ? this.probing : null;
        this.probing = null;
      }
      this.subscribeWanted();
    }, this.timing.subscribeSettleMs);
  }

  private clearSettle(): void {
    if (this.settleTimer !== undefined) {
      clearTimeout(this.settleTimer);
      this.settleTimer = undefined;
    }
  }

  private deliver(destination: string, body: string): void {
    const message = parseEnvelope(body);
    // Doublon écarté par destination : le même événement porte le même `messageId` sur
    // `/topic/fleet/rides` et sur `/topic/rides/{rideId}/status` (section 3.4), et chaque page
    // suivie doit le recevoir.
    const key = `${destination}\n${message?.messageId ?? ''}`;
    if (!message || this.seen.has(key)) {
      return;
    }
    this.seen.add(key);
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
    let refusedProbe = code === 'FORBIDDEN' && this.session ? this.probing : null;
    if (
      refusedProbe === null &&
      code === 'FORBIDDEN' &&
      this.session &&
      this.lastSettledRide !== null &&
      this.refusedRides.size < RIDE_REFUSALS_LIMIT
    ) {
      // Refus tardif (réseau lent) de la dernière destination de course abonnée : elle seule est
      // écartée, dans la limite du plafond ; sinon le refus reste définitif pour la session.
      refusedProbe = this.lastSettledRide;
    }
    this.lastSettledRide = null;
    if (refusedProbe !== null && RIDE_STATUS_TOPIC.test(refusedProbe)) {
      this.refusedRides.add(refusedProbe);
    }
    this.session = false;
    this.client?.deactivate();
    this.client = null;
    this.subscriptions.clear();
    this.probing = null;
    this.clearSettle();
    if (this.modeState() === 'live') {
      this.startGrace();
    }
    if (refusedProbe !== null) {
      // Refus de l'abonnement à l'essai (section 4) : cette destination seule est écartée, la
      // session reprend pour les autres. Un nouvel essai recevrait le même refus.
      this.blocked.add(refusedProbe);
      this.liveDestinations.delete(refusedProbe);
      this.destinationsChanged.update((value) => value + 1);
      if (this.wanted().length === 0) {
        this.idle();
        return;
      }
      this.retryLater();
      return;
    }
    if (code === 'ACCOUNT_DISABLED') {
      this.refuse();
      this.auth.markAccountDisabled();
      return;
    }
    if (code !== null && FINAL_REFUSALS.has(code)) {
      this.refuse();
      return;
    }
    if (code === 'UNAUTHENTICATED' && this.connectRenewed) {
      // Jeton tout juste renouvelé et pourtant refusé : seule une nouvelle connexion y remédie.
      this.refuse();
      this.auth.signInAgain();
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
      this.renewAndOpen();
      return;
    }
    this.retryLater();
  }

  /** Refus définitif : repli tout de suite, plus de tentative tant que la page reste ouverte. */
  private refuse(): void {
    this.refused = true;
    this.idle();
  }

  /**
   * Plus aucune tentative : repli tout de suite. Sans `refused` (toutes les destinations suivies
   * ont été refusées une à une), une nouvelle destination suivie relance la connexion.
   */
  private idle(): void {
    this.running = false;
    this.generation += 1;
    this.clearGrace();
    this.clearRetry();
    this.clearSettle();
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
    this.liveDestinations.clear();
    this.blocked.clear();
    this.accepted.clear();
    this.refusedRides.clear();
    this.lastSettledRide = null;
    this.probing = null;
    this.clearSettle();
    this.clearRetry();
    this.clearGrace();
    this.running = false;
    this.refused = false;
    this.failures = 0;
    this.unauthenticated = 0;
    this.expiredRetried = false;
    this.connectRenewed = false;
    this.modeState.set('pending');
    this.destinationsChanged.update((value) => value + 1);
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
