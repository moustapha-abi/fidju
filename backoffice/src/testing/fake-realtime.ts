import { computed, Provider, Signal, signal } from '@angular/core';
import { filter, Observable, Subject } from 'rxjs';

import { Alert } from '../app/api/alert.models';
import { Ride } from '../app/api/ride.models';
import { RealtimeEnvelope, RealtimeMode, RealtimeService } from '../app/realtime/realtime.service';

/** Contenu d'un message `VEHICLE_POSITION` (`docs/api/websocket.md`, section 3.1). */
export interface VehiclePositionData {
  readonly vehicleId: string;
  readonly fleetNumber?: string | null;
  readonly driverId?: string | null;
  readonly shiftId?: string | null;
  readonly availability: string;
  readonly currentRideId?: string | null;
  readonly position: {
    readonly recordedAt: string;
    readonly point: { readonly lat: number; readonly lng: number };
    readonly source?: string;
    readonly speedMetersPerSecond?: number | null;
    readonly headingDegrees?: number | null;
    readonly accuracyMeters?: number | null;
  };
  readonly receivedAt?: string | null;
}

/**
 * Service temps réel simulé pour les tests des pages : aucune connexion. Le test ouvre et coupe la
 * session, refuse une destination, et pousse les messages lui-même. Mode initial `pending` : la
 * page garde sa relecture périodique, comme avant toute connexion.
 */
export class FakeRealtimeService {
  readonly mode = signal<RealtimeMode>('pending');
  private readonly sessions = new Subject<void>();
  readonly connected: Observable<void> = this.sessions.asObservable();
  private readonly messages = new Subject<{ destination: string; message: RealtimeEnvelope }>();
  /** Destinations refusées par le serveur simulé (`refuse`). */
  private readonly refused = signal<ReadonlySet<string>>(new Set());
  /** Destinations demandées par la page, dans l'ordre. */
  readonly watched: string[] = [];
  /** Abonnés encore actifs (la page se désabonne à sa destruction). */
  listeners = 0;
  /** Abonnés encore actifs au suivi des sessions (`connectedTo`). */
  sessionListeners = 0;
  private sequence = 0;

  watch(destination: string): Observable<RealtimeEnvelope> {
    this.watched.push(destination);
    return new Observable<RealtimeEnvelope>((subscriber) => {
      this.listeners += 1;
      const subscription = this.messages.subscribe(({ destination: target, message }) => {
        // Sans destination précisée (`push`), le message va à toutes les destinations suivies.
        if (target === '' || target === destination) {
          subscriber.next(message);
        }
      });
      return () => {
        this.listeners -= 1;
        subscription.unsubscribe();
      };
    });
  }

  /** Mode d'une destination : celui de la session, ou `fallback` si elle a été refusée. */
  modeOf(destination: string): Signal<RealtimeMode> {
    return computed(() => (this.refused().has(destination) ? 'fallback' : this.mode()));
  }

  /** Abonnement à la destination dans chaque session ouverte, sauf si elle a été refusée. */
  connectedTo(destination: string): Observable<void> {
    return new Observable<void>((subscriber) => {
      this.sessionListeners += 1;
      const subscription = this.sessions
        .pipe(filter(() => !this.refused().has(destination)))
        .subscribe(() => subscriber.next());
      return () => {
        this.sessionListeners -= 1;
        subscription.unsubscribe();
      };
    });
  }

  /** Session ouverte et abonnée : mode `live`, puis signal de resynchronisation. */
  open(): void {
    this.mode.set('live');
    this.sessions.next();
  }

  /** Coupure au-delà du délai toléré : mode `fallback`. */
  drop(): void {
    this.mode.set('fallback');
  }

  /** Abonnement à `destination` refusé par le serveur (`ERROR`, `message:FORBIDDEN`). */
  refuse(destination: string): void {
    this.refused.set(new Set([...this.refused(), destination]));
  }

  /**
   * Message `RIDE_STATUS_CHANGED` portant `ride` (fictive), reçu sur `destination` (par défaut sur
   * toutes les destinations suivies ; `rideStatusTopic(ride.id)` pour `/topic/rides/{rideId}/status`).
   */
  pushRide(ride: Ride, type = 'RIDE_STATUS_CHANGED', destination = ''): void {
    this.sequence += 1;
    this.push(
      {
        type,
        messageId: `message-test-${this.sequence}`,
        sentAt: '2026-10-31T10:30:00Z',
        data: {
          rideId: ride.id,
          version: ride.version,
          revision: ride.revision,
          origin: ride.origin,
          fromStatus: null,
          toStatus: ride.status,
          actor: { userId: null, role: 'SYSTEM' },
          occurredAt: '2026-10-31T10:30:00Z',
          ride,
        },
      },
      destination,
    );
  }

  /** Message `VEHICLE_POSITION` de `/topic/fleet/positions` (position de test, fictive). */
  pushPosition(data: VehiclePositionData, type = 'VEHICLE_POSITION'): void {
    this.sequence += 1;
    this.push(
      {
        type,
        messageId: `message-test-${this.sequence}`,
        sentAt: data.position.recordedAt,
        data: { ...data },
      },
      '/topic/fleet/positions',
    );
  }

  /**
   * Message `ALERT_RAISED` (par défaut) ou `ALERT_UPDATED` de `/topic/alerts` portant `alert`
   * (fictive), avec un `messageId` nouveau à chaque appel.
   */
  pushAlert(alert: Alert, type = 'ALERT_RAISED'): void {
    this.sequence += 1;
    this.push(
      {
        type,
        messageId: `message-test-${this.sequence}`,
        sentAt: '2026-11-05T10:42:00Z',
        data: { alert: { ...alert } },
      },
      '/topic/alerts',
    );
  }

  /** Message reçu sur `destination`, ou sur toutes les destinations suivies si elle est vide. */
  push(message: RealtimeEnvelope, destination = ''): void {
    this.messages.next({ destination, message });
  }
}

export function provideFakeRealtime(fake: FakeRealtimeService): Provider {
  return { provide: RealtimeService, useValue: fake };
}
