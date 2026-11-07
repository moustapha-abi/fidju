import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';

import { ApiError, errorMessageKey } from '../api/problem';
import { Drawer } from './drawer';
import { ErrorAnnouncement } from './error-focus';

let nextId = 0;

/**
 * Refus ou échec d'une requête, en clair : message selon le code du contrat ou le statut HTTP,
 * erreurs de champ renvoyées par le serveur, référence de trace pour le support. Jamais de code
 * technique seul.
 *
 * Une seule annonce par échec (anomalie #128) :
 * - hors d'un volet, le message s'annonce de lui-même (`role="alert"`) ;
 * - dans un volet (`fj-drawer`), ou quand `focusTarget` le demande, l'écran place le focus sur le
 *   message (`tabindex="-1"`) : c'est ce focus qui l'annonce. Le message n'est alors pas une zone
 *   d'alerte, sinon il serait lu deux fois (à son apparition, puis au focus) ; c'est un groupe
 *   nommé par le message, décrit par les erreurs de champ et la référence de trace.
 *
 * L'attribut `data-fj-error-alert` dit lequel des deux : `focus` ou `live`. Le volet et les
 * formulaires ne placent le focus que sur un message `focus` (`FOCUS_ERROR_ALERT`), jamais sur
 * un message qui s'est déjà annoncé seul (lecture d'une liste annexe en échec, par exemple).
 */
@Component({
  selector: 'fj-error-alert',
  imports: [TranslatePipe],
  template: `
    <div
      class="alert alert-error"
      tabindex="-1"
      [attr.data-fj-error-alert]="announcement()"
      [attr.role]="announcedByFocus() ? 'group' : 'alert'"
      [attr.aria-labelledby]="announcedByFocus() ? messageId : null"
      [attr.aria-describedby]="announcedByFocus() ? describedBy() : null"
    >
      <p class="alert-text" [id]="messageId">{{ messageKey() | translate }}</p>
      @if (error().fieldErrors.length > 0) {
        <ul class="alert-list" [id]="listId">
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
        <p class="alert-trace" [id]="traceId">
          {{ 'errors.trace' | translate: { traceId: error().traceId } }}
        </p>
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
  /**
   * L'écran place le focus sur le message après l'échec. Par défaut : vrai dans un volet
   * (`fj-drawer` le fait à la fin de l'enregistrement), faux ailleurs.
   */
  readonly focusTarget = input<boolean | undefined>(undefined);

  protected readonly messageId = `fj-error-alert-${++nextId}`;
  protected readonly listId = `${this.messageId}-fields`;
  protected readonly traceId = `${this.messageId}-trace`;

  private readonly inDrawer = inject(Drawer, { optional: true }) !== null;

  protected readonly announcedByFocus = computed(() => this.focusTarget() ?? this.inDrawer);
  protected readonly announcement = computed<ErrorAnnouncement>(() =>
    this.announcedByFocus() ? 'focus' : 'live',
  );

  protected readonly describedBy = computed(() => {
    const ids = [
      ...(this.error().fieldErrors.length > 0 ? [this.listId] : []),
      ...(this.error().traceId ? [this.traceId] : []),
    ];
    return ids.length > 0 ? ids.join(' ') : null;
  });

  protected messageKey(): string {
    return this.messageOverride() ?? errorMessageKey(this.error());
  }
}
