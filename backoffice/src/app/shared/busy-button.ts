import { DestroyRef, Directive, ElementRef, inject, input } from '@angular/core';

/**
 * Bouton d'enregistrement pendant la requête : inactif (`aria-disabled`) sans `disabled`, pour
 * que le focus reste sur lui au lieu de partir sur `body` quand on vient de l'activer. Le style
 * est celui d'un bouton désactivé (charte §5) ; les clics, Entrée et Espace sont ignorés, et
 * l'envoi du formulaire est empêché.
 */
@Directive({
  selector: 'button[fjBusy]',
  host: {
    '[attr.aria-disabled]': 'fjBusy() || null',
  },
})
export class BusyButton {
  /** Enregistrement en cours. */
  readonly fjBusy = input(false);

  constructor() {
    const button = inject<ElementRef<HTMLButtonElement>>(ElementRef).nativeElement;
    // Écoute en phase de capture : elle passe avant le `(click)` du gabarit et avant l'envoi.
    const ignore = (event: Event) => {
      if (this.fjBusy()) {
        event.preventDefault();
        event.stopImmediatePropagation();
      }
    };
    button.addEventListener('click', ignore, { capture: true });
    inject(DestroyRef).onDestroy(() =>
      button.removeEventListener('click', ignore, { capture: true }),
    );
  }
}
