import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';

import { ApiError, errorMessageKey } from '../api/problem';

/**
 * Refus ou échec d'une requête, en clair : message selon le code du contrat ou le statut HTTP,
 * erreurs de champ renvoyées par le serveur, référence de trace pour le support. Jamais de code
 * technique seul.
 * `tabindex="-1"` : un volet y place le focus après un enregistrement refusé (`Drawer`).
 */
@Component({
  selector: 'fj-error-alert',
  imports: [TranslatePipe],
  template: `
    <div class="alert alert-error" role="alert" tabindex="-1" data-fj-error-alert>
      <p class="alert-text">{{ messageKey() | translate }}</p>
      @if (error().fieldErrors.length > 0) {
        <ul class="alert-list">
          @for (fieldError of error().fieldErrors; track $index) {
            <li>
              {{
                'errors.fieldError'
                  | translate
                    : {
                        field: (fieldLabels()[fieldError.field] ?? fieldError.field | translate),
                        message: fieldError.message,
                      }
              }}
            </li>
          }
        </ul>
      }
      @if (error().traceId) {
        <p class="alert-trace">{{ 'errors.trace' | translate: { traceId: error().traceId } }}</p>
      }
    </div>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ErrorAlert {
  readonly error = input.required<ApiError>();
  /** Clés de traduction des libellés de champ, par chemin du contrat (`plateNumber`…). */
  readonly fieldLabels = input<Record<string, string>>({});
  /** Clé de traduction qui remplace le message déduit du code ou du statut, si l'écran en sait plus. */
  readonly messageOverride = input<string | null>(null);

  protected messageKey(): string {
    return this.messageOverride() ?? errorMessageKey(this.error());
  }
}
