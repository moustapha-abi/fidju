import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  OnInit,
  signal,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { AccountApi, UserListQuery } from '../../api/account-api.service';
import { STAFF_ROLES, StaffRole, User } from '../../api/account.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { LiveMessage } from '../../shared/live-message';
import { accountEmployeeNumber, accountName, accountRoleKey } from './account-format';
import { AccountChange, AccountDetail } from './account-detail/account-detail';
import { AccountForm } from './account-form/account-form';
import { BackHome } from '../../shared/back-home';

/** Rôles du contrat (`x-roles`) de `listUsers` et de `getUser` : l'administrateur seul. */
export const ACCOUNT_READ_ROLES: readonly BackofficeRole[] = ['ADMIN'];

/** Rôles du contrat (`x-roles`) de `createUser` : l'administrateur seul. */
export const ACCOUNT_CREATE_ROLES: readonly BackofficeRole[] = ['ADMIN'];

/** Taille d'une page de comptes (`limit`, de 1 à 100 dans le contrat). */
export const ACCOUNT_PAGE_SIZE = 20;

/** Filtres appliqués : paramètres de `listUsers` sans curseur ni taille de page. */
type AccountFilters = Pick<UserListQuery, 'role' | 'enabled'>;

interface AccountsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly User[];
  readonly nextCursor: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
}

const INITIAL_ACCOUNTS: AccountsState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
};

/** Annonce du bloc : clé de traduction et paramètres. */
interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/**
 * « Comptes » (L1-ACC-02, parties 2b et 2c) : annuaire des comptes chauffeurs et back-office,
 * réservé à l'administrateur, et création d'un compte dans un volet (« Créer un compte »,
 * `createUser`). Le volet de détail modifie (`updateUser`), désactive ou réactive un compte
 * (`deactivateUser`, `activateUser`, issue #83) ; la ligne du compte prend alors le compte renvoyé
 * par le serveur.
 *
 * La liste est lue page par page (`listUsers`), de la création la plus récente à la plus ancienne
 * (tri du serveur), filtrée par rôle et par état (actif, désactivé). Elle ne montre que ce qui
 * sert à repérer un compte : nom, rôles, matricule d'un chauffeur, état. Ni identifiant technique,
 * ni numéro, ni courriel dans la liste ; le volet de détail, relu par `getUser` à chaque
 * ouverture, montre les coordonnées du compte ouvert.
 *
 * Erreurs : message choisi par le statut, jamais de texte reçu du serveur ; reconnexion après un
 * 401, ni réessai ni reconnexion après un 403, « Réessayer » sinon.
 */
@Component({
  selector: 'fj-accounts',
  imports: [
    BackHome,
    TranslatePipe,
    ReactiveFormsModule,
    ErrorAlert,
    Drawer,
    AccountDetail,
    AccountForm,
  ],
  templateUrl: './accounts.html',
  styleUrl: './accounts.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Accounts implements OnInit {
  private readonly accountApi = inject(AccountApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private accountsRequest?: Subscription;

  protected readonly roles = STAFF_ROLES;

  protected readonly filters = inject(NonNullableFormBuilder).group({
    role: '' as StaffRole | '',
    enabled: '' as 'true' | 'false' | '',
  });

  /** Filtres de la liste affichée, repris par « Afficher plus » et « Actualiser ». */
  private applied: AccountFilters = {};
  protected readonly filtered = signal(false);

  protected readonly accounts = signal<AccountsState>(INITIAL_ACCOUNTS);
  /** Texte annoncé par la zone `aria-live` du bloc. */
  protected readonly announcement = new LiveMessage<Notice>();

  /** Compte dont le volet de détail est ouvert. */
  protected readonly detailing = signal<User | null>(null);
  /**
   * Modification, désactivation ou réactivation en cours dans le volet de détail : il ne peut pas
   * être fermé.
   */
  protected readonly savingStatus = signal(false);
  /** Message annoncé par le volet de détail après une modification ou un changement d'état. */
  protected readonly statusDone = signal<string | null>(null);
  /**
   * Liste à relire à la fermeture du détail : changement d'état d'issue inconnue, compte
   * disparu, ou compte changé alors qu'un filtre d'état est appliqué.
   */
  protected reloadAfterDetail = false;

  protected readonly canCreate = computed(() => this.auth.hasAnyRole(ACCOUNT_CREATE_ROLES));
  /** Volet « Créer un compte » ouvert. */
  protected readonly creating = signal(false);
  /** Création en cours : le volet ne peut pas être fermé. */
  protected readonly savingAccount = signal(false);
  /**
   * Un envoi du volet ouvert a échoué sans issue connue : le compte a pu être créé, la liste est
   * relue à la fermeture du volet.
   */
  protected outcomeUnknown = false;
  /** Message de la page après une création (zone `aria-live` polie, hors du volet). */
  protected readonly notice = signal<string | null>(null);

  protected readonly errorKey = errorMessageKey;
  protected readonly roleKey = accountRoleKey;
  protected readonly name = accountName;
  protected readonly employeeNumber = accountEmployeeNumber;

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.announcement.cancel();
      this.accountsRequest?.unsubscribe();
    });
  }

  ngOnInit(): void {
    this.loadAccounts();
  }

  /**
   * Première page avec les filtres appliqués (aussi « Actualiser » et « Réessayer ») : liste
   * effacée pendant la lecture, résumé annoncé à la fin. Une lecture encore en cours est
   * abandonnée : ses lignes ne rejoignent jamais la nouvelle liste.
   */
  protected loadAccounts(): void {
    this.announcement.set({ key: 'accounts.loading' });
    this.accounts.set({ ...INITIAL_ACCOUNTS });
    this.accountsRequest?.unsubscribe();
    this.accountsRequest = this.accountApi
      .listUsers({ ...this.applied, limit: ACCOUNT_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          this.accounts.set({
            ...INITIAL_ACCOUNTS,
            kind: 'loaded',
            items: page.items,
            nextCursor: page.nextCursor,
          });
          this.announcement.set(this.summary(page.items.length));
        },
        error: (failure: unknown) => {
          this.accounts.set({ ...INITIAL_ACCOUNTS, kind: 'error', error: toApiError(failure) });
          // Le message d'erreur (`role="alert"`) porte seul l'annonce.
          this.announcement.set(null);
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), avec les mêmes filtres, ajoutée sous la liste. */
  protected loadMore(): void {
    const state = this.accounts();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    this.accounts.set({ ...state, error: null, loadingMore: true });
    this.accountsRequest?.unsubscribe();
    this.accountsRequest = this.accountApi
      .listUsers({ ...this.applied, cursor, limit: ACCOUNT_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.accounts();
          const items = [...latest.items, ...page.items];
          this.accounts.set({
            ...latest,
            items,
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
          this.announcement.set(this.summary(items.length));
        },
        error: (failure: unknown) => {
          const error = toApiError(failure);
          if (isAccessLost(error)) {
            this.accessLost(error);
            return;
          }
          this.accounts.set({
            ...this.accounts(),
            error,
            retry: 'more',
            loadingMore: false,
          });
        },
      });
  }

  /**
   * Session expirée (401) ou droit retiré (403), sur « Afficher plus » ou à l'ouverture du
   * détail : traité comme un échec de première lecture. La liste déjà affichée est effacée,
   * pour ne plus montrer de comptes à une session qui n'y a plus droit ; le message propose de
   * se reconnecter après un 401, rien après un 403.
   */
  protected accessLost(error: ApiError): void {
    this.accountsRequest?.unsubscribe();
    this.accountsRequest = undefined;
    this.accounts.set({ ...INITIAL_ACCOUNTS, kind: 'error', error: { ...error, fieldErrors: [] } });
    this.announcement.set(null);
  }

  protected retryAccounts(): void {
    if (this.accounts().retry === 'more') {
      this.loadMore();
    } else {
      this.loadAccounts();
    }
  }

  protected applyFilters(): void {
    const { role, enabled } = this.filters.getRawValue();
    const applied: AccountFilters = {};
    if (role) {
      applied.role = role;
    }
    if (enabled) {
      applied.enabled = enabled === 'true';
    }
    this.applied = applied;
    this.filtered.set(Object.keys(applied).length > 0);
    this.loadAccounts();
  }

  protected resetFilters(): void {
    this.filters.reset();
    this.applied = {};
    this.filtered.set(false);
    this.loadAccounts();
  }

  /** Volet de détail : le compte est relu par son identifiant à chaque ouverture. */
  protected openDetail(item: User): void {
    this.notice.set(null);
    this.savingStatus.set(false);
    this.statusDone.set(null);
    this.reloadAfterDetail = false;
    this.detailing.set(item);
  }

  /** Changement d'état en cours ou terminé dans le détail. */
  protected statusBusy(busy: boolean): void {
    if (busy) {
      this.statusDone.set(null);
    }
    this.savingStatus.set(busy);
  }

  /**
   * Compte modifié, désactivé ou réactivé depuis le détail : sa ligne, et le sous-titre du volet,
   * prennent le compte renvoyé par le serveur. Avec un filtre (rôle ou état), le compte peut ne
   * plus y correspondre : la liste est relue à la fermeture du volet.
   */
  protected accountChanged({ user: updated, notice }: AccountChange): void {
    this.statusDone.set(notice);
    const state = this.accounts();
    this.accounts.set({
      ...state,
      items: state.items.map((item) => (item.id === updated.id ? updated : item)),
    });
    if (this.detailing()?.id === updated.id) {
      this.detailing.set(updated);
    }
    if (this.applied.enabled !== undefined || this.applied.role !== undefined) {
      this.reloadAfterDetail = true;
    }
  }

  /** « Créer un compte » : volet vide, le focus sur le premier champ. */
  protected openCreate(): void {
    this.notice.set(null);
    this.savingAccount.set(false);
    this.outcomeUnknown = false;
    this.creating.set(true);
  }

  /**
   * Fermeture refusée pendant l'enregistrement ; le volet rend le focus à « Créer un compte ».
   * Après un échec d'issue inconnue, la liste est relue.
   */
  protected closeCreate(): void {
    if (this.savingAccount()) {
      return;
    }
    this.creating.set(false);
    if (this.outcomeUnknown) {
      this.outcomeUnknown = false;
      this.loadAccounts();
    }
  }

  /**
   * Compte créé : volet fermé, création annoncée, filtres effacés (le compte peut ne pas y
   * correspondre) et liste relue, le nouveau compte en tête (tri du serveur). L'annonce ne
   * reprend ni le nom, ni le numéro, ni le courriel.
   */
  protected accountCreated(): void {
    this.savingAccount.set(false);
    this.outcomeUnknown = false;
    this.creating.set(false);
    this.notice.set('accounts.notice.created');
    this.filters.reset();
    this.applied = {};
    this.filtered.set(false);
    this.loadAccounts();
  }

  /**
   * Volet fermé : le volet rend le focus au bouton qui l'a ouvert. Si ce bouton a disparu (liste
   * relue entre-temps), le focus va à la ligne du compte, ou à défaut à « Actualiser ».
   */
  protected closeDetail(): void {
    const target = this.detailing();
    if (!target || this.savingStatus()) {
      return;
    }
    this.detailing.set(null);
    this.statusDone.set(null);
    if (this.reloadAfterDetail && this.accounts().kind === 'loaded') {
      this.reloadAfterDetail = false;
      this.loadAccounts();
    }
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        if (active && active !== this.document.body && this.host.nativeElement.contains(active)) {
          return;
        }
        const root = this.host.nativeElement;
        const fallback =
          Array.from(root.querySelectorAll<HTMLElement>('[data-account-detail]')).find(
            (item) => item.dataset['accountDetail'] === target.id,
          ) ?? root.querySelector<HTMLElement>('[data-testid="accounts-refresh"]');
        fallback?.focus();
      },
      { injector: this.injector },
    );
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  /** Clé du résumé de lecture : aucun, un ou plusieurs comptes affichés. */
  protected countKey(count: number): string {
    if (count === 0) {
      return 'accounts.countNone';
    }
    return count === 1 ? 'accounts.countOne' : 'accounts.countMany';
  }

  private summary(count: number): Notice {
    return { key: this.countKey(count), params: { count: String(count) } };
  }
}

/** Échec qui retire l'accès à l'annuaire : session expirée (401) ou droit refusé (403). */
export function isAccessLost(error: ApiError): boolean {
  return error.status === 401 || error.status === 403;
}
