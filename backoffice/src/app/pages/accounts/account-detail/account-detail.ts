import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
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
import { ACCOUNT_UPDATE_ROLES, AccountForm } from '../account-form/account-form';
import { ACCOUNT_STATUS_ROLES, AccountStatusChange } from './account-status-change';

/** Compte changé depuis le détail, et message annoncé par le volet. */
export interface AccountChange {
  readonly user: User;
  /** Clé de `fr.json` du message affiché et annoncé après le changement. */
  readonly notice: string;
}

/** Message affiché, et annoncé par le volet, après une modification réussie. */
export const EDIT_NOTICE_KEY = 'accounts.edit.saved';
/** Variante quand les rôles ont changé : le cœur a fermé les sessions du compte. */
export const EDIT_ROLES_NOTICE_KEY = 'accounts.edit.savedRoles';

/** Les rôles du compte renvoyé diffèrent de ceux d'avant la modification (ajout ou retrait). */
export function rolesDiffer(before: Pick<User, 'roles'>, after: Pick<User, 'roles'>): boolean {
  return [...before.roles].sort().join() !== [...after.roles].sort().join();
}

type DetailState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly user: User }
  | { readonly kind: 'error'; readonly error: ApiError };

/**
 * Détail d'un compte chauffeur ou back-office (L1-ACC-02, partie 2b) : le compte est relu par son
 * identifiant (`getUser`) à chaque ouverture du volet, pour montrer son état à jour, quelle que
 * soit la ligne de la liste.
 *
 * Accès au compte (L1-ACC-02, issue #83) : l'administrateur désactive un compte actif ou réactive
 * un compte désactivé, après une confirmation qui dit l'effet (`AccountStatusChange`). Après le
 * succès, le détail montre le compte renvoyé par le serveur et la page met sa ligne à jour.
 *
 * Modification (L1-ACC-02, issue #83) : « Modifier le compte » remplace le récapitulatif par le
 * formulaire prérempli (`AccountForm` avec `user`, `updateUser`). Après le succès, le détail
 * montre le compte renvoyé, le volet annonce « Compte modifié. » et le focus revient au bouton.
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
  imports: [TranslatePipe, ErrorAlert, DakarDateTimePipe, AccountStatusChange, AccountForm],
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
  /**
   * Compte modifié, désactivé ou réactivé : compte renvoyé par le serveur, pour la ligne de la
   * liste, et message annoncé par le volet.
   */
  readonly changed = output<AccountChange>();
  /** Modification ou changement d'état en cours : le volet ne peut pas être fermé. */
  readonly busy = output<boolean>();
  /**
   * Modification ou changement d'état d'issue inconnue (coupure, erreur du serveur) ou compte
   * disparu : la liste est relue à la fermeture du volet.
   */
  readonly listOutdated = output<void>();

  private readonly accountApi = inject(AccountApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private request?: Subscription;

  protected readonly roleKey = accountRoleKey;
  protected readonly languageKey = accountLanguageKey;
  protected readonly phone = formatPhoneNumber;

  protected readonly state = signal<DetailState>({ kind: 'loading' });
  /** Action « Désactiver » ou « Réactiver » offerte au compte connecté (contrat, `x-roles`). */
  protected readonly canChangeStatus = computed(() => this.auth.hasAnyRole(ACCOUNT_STATUS_ROLES));
  /** Action « Modifier le compte » offerte au compte connecté (contrat, `x-roles`). */
  protected readonly canEdit = computed(() => this.auth.hasAnyRole(ACCOUNT_UPDATE_ROLES));
  /** Formulaire de modification ouvert à la place du récapitulatif. */
  protected readonly editing = signal(false);
  /** Message affiché après une modification réussie ; annoncé par le volet. */
  protected readonly editNotice = signal<string | null>(null);
  /** Confirmation du changement d'état ouverte. */
  protected readonly confirming = signal(false);
  /** Message affiché après un changement d'état réussi ; annoncé par le volet. */
  protected readonly statusNotice = signal<string | null>(null);
  /**
   * Modification ou changement d'état en cours (sortie `busy` de l'enfant) : aucune autre action
   * ne remplace l'enfant avant sa réponse, sinon ses sorties seraient perdues (compte non mis à
   * jour, volet resté occupé). « Modifier le compte » est désactivé pendant ce temps.
   */
  protected readonly changing = signal(false);
  /** Zone d'annonce du volet : chargement, puis détail affiché. */
  protected readonly announcement = new LiveMessage<string>();

  private readonly panel = viewChild.required<ElementRef<HTMLElement>>('panel');
  private readonly statusAction = viewChild<ElementRef<HTMLButtonElement>>('statusAction');
  private readonly editAction = viewChild<ElementRef<HTMLButtonElement>>('editAction');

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

  /** « Modifier le compte » : le formulaire prérempli remplace le récapitulatif. */
  protected openEdit(): void {
    // Défense en profondeur : le bouton est désactivé pendant un changement d'état.
    if (this.changing()) {
      return;
    }
    this.statusNotice.set(null);
    this.editNotice.set(null);
    this.confirming.set(false);
    this.editing.set(true);
  }

  /** Formulaire refermé sans enregistrement : le focus revient à « Modifier le compte ». */
  protected cancelEdit(): void {
    this.editing.set(false);
    this.focusEditAction();
  }

  /**
   * Modification enregistrée : le détail montre le compte renvoyé, la page met sa ligne à jour,
   * et le focus revient à « Modifier le compte ». Le volet annonce le message affiché.
   */
  protected edited(updated: User): void {
    const state = this.state();
    const rolesChanged = state.kind === 'loaded' && rolesDiffer(state.user, updated);
    const notice = rolesChanged ? EDIT_ROLES_NOTICE_KEY : EDIT_NOTICE_KEY;
    this.editing.set(false);
    this.state.set({ kind: 'loaded', user: updated });
    this.editNotice.set(notice);
    this.changed.emit({ user: updated, notice });
    this.focusEditAction();
  }

  /** Focus sur « Modifier le compte », le haut du détail (et son message) remis en vue. */
  private focusEditAction(): void {
    afterNextRender(
      () => {
        this.editAction()?.nativeElement.focus({ preventScroll: true });
        // Le volet défile jusqu'en haut : titre, message et bouton visibles ensemble.
        let scroller = this.panel().nativeElement.parentElement;
        while (scroller && scroller.tagName !== 'BODY') {
          scroller.scrollTop = 0;
          if (scroller.tagName === 'DIALOG') {
            break;
          }
          scroller = scroller.parentElement;
        }
      },
      { injector: this.injector },
    );
  }

  /** « Désactiver le compte » ou « Réactiver le compte » : la confirmation prend le focus. */
  protected openConfirm(): void {
    // Défense en profondeur : le bouton n'est pas affiché pendant une modification.
    if (this.changing()) {
      return;
    }
    this.statusNotice.set(null);
    this.editNotice.set(null);
    this.confirming.set(true);
  }

  /** Confirmation refermée sans envoi : le focus revient au bouton qui l'a ouverte. */
  protected dismissConfirm(): void {
    this.confirming.set(false);
    this.focusStatusAction();
  }

  /**
   * Changement d'état enregistré : le détail montre le compte renvoyé, la page met sa ligne à
   * jour, et le focus va au bouton de l'action inverse. Le volet annonce le message affiché
   * (une seule annonce, `doneAnnouncement`).
   */
  protected statusChanged(updated: User): void {
    this.confirming.set(false);
    this.state.set({ kind: 'loaded', user: updated });
    const notice = statusNoticeKey(updated);
    this.statusNotice.set(notice);
    this.changed.emit({ user: updated, notice });
    this.focusStatusAction();
  }

  private focusStatusAction(): void {
    afterNextRender(() => this.statusAction()?.nativeElement.focus(), { injector: this.injector });
  }

  /** Requête de l'enfant (modification ou changement d'état) commencée ou finie. */
  protected setBusy(value: boolean): void {
    this.changing.set(value);
    this.busy.emit(value);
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
    this.confirming.set(false);
    this.editing.set(false);
    this.statusNotice.set(null);
    this.editNotice.set(null);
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

/** Message affiché, et annoncé par le volet, après un changement d'état réussi. */
export function statusNoticeKey(updated: Pick<User, 'enabled'>): string {
  return updated.enabled ? 'accounts.status.activated' : 'accounts.status.deactivated';
}
