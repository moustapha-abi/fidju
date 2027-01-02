import { signal } from '@angular/core';
import { EMPTY, expand, reduce, Subscription } from 'rxjs';

import { IdempotencyKey } from '../../../api/idempotency';
import { PaymentApi } from '../../../api/payment-api.service';
import { ApiError, isAccessDenied, toApiError } from '../../../api/problem';
import { Refund } from '../../../api/refund.models';

/** Taille d'une page de `listRefunds` : toutes les pages sont lues, une course en a très peu. */
export const RIDE_REFUNDS_PAGE_SIZE = 100;

export interface RideRefundsState {
  /** `loaded` : la liste affichée est complète ; elle le reste pendant une relecture. */
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly Refund[];
  readonly error: ApiError | null;
  readonly refreshing: boolean;
}

const INITIAL: RideRefundsState = { kind: 'loading', items: [], error: null, refreshing: false };

/**
 * Remboursements d'une course, en mémoire du volet seulement (`listRefunds?rideId`, toutes les
 * pages). Aucune nouvelle demande n'est offerte tant que la liste n'est pas lue (`readable`) : une
 * lecture incomplète pourrait cacher un remboursement en cours. Aucun message temps réel ne
 * signale un remboursement au lot 1 (`docs/api/websocket.md`) : la liste se relit à la demande.
 *
 * Porte aussi la clé d'idempotence, gardée quand on quitte la saisie : la même demande renvoyée
 * après une réponse perdue reprend la même clé.
 */
export class RideRefunds {
  readonly key = new IdempotencyKey();
  /** Clé de la saisie d'une issue (`recordRefundOutcome`), gardée de la même façon. */
  readonly outcomeKey = new IdempotencyKey();
  private readonly value = signal<RideRefundsState>(INITIAL);
  readonly state = this.value.asReadonly();
  private request?: Subscription;

  constructor(
    private readonly api: PaymentApi,
    private readonly rideId: () => string,
  ) {}

  /** La liste est lue et à jour : rien ne l'empêche de servir à offrir un remboursement. */
  readable(): boolean {
    const state = this.value();
    return state.kind === 'loaded' && !state.refreshing;
  }

  /** Lecture ou relecture ; la liste déjà lue reste affichée pendant la relecture. */
  load(): void {
    this.request?.unsubscribe();
    const current = this.value();
    this.value.set(current.kind === 'loaded' ? { ...current, refreshing: true } : INITIAL);
    const page = (cursor?: string) =>
      this.api.listRefunds({ rideId: this.rideId(), cursor, limit: RIDE_REFUNDS_PAGE_SIZE });
    this.request = page()
      .pipe(
        expand((result) => (result.nextCursor ? page(result.nextCursor) : EMPTY)),
        reduce((items, result) => [...items, ...result.items], [] as Refund[]),
      )
      .subscribe({
        next: (items) => this.value.set({ kind: 'loaded', items, error: null, refreshing: false }),
        error: (failure: unknown) => {
          const error: ApiError = { ...toApiError(failure), fieldErrors: [] };
          // Après un refus d'accès, plus aucun remboursement n'est gardé.
          const items = isAccessDenied(error) ? [] : this.value().items;
          this.value.set({ kind: 'error', items, error, refreshing: false });
        },
      });
  }

  /** Fermeture du volet ou refus d'accès : rien n'est gardé. */
  close(): void {
    this.request?.unsubscribe();
    this.value.set(INITIAL);
    this.key.reset();
    this.outcomeKey.reset();
  }
}
