import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  inject,
  input,
  OnDestroy,
  output,
  viewChild,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { TranslatePipe } from '@ngx-translate/core';

let nextId = 0;

/**
 * Volet latéral de 460 px (charte, navigation du back-office), en dialogue modal natif : le
 * focus reste dans le volet, Échap le ferme, et le focus revient à l'élément qui l'a ouvert.
 * Le parent l'affiche avec `@if` et le retire à l'événement `closed`.
 * Pendant un enregistrement (`busy`), le volet ne se ferme pas : bouton « Fermer » désactivé,
 * Échap sans effet, et le dialogue rouvert si le navigateur l'a fermé malgré tout.
 */
@Component({
  selector: 'fj-drawer',
  imports: [TranslatePipe],
  template: `
    <dialog
      #dialog
      class="drawer"
      [attr.aria-labelledby]="titleId"
      [attr.aria-describedby]="subtitle() ? subtitleId : null"
      [attr.aria-busy]="busy() || null"
      (cancel)="onCancel($event)"
      (close)="onClose()"
    >
      <header class="drawer-head">
        <div>
          <h2 class="drawer-title" [id]="titleId">{{ title() }}</h2>
          @if (subtitle()) {
            <p class="drawer-subtitle" [id]="subtitleId">{{ subtitle() }}</p>
          }
        </div>
        <button
          type="button"
          class="btn btn-secondary btn-small"
          [disabled]="busy()"
          (click)="requestClose()"
        >
          {{ 'common.close' | translate }}
        </button>
      </header>
      <div class="drawer-body">
        <ng-content />
      </div>
    </dialog>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Drawer implements OnDestroy {
  readonly title = input.required<string>();
  readonly subtitle = input<string>('');
  /** Enregistrement en cours : aucune fermeture possible. */
  readonly busy = input(false);
  readonly closed = output<void>();

  protected readonly titleId = `fj-drawer-title-${++nextId}`;
  protected readonly subtitleId = `fj-drawer-subtitle-${nextId}`;

  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');
  private readonly opener = inject(DOCUMENT).activeElement as HTMLElement | null;
  private destroyed = false;

  constructor() {
    afterNextRender(() => {
      const dialog = this.dialog().nativeElement;
      if (typeof dialog.showModal === 'function') {
        dialog.showModal();
      } else {
        dialog.setAttribute('open', '');
      }
    });
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    const dialog = this.dialog().nativeElement;
    if (typeof dialog.close === 'function' && dialog.open) {
      dialog.close();
    }
    this.opener?.focus?.();
  }

  protected requestClose(): void {
    if (!this.busy()) {
      this.closed.emit();
    }
  }

  protected onCancel(event: Event): void {
    // Échap : le parent décide de la fermeture (il retire le volet).
    event.preventDefault();
    this.requestClose();
  }

  /**
   * Un navigateur peut fermer le dialogue sans tenir compte de `preventDefault` (Échap répété) :
   * pendant un enregistrement, le volet est rouvert, car le parent le garde affiché.
   */
  protected onClose(): void {
    const dialog = this.dialog().nativeElement;
    if (this.destroyed || !this.busy() || dialog.open) {
      return;
    }
    if (typeof dialog.showModal === 'function') {
      dialog.showModal();
    } else {
      dialog.setAttribute('open', '');
    }
  }
}
