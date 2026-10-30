import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  viewChild,
} from '@angular/core';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { filter, skip } from 'rxjs';

import { AuthService } from './auth/auth.service';
import { NAVIGATION } from './layout/navigation';

/**
 * Coquille du back-office : menu latéral noir, en-tête avec l'utilisateur connecté et zone de
 * contenu. Sans session valide, un écran d'état remplace la coquille (connexion en cours,
 * échec, session expirée).
 */
@Component({
  selector: 'fj-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, TranslatePipe],
  templateUrl: './app.html',
  styleUrl: './app.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class App {
  protected readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  /** Entrées du menu ouvertes aux rôles de l'utilisateur. */
  protected readonly navigation = computed(() =>
    NAVIGATION.filter((item) => this.auth.hasAnyRole(item.roles)),
  );

  protected readonly initials = computed(() => {
    const name = this.auth.session()?.displayName ?? '';
    return name
      .split(/\s+/)
      .filter(Boolean)
      .slice(0, 2)
      .map((part) => part[0]?.toLocaleUpperCase('fr-FR'))
      .join('');
  });

  private readonly main = viewChild<ElementRef<HTMLElement>>('main');

  constructor() {
    // Au clavier et au lecteur d'écran, chaque changement de page ramène le focus sur le contenu.
    const subscription = this.router.events
      .pipe(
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

  protected login(): void {
    this.auth.login(this.router.url);
  }

  protected logout(): void {
    this.auth.logout();
  }

  private focusMain(): void {
    this.main()?.nativeElement.focus();
  }
}
