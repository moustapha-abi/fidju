import { DOCUMENT } from '@angular/common';
import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  OnInit,
  signal,
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { forkJoin, map, Subscription } from 'rxjs';

import { AlertApi } from '../../../api/alert-api.service';
import { ACTIVE_ALERT_STATUSES, Alert, AlertStatus, AlertType } from '../../../api/alert.models';
import { ApiError, errorMessageKey, isAccessDenied, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BackofficeRole } from '../../../auth/roles';
import { AlertFeed, applyAlert } from '../../../realtime/alert-feed';
import {
  DRIVER_ACTIVITY_TOPIC,
  DRIVER_RECORDS_TOPIC,
  RealtimeEnvelope,
  RealtimeService,
} from '../../../realtime/realtime.service';
import { BackHome } from '../../../shared/back-home';
import { Drawer } from '../../../shared/drawer';
import {
  CalendarDayPipe,
  DakarDateTimePipe,
  formatDakarDateTime,
} from '../../../shared/format.pipes';
import { ListChangeAnnouncer, LiveMessage } from '../../../shared/live-message';
import {
  acknowledgementComment,
  acknowledgerRoleKey,
} from '../../alert-acknowledgement/alert-acknowledgement';
import { AlertAcknowledgementForm } from '../../alert-acknowledgement/alert-acknowledgement-form';

type DriverAlertType = Extract<AlertType, 'DRIVER_LICENSE_EXPIRING' | 'OFF_SCHEDULE_SHIFT'>;

/**
 * Une source par type : rôles qui le voient (`listAlerts`, `getAlert`, `acknowledgeAlert`),
 * destination du temps réel (`websocket.md`, sections 3.7 et 3.8) et statuts affichés. La prise de
 * service hors planning n'a aucune fermeture automatique au contrat et « se traite par accusé de
 * réception » : une fois prise en charge, elle quitte la liste.
 */
export const DRIVER_ALERT_SOURCES: readonly {
  readonly type: DriverAlertType;
  readonly roles: readonly BackofficeRole[];
  readonly topic: string;
  readonly statuses: readonly AlertStatus[];
}[] = [
  {
    type: 'DRIVER_LICENSE_EXPIRING',
    roles: ['FLEET_MANAGER', 'ADMIN'],
    topic: DRIVER_RECORDS_TOPIC,
    statuses: ACTIVE_ALERT_STATUSES,
  },
  {
    type: 'OFF_SCHEDULE_SHIFT',
    roles: ['FLEET_MANAGER'],
    topic: DRIVER_ACTIVITY_TOPIC,
    statuses: ['OPEN'],
  },
];

interface AlertsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly Alert[];
  readonly error: ApiError | null;
}

interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

const INITIAL: AlertsState = { kind: 'loading', items: [], error: null };

/**
 * « Alertes chauffeurs », en tête de « Chauffeurs et services » : permis bientôt expiré
 * (`DRIVER_LICENSE_EXPIRING`, L1-DRV-03) et prise de service hors planning (`OFF_SCHEDULE_SHIFT`,
 * L1-DRV-04). Mêmes cartes et même déroulé que « Entretiens dus » (`MaintenanceDueAlerts`) :
 * lecture à l'ouverture, avec « Actualiser » et à chaque abonnement, fusion avec les messages
 * poussés (`AlertFeed`), prise en charge dans le volet commun, aucune relecture périodique.
 *
 * Rôles : chaque type n'est demandé, suivi et affiché que pour les rôles de sa source ; sans aucun
 * (opérateur, support), la section n'existe pas et aucune requête ne part. L'API reste la seule
 * garantie. Ni préavis ni tolérance ne sont calculés ici : seul le serveur ouvre et ferme l'alerte.
 */
@Component({
  selector: 'fj-driver-alerts',
  imports: [
    AlertAcknowledgementForm,
    BackHome,
    CalendarDayPipe,
    DakarDateTimePipe,
    Drawer,
    RouterLink,
    TranslatePipe,
  ],
  templateUrl: './driver-alerts.html',
  styleUrls: [
    '../drivers-shifts.css',
    '../../fleet-assets/maintenance-due-alerts.css',
    './driver-alerts.css',
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DriverAlerts implements OnInit {
  private readonly alerts = inject(AlertApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  private readonly realtime = inject(RealtimeService);

  private readonly sources = computed(() =>
    DRIVER_ALERT_SOURCES.filter((source) => this.auth.hasAnyRole(source.roles)),
  );
  protected readonly allowed = computed(() => this.sources().length > 0);
  protected readonly seesLicenses = computed(() => this.sees('DRIVER_LICENSE_EXPIRING'));
  protected readonly seesOffSchedule = computed(() => this.sees('OFF_SCHEDULE_SHIFT'));
  protected readonly live = computed(() =>
    this.sources().every((source) => this.realtime.modeOf(source.topic)() === 'live'),
  );

  private readonly feed = new AlertFeed(DRIVER_ALERT_SOURCES.map((source) => source.type));
  private request?: Subscription;
  private liveSubscriptions: Subscription | undefined;

  protected readonly state = signal<AlertsState>(INITIAL);
  /** Alertes affichées : types du compte, aux statuts de leur source. */
  protected readonly items = computed(() => this.visible(this.state().items));
  protected readonly readAt = signal<Date | null>(null);
  protected readonly reading = signal(false);
  protected readonly announcement = new LiveMessage<Notice>();
  private readonly changeAnnouncer = new ListChangeAnnouncer<Alert, Notice>(this.announcement, () =>
    this.summary(),
  );

  protected readonly acknowledging = signal<Alert | null>(null);
  protected readonly acknowledgeBusy = signal(false);
  private rereadOnClose = false;

  protected readonly errorKey = errorMessageKey;
  protected readonly acknowledgementComment = acknowledgementComment;

  constructor() {
    this.openLive();
    inject(DestroyRef).onDestroy(() => {
      this.closeLive();
      this.announcement.cancel();
      this.request?.unsubscribe();
    });
  }

  ngOnInit(): void {
    if (this.allowed()) {
      this.read(true);
    }
  }

  protected reload(): void {
    if (!this.reading()) {
      this.read(true);
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected openAcknowledgement(alert: Alert): void {
    this.rereadOnClose = false;
    this.acknowledgeBusy.set(false);
    this.acknowledging.set(alert);
  }

  protected closeAcknowledgement(): void {
    if (this.acknowledgeBusy()) {
      return;
    }
    const alertId = this.acknowledging()?.id ?? null;
    this.acknowledging.set(null);
    if (this.rereadOnClose) {
      this.rereadOnClose = false;
      this.refresh();
    }
    this.focusCard(alertId);
  }

  protected acknowledged(alert: Alert): void {
    this.acknowledgeBusy.set(false);
    this.acknowledging.set(null);
    this.rereadOnClose = false;
    const state = this.state();
    const retained = state.kind === 'loaded' ? this.feed.remember(alert) : null;
    if (retained) {
      this.state.set({ ...state, items: applyAlert(state.items, retained).items });
    }
    this.announcement.set({ key: 'driverAlerts.announce.acknowledged' });
    this.refresh();
    this.focusCard(alert.id);
  }

  protected staleAcknowledgement(): void {
    this.refresh();
  }

  protected uncertainAcknowledgement(): void {
    this.rereadOnClose = true;
  }

  /** Prénom et nom, ou « Chauffeur inconnu ». */
  protected nameOf(alert: Alert): string {
    const driver = alert.driver;
    return (
      [driver?.firstName, driver?.lastName].filter(Boolean).join(' ') ||
      (this.translate.instant('driverAlerts.unknownDriver') as string)
    );
  }

  protected acknowledgeSubtitle(alert: Alert): string {
    return this.translate.instant('driverAlerts.acknowledgeSubtitle', {
      name: this.nameOf(alert),
      type: this.translate.instant(`driverAlerts.type.${alert.type}`) as string,
      at: formatDakarDateTime(alert.createdAt),
    }) as string;
  }

  /** Date et heure à Dakar et rôle de l'auteur de la prise en charge, quand ils sont servis. */
  protected ackLine(alert: Alert): { key: string; params: Record<string, string> } {
    const at = formatDakarDateTime(alert.acknowledgedAt);
    const roleKey = acknowledgerRoleKey(alert);
    const role = roleKey ? (this.translate.instant(roleKey) as string) : '';
    if (at) {
      return { key: role ? 'driverAlerts.ackAtBy' : 'driverAlerts.ackAt', params: { at, role } };
    }
    return { key: role ? 'driverAlerts.ackBy' : 'driverAlerts.ackNoTime', params: { role } };
  }

  private sees(type: DriverAlertType): boolean {
    return this.sources().some((source) => source.type === type);
  }

  private visible(items: readonly Alert[]): Alert[] {
    return items.filter((alert) =>
      this.sources().some(
        (source) => source.type === alert.type && source.statuses.includes(alert.status),
      ),
    );
  }

  private openLive(): void {
    if (this.liveSubscriptions || !this.allowed()) {
      return;
    }
    const subscriptions = new Subscription();
    for (const { topic } of this.sources()) {
      subscriptions.add(this.realtime.connectedTo(topic).subscribe(() => this.refresh()));
      subscriptions.add(this.realtime.watch(topic).subscribe((message) => this.receive(message)));
    }
    this.liveSubscriptions = subscriptions;
  }

  private closeLive(): void {
    this.liveSubscriptions?.unsubscribe();
    this.liveSubscriptions = undefined;
    this.feed.clear();
  }

  /** Relecture sans effet après un refus d'accès. */
  private refresh(): void {
    const error = this.state().error;
    if (this.allowed() && !(error && isAccessDenied(error))) {
      this.read(false);
    }
  }

  /** Une lecture par type (les statuts diffèrent), la précédente abandonnée. */
  private read(announce: boolean): void {
    this.request?.unsubscribe();
    if (this.state().kind !== 'loaded') {
      this.state.set(INITIAL);
    } else {
      this.reading.set(true);
    }
    this.feed.beginRead();
    this.request = forkJoin(
      this.sources().map(({ type, statuses }) =>
        this.alerts.listAllAlerts({ status: statuses, type: [type] }),
      ),
    )
      .pipe(
        map((lists) =>
          lists.flat().sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt)),
        ),
      )
      .subscribe({
        next: (response) => {
          const shown = this.state();
          const before = this.visible(shown.items);
          const items = this.feed.reconcile(response, shown.items);
          this.reading.set(false);
          this.readAt.set(new Date());
          this.state.set({ kind: 'loaded', items, error: null });
          this.openLive();
          if (announce) {
            this.announcement.set(this.summary());
          } else if (shown.kind === 'loaded') {
            this.changeAnnouncer.announce(before, this.items());
          }
        },
        error: (failure: unknown) => {
          this.feed.endRead();
          this.reading.set(false);
          this.announcement.set(null);
          const error = toApiError(failure);
          this.state.set({ kind: 'error', items: [], error });
          if (isAccessDenied(error)) {
            this.closeLive();
          }
        },
      });
  }

  private receive(message: RealtimeEnvelope): void {
    const alert = this.feed.accept(message);
    const state = this.state();
    if (!alert || state.kind !== 'loaded') {
      return;
    }
    const outcome = applyAlert(state.items, alert);
    if (outcome.change === 'none') {
      return;
    }
    const before = this.items();
    const active = this.document.activeElement;
    const focused =
      active instanceof HTMLElement && this.host.nativeElement.contains(active) ? active : null;
    this.state.set({ ...state, items: outcome.items });
    this.changeAnnouncer.announce(before, this.items());
    if (focused) {
      const alertId = focused.closest<HTMLElement>('[data-alert]')?.dataset['alert'] ?? null;
      this.focusCard(alertId);
    }
  }

  /**
   * Après un changement de la liste ou la fermeture du volet : si le focus est retombé hors de la
   * section, il va à la carte de l'alerte, ou au titre si la carte a disparu.
   */
  private focusCard(alertId: string | null): void {
    afterNextRender(
      () => {
        const root = this.host.nativeElement;
        const active = this.document.activeElement;
        if (active instanceof HTMLElement && active !== this.document.body && active.isConnected) {
          return;
        }
        const card = Array.from(root.querySelectorAll<HTMLElement>('li[data-alert]')).find(
          (item) => item.dataset['alert'] === alertId,
        );
        (card ?? root.querySelector<HTMLElement>('#driver-alerts-title'))?.focus();
      },
      { injector: this.injector },
    );
  }

  private summary(): Notice {
    const count = this.items().length;
    if (count === 0) {
      return { key: 'driverAlerts.announce.none' };
    }
    return {
      key: count === 1 ? 'driverAlerts.announce.one' : 'driverAlerts.announce.many',
      params: { count: String(count) },
    };
  }
}
