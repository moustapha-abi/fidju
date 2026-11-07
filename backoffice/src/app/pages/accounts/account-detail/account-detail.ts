import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  input,
  OnInit,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { AccountApi } from '../../../api/account-api.service';
import { User } from '../../../api/account.models';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { ErrorAlert } from '../../../shared/error-alert';
import { focusErrorAlertIn } from '../../../shared/error-focus';
import { DakarDateTimePipe } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import { formatPhoneNumber } from '../../rides/ride-format';
import { accountLanguageKey, accountRoleKey } from '../account-format';

type DetailState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly user: User }
  | { readonly kind: 'error'; readonly error: ApiError };

/**
 * Détail d'un compte chauffeur ou back-office (L1-ACC-02, partie 2b), en consultation seule : le
 * compte est relu par son identifiant (`getUser`) à chaque ouverture du volet, pour montrer son
 * état à jour, quelle que soit la ligne de la liste.
 *
 * Affiche les champs du schéma `User` utiles à l'administrateur : identité, rôles, état,
 * coordonnées (numéro, courriel), langue, profil chauffeur (matricule, numéro de permis) et date
 * de création (fuseau `Africa/Dakar`). Jamais l'identifiant technique du compte. Les textes reçus
 * (noms, courriel, matricule) ne sont rendus que par l'interpolation d'Angular, jamais
 * `innerHTML`, et ne sont jamais journalisés.
 *
 * Erreurs : message choisi par le statut, sans texte reçu du serveur ; réessai sauf refus 403 ou
 * compte introuvable (404), reconnexion après un 401. Le volet se ferme toujours par « Fermer ».
 */
@Component({
  selector: 'fj-account-detail',
  imports: [TranslatePipe, ErrorAlert, DakarDateTimePipe],
  templateUrl: './account-detail.html',
  styleUrl: './account-detail.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AccountDetail implements OnInit {
  /** Identifiant du compte ouvert depuis la liste. */
  readonly userId = input.required<string>();
  /**
   * Session expirée (401) ou droit refusé (403) à la lecture du compte : la page efface la liste
   * derrière le volet, comme après un échec de première lecture.
   */
  readonly accessLost = output<ApiError>();

  private readonly accountApi = inject(AccountApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private request?: Subscription;

  protected readonly roleKey = accountRoleKey;
  protected readonly languageKey = accountLanguageKey;
  protected readonly phone = formatPhoneNumber;

  protected readonly state = signal<DetailState>({ kind: 'loading' });
  /** Zone d'annonce du volet : chargement, puis détail affiché. */
  protected readonly announcement = new LiveMessage<string>();

  private readonly panel = viewChild.required<ElementRef<HTMLElement>>('panel');

  constructor() {
    // À l'ouverture, le focus va au détail, qui reste en place quel que soit l'état.
    afterNextRender(() => this.panel().nativeElement.focus());
    inject(DestroyRef).onDestroy(() => {
      this.announcement.cancel();
      this.request?.unsubscribe();
    });
  }

  ngOnInit(): void {
    this.load();
  }

  /** Lecture du compte (aussi « Réessayer ») ; le focus revient au détail. */
  protected retry(): void {
    this.load();
    afterNextRender(() => this.panel().nativeElement.focus(), { injector: this.injector });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Message de l'échec : un compte introuvable a son propre message. */
  protected errorOverride(error: ApiError): string | null {
    return error.status === 404 ? 'accounts.detail.notFound' : null;
  }

  /** Réessayer a un sens après une coupure, une erreur du serveur ou un refus passager. */
  protected canRetry(error: ApiError): boolean {
    return error.status !== 401 && error.status !== 403 && error.status !== 404;
  }

  private load(): void {
    this.request?.unsubscribe();
    this.state.set({ kind: 'loading' });
    this.announcement.set('accounts.detail.loading');
    this.request = this.accountApi.getUser(this.userId()).subscribe({
      next: (user) => {
        this.state.set({ kind: 'loaded', user });
        this.announcement.set('accounts.detail.loaded');
      },
      error: (failure: unknown) => {
        // Les messages reçus du serveur ne sont jamais affichés tels quels.
        const error: ApiError = { ...toApiError(failure), fieldErrors: [] };
        this.state.set({ kind: 'error', error });
        if (error.status === 401 || error.status === 403) {
          this.accessLost.emit(error);
        }
        // Le message d'erreur porte seul l'annonce, par le focus (`ErrorAlert` dans un volet).
        this.announcement.set(null);
        afterNextRender(() => focusErrorAlertIn(this.panel().nativeElement)?.focus(), {
          injector: this.injector,
        });
      },
    });
  }
}
