import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';

import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, toApiError } from '../../api/problem';
import { PromoCodeApi } from '../../api/promo-code-api.service';
import { PromoCode, PromoCodeUpdate } from '../../api/promo-code.models';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';
import { isOutcomeUnknown } from './promo-code-format';

/** Confirmation de la désactivation (`updatePromoCode` avec `active: false`), L1-PRC-02. */
@Component({
  selector: 'fj-promo-code-deactivate',
  imports: [TranslatePipe, ErrorAlert, BusyButton],
  template: `
    <p class="question">
      {{ 'promoCodes.deactivate.question' | translate: { code: promo().code } }}
    </p>
    <ul class="effects">
      <li>{{ 'promoCodes.deactivate.effect1' | translate }}</li>
      <li>{{ 'promoCodes.deactivate.effect2' | translate }}</li>
      <li>{{ 'promoCodes.deactivate.effect3' | translate }}</li>
    </ul>
    @if (error(); as failure) {
      <fj-error-alert [error]="failure" [messageOverride]="errorText()" />
    }
    <div class="form-actions">
      <button
        type="button"
        class="btn btn-secondary"
        [disabled]="saving()"
        (click)="cancelled.emit()"
      >
        {{ 'common.cancel' | translate }}
      </button>
      <button
        type="button"
        class="btn btn-primary"
        data-testid="promo-deactivate-submit"
        [fjBusy]="saving()"
        (click)="confirm()"
      >
        {{
          (saving() ? 'common.saving' : error() ? 'common.retry' : 'promoCodes.deactivate.submit')
            | translate
        }}
      </button>
    </div>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: 14px;
    }

    .question {
      margin: 0;
      font-size: 1.05rem;
      font-weight: 800;
      overflow-wrap: anywhere;
    }

    .effects {
      margin: 0;
      padding-left: 20px;
      line-height: 1.6;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PromoCodeDeactivate {
  readonly promo = input.required<PromoCode>();
  readonly saved = output<PromoCode>();
  readonly cancelled = output<void>();
  readonly busy = output<boolean>();
  readonly uncertain = output<void>();
  readonly accessLost = output<ApiError>();

  private readonly api = inject(PromoCodeApi);
  private readonly key = new IdempotencyKey();

  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly errorText = signal<string | null>(null);

  protected confirm(): void {
    if (this.saving()) {
      return;
    }
    const body: PromoCodeUpdate = { active: false };
    this.saving.set(true);
    this.busy.emit(true);
    this.error.set(null);
    this.api.updatePromoCode(this.promo().id, body, this.key.for(body)).subscribe({
      next: (result) => {
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(result);
      },
      error: (failure: unknown) => {
        const error = toApiError(failure);
        this.key.afterFailure(error);
        this.saving.set(false);
        this.busy.emit(false);
        if (error.status === 401 || error.status === 403) {
          this.accessLost.emit(error);
          return;
        }
        if (isOutcomeUnknown(error)) {
          this.uncertain.emit();
        }
        this.errorText.set(
          error.status === 0
            ? 'promoCodes.deactivate.uncertain'
            : error.status >= 500
              ? 'promoCodes.deactivate.serverError'
              : null,
        );
        this.error.set({ ...error, fieldErrors: [] });
      },
    });
  }
}
