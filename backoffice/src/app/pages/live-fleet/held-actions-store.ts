import { DestroyRef, inject, Injectable, signal } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { AlertApi } from '../../api/alert-api.service';
import { ACTIVE_ALERT_STATUSES, Alert, AlertType } from '../../api/alert.models';
import { ApiError, toApiError } from '../../api/problem';
import { BackofficeRole } from '../../auth/roles';
import { AlertFeed, applyAlert } from '../../realtime/alert-feed';
import {
  DRIVER_ACTIVITY_TOPIC,
  RealtimeEnvelope,
  RealtimeService,
} from '../../realtime/realtime.service';
import { LiveMessage } from '../../shared/live-message';
import { hasExpiredActions } from '../alert-acknowledgement/alert-acknowledgement';
import { driverName } from './live-fleet-format';

/**
 * Rôle qui lit et reçoit les alertes `HELD_DRIVER_ACTIONS` (`listAlerts`, `websocket.md` § 3.8).
 * Confort d'affichage : l'API et le courtier restent la seule garantie.
 */
export const HELD_ACTIONS_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER'];

export const HELD_ACTIONS_ALERT_TYPE: AlertType = 'HELD_DRIVER_ACTIONS';

export interface HeldActionsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  /** Alertes ouvertes ou prises en charge, de la plus récente à la plus ancienne. */
  readonly items: readonly Alert[];
  readonly error: ApiError | null;
}

/** Ligne visible qui dit pourquoi une carte a disparu : clé de traduction et paramètres. */
export interface ClosedLine {
  readonly id: string;
  readonly key: string;
  readonly params: Record<string, string>;
}

const INITIAL: HeldActionsState = { kind: 'loading', items: [], error: null };
const NO_PAYLOAD: ReadonlyMap<string, Alert> = new Map();

function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

function total(counts: Alert['expiredActions']): number {
  return (counts ?? []).reduce((sum, entry) => sum + entry.count, 0);
}

/** Ce qui est affiché d'une alerte : un changement de l'un d'eux change la carte. */
function content(alert: Alert): string {
  const counts = (list: Alert['heldActions']) =>
    (list ?? [])
      .map((entry) => `${entry.type}:${entry.count}`)
      .sort()
      .join();
  return [
    counts(alert.heldActions),
    counts(alert.expiredActions),
    alert.heldSince,
    alert.heldExpiresAt,
  ].join('|');
}

/**
 * Alertes « actions gardées sur un téléphone » (`HELD_DRIVER_ACTIONS`, L1-DRV-01, proposition 68)
 * de la « Flotte en direct », pour le gestionnaire de flotte. Fournie par l'écran et détruite avec
 * lui ; rien ne part tant que `start` n'est pas appelé.
 *
 * État initial par `listAlerts`, puis `/topic/alerts/driver-activity` : les nombres changent sur la
 * même carte, une alerte `RESOLVED` sort de la liste. Resynchronisation à chaque abonnement et
 * relecture au rythme de l'écran en repli, comme `FleetAlertsStore`.
 *
 * Fermeture d'une alerte : une ligne visible dit pourquoi (`closed`), jusqu'au changement suivant
 * de la liste. Une alerte remplacée après une suppression nouvelle (`RESOLVED` avec des actions
 * encore gardées, et nouvelle alerte) n'a pas de ligne : « ne garde plus aucune action » serait
 * faux.
 *
 * Annonces (`announcement`) : plaque seule, jamais le nom du chauffeur.
 */
@Injectable()
export class HeldActionsStore {
  private readonly api = inject(AlertApi);
  private readonly translate = inject(TranslateService);
  private readonly realtime = inject(RealtimeService);
  private readonly feed = new AlertFeed([HELD_ACTIONS_ALERT_TYPE]);
  private request?: Subscription;
  private liveSubscriptions: Subscription | undefined;
  private started = false;
  private silentRequest = false;
  private resyncDue = false;
  private resyncAfterRead = false;
  private sessionCount = 0;
  private readSession = 0;
  /** Phrases de l'annonce en attente d'écriture, une par alerte. */
  private readonly phrases = new Map<string, string>();
  private lastPhrase: string | null = null;

  private readonly current = signal<HeldActionsState>(INITIAL);
  private readonly lastRead = signal<Date | null>(null);
  private readonly failed = signal(false);
  private readonly closedLines = signal<readonly ClosedLine[]>([]);

  readonly state = this.current.asReadonly();
  readonly readAt = this.lastRead.asReadonly();
  readonly autoFailed = this.failed.asReadonly();
  readonly closed = this.closedLines.asReadonly();
  /** Texte déjà traduit de la zone polie du panneau. */
  readonly announcement = new LiveMessage<string>();
  readonly mode = this.realtime.modeOf(DRIVER_ACTIVITY_TOPIC);

  constructor() {
    inject(DestroyRef).onDestroy(() => this.stop());
  }

  /** Abonnement et première lecture ; sans effet si c'est déjà fait. */
  start(): void {
    if (this.started) {
      return;
    }
    this.started = true;
    this.openLive();
    this.load();
  }

  /** Désabonnement et mémoire vidée. */
  stop(): void {
    this.started = false;
    this.closeLive();
    this.request?.unsubscribe();
    this.announcement.cancel();
    this.announcement.set(null);
    this.closedLines.set([]);
    this.current.set(INITIAL);
    this.failed.set(false);
    this.resyncDue = false;
    this.resyncAfterRead = false;
    this.silentRequest = false;
  }

  /** Lecture par le gestionnaire (ouverture, « Réessayer ») : liste effacée pendant la lecture. */
  load(): void {
    this.silentRequest = false;
    this.resyncAfterRead = false;
    this.failed.set(false);
    this.closedLines.set([]);
    this.current.set(INITIAL);
    this.announcement.set(null);
    this.request?.unsubscribe();
    this.request = this.read().subscribe({
      next: (items) => {
        this.verified();
        this.loaded(items);
        this.readDone();
      },
      error: (failure: unknown) => {
        this.feed.endRead();
        this.fail(toApiError(failure));
        this.readDone();
      },
    });
  }

  /** Tour du minuteur de l'écran : en direct, seule une relecture due est faite. */
  poll(): void {
    if (
      !this.started ||
      (this.mode() === 'live' && !this.resyncDue && this.current().kind === 'loaded')
    ) {
      return;
    }
    this.refresh();
  }

  /** Relecture sans effacer la liste ; jamais après un refus d'accès. */
  refresh(force = false): void {
    const before = this.current();
    if (!this.started || before.kind === 'loading' || isAccessRefusal(before.error)) {
      return;
    }
    if (this.silentRequest && !force) {
      return;
    }
    this.silentRequest = true;
    this.request?.unsubscribe();
    this.request = this.read().subscribe({
      next: (response) => {
        this.silentRequest = false;
        this.verified();
        const recovered = this.failed();
        this.failed.set(false);
        const changed = this.loaded(response);
        if (recovered && !changed) {
          this.announcement.set(this.text('liveFleet.alerts.announce.recovered'));
        }
      },
      error: (failure: unknown) => {
        this.silentRequest = false;
        this.feed.endRead();
        const error = toApiError(failure);
        if (isAccessRefusal(error)) {
          this.fail(error);
          return;
        }
        if (this.current().kind === 'loaded' && !this.failed()) {
          this.failed.set(true);
          this.announcement.set(this.text('liveFleet.alerts.autoFailed'));
        }
      },
    });
  }

  /** Alerte rendue par `acknowledgeAlert` : appliquée sans attendre la relecture. */
  replace(alert: Alert): void {
    if (this.current().kind !== 'loaded') {
      return;
    }
    const retained = this.feed.remember(alert);
    if (retained) {
      this.apply(
        applyAlert(this.current().items, retained).items,
        new Map([[retained.id, retained]]),
      );
    }
  }

  /** Annonce d'une prise en charge ou d'un accusé qui laisse l'alerte affichée. */
  announceAcknowledged(alert: Alert): void {
    const key = hasExpiredActions(alert) ? 'accused' : 'handled';
    this.announcement.set(
      this.text(`liveFleet.held.announce.${key}`, { plate: this.plateOf(alert) }),
    );
  }

  plateOf(alert: Alert): string {
    return alert.vehicle?.plateNumber || this.text('liveFleet.alerts.unknownVehicle');
  }

  private text(key: string, params?: Record<string, string>): string {
    return this.translate.instant(key, params) as string;
  }

  private receive(message: RealtimeEnvelope): void {
    const alert = this.feed.accept(message);
    const state = this.current();
    if (!alert || state.kind !== 'loaded') {
      return;
    }
    const outcome = applyAlert(state.items, alert);
    if (outcome.change !== 'none') {
      this.apply(outcome.items, new Map([[alert.id, alert]]));
    }
  }

  /**
   * Nouvelle liste : lignes de fermeture et annonces d'après les différences avec la liste
   * affichée. `payloads` : alertes reçues (message ou réponse), absentes après une relecture.
   * Rend `true` si la liste a changé.
   */
  private apply(items: readonly Alert[], payloads: ReadonlyMap<string, Alert>): boolean {
    const state = this.current();
    const before = new Map(state.items.map((alert) => [alert.id, alert]));
    const ids = new Set(items.map((alert) => alert.id));
    const removed = state.items.filter((alert) => !ids.has(alert.id));
    const added = items.filter((alert) => !before.has(alert.id));
    const updated = items.filter((alert) => {
      const old = before.get(alert.id);
      return !!old && (old.status !== alert.status || content(old) !== content(alert));
    });
    this.current.set({ ...state, items });
    if (removed.length === 0 && added.length === 0 && updated.length === 0) {
      return false;
    }

    const said: [string, string, Alert][] = [];
    const lines: ClosedLine[] = [];
    for (const old of removed) {
      const last = payloads.get(old.id);
      // Après une relecture (`last` absent), seule la nouvelle alerte du même chauffeur le dit.
      const replaced =
        (last?.heldActions?.length ?? 0) > 0 ||
        added.some(
          (next) =>
            !!old.driver &&
            next.driver?.id === old.driver.id &&
            ((next.heldActions?.length ?? 0) > 0 || hasExpiredActions(next)),
        );
      if (replaced) {
        continue;
      }
      // Alerte à accuser encore ouverte : seul l'accusé de réception a pu la fermer.
      const byAcknowledgement = old.status === 'OPEN' && hasExpiredActions(last ?? old);
      lines.push({
        id: old.id,
        key: byAcknowledgement ? 'liveFleet.held.closedByAck' : 'liveFleet.held.closedByPhone',
        params: {
          plate: this.plateOf(old),
          name: driverName(old.driver) ?? this.text('liveFleet.held.thisDriver'),
        },
      });
      said.push([old.id, byAcknowledgement ? 'closedByAck' : 'closed', old]);
    }
    for (const alert of added) {
      said.push([alert.id, hasExpiredActions(alert) ? 'expired' : 'raised', alert]);
    }
    for (const alert of updated) {
      const old = before.get(alert.id) as Alert;
      if (total(alert.expiredActions) > total(old.expiredActions)) {
        said.push([alert.id, 'expired', alert]);
      } else if (content(old) !== content(alert)) {
        said.push([alert.id, 'updated', alert]);
      }
    }
    this.closedLines.set(lines);
    this.say(said);
    return true;
  }

  /** Changements rapprochés réunis dans une seule annonce, comme les autres panneaux. */
  private say(changes: readonly [string, string, Alert][]): void {
    if (changes.length === 0) {
      return;
    }
    if (this.lastPhrase === null || this.announcement.pending() !== this.lastPhrase) {
      this.phrases.clear();
    }
    for (const [id, kind, alert] of changes) {
      this.phrases.delete(id);
      this.phrases.set(
        id,
        this.text(`liveFleet.held.announce.${kind}`, { plate: this.plateOf(alert) }),
      );
    }
    this.lastPhrase = Array.from(this.phrases.values()).join(' ; ');
    this.announcement.set(this.lastPhrase);
  }

  private openLive(): void {
    if (this.liveSubscriptions) {
      return;
    }
    const subscriptions = new Subscription();
    subscriptions.add(
      this.realtime.connectedTo(DRIVER_ACTIVITY_TOPIC).subscribe(() => {
        this.sessionCount += 1;
        this.resyncDue = true;
        this.resync();
      }),
    );
    subscriptions.add(
      this.realtime.watch(DRIVER_ACTIVITY_TOPIC).subscribe((message) => this.receive(message)),
    );
    this.liveSubscriptions = subscriptions;
  }

  private closeLive(): void {
    this.liveSubscriptions?.unsubscribe();
    this.liveSubscriptions = undefined;
    this.feed.clear();
  }

  private resync(): void {
    if (this.current().kind === 'loading') {
      this.resyncAfterRead = true;
      return;
    }
    this.refresh(true);
  }

  private verified(): void {
    if (this.readSession === this.sessionCount) {
      this.resyncDue = false;
    }
  }

  private readDone(): void {
    if (this.resyncAfterRead) {
      this.resyncAfterRead = false;
      this.refresh(true);
    }
  }

  private read() {
    this.feed.beginRead();
    this.readSession = this.sessionCount;
    return this.api.listAllAlerts({
      status: ACTIVE_ALERT_STATUSES,
      type: [HELD_ACTIONS_ALERT_TYPE],
    });
  }

  /** Réponse fusionnée ; rend `true` si la liste déjà affichée a changé. */
  private loaded(response: readonly Alert[]): boolean {
    const state = this.current();
    const items = this.feed.reconcile(response, state.items);
    this.lastRead.set(new Date());
    this.openLive();
    if (state.kind !== 'loaded') {
      this.current.set({ kind: 'loaded', items, error: null });
      return false;
    }
    return this.apply(items, NO_PAYLOAD);
  }

  private fail(error: ApiError): void {
    this.failed.set(false);
    this.closedLines.set([]);
    this.current.set({ kind: 'error', items: [], error });
    this.announcement.set(null);
    if (isAccessRefusal(error)) {
      this.closeLive();
    }
  }
}
