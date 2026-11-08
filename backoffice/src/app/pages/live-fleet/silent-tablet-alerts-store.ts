import { DestroyRef, inject, Injectable, signal } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { AlertApi } from '../../api/alert-api.service';
import { ACTIVE_ALERT_STATUSES, Alert, AlertType } from '../../api/alert.models';
import { ApiError, toApiError } from '../../api/problem';
import { LiveMessage } from '../../shared/live-message';

/** Type d'alerte suivi par le panneau (L1-TRK-02). */
export const SILENT_TABLET_ALERT_TYPE: AlertType = 'TABLET_SILENT';

type AlertsKind = 'loading' | 'loaded' | 'error';

export interface SilentTabletAlertsState {
  readonly kind: AlertsKind;
  /** Alertes ouvertes ou prises en charge, dans l'ordre du serveur (plus récente d'abord). */
  readonly items: readonly Alert[];
  /** Échec de la lecture affichée en erreur (premier chargement, ou refus 401 et 403). */
  readonly error: ApiError | null;
}

/** Annonce du panneau : clé de traduction et paramètres. */
export interface AlertNotice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

const INITIAL: SilentTabletAlertsState = { kind: 'loading', items: [], error: null };

function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

/**
 * Alerte encore à suivre : le serveur filtre déjà par type et par statut (`listAlerts`) ; le
 * filtre est répété ici pour qu'une alerte `RESOLVED` ne reste jamais affichée.
 */
function isActiveSilentTablet(alert: Alert): boolean {
  return (
    alert.type === SILENT_TABLET_ALERT_TYPE &&
    (ACTIVE_ALERT_STATUSES as readonly string[]).includes(alert.status)
  );
}

/**
 * Alertes « tablette silencieuse » ouvertes (`OPEN`) ou prises en charge (`ACKNOWLEDGED`) de la
 * « Flotte en direct » (L1-TRK-02, partie 2). Fournie par l'écran, détruite avec lui.
 *
 * La diffusion par WebSocket (`/topic/alerts`, `docs/api/websocket.md` § 3.3) n'est pas encore
 * publiée par le cœur : l'écran relit toutes les alertes par `listAlerts` (toutes les pages, en
 * une suite de requêtes, jamais une requête par alerte) au même rythme que les positions
 * (`LIVE_FLEET_REFRESH_SECONDS`), par `refresh()`. Mêmes règles que la liste des véhicules : la
 * liste affichée reste en cas d'échec d'une relecture, qui n'est annoncé qu'une fois ; un refus
 * (401, 403) efface la liste et arrête les relectures ; jamais deux lectures à la fois.
 *
 * Annonces (zone polie du panneau) : le résultat d'une lecture de l'opérateur, les alertes
 * apparues ou closes (par immatriculation, jamais de nom de chauffeur ni de coordonnée), le
 * premier échec d'une relecture et le retour à la normale.
 */
@Injectable()
export class SilentTabletAlertsStore {
  private readonly api = inject(AlertApi);
  private readonly translate = inject(TranslateService);
  private request?: Subscription;
  /** Lecture en cours lancée par le minuteur, pas par l'opérateur. */
  private silentRequest = false;

  private readonly current = signal<SilentTabletAlertsState>(INITIAL);
  private readonly lastRead = signal<Date | null>(null);
  private readonly failed = signal(false);

  readonly state = this.current.asReadonly();
  /** Heure de la dernière lecture réussie. */
  readonly readAt = this.lastRead.asReadonly();
  /** La dernière relecture automatique a échoué : la liste affichée peut être dépassée. */
  readonly autoFailed = this.failed.asReadonly();
  readonly announcement = new LiveMessage<AlertNotice>();

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.announcement.cancel();
      this.request?.unsubscribe();
    });
  }

  /**
   * Lecture par l'opérateur (ouverture de la page, « Réessayer ») : liste effacée pendant la
   * lecture, résultat annoncé à la fin. Une relecture automatique en cours est abandonnée.
   */
  load(): void {
    this.silentRequest = false;
    this.failed.set(false);
    this.current.set(INITIAL);
    this.announcement.set(null);
    this.request?.unsubscribe();
    this.request = this.read().subscribe({
      next: (items) => {
        this.loaded(items);
        this.announcement.set(this.summary());
      },
      error: (failure: unknown) => this.fail(toApiError(failure)),
    });
  }

  /**
   * Relecture du minuteur, sans effacer la liste. Sans effet pendant une lecture (jamais deux
   * requêtes à la fois) ou après un refus d'accès. `force` (après une prise en charge, ou un refus
   * qui dit que l'alerte a changé) abandonne la relecture en cours, dont la réponse a pu partir
   * avant le changement, et en lance une nouvelle.
   */
  refresh(force = false): void {
    const before = this.current();
    if (before.kind === 'loading' || isAccessRefusal(before.error)) {
      return;
    }
    if (this.silentRequest && !force) {
      return;
    }
    this.silentRequest = true;
    this.request?.unsubscribe();
    this.request = this.read().subscribe({
      next: (items) => {
        if (!this.silentRequest) {
          return;
        }
        this.silentRequest = false;
        const recovered = this.failed();
        this.failed.set(false);
        this.loaded(items);
        if (before.kind !== 'loaded') {
          // Relecture réussie après un échec du chargement : la liste apparaît, résultat annoncé.
          this.announcement.set(this.summary());
          return;
        }
        const changes = this.changes(before.items, this.current().items);
        if (changes.length > 0) {
          this.announcement.set({
            key: 'liveFleet.alerts.announce.changed',
            params: { changes: changes.join(' ; ') },
          });
        } else if (recovered) {
          this.announcement.set({ key: 'liveFleet.alerts.announce.recovered' });
        }
      },
      error: (failure: unknown) => {
        this.silentRequest = false;
        const error = toApiError(failure);
        if (isAccessRefusal(error)) {
          this.fail(error);
          return;
        }
        if (this.current().kind === 'loaded' && !this.failed()) {
          this.failed.set(true);
          this.announcement.set({ key: 'liveFleet.alerts.autoFailed' });
        }
      },
    });
  }

  /**
   * Alerte rendue par le serveur après une prise en charge : elle remplace la ligne affichée
   * (ou la retire si elle n'est plus à suivre), sans attendre la relecture suivante.
   */
  replace(alert: Alert): void {
    const state = this.current();
    if (state.kind !== 'loaded') {
      return;
    }
    const items = state.items
      .map((item) => (item.id === alert.id ? alert : item))
      .filter(isActiveSilentTablet);
    this.current.set({ ...state, items });
  }

  /** Annonce d'une action faite depuis le panneau (prise en charge enregistrée). */
  announce(notice: AlertNotice): void {
    this.announcement.set(notice);
  }

  private read() {
    return this.api.listAllAlerts({
      status: ACTIVE_ALERT_STATUSES,
      type: [SILENT_TABLET_ALERT_TYPE],
    });
  }

  private loaded(items: readonly Alert[]): void {
    this.lastRead.set(new Date());
    this.current.set({ kind: 'loaded', items: items.filter(isActiveSilentTablet), error: null });
  }

  /** Échec affiché en erreur : liste effacée ; le message (`role="alert"`) s'annonce de lui-même. */
  private fail(error: ApiError): void {
    this.failed.set(false);
    this.current.set({ kind: 'error', items: [], error });
    this.announcement.set(null);
  }

  /** Résultat d'une lecture réussie, annoncé après `loaded()`. */
  private summary(): AlertNotice {
    const shown = this.current().items.length;
    if (shown === 0) {
      return { key: 'liveFleet.alerts.announce.none' };
    }
    return {
      key: shown === 1 ? 'liveFleet.alerts.announce.one' : 'liveFleet.alerts.announce.many',
      params: { count: String(shown) },
    };
  }

  /** Alertes apparues puis alertes closes depuis la lecture précédente, par immatriculation. */
  private changes(before: readonly Alert[], after: readonly Alert[]): string[] {
    const t = (key: string, params?: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const plate = (alert: Alert) =>
      alert.vehicle?.plateNumber || t('liveFleet.alerts.unknownVehicle');
    const beforeIds = new Set(before.map((alert) => alert.id));
    const afterIds = new Set(after.map((alert) => alert.id));
    return [
      ...after
        .filter((alert) => !beforeIds.has(alert.id))
        .map((alert) => t('liveFleet.alerts.announce.raised', { plate: plate(alert) })),
      ...before
        .filter((alert) => !afterIds.has(alert.id))
        .map((alert) => t('liveFleet.alerts.announce.closed', { plate: plate(alert) })),
    ];
  }
}
