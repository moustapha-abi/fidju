import { signal } from '@angular/core';

/**
 * Délai entre le vidage d'une zone d'annonce et l'écriture du nouveau message, en millisecondes.
 * Même principe et même valeur que le `LiveAnnouncer` du CDK d'Angular : le vidage et le nouveau
 * message arrivent dans deux tâches distinctes, que le lecteur d'écran perçoit comme un changement.
 */
export const ANNOUNCE_DELAY_MS = 100;

/**
 * Message d'une zone `aria-live` polie. Chaque message est écrit après avoir vidé la zone : un
 * message identique au précédent (même nombre de lignes après deux relectures qui changent la
 * liste, par exemple) est ainsi annoncé de nouveau. Un nouveau message remplace celui en attente.
 */
export class LiveMessage<T> {
  private readonly value = signal<T | null>(null);
  private timer: ReturnType<typeof setTimeout> | undefined;

  /** Message affiché dans la zone, `null` pendant le vidage. */
  readonly current = this.value.asReadonly();

  /** Vide la zone, puis y écrit `message` après `ANNOUNCE_DELAY_MS` ; `null` la laisse vide. */
  set(message: T | null): void {
    this.cancel();
    this.value.set(null);
    if (message !== null) {
      this.timer = setTimeout(() => {
        this.timer = undefined;
        this.value.set(message);
      }, ANNOUNCE_DELAY_MS);
    }
  }

  /** Abandonne le message en attente (destruction de la page). */
  cancel(): void {
    if (this.timer !== undefined) {
      clearTimeout(this.timer);
      this.timer = undefined;
    }
  }
}
