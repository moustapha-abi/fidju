import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DriverDocumentApi } from '../../../api/driver-document-api.service';
import { DriverDocument } from '../../../api/driver-document.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, isAccessDenied, toApiError } from '../../../api/problem';
import { BusyButton } from '../../../shared/busy-button';
import { DakarDateTimePipe, CalendarDayPipe } from '../../../shared/format.pipes';
import { ErrorAlert } from '../../../shared/error-alert';
import { DocumentBadge } from '../document-badge';

/**
 * « Supprimer la pièce ? » (`deleteDriverDocument`, L1-DRV-03) : suppression définitive après
 * confirmation. Sans réponse, la demande se renvoie avec la même `Idempotency-Key`.
 */
@Component({
  selector: 'fj-document-delete',
  imports: [
    BusyButton,
    CalendarDayPipe,
    DakarDateTimePipe,
    DocumentBadge,
    ErrorAlert,
    TranslatePipe,
  ],
  templateUrl: './document-delete.html',
  styleUrl: '../document-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DocumentDelete {
  readonly document = input.required<DriverDocument>();
  readonly online = input(true);

  readonly removed = output<DriverDocument>();
  readonly cancelled = output<void>();
  readonly stale = output<void>();
  readonly refresh = output<void>();
  readonly denied = output<ApiError>();
  readonly busy = output<boolean>();

  private readonly api = inject(DriverDocumentApi);
  private readonly key = new IdempotencyKey();
  private request?: Subscription;

  protected readonly saving = signal(false);
  /** `unconfirmed` : pas de réponse ; `server` : erreur 5xx ; `gone` : déjà supprimée. */
  protected readonly outcome = signal<'unconfirmed' | 'server' | 'gone' | null>(null);
  protected readonly error = signal<ApiError | null>(null);

  constructor() {
    inject(DestroyRef).onDestroy(() => this.request?.unsubscribe());
  }

  protected confirm(): void {
    if (this.saving() || !this.online()) {
      return;
    }
    const document = this.document();
    this.saving.set(true);
    this.error.set(null);
    this.busy.emit(true);
    this.request = this.api
      .remove(document.driverId, document.id, this.key.for({ documentId: document.id }))
      .subscribe({
        next: () => {
          this.key.reset();
          this.saving.set(false);
          this.busy.emit(false);
          this.removed.emit(document);
        },
        error: (failure: unknown) => this.failed(toApiError(failure)),
      });
  }

  private failed(error: ApiError): void {
    this.key.afterFailure(error);
    this.saving.set(false);
    this.outcome.set(null);
    if (isAccessDenied(error)) {
      this.busy.emit(false);
      this.denied.emit(error);
      return;
    }
    if (error.status === 404) {
      this.outcome.set('gone');
      this.stale.emit();
    } else if (error.status === 0 || error.status >= 500) {
      this.outcome.set(error.status === 0 ? 'unconfirmed' : 'server');
      this.stale.emit();
    } else {
      this.error.set(error);
    }
    this.busy.emit(false);
  }
}
