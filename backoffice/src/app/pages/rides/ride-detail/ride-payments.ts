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
  signal,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { PaymentApi } from '../../../api/payment-api.service';
import { Payment } from '../../../api/payment.models';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BackHome } from '../../../shared/back-home';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { DakarDateTimePipe, IntegerPipe } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import { declaredGap, Gap } from '../../cash-handovers/cash-format';
import {
  exactXof,
  RIDE_PAYMENT_REASON_ROLES,
  RIDE_PAYMENT_ROLES,
  ridePaymentMethodKey,
  ridePaymentStatusClass,
  ridePaymentStatusKey,
} from '../ride-format';

/** Taille d'une page des paiements (`limit`, de 1 à 100 dans le contrat) : une course en a peu. */
export const RIDE_PAYMENTS_PAGE_SIZE = 50;

interface PaymentsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  /** Paiements affichés, par date de création croissante. */
  readonly items: readonly Payment[];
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
 * Paiements d'une course (L1-PAY-01), dans son volet de détail : une carte par tentative lue par
 * `listRidePayments`, de la plus ancienne à la plus récente, page par page.
 *
 * Chaque carte donne le mode (espèces, Wave, Orange Money), l'état du paiement, le montant en FCFA
 * entiers, l'heure de création et, une fois le paiement terminé, l'heure de fin (fuseau
 * `Africa/Dakar`). Pour un encaissement en espèces dont le montant dû est connu, l'écart avec le
 * montant encaissé est dit en clair ; le montant remboursé n'est montré que s'il n'est pas nul.
 *
 * Le motif d'écart (`discrepancyReason`) est un texte libre saisi par le chauffeur : il n'est
 * montré qu'au gestionnaire de flotte et à l'administrateur, seuls rôles auxquels le contrat le
 * sert, par l'interpolation d'Angular (jamais `innerHTML`), et il n'est jamais journalisé.
 * Minimisation : ni référence du fournisseur, ni adresse de paiement, ni auteur de l'encaissement,
 * ni identifiant de paiement n'est affiché.
 *
 * La section n'existe pas, et la route n'est pas appelée, pour un compte sans l'un des rôles de
 * `listRidePayments`. Un échec reste dans cette section : le reste du volet est déjà affiché. Le
 * message s'annonce de lui-même (`role="alert"`), sans prendre le focus.
 */
@Component({
  selector: 'fj-ride-payments',
  imports: [BackHome, TranslatePipe, ErrorAlert, DakarDateTimePipe, IntegerPipe, BusyButton],
  templateUrl: './ride-payments.html',
  // Sections, titres, récapitulatifs et états communs avec le détail de la course.
  styleUrls: ['./ride-detail.css', './ride-payments.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RidePayments implements OnInit {
  /** Course affichée dans le volet. */
  readonly rideId = input.required<string>();

  private readonly paymentApi = inject(PaymentApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private request?: Subscription;

  protected readonly state = signal<PaymentsState>(INITIAL);
  /** Zone d'annonce de la section : chargement, puis nombre de paiements affichés. */
  protected readonly announcement = new LiveMessage<Notice>();

  /** Le compte lit les paiements d'une course (`x-roles` de `listRidePayments`). */
  protected readonly allowed = computed(() => this.auth.hasAnyRole(RIDE_PAYMENT_ROLES));
  /** Le compte reçoit le motif d'écart (gestionnaire de flotte, administrateur). */
  protected readonly canSeeReason = computed(() => this.auth.hasAnyRole(RIDE_PAYMENT_REASON_ROLES));

  protected readonly methodKey = ridePaymentMethodKey;
  protected readonly statusKey = ridePaymentStatusKey;
  protected readonly statusClass = ridePaymentStatusClass;
  protected readonly xof = exactXof;

  private readonly moreButton = viewChild<ElementRef<HTMLButtonElement>>('moreButton');

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.request?.unsubscribe();
      this.announcement.cancel();
    });
  }

  ngOnInit(): void {
    this.load();
  }

  protected countKey(count: number): string {
    return count === 1 ? 'rides.detail.payments.countOne' : 'rides.detail.payments.countMany';
  }

  /** Première page (aussi « Réessayer » après l'échec de la première page). */
  protected load(): void {
    this.request?.unsubscribe();
    if (!this.allowed()) {
      return;
    }
    this.state.set(INITIAL);
    this.announcement.set({ key: 'rides.detail.payments.loading' });
    this.request = this.paymentApi
      .listRidePayments(this.rideId(), { limit: RIDE_PAYMENTS_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const items = merge([], page.items);
          this.state.set({ ...INITIAL, kind: 'loaded', items, nextCursor: page.nextCursor });
          this.announcement.set(this.summary(items.length));
        },
        error: (failure: unknown) => {
          // Les messages reçus du serveur ne sont jamais affichés tels quels.
          this.state.set({ ...INITIAL, kind: 'error', error: cleaned(failure) });
          // Le message d'erreur s'annonce de lui-même (`role="alert"`).
          this.announcement.set(null);
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), ajoutée sous les paiements déjà affichés. */
  protected loadMore(): void {
    const state = this.state();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    const firstNew = state.items.length;
    this.state.set({ ...state, error: null, loadingMore: true });
    this.announcement.set({ key: 'rides.detail.payments.loadingMore' });
    this.request?.unsubscribe();
    this.request = this.paymentApi
      .listRidePayments(this.rideId(), { cursor, limit: RIDE_PAYMENTS_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.state();
          const items = merge(latest.items, page.items);
          const buttonHadFocus = hasFocus(this.moreButton()?.nativeElement);
          this.state.set({ ...latest, items, nextCursor: page.nextCursor, loadingMore: false });
          this.announcement.set(this.summary(items.length));
          // Le bouton a disparu avec la dernière page : le focus va au premier paiement ajouté.
          if (buttonHadFocus && !page.nextCursor) {
            this.focusItem(firstNew);
          }
        },
        error: (failure: unknown) => {
          this.state.set({
            ...this.state(),
            error: cleaned(failure),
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

  /** Message de l'échec : des paiements introuvables (404) ont leur propre message, neutre. */
  protected errorOverride(error: ApiError): string | null {
    return error.status === 404 ? 'rides.detail.payments.notFound' : null;
  }

  /** Réessayer a un sens après une coupure ou une erreur du serveur. */
  protected canRetry(error: ApiError): boolean {
    return error.status !== 401 && error.status !== 403 && error.status !== 404;
  }

  /**
   * Écart d'un encaissement en espèces : montant encaissé moins montant dû, calcul d'affichage
   * seulement. `null` pour un paiement mobile (le montant demandé est le montant dû) ou si l'un
   * des montants manque ou n'est pas un entier exact.
   */
  protected gap(payment: Payment): Gap | null {
    return payment.method === 'CASH' ? declaredGap(payment.amountXof, payment.amountDueXof) : null;
  }

  /** Motif d'écart à montrer : seulement aux rôles qui le reçoivent, et seulement s'il existe. */
  protected reason(payment: Payment): string | null {
    const reason = payment.discrepancyReason;
    return this.canSeeReason() && typeof reason === 'string' && reason.trim() !== ''
      ? reason
      : null;
  }

  private summary(count: number): Notice {
    if (count === 0) {
      return { key: 'rides.detail.payments.empty' };
    }
    return { key: this.countKey(count), params: { count: String(count) } };
  }

  private focusItem(index: number): void {
    afterNextRender(
      () =>
        this.host.nativeElement
          .querySelectorAll<HTMLElement>('[data-ride-payment]')
          .item(index)
          ?.focus(),
      { injector: this.injector },
    );
  }
}

/** Erreur sans les messages de champ reçus du serveur. */
function cleaned(failure: unknown): ApiError {
  return { ...toApiError(failure), fieldErrors: [] };
}

/**
 * Paiements déjà affichés et page reçue, sans doublon (même `id`), par date de création
 * croissante : le serveur sert déjà cet ordre, le tri (stable) ne fait que le garantir.
 */
function merge(shown: readonly Payment[], page: readonly Payment[]): Payment[] {
  const seen = new Set(shown.map((payment) => payment.id));
  const merged = [...shown];
  for (const payment of page) {
    if (!seen.has(payment.id)) {
      seen.add(payment.id);
      merged.push(payment);
    }
  }
  return merged.sort((a, b) => Date.parse(a.createdAt) - Date.parse(b.createdAt) || 0);
}

function hasFocus(element: HTMLElement | undefined): boolean {
  return !!element && element.ownerDocument.activeElement === element;
}
