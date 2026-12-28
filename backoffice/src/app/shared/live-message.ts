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
  private waiting: T | null = null;

  /** Message affiché dans la zone, `null` pendant le vidage. */
  readonly current = this.value.asReadonly();

  /** Vide la zone, puis y écrit `message` après `ANNOUNCE_DELAY_MS` ; `null` la laisse vide. */
  set(message: T | null): void {
    this.cancel();
    this.value.set(null);
    if (message !== null) {
      this.waiting = message;
      this.timer = setTimeout(() => {
        this.timer = undefined;
        this.waiting = null;
        this.value.set(message);
      }, ANNOUNCE_DELAY_MS);
    }
  }

  /** Message en attente d'écriture, `null` s'il n'y en a pas. */
  pending(): T | null {
    return this.waiting;
  }

  /** Abandonne le message en attente (destruction de la page). */
  cancel(): void {
    if (this.timer !== undefined) {
      clearTimeout(this.timer);
      this.timer = undefined;
    }
    this.waiting = null;
  }
}

/** Alertes apparues et alertes disparues d'une liste, dans l'ordre de la liste. */
export interface ListChanges<A> {
  readonly raised: readonly A[];
  readonly closed: readonly A[];
  /** Alertes restées dans la liste (même identifiant) dont l'état a basculé (`turned`). */
  readonly changed: readonly A[];
}

/**
 * Annonce des alertes apparues ou disparues d'une liste, dans une zone `LiveMessage`. Les
 * changements qui arrivent avant que l'annonce précédente soit écrite (moins de
 * `ANNOUNCE_DELAY_MS`, par exemple une fermeture suivie d'une ouverture poussées à la suite) sont
 * réunis dans une seule annonce : la liste est comparée à celle d'avant le premier changement
 * encore en attente, si bien qu'une même alerte n'y figure qu'une fois et qu'une alerte apparue
 * puis disparue entre-temps n'y figure pas. Une fois l'annonce écrite, ou remplacée par un autre
 * message, le changement suivant repart de la liste du moment.
 */
export class ListChangeAnnouncer<A extends { readonly id: string }, T> {
  private baseline: readonly A[] = [];
  private notice: T | null = null;

  constructor(
    private readonly live: LiveMessage<T>,
    /** Message qui annonce les changements ; appelé seulement s'il y en a. */
    private readonly compose: (changes: ListChanges<A>) => T,
    /** Vrai si le passage de `before` à `after`, sous le même identifiant, est à annoncer. */
    private readonly turned: (before: A, after: A) => boolean = () => false,
  ) {}

  /**
   * La liste passe de `before` à `after` : annonce commune de tous les changements en attente.
   * Rend `true` si une annonce de changements est en attente après l'appel.
   */
  announce(before: readonly A[], after: readonly A[]): boolean {
    const waiting = this.notice !== null && this.live.pending() === this.notice;
    if (!waiting) {
      this.baseline = before;
    }
    const baseIds = new Set(this.baseline.map((item) => item.id));
    const afterIds = new Set(after.map((item) => item.id));
    const raised = after.filter((item) => !baseIds.has(item.id));
    const closed = this.baseline.filter((item) => !afterIds.has(item.id));
    const base = new Map(this.baseline.map((item) => [item.id, item]));
    const changed = after.filter((item) => {
      const old = base.get(item.id);
      return old !== undefined && this.turned(old, item);
    });
    if (raised.length === 0 && closed.length === 0 && changed.length === 0) {
      if (waiting) {
        // Changements en attente annulés entre eux : la liste est revenue à l'état annoncé.
        this.notice = null;
        this.live.set(null);
      }
      return false;
    }
    this.notice = this.compose({ raised, closed, changed });
    this.live.set(this.notice);
    return true;
  }
}
