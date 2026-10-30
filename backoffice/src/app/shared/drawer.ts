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
      (cancel)="onCancel($event)"
    >
      <header class="drawer-head">
        <div>
          <h2 class="drawer-title" [id]="titleId">{{ title() }}</h2>
          @if (subtitle()) {
            <p class="drawer-subtitle" [id]="subtitleId">{{ subtitle() }}</p>
          }
        </div>
        <button type="button" class="btn btn-secondary btn-small" (click)="closed.emit()">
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
  readonly closed = output<void>();

  protected readonly titleId = `fj-drawer-title-${++nextId}`;
  protected readonly subtitleId = `fj-drawer-subtitle-${nextId}`;

  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');
  private readonly opener = inject(DOCUMENT).activeElement as HTMLElement | null;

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
    const dialog = this.dialog().nativeElement;
    if (typeof dialog.close === 'function' && dialog.open) {
      dialog.close();
    }
    this.opener?.focus?.();
  }

  protected onCancel(event: Event): void {
    // Échap : le parent décide de la fermeture (il retire le volet).
    event.preventDefault();
    this.closed.emit();
  }
}
