import { Provider, signal } from '@angular/core';
import { Observable, Subject } from 'rxjs';

import { Ride } from '../app/api/ride.models';
import { RealtimeEnvelope, RealtimeMode, RealtimeService } from '../app/realtime/realtime.service';

/**
 * Service temps réel simulé pour les tests des pages : aucune connexion. Le test ouvre et coupe la
 * session, et pousse les messages lui-même. Mode initial `pending` : la page garde sa relecture
 * toutes les 30 secondes, comme avant toute connexion.
 */
export class FakeRealtimeService {
  readonly mode = signal<RealtimeMode>('pending');
  private readonly sessions = new Subject<void>();
  readonly connected: Observable<void> = this.sessions.asObservable();
  private readonly messages = new Subject<RealtimeEnvelope>();
  /** Destinations demandées par la page, dans l'ordre. */
  readonly watched: string[] = [];
  /** Abonnés encore actifs (la page se désabonne à sa destruction). */
  listeners = 0;
  private sequence = 0;

  watch(destination: string): Observable<RealtimeEnvelope> {
    this.watched.push(destination);
    return new Observable<RealtimeEnvelope>((subscriber) => {
      this.listeners += 1;
      const subscription = this.messages.subscribe(subscriber);
      return () => {
        this.listeners -= 1;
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

  /** Message `RIDE_STATUS_CHANGED` de `/topic/fleet/rides` portant `ride` (fictive). */
  pushRide(ride: Ride, type = 'RIDE_STATUS_CHANGED'): void {
    this.sequence += 1;
    this.push({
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
    });
  }

  push(message: RealtimeEnvelope): void {
    this.messages.next(message);
  }
}

export function provideFakeRealtime(fake: FakeRealtimeService): Provider {
  return { provide: RealtimeService, useValue: fake };
}
