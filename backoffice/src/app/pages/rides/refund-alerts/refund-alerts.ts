import { DOCUMENT } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  inject,
  OnInit,
  output,
  signal,
} from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { AlertApi } from '../../../api/alert-api.service';
import { Alert, AlertType } from '../../../api/alert.models';
import { isAccessDenied, toApiError } from '../../../api/problem';
import { RideApi } from '../../../api/ride-api.service';
import { AlertFeed, applyAlert } from '../../../realtime/alert-feed';
import { REFUND_ALERTS_TOPIC, RealtimeService } from '../../../realtime/realtime.service';
import { DakarDateTimePipe } from '../../../shared/format.pipes';

export const REFUND_ALERT_TYPE: AlertType = 'REFUND_UNCONFIRMED';

/** Relecture sans direct : le rythme de « Courses ». */
export const REFUND_ALERTS_REFRESH_SECONDS = 30;

/** Course à ouvrir depuis le bandeau ; `createdAt` est `null` si la course n'a pas pu être lue. */
export interface RefundAlertRide {
  readonly id: string;
  readonly createdAt: string | null;
}

interface RefundAlertsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  /** Alertes ouvertes, de la plus récente à la plus ancienne. */
  readonly items: readonly Alert[];
}

const INITIAL: RefundAlertsState = { kind: 'loading', items: [] };

/**
 * Bandeau du support en tête de « Courses » : remboursements Wave à vérifier (alertes
 * `REFUND_UNCONFIRMED`, L1-PAY-03, proposition 80, choix 80-1 A). Affiché au seul rôle SUPPORT
 * par la page.
 *
 * État par `listAlerts`, puis `/topic/alerts/refunds` (`websocket.md`, section 3.9) : une alerte
 * `RESOLVED` sort du bandeau, qui disparaît avec la dernière. Aucun montant (l'alerte n'en porte
 * pas) ni accusé de réception. Relecture à chaque abonnement, et toutes les 30 secondes sans
 * direct. L'alerte ne portant que des identifiants, l'heure de chaque course est lue par
 * `getRide`, dont rien d'autre n'est gardé.
 */
@Component({
  selector: 'fj-refund-alerts',
  imports: [DakarDateTimePipe, TranslatePipe],
  templateUrl: './refund-alerts.html',
  styleUrl: './refund-alerts.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RefundAlerts implements OnInit {
  readonly openRide = output<RefundAlertRide>();

  private readonly api = inject(AlertApi);
  private readonly rideApi = inject(RideApi);
  private readonly realtime = inject(RealtimeService);
  private readonly document = inject(DOCUMENT);
  private readonly feed = new AlertFeed([REFUND_ALERT_TYPE]);
  private readonly subscriptions = new Subscription();
  private readonly rideReads = new Subscription();
  private readonly requestedRides = new Set<string>();
  private request?: Subscription;
  private reading = false;
  private rereadAfter = false;

  protected readonly state = signal<RefundAlertsState>(INITIAL);
  /** Heure de création de chaque course lue, par identifiant. */
  protected readonly rideDates = signal<ReadonlyMap<string, string>>(new Map());
  private readonly mode = this.realtime.modeOf(REFUND_ALERTS_TOPIC);

  constructor() {
    const timer = setInterval(() => this.tick(), REFUND_ALERTS_REFRESH_SECONDS * 1000);
    inject(DestroyRef).onDestroy(() => {
      clearInterval(timer);
      this.close();
    });
  }

  ngOnInit(): void {
    this.subscriptions.add(
      this.realtime.connectedTo(REFUND_ALERTS_TOPIC).subscribe(() => this.reload()),
    );
    this.subscriptions.add(
      this.realtime.watch(REFUND_ALERTS_TOPIC).subscribe((message) => {
        const alert = this.feed.accept(message);
        if (alert) {
          const current = this.state();
          this.show(current.kind, applyAlert(current.items, alert).items);
        }
      }),
    );
    this.reload();
  }

  /** Lecture ou relecture ; le bandeau déjà affiché reste pendant ce temps. */
  reload(): void {
    if (this.reading) {
      this.rereadAfter = true;
      return;
    }
    this.reading = true;
    this.feed.beginRead();
    this.request = this.api
      .listAllAlerts({ status: ['OPEN'], type: [REFUND_ALERT_TYPE] })
      .subscribe({
        next: (response) => {
          this.show('loaded', this.feed.reconcile(response, this.state().items));
          this.readDone();
        },
        error: (failure: unknown) => {
          this.feed.endRead();
          if (isAccessDenied(toApiError(failure))) {
            // Refus d'accès : plus rien n'est gardé ; la page dit elle-même le refus.
            this.close();
            this.state.set({ kind: 'loaded', items: [] });
            return;
          }
          // Une liste déjà lue reste ; sinon le bandeau dit qu'elle n'a pas pu l'être.
          if (this.state().kind !== 'loaded') {
            this.state.update((current) => ({ ...current, kind: 'error' }));
          }
          this.readDone();
        },
      });
  }

  protected rideDate(alert: Alert): string | null {
    return (alert.rideId ? this.rideDates().get(alert.rideId) : null) ?? null;
  }

  protected open(alert: Alert): void {
    if (alert.rideId) {
      this.openRide.emit({ id: alert.rideId, createdAt: this.rideDate(alert) });
    }
  }

  private show(kind: RefundAlertsState['kind'], items: readonly Alert[]): void {
    // Un message reçu avant la première réponse s'affiche aussitôt.
    this.state.set({ kind: items.length > 0 ? 'loaded' : kind, items });
    for (const { rideId } of items) {
      if (rideId && !this.requestedRides.has(rideId)) {
        this.readRide(rideId);
      }
    }
  }

  private readRide(rideId: string): void {
    this.requestedRides.add(rideId);
    this.rideReads.add(
      this.rideApi.getRide(rideId).subscribe({
        next: (ride) =>
          this.rideDates.update((dates) => new Map(dates).set(rideId, ride.createdAt)),
        // Relu à la prochaine liste ; la ligne reste, sans l'heure de la course.
        error: () => this.requestedRides.delete(rideId),
      }),
    );
  }

  private readDone(): void {
    this.reading = false;
    if (this.rereadAfter) {
      this.rereadAfter = false;
      this.reload();
    }
  }

  private tick(): void {
    if (this.mode() !== 'live' && this.document.visibilityState !== 'hidden') {
      this.reload();
    }
  }

  private close(): void {
    this.subscriptions.unsubscribe();
    this.request?.unsubscribe();
    this.rideReads.unsubscribe();
    this.feed.clear();
  }
}
