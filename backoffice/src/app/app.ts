import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  inject,
  viewChild,
} from '@angular/core';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { filter, skip } from 'rxjs';

import { NAVIGATION } from './layout/navigation';

/** Coquille du back-office : menu latéral noir et zone de contenu. */
@Component({
  selector: 'fj-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, TranslatePipe],
  templateUrl: './app.html',
  styleUrl: './app.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class App {
  protected readonly navigation = NAVIGATION;

  private readonly main = viewChild.required<ElementRef<HTMLElement>>('main');

  constructor() {
    // Au clavier et au lecteur d'écran, chaque changement de page ramène le focus sur le contenu.
    const subscription = inject(Router)
      .events.pipe(
        filter((event) => event instanceof NavigationEnd),
        skip(1),
      )
      .subscribe(() => this.focusMain());
    inject(DestroyRef).onDestroy(() => subscription.unsubscribe());
  }

  protected skipToContent(event: Event): void {
    event.preventDefault();
    this.focusMain();
  }

  private focusMain(): void {
    this.main().nativeElement.focus();
  }
}
