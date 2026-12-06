import { ChangeDetectionStrategy, Component, computed, effect, input, signal } from '@angular/core';
import { AbstractControl } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';

import { validationMessage } from './form-helpers';

/**
 * Message d'erreur d'un champ, relié au champ par `aria-describedby` (identifiant `messageId`).
 * `serverKey` affiche un refus du serveur qui porte sur ce champ (doublon, par exemple).
 * L'état du contrôle (valeur, validité, « touché ») est suivi par ses événements.
 */
@Component({
  selector: 'fj-field-message',
  imports: [TranslatePipe],
  template: `
    @if (serverKey()) {
      <p class="field-error" [id]="messageId()">{{ serverKey() | translate: serverParams() }}</p>
    } @else if (message(); as current) {
      <p class="field-error" [id]="messageId()">{{ current.key | translate: current.params }}</p>
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FieldMessage {
  readonly control = input.required<AbstractControl>();
  readonly messageId = input.required<string>();
  readonly serverKey = input<string | null>(null);
  /** Valeurs insérées dans le texte du refus du serveur (`{{date}}`, par exemple). */
  readonly serverParams = input<Record<string, string> | undefined>(undefined);

  private readonly changes = signal(0);

  protected readonly message = computed(() => {
    this.changes();
    return validationMessage(this.control());
  });

  constructor() {
    effect((onCleanup) => {
      const subscription = this.control().events.subscribe(() =>
        this.changes.update((count) => count + 1),
      );
      onCleanup(() => subscription.unsubscribe());
    });
  }
}
