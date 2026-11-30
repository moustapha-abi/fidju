import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DriverApi } from '../../../api/driver-api.service';
import { CashHandover, CashPaymentLine } from '../../../api/driver.models';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BackHome } from '../../../shared/back-home';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { DakarDateTimePipe, IntegerPipe } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import { CASH_HANDOVER_PAYMENT_ROLES, cashAmount, gapOf } from '../cash-format';

/** Taille d'une page d'encaissements (`limit`, de 1 à 100 dans le contrat ; 20 par défaut). */
export const CASH_PAYMENT_PAGE_SIZE = 20;

interface PaymentsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly CashPaymentLine[];
  readonly nextCursor: string | null;
  /** Échec de la première page ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
}

const INITIAL: PaymentsState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
};

interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/**
 * Encaissements en espèces d'une remise de caisse (L1-DRV-02, critère 3 ; L1-PAY-01), dans son
 * détail : pour chaque course du service payée en espèces, heure de l'encaissement (Africa/Dakar),
 * montant dû, montant déclaré par le chauffeur, écart calculé par le serveur et motif saisi sur la
 * tablette (`listCashHandoverPayments`), page par page.
 *
 * Réservé au gestionnaire de flotte et à l'administrateur (`x-roles` du contrat) : pour tout autre
 * rôle, aucune lecture n'est lancée et rien n'est affiché. Le détail ne place de toute façon ce
 * composant que pour ces rôles.
 *
 * Les encaissements sont relus quand la remise change de montants (encaissement rejoué après une
 * coupure, remise relue par le formulaire) ; la validation seule ne les relit pas : la liste d'une
 * remise validée ne change plus.
 *
 * Le motif est un texte libre saisi par le chauffeur : interpolation seule, jamais `innerHTML`, et
 * jamais écrit dans la console.
 */
@Component({
  selector: 'fj-cash-handover-payments',
  imports: [BackHome, TranslatePipe, ErrorAlert, DakarDateTimePipe, IntegerPipe, BusyButton],
  templateUrl: './cash-handover-payments.html',
  // Sections, récapitulatifs, états et avertissements communs avec le détail de la remise.
  styleUrls: ['../cash-handover-detail/cash-handover-detail.css', './cash-handover-payments.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CashHandoverPayments {
  /** Remise affichée dans le détail. */
  readonly handover = input.required<CashHandover>();

  private readonly driverApi = inject(DriverApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private request?: Subscription;

  protected readonly state = signal<PaymentsState>(INITIAL);
  protected readonly announcement = new LiveMessage<Notice>();

  /** Le compte lit les encaissements (`x-roles` de `listCashHandoverPayments`). */
  protected readonly allowed = computed(() => this.auth.hasAnyRole(CASH_HANDOVER_PAYMENT_ROLES));

  /**
   * Ce qui fait la liste des encaissements : la remise et ses montants. Une remise renvoyée par la
   * validation garde les mêmes montants : pas de relecture.
   */
  private readonly source = computed(() => {
    const handover = this.handover();
    return [
      handover.id,
      handover.cashRideCount,
      handover.expectedAmountXof,
      handover.declaredAmountXof,
    ].join('|');
  });

  protected readonly amount = cashAmount;
  protected readonly gap = gapOf;

  private readonly moreButton = viewChild<ElementRef<HTMLButtonElement>>('moreButton');

  constructor() {
    effect(() => {
      this.source();
      untracked(() => this.load());
    });
    inject(DestroyRef).onDestroy(() => {
      this.request?.unsubscribe();
      this.announcement.cancel();
    });
  }

  /** Nombre total d'encaissements de la remise (`cashRideCount`), s'il est lisible. */
  protected total(): number | null {
    const count = this.handover().cashRideCount;
    return Number.isSafeInteger(count) && count >= 0 ? count : null;
  }

  protected countKey(count: number): string {
    const withTotal = this.total() !== null;
    if (count === 1) {
      return withTotal ? 'cash.payments.countOne' : 'cash.payments.countOneNoTotal';
    }
    return withTotal ? 'cash.payments.countMany' : 'cash.payments.countManyNoTotal';
  }

  protected countParams(count: number): Record<string, string> {
    const total = this.total();
    return {
      count: String(count),
      total: total === null ? '' : String(total),
    };
  }

  /** Motif saisi, tel quel ; `null` s'il est absent ou fait seulement de blancs. */
  protected reasonOf(item: CashPaymentLine): string | null {
    const reason = item.discrepancyReason;
    return typeof reason === 'string' && reason.trim() !== '' ? reason : null;
  }

  /** Première page (aussi « Réessayer » après l'échec de la première page). */
  protected load(): void {
    this.request?.unsubscribe();
    if (!this.allowed()) {
      return;
    }
    this.state.set(INITIAL);
    this.announcement.set({ key: 'cash.payments.loading' });
    this.request = this.driverApi
      .listCashHandoverPayments(this.handover().id, { limit: CASH_PAYMENT_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          this.state.set({
            ...INITIAL,
            kind: 'loaded',
            items: page.items,
            nextCursor: page.nextCursor,
          });
          this.announcement.set(this.summary(page.items.length));
        },
        error: (failure: unknown) => {
          // Les messages reçus du serveur ne sont jamais affichés tels quels.
          this.state.set({ ...INITIAL, kind: 'error', error: this.cleaned(failure) });
          // Le message d'erreur s'annonce de lui-même (`role="alert"`).
          this.announcement.set(null);
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), ajoutée sous les encaissements déjà affichés. */
  protected loadMore(): void {
    const state = this.state();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    const firstNew = state.items.length;
    this.state.set({ ...state, error: null, loadingMore: true });
    this.announcement.set({ key: 'cash.payments.loadingMore' });
    this.request?.unsubscribe();
    this.request = this.driverApi
      .listCashHandoverPayments(this.handover().id, { cursor, limit: CASH_PAYMENT_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.state();
          const items = [...latest.items, ...page.items];
          const buttonHadFocus = this.hasFocus(this.moreButton()?.nativeElement);
          this.state.set({ ...latest, items, nextCursor: page.nextCursor, loadingMore: false });
          this.announcement.set(this.summary(items.length));
          // Le bouton a disparu avec la dernière page : le focus va au premier encaissement ajouté.
          if (buttonHadFocus && !page.nextCursor) {
            this.focusItem(firstNew);
          }
        },
        error: (failure: unknown) => {
          this.state.set({
            ...this.state(),
            error: this.cleaned(failure),
            retry: 'more',
            loadingMore: false,
          });
          this.announcement.set(null);
        },
      });
  }

  protected retry(): void {
    if (this.state().retry === 'more') {
      this.loadMore();
    } else {
      this.load();
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Message de l'échec : une remise introuvable a son propre message. */
  protected errorOverride(error: ApiError): string | null {
    return error.status === 404 ? 'cash.payments.notFound' : null;
  }

  /** Réessayer a un sens après une coupure ou une erreur du serveur. */
  protected canRetry(error: ApiError): boolean {
    return error.status !== 401 && error.status !== 403 && error.status !== 404;
  }

  private cleaned(failure: unknown): ApiError {
    return { ...toApiError(failure), fieldErrors: [] };
  }

  private summary(count: number): Notice {
    if (count === 0) {
      return { key: 'cash.payments.empty' };
    }
    return { key: this.countKey(count), params: this.countParams(count) };
  }

  private hasFocus(element: HTMLElement | undefined): boolean {
    return !!element && element.ownerDocument.activeElement === element;
  }

  private focusItem(index: number): void {
    afterNextRender(
      () =>
        this.host.nativeElement
          .querySelectorAll<HTMLElement>('[data-cash-payment]')
          .item(index)
          ?.focus(),
      { injector: this.injector },
    );
  }
}
