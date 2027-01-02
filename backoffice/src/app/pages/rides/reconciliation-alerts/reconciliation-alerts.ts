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
  output,
  signal,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { AlertApi } from '../../../api/alert-api.service';
import { Alert } from '../../../api/alert.models';
import { ApiError, errorMessageKey, toApiError } from '../../../api/problem';
import { RideApi } from '../../../api/ride-api.service';
import { Ride } from '../../../api/ride.models';
import { AuthService } from '../../../auth/auth.service';
import { BackofficeRole } from '../../../auth/roles';
import { AlertFeed, applyAlert } from '../../../realtime/alert-feed';
import {
  ALERT_REFUNDS_TOPIC,
  RealtimeEnvelope,
  RealtimeService,
} from '../../../realtime/realtime.service';
import { BusyButton } from '../../../shared/busy-button';
import { Drawer } from '../../../shared/drawer';
import { DakarDateTimePipe, formatDakarDateTime } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import { AlertAcknowledgementForm } from '../../alert-acknowledgement/alert-acknowledgement-form';

/** Rôle qui voit et accuse l'alerte (`listAlerts`, `acknowledgeAlert` ; question 146, A). */
export const RECONCILIATION_ALERT_ROLES: readonly BackofficeRole[] = ['SUPPORT'];

/** Relecture de repli, sans mises à jour en direct (même rythme que « Courses »). */
export const RECONCILIATION_REFRESH_SECONDS = 30;

const TYPE = 'PAYMENT_RECONCILIATION_REQUIRED';

interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/**
 * Bandeau du support en tête de « Courses » : paiements Wave mis en rapprochement
 * (`PAYMENT_RECONCILIATION_REQUIRED`, L1-PAY-02, question 155, B). Une ligne par alerte ouverte,
 * avec « Ouvrir la course » et « Accuser réception » : l'alerte ne porte ni montant, ni numéro,
 * ni donnée du compte Wave, et rien n'en est affiché.
 *
 * État initial par `GET /api/v1/alerts?status=OPEN&type=PAYMENT_RECONCILIATION_REQUIRED`
 * (`websocket.md`, section 3.9) ; un autre type reçu malgré le filtre est écarté ici. Puis `/topic/alerts/refunds` ; sans direct, relecture
 * toutes les `RECONCILIATION_REFRESH_SECONDS` secondes.
 *
 * Un échec (liste ou ouverture) donne un message et « Réessayer » sans retirer de ligne, sauf un
 * `403` sur la liste : le compte n'a plus le droit de la lire, les lignes sont retirées. Après un
 * `401`, elles restent et la reconnexion est proposée. Après un refus de l'accusé (`404`, `409`), la liste n'est relue qu'à la fermeture du volet.
 *
 * Pour un autre rôle, rien n'est affiché, demandé ni suivi. L'API reste la seule garantie.
 */
@Component({
  selector: 'fj-reconciliation-alerts',
  imports: [AlertAcknowledgementForm, BusyButton, DakarDateTimePipe, Drawer, TranslatePipe],
  templateUrl: './reconciliation-alerts.html',
  styleUrl: './reconciliation-alerts.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ReconciliationAlerts implements OnInit {
  /** Course relue à ouvrir dans le volet de détail de la page. */
  readonly openRide = output<Ride>();
  /** Volet d'accusé ouvert : la page efface son avis précédent. */
  readonly acknowledgementStarted = output<void>();
  /** Accusé enregistré, alerte fermée : la page le dit dans sa zone d'avis. */
  readonly alertClosed = output<void>();

  private readonly alerts = inject(AlertApi);
  private readonly rides = inject(RideApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly realtime = inject(RealtimeService);
  private readonly translate = inject(TranslateService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);

  protected readonly allowed = computed(() => this.auth.hasAnyRole(RECONCILIATION_ALERT_ROLES));

  private readonly feed = new AlertFeed([TYPE]);
  private readonly subscriptions = new Subscription();
  private request?: Subscription;
  private rideRequest?: Subscription;
  private timer: ReturnType<typeof setInterval> | undefined;

  protected readonly items = signal<readonly Alert[]>([]);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly reading = signal(false);
  /** Alerte dont la course est en cours d'ouverture, et échec de la dernière ouverture. */
  protected readonly opening = signal<string | null>(null);
  protected readonly openError = signal<{ alertId: string; error: ApiError } | null>(null);
  protected readonly announcement = new LiveMessage<Notice>();

  protected readonly acknowledging = signal<Alert | null>(null);
  protected readonly acknowledgeBusy = signal(false);
  private rereadOnClose = false;

  protected readonly errorKey = errorMessageKey;

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      if (this.timer !== undefined) {
        clearInterval(this.timer);
      }
      this.subscriptions.unsubscribe();
      this.request?.unsubscribe();
      this.rideRequest?.unsubscribe();
      this.announcement.cancel();
      this.feed.clear();
    });
  }

  ngOnInit(): void {
    if (!this.allowed()) {
      return;
    }
    this.timer = setInterval(() => this.tick(), RECONCILIATION_REFRESH_SECONDS * 1000);
    this.subscriptions.add(
      this.realtime.connectedTo(ALERT_REFUNDS_TOPIC).subscribe(() => this.read()),
    );
    this.subscriptions.add(
      this.realtime.watch(ALERT_REFUNDS_TOPIC).subscribe((message) => this.receive(message)),
    );
    this.read();
  }

  protected read(): void {
    this.request?.unsubscribe();
    this.reading.set(true);
    this.feed.beginRead();
    this.request = this.alerts.listAllAlerts({ status: ['OPEN'], type: [TYPE] }).subscribe({
      next: (response) => {
        const before = this.items();
        const items = this.feed
          .reconcile(response, before)
          .filter((alert) => alert.status === 'OPEN');
        this.reading.set(false);
        this.error.set(null);
        this.update(before, items);
      },
      error: (failure: unknown) => {
        this.feed.endRead();
        this.reading.set(false);
        const refusal = toApiError(failure);
        this.error.set(refusal);
        // Accès refusé : les lignes sont retirées. Tout autre échec les garde.
        if (refusal.status === 403) {
          this.removeLines();
        }
      },
    });
  }

  protected open(alert: Alert): void {
    const rideId = alert.rideId;
    if (!rideId || this.opening()) {
      return;
    }
    this.opening.set(alert.id);
    this.openError.set(null);
    this.rideRequest?.unsubscribe();
    this.rideRequest = this.rides.getRide(rideId).subscribe({
      next: (ride) => {
        this.opening.set(null);
        this.openRide.emit(ride);
      },
      error: (failure: unknown) => {
        this.opening.set(null);
        this.openError.set({ alertId: alert.id, error: toApiError(failure) });
      },
    });
  }

  protected openAcknowledgement(alert: Alert): void {
    this.rereadOnClose = false;
    this.acknowledgeBusy.set(false);
    this.acknowledging.set(alert);
    this.acknowledgementStarted.emit();
  }

  protected closeAcknowledgement(): void {
    if (this.acknowledgeBusy()) {
      return;
    }
    const alertId = this.acknowledging()?.id ?? null;
    this.acknowledging.set(null);
    if (this.rereadOnClose) {
      this.rereadOnClose = false;
      this.read();
    }
    this.focusLine(alertId);
  }

  protected acknowledged(alert: Alert): void {
    this.acknowledgeBusy.set(false);
    this.acknowledging.set(null);
    this.rereadOnClose = false;
    const retained = this.feed.remember(alert);
    if (retained) {
      this.items.set(applyAlert(this.items(), retained).items);
    }
    this.alertClosed.emit();
    this.read();
    this.focusLine(alert.id);
  }

  protected deferReread(): void {
    this.rereadOnClose = true;
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected subtitle(alert: Alert): string {
    return this.translate.instant('rides.reconciliation.subtitle', {
      at: formatDakarDateTime(alert.createdAt),
    }) as string;
  }

  private receive(message: RealtimeEnvelope): void {
    const alert = this.feed.accept(message);
    if (!alert) {
      return;
    }
    const before = this.items();
    const outcome = applyAlert(before, alert);
    if (outcome.change === 'none') {
      return;
    }
    const focus = this.focusedLine();
    this.update(before, outcome.items);
    if (focus) {
      this.focusLine(focus.alertId);
    }
  }

  private removeLines(): void {
    const focus = this.focusedLine();
    this.items.set([]);
    this.announcement.set(null);
    if (focus) {
      this.focusLine(focus.alertId);
    }
  }

  /** Focus placé dans le bandeau : l'alerte de sa ligne ; `null` s'il est ailleurs. */
  private focusedLine(): { alertId: string | null } | null {
    const active = this.document.activeElement;
    if (!this.host.nativeElement.contains(active)) {
      return null;
    }
    return { alertId: active?.closest<HTMLElement>('[data-alert]')?.dataset['alert'] ?? null };
  }

  /** Nouvelle liste ; un changement du nombre d'alertes est annoncé. */
  private update(before: readonly Alert[], items: readonly Alert[]): void {
    this.items.set(items);
    const count = items.length;
    if (count !== before.length && count > 0) {
      this.announcement.set({
        key: `rides.reconciliation.announce.${count === 1 ? 'one' : 'many'}`,
        params: { count: String(count) },
      });
    }
  }

  /** Repli sans direct ; jamais sous le volet, ni après un refus d'accès. */
  private tick(): void {
    const status = this.error()?.status;
    if (
      this.realtime.modeOf(ALERT_REFUNDS_TOPIC)() !== 'live' &&
      !this.acknowledging() &&
      !this.reading() &&
      status !== 401 &&
      status !== 403 &&
      this.document.visibilityState !== 'hidden'
    ) {
      this.read();
    }
  }

  /**
   * Focus retombé hors de la page après le volet ou un retrait : la ligne de l'alerte, sinon la
   * première ligne, sinon le titre de la page.
   */
  private focusLine(alertId: string | null): void {
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        if (active instanceof HTMLElement && active !== this.document.body && active.isConnected) {
          return;
        }
        const lines = Array.from(
          this.host.nativeElement.querySelectorAll<HTMLElement>('li[data-alert]'),
        );
        const line = lines.find((item) => item.dataset['alert'] === alertId) ?? lines[0];
        const title = this.document.querySelector<HTMLElement>('.page-title');
        if (!line) {
          title?.setAttribute('tabindex', '-1');
        }
        (line ?? title)?.focus();
      },
      { injector: this.injector },
    );
  }
}
