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
  viewChild,
} from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { forkJoin, of, Subscription } from 'rxjs';

import { AccountDeletionApi, AccountDeletionQuery } from '../../api/account-deletion-api.service';
import {
  AccountDeletionRequest,
  AccountDeletionRequestPage,
  PassengerAccountLookupResult,
} from '../../api/account-deletion.models';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, isAccessDenied, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackHome } from '../../shared/back-home';
import { BusyButton } from '../../shared/busy-button';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { DakarDateTimePipe } from '../../shared/format.pipes';
import { formatPhoneNumber, phoneValidator, toE164 } from '../../shared/phone';
import {
  ACCOUNT_DELETION_ROLES,
  channelKey,
  dakarDay,
  maskedPhone,
  mergeRequests,
  statusBadge,
} from './account-deletion-format';
import { DeletionForm } from './deletion-form/deletion-form';
import { SupIcon } from './sup-icon';
import { SupText } from './sup-text';

/** Taille d'une page de chaque lecture (`limit`, de 1 à 100 dans le contrat). */
export const DELETION_PAGE_SIZE = 50;

/**
 * « Demandes reçues hors de l'application, et effacements en échec ou en retard » : le contrat
 * combine ses filtres par « et », d'où trois lectures réunies.
 */
export const DELETION_QUERIES: readonly AccountDeletionQuery[] = [
  { channel: 'EMAIL' },
  { status: 'FAILED' },
  { overdue: true },
];

interface ListState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly AccountDeletionRequest[];
  /** Curseur suivant de chaque lecture de `DELETION_QUERIES`. */
  readonly cursors: readonly (string | null)[];
  readonly error: ApiError | null;
  readonly loadingMore: boolean;
}

const LOADING: ListState = {
  kind: 'loading',
  items: [],
  cursors: [],
  error: null,
  loadingMore: false,
};

interface FoundAccount {
  readonly account: PassengerAccountLookupResult;
  /** Numéro saisi (E.164) : la réponse du serveur ne le rend pas. */
  readonly phoneNumber: string;
}

type SearchState =
  | { readonly kind: 'idle' | 'searching' | 'invalid' | 'none' }
  | ({ readonly kind: 'found' } & FoundAccount)
  | { readonly kind: 'error'; readonly error: ApiError };

/**
 * « Support » (L1-ACC-03) : suivi des demandes de suppression de compte passager et lancement, par
 * le support client ou l'administrateur, d'une suppression demandée par courriel. Le numéro
 * cherché reste en mémoire : ni adresse, ni stockage, ni journal. La liste ne montre que le numéro
 * masqué rendu par le serveur.
 */
@Component({
  selector: 'fj-account-deletions',
  imports: [
    BackHome,
    BusyButton,
    DakarDateTimePipe,
    DeletionForm,
    Drawer,
    ErrorAlert,
    ReactiveFormsModule,
    SupIcon,
    SupText,
    TranslatePipe,
  ],
  templateUrl: './account-deletions.html',
  styleUrl: './account-deletions.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AccountDeletions implements OnInit {
  private readonly api = inject(AccountDeletionApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private listRequest?: Subscription;
  private searchRequest?: Subscription;
  private consultRequest?: Subscription;

  protected readonly phone = formatPhoneNumber;
  protected readonly day = dakarDay;
  protected readonly masked = maskedPhone;
  protected readonly badge = statusBadge;
  protected readonly channel = channelKey;
  protected readonly isAccessDenied = isAccessDenied;

  /** Gardée par la page : un nouvel essai après réouverture du volet reprend la même clé. */
  protected readonly idempotency = new IdempotencyKey();

  protected readonly number = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, phoneValidator],
  });

  /** Rôle non prévu, ou refus 403 du serveur : la page n'affiche plus aucune donnée. */
  private readonly refused = signal(false);
  protected readonly allowed = computed(
    () => !this.refused() && this.auth.hasAnyRole(ACCOUNT_DELETION_ROLES),
  );
  protected readonly list = signal<ListState>(LOADING);
  protected readonly search = signal<SearchState>({ kind: 'idle' });
  protected readonly hasMore = computed(() => this.list().cursors.some((cursor) => cursor));
  /** Demandes mises en évidence (lancée ou consultée depuis la recherche). */
  protected readonly highlighted = signal<string | null>(null);
  /** Demande lancée ou consultée, gardée même si les lectures ne la rendent pas. */
  private readonly pinned = signal<AccountDeletionRequest | null>(null);
  protected readonly rows = computed(() => {
    const pinned = this.pinned();
    return mergeRequests(this.list().items, pinned ? [pinned] : []);
  });
  /** Demande enregistrée : annonce de la réussite, avec la date de réponse si le cœur la donne. */
  protected readonly launched = signal<AccountDeletionRequest | null>(null);
  protected readonly deleting = signal<FoundAccount | null>(null);
  protected readonly saving = signal(false);
  /** Un envoi est resté sans réponse : la liste est relue à la fermeture du volet. */
  private outcomeUnknown = false;

  private readonly searchInput = viewChild<ElementRef<HTMLInputElement>>('searchInput');

  constructor() {
    inject(DestroyRef).onDestroy(() => this.cancelRequests());
  }

  ngOnInit(): void {
    if (this.allowed()) {
      this.load();
    }
  }

  protected load(): void {
    this.listRequest?.unsubscribe();
    this.list.set(LOADING);
    this.listRequest = forkJoin(
      DELETION_QUERIES.map((query) => this.api.list({ ...query, limit: DELETION_PAGE_SIZE })),
    ).subscribe({
      next: (pages) => this.showPages([], pages),
      error: (failure: unknown) => {
        const error = toApiError(failure);
        if (error.status === 403) {
          this.accessRefused();
          return;
        }
        this.list.set({ ...LOADING, kind: 'error', error });
      },
    });
  }

  protected loadMore(): void {
    const state = this.list();
    if (state.kind !== 'loaded' || state.loadingMore) {
      return;
    }
    this.list.set({ ...state, loadingMore: true, error: null });
    this.listRequest?.unsubscribe();
    this.listRequest = forkJoin(
      DELETION_QUERIES.map((query, index) => {
        const cursor = state.cursors[index];
        return cursor
          ? this.api.list({ ...query, cursor, limit: DELETION_PAGE_SIZE })
          : of<AccountDeletionRequestPage>({ items: [], nextCursor: null });
      }),
    ).subscribe({
      next: (pages) => this.showPages(state.items, pages),
      error: (failure: unknown) => {
        const error = toApiError(failure);
        if (isAccessDenied(error)) {
          this.accessLost(error);
          return;
        }
        this.list.set({ ...state, loadingMore: false, error });
      },
    });
  }

  /** Le résultat affiché ne vaut que pour le numéro cherché : il disparaît dès qu'on le change. */
  protected numberEdited(): void {
    this.searchRequest?.unsubscribe();
    this.search.set({ kind: 'idle' });
  }

  protected lookUp(): void {
    if (this.search().kind === 'searching') {
      return;
    }
    this.launched.set(null);
    if (this.number.invalid) {
      this.search.set({ kind: 'invalid' });
      this.searchInput()?.nativeElement.focus();
      return;
    }
    const phoneNumber = toE164(this.number.value);
    this.search.set({ kind: 'searching' });
    this.searchRequest?.unsubscribe();
    this.searchRequest = this.api.lookUp(phoneNumber).subscribe({
      next: (account) => {
        this.search.set({ kind: 'found', account, phoneNumber });
        if (account.activeDeletionRequestId) {
          this.consult(account.activeDeletionRequestId);
        }
      },
      error: (failure: unknown) => {
        const error = toApiError(failure);
        if (error.status === 403) {
          this.accessRefused();
        } else if (error.status === 404) {
          this.search.set({ kind: 'none' });
        } else if (error.status === 400 || error.status === 422) {
          this.search.set({ kind: 'invalid' });
        } else {
          this.search.set({ kind: 'error', error: { ...error, fieldErrors: [] } });
        }
      },
    });
  }

  protected openDeletion(found: FoundAccount): void {
    this.launched.set(null);
    this.saving.set(false);
    this.outcomeUnknown = false;
    this.deleting.set(found);
  }

  protected closeDeletion(): void {
    if (this.saving()) {
      return;
    }
    this.deleting.set(null);
    if (this.outcomeUnknown) {
      this.outcomeUnknown = false;
      // Le compte est à rechercher de nouveau : son état a pu changer.
      this.search.set({ kind: 'idle' });
      this.load();
    }
  }

  protected deletionUncertain(): void {
    this.outcomeUnknown = true;
  }

  /** Demande enregistrée : volet fermé, ligne en tête, recherche vidée. */
  protected deletionLaunched(request: AccountDeletionRequest): void {
    this.saving.set(false);
    this.deleting.set(null);
    this.pinned.set(request);
    this.highlighted.set(request.id);
    this.launched.set(request);
    this.number.reset();
    this.search.set({ kind: 'idle' });
    if (this.outcomeUnknown || this.list().kind !== 'loaded') {
      this.outcomeUnknown = false;
      this.load();
    }
    afterNextRender(() => this.searchInput()?.nativeElement.focus(), { injector: this.injector });
  }

  /** Session close ou rôle retiré : les données affichées sont effacées. */
  protected accessLost(error: ApiError): void {
    if (error.status === 403) {
      this.accessRefused();
      return;
    }
    this.clearData();
    this.list.set({ ...LOADING, kind: 'error', error: { ...error, fieldErrors: [] } });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private accessRefused(): void {
    this.clearData();
    this.list.set(LOADING);
    this.refused.set(true);
  }

  private clearData(): void {
    this.cancelRequests();
    this.saving.set(false);
    this.deleting.set(null);
    this.pinned.set(null);
    this.launched.set(null);
    this.number.reset();
    this.search.set({ kind: 'idle' });
  }

  private cancelRequests(): void {
    this.listRequest?.unsubscribe();
    this.searchRequest?.unsubscribe();
    this.consultRequest?.unsubscribe();
  }

  /** Demande déjà en cours pour le compte trouvé : sa ligne est lue et mise en évidence. */
  private consult(deletionRequestId: string): void {
    this.consultRequest?.unsubscribe();
    this.consultRequest = this.api.get(deletionRequestId).subscribe({
      next: (request) => {
        this.pinned.set(request);
        this.highlighted.set(request.id);
      },
      error: (failure: unknown) => {
        const error = toApiError(failure);
        // Autre échec : le résultat de la recherche dit déjà que la suppression est lancée.
        if (isAccessDenied(error)) {
          this.accessLost(error);
        }
      },
    });
  }

  private showPages(
    previous: readonly AccountDeletionRequest[],
    pages: readonly AccountDeletionRequestPage[],
  ): void {
    const received = mergeRequests(...pages.map((page) => page.items));
    // La demande épinglée prend la version que le serveur vient de rendre.
    this.pinned.update(
      (pinned) => pinned && (received.find((item) => item.id === pinned.id) ?? pinned),
    );
    this.list.set({
      kind: 'loaded',
      items: mergeRequests(previous, received),
      cursors: pages.map((page) => page.nextCursor),
      error: null,
      loadingMore: false,
    });
  }
}
