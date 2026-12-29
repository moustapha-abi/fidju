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
import { NgTemplateOutlet } from '@angular/common';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { IdempotencyKey } from '../../api/idempotency';
import { ACTOR_ROLES, Actor } from '../../api/pricing.models';
import { ApiError, errorMessageKey, isAccessDenied, toApiError } from '../../api/problem';
import { PromoCodeApi, PromoCodeListQuery } from '../../api/promo-code-api.service';
import { PROMO_CODE_LIMITS, PromoCode, PromoCodeUpdate } from '../../api/promo-code.models';
import { AuthService } from '../../auth/auth.service';
import { BackHome } from '../../shared/back-home';
import { BusyButton } from '../../shared/busy-button';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { DakarDateTimePipe, IntegerPipe } from '../../shared/format.pipes';
import { LiveMessage } from '../../shared/live-message';
import { PromoCodeDeactivate } from './promo-code-deactivate';
import { PromoCodeForm } from './promo-code-form';
import { discountText, stateNoteKey } from './promo-code-format';

/** Taille d'une page de codes (`limit`, de 1 à 100 dans le contrat). */
export const PROMO_PAGE_SIZE = 20;

export type PromoFilter = 'all' | 'active' | 'inactive';

interface ListState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly PromoCode[];
  readonly nextCursor: string | null;
  readonly error: ApiError | null;
  readonly loadingMore: boolean;
}

const LOADING: ListState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  loadingMore: false,
};

/** Code ouvert : relu par `getPromoCode` à chaque ouverture. */
type DetailState =
  | { readonly kind: 'loading'; readonly id: string }
  | { readonly kind: 'loaded'; readonly id: string; readonly promo: PromoCode }
  | { readonly kind: 'error'; readonly id: string; readonly error: ApiError };

interface Notice {
  readonly key: string;
  readonly params: Record<string, string>;
}

/**
 * « Codes promotionnels » (L1-PRC-02, back-office partie 1), réservé à l'administrateur : liste
 * filtrée par état et recherche par code exact (`listPromoCodes`), détail d'un code avec
 * modification, désactivation et réactivation, création dans un volet. Ni les usages ni le journal
 * des modifications ne sont lus ici.
 */
@Component({
  selector: 'fj-promo-codes',
  imports: [
    BackHome,
    BusyButton,
    DakarDateTimePipe,
    Drawer,
    ErrorAlert,
    IntegerPipe,
    NgTemplateOutlet,
    PromoCodeDeactivate,
    PromoCodeForm,
    ReactiveFormsModule,
    TranslatePipe,
  ],
  templateUrl: './promo-codes.html',
  styleUrls: ['./promo-codes.css', './segments.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PromoCodes implements OnInit {
  private readonly api = inject(PromoCodeApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private listRequest?: Subscription;
  private detailRequest?: Subscription;
  private activateKey = new IdempotencyKey();

  protected readonly filters: readonly PromoFilter[] = ['all', 'active', 'inactive'];
  protected readonly codeMaxLength = PROMO_CODE_LIMITS.codeMaxLength;
  protected readonly filter = signal<PromoFilter>('all');
  protected readonly search = new FormControl('', { nonNullable: true });
  /** Code exact recherché dans la liste affichée ; vide sans recherche. */
  protected readonly searched = signal('');

  protected readonly list = signal<ListState>(LOADING);
  protected readonly announcement = new LiveMessage<Notice>();
  /** Détail ouvert, à la place de la liste. */
  protected readonly detail = signal<DetailState | null>(null);
  protected readonly opened = computed(() => {
    const state = this.detail();
    return state?.kind === 'loaded' ? state.promo : null;
  });

  protected readonly drawer = signal<'create' | 'edit' | 'deactivate' | null>(null);
  protected readonly saving = signal(false);
  private outcomeUnknown = false;
  protected readonly activating = signal(false);
  protected readonly actionError = signal<ApiError | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  /** Heure de lecture des données affichées : « Période terminée », « Pas encore commencé ». */
  protected readonly now = signal(Date.now());

  /** Aucun code enregistré : les filtres n'ont rien à filtrer. */
  protected readonly noCodeAtAll = computed(
    () =>
      this.list().kind === 'loaded' &&
      this.list().items.length === 0 &&
      this.filter() === 'all' &&
      !this.searched(),
  );

  protected readonly errorKey = errorMessageKey;
  protected readonly discount = discountText;
  protected readonly stateNote = stateNoteKey;

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.announcement.cancel();
      this.listRequest?.unsubscribe();
      this.detailRequest?.unsubscribe();
    });
  }

  ngOnInit(): void {
    this.load();
  }

  private query(): PromoCodeListQuery {
    const query: PromoCodeListQuery = { limit: PROMO_PAGE_SIZE };
    if (this.searched()) {
      query.code = this.searched();
    } else if (this.filter() !== 'all') {
      query.active = this.filter() === 'active';
    }
    return query;
  }

  /** Première page (aussi « Réessayer ») : une lecture encore en cours est abandonnée. */
  protected load(): void {
    this.announcement.set({ key: 'promoCodes.loading', params: {} });
    this.list.set(LOADING);
    this.listRequest?.unsubscribe();
    this.listRequest = this.api.listPromoCodes(this.query()).subscribe({
      next: (page) => {
        this.now.set(Date.now());
        this.list.set({
          ...LOADING,
          kind: 'loaded',
          items: page.items,
          nextCursor: page.nextCursor,
        });
        this.announceCount(page.items.length);
      },
      error: (failure: unknown) => {
        this.list.set({ ...LOADING, kind: 'error', error: toApiError(failure) });
        this.announcement.set(null);
      },
    });
  }

  protected readonly retryList = () => this.load();
  protected readonly retryDetail = () => {
    const current = this.detail();
    if (current) {
      this.loadDetail(current.id);
    }
  };

  protected loadMore(): void {
    const state = this.list();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    this.list.set({ ...state, error: null, loadingMore: true });
    this.listRequest?.unsubscribe();
    this.listRequest = this.api
      .listPromoCodes({ ...this.query(), cursor: state.nextCursor })
      .subscribe({
        next: (page) => {
          const items = [...this.list().items, ...page.items];
          this.list.set({
            ...this.list(),
            items,
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
          this.announceCount(items.length);
        },
        error: (failure: unknown) => {
          const error = toApiError(failure);
          if (isAccessDenied(error)) {
            this.accessLost(error);
            return;
          }
          this.list.set({
            ...this.list(),
            error: { ...error, fieldErrors: [] },
            loadingMore: false,
          });
        },
      });
  }

  private announceCount(count: number): void {
    const key = count === 0 ? 'countNone' : count === 1 ? 'countOne' : 'countMany';
    this.announcement.set({ key: `promoCodes.${key}`, params: { count: String(count) } });
  }

  protected selectFilter(filter: PromoFilter): void {
    this.filter.set(filter);
    this.searched.set('');
    this.search.setValue('');
    this.load();
  }

  /** Recherche par code exact : elle porte sur tous les codes, quel que soit leur état. */
  protected submitSearch(event: Event): void {
    event.preventDefault();
    this.searched.set(this.search.value.trim().toUpperCase());
    this.filter.set('all');
    this.load();
  }

  protected resetSearch(): void {
    this.selectFilter('all');
    this.focus('#promo-search');
  }

  protected openDetail(id: string): void {
    this.notice.set(null);
    this.actionError.set(null);
    this.activating.set(false);
    this.activateKey = new IdempotencyKey();
    this.loadDetail(id);
  }

  protected loadDetail(id: string): void {
    this.detail.set({ kind: 'loading', id });
    this.detailRequest?.unsubscribe();
    this.detailRequest = this.api.getPromoCode(id).subscribe({
      next: (promo) => {
        this.now.set(Date.now());
        this.detail.set({ kind: 'loaded', id, promo });
        this.focus('[data-promo-heading]');
      },
      error: (failure: unknown) => {
        this.detail.set({ kind: 'error', id, error: toApiError(failure) });
      },
    });
  }

  /** Retour à la liste, relue avec les mêmes filtres ; focus sur la ligne du code quitté. */
  protected back(): void {
    const id = this.detail()?.id;
    this.detailRequest?.unsubscribe();
    this.detail.set(null);
    this.notice.set(null);
    this.load();
    this.focus(`[data-promo-view="${id}"]`, '[data-testid="promo-create"]');
  }

  protected openDrawer(kind: 'create' | 'edit' | 'deactivate'): void {
    this.notice.set(null);
    this.actionError.set(null);
    this.saving.set(false);
    this.outcomeUnknown = false;
    this.drawer.set(kind);
  }

  protected markUncertain(): void {
    this.outcomeUnknown = true;
  }

  /** Les données sont relues seulement si le volet a signalé qu'elles ont pu changer. */
  protected closeDrawer(): void {
    if (this.saving()) {
      return;
    }
    const kind = this.drawer();
    this.drawer.set(null);
    if (!this.outcomeUnknown) {
      return;
    }
    this.outcomeUnknown = false;
    const detail = this.detail();
    if (detail && kind !== 'create') {
      this.loadDetail(detail.id);
    } else {
      this.load();
    }
  }

  /** Code créé, modifié ou désactivé : son détail est montré avec l'annonce. */
  protected saved(promo: PromoCode, notice: 'created' | 'updated' | 'deactivated'): void {
    this.saving.set(false);
    this.outcomeUnknown = false;
    this.drawer.set(null);
    this.show(promo, notice);
    this.focus('[data-promo-heading]');
  }

  private show(promo: PromoCode, notice: string): void {
    this.detailRequest?.unsubscribe();
    this.now.set(Date.now());
    this.detail.set({ kind: 'loaded', id: promo.id, promo });
    this.notice.set({ key: `promoCodes.notice.${notice}`, params: { code: promo.code } });
  }

  /** « Activer » : sans confirmation (maquette). */
  protected activate(promo: PromoCode): void {
    if (this.activating()) {
      return;
    }
    const body: PromoCodeUpdate = { active: true };
    this.activating.set(true);
    this.actionError.set(null);
    this.notice.set(null);
    this.api.updatePromoCode(promo.id, body, this.activateKey.for(body)).subscribe({
      next: (result) => {
        this.activateKey.reset();
        this.activating.set(false);
        if (this.detail()?.id === result.id) {
          this.show(result, 'activated');
        }
      },
      error: (failure: unknown) => {
        const error = toApiError(failure);
        this.activateKey.afterFailure(error);
        this.activating.set(false);
        if (isAccessDenied(error)) {
          this.accessLost(error);
        } else if (this.detail()?.id === promo.id) {
          this.actionError.set({ ...error, fieldErrors: [] });
        }
      },
    });
  }

  /** Session close ou droit retiré : volet fermé, plus aucune donnée affichée. */
  protected accessLost(error: ApiError): void {
    this.listRequest?.unsubscribe();
    this.detailRequest?.unsubscribe();
    this.drawer.set(null);
    this.saving.set(false);
    this.detail.set(null);
    this.notice.set(null);
    this.list.set({ ...LOADING, kind: 'error', error: { ...error, fieldErrors: [] } });
    this.announcement.set(null);
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected authorName(actor: Actor): string | null {
    return actor.displayName?.trim() || null;
  }

  protected roleKey(actor: Actor): string {
    return `pricing.actorRole.${ACTOR_ROLES.includes(actor.role) ? actor.role : 'unknown'}`;
  }

  private focus(selector: string, fallback?: string): void {
    afterNextRender(
      () => {
        const root = this.host.nativeElement;
        const target =
          root.querySelector<HTMLElement>(selector) ??
          (fallback ? root.querySelector<HTMLElement>(fallback) : null);
        target?.focus();
      },
      { injector: this.injector },
    );
  }
}
