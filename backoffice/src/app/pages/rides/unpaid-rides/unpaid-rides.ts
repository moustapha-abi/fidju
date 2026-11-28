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
import { DOCUMENT, NgTemplateOutlet } from '@angular/common';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { PaymentApi, UnpaidRideQuery } from '../../../api/payment-api.service';
import { PAYMENT_STATUSES, UnpaidRide } from '../../../api/payment.models';
import { ApiError, errorMessageKey, toApiError } from '../../../api/problem';
import { RideApi } from '../../../api/ride-api.service';
import { PAYMENT_METHODS, PaymentMethod, Ride } from '../../../api/ride.models';
import { AuthService } from '../../../auth/auth.service';
import { Drawer } from '../../../shared/drawer';
import { ErrorAlert } from '../../../shared/error-alert';
import { DakarDateTimePipe, formatDakarDateTime, IntegerPipe } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import { RideDetail } from '../ride-detail/ride-detail';
import { exactXof, rideDriverName, ridePaymentMethodKey } from '../ride-format';
import { RidesTabs, UNPAID_RIDE_ROLES } from '../rides-tabs';
import { RIDE_READ_ROLES, RIDES_REFRESH_SECONDS } from '../rides';
import { BackHome } from '../../../shared/back-home';

/** Taille d'une page de courses non payées (`limit`, de 1 à 100 dans le contrat). */
export const UNPAID_PAGE_SIZE = 20;

/**
 * Cadence du contrôle d'accès du volet de détail : la même que la relecture automatique de
 * « Courses » (`RIDES_REFRESH_SECONDS`, 30 secondes), dont elle reprend la valeur.
 */
export const UNPAID_ACCESS_CHECK_SECONDS = RIDES_REFRESH_SECONDS;

/** Refus d'accès du serveur : session close (401) ou rôle retiré (403). */
function isAccessRefusal(error: ApiError): boolean {
  return error.status === 401 || error.status === 403;
}

/** Filtres appliqués : paramètres de `listUnpaidRides` sans curseur ni taille de page. */
type UnpaidFilters = Pick<UnpaidRideQuery, 'overdue' | 'paymentMethod'>;

interface UnpaidState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly UnpaidRide[];
  readonly nextCursor: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
}

const INITIAL: UnpaidState = {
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

/** Clé de traduction de l'état d'un paiement ; un état inconnu du client a un libellé fixe. */
export function paymentStatusKey(status: string): string {
  return (PAYMENT_STATUSES as readonly string[]).includes(status)
    ? `unpaidRides.paymentStatus.${status}`
    : 'unpaidRides.paymentStatus.unknown';
}

/**
 * « Courses » › « Non payées » (L1-PAY-02, partie 2 ; ADR 0009) : courses `TERMINEE` sans
 * paiement réussi (`listUnpaidRides`), des plus anciennes fins de course aux plus récentes, lues
 * page par page, filtrées par délai dépassé et par mode de paiement choisi. Une course sort de la
 * liste dès qu'elle passe `PAYEE` : « Actualiser » relit la première page.
 *
 * Colonnes du critère d'acceptation : heure de fin, véhicule, chauffeur, montant dû, mode choisi,
 * état du dernier paiement, et délai dépassé (`overdue`, calculé par le serveur seul : aucun délai
 * n'est appliqué ici). Un champ que le serveur ne sert pas (chauffeur `null`, heure de fin
 * absente) est rendu par un tiret.
 *
 * Minimisation : ni le motif d'écart du dernier paiement (`discrepancyReason`, servi au seul
 * gestionnaire et à l'administrateur), ni le client (nom, numéro), ni aucune coordonnée. La date
 * ouvre le détail de la course existant (`RideDetail`, relu par `getRide`) pour les rôles qui le
 * lisent.
 */
@Component({
  selector: 'fj-unpaid-rides',
  imports: [
    BackHome,
    NgTemplateOutlet,
    TranslatePipe,
    ReactiveFormsModule,
    DakarDateTimePipe,
    IntegerPipe,
    ErrorAlert,
    Drawer,
    RideDetail,
    RidesTabs,
  ],
  templateUrl: './unpaid-rides.html',
  styleUrls: ['../rides.css', './unpaid-rides.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class UnpaidRides implements OnInit {
  private readonly paymentApi = inject(PaymentApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly rideApi = inject(RideApi);
  private readonly document = inject(DOCUMENT);
  private request?: Subscription;
  /** Contrôle d'accès en vol du volet de détail ; un seul à la fois. */
  private accessCheck?: Subscription;
  /** Minuteur du contrôle d'accès, actif seulement pendant qu'un volet est ouvert. */
  private accessTimer: ReturnType<typeof setInterval> | undefined;

  protected readonly methods = PAYMENT_METHODS;

  protected readonly filters = inject(NonNullableFormBuilder).group({
    overdue: '' as '' | 'true' | 'false',
    paymentMethod: '' as PaymentMethod | '',
  });

  /** Filtres de la liste affichée, repris par « Afficher plus » et « Actualiser ». */
  private applied: UnpaidFilters = {};
  protected readonly filtered = signal(false);

  protected readonly state = signal<UnpaidState>(INITIAL);
  /** Heure de la dernière lecture réussie de la première page. */
  protected readonly readAt = signal<Date | null>(null);
  /** Résumé annoncé par la zone `aria-live` du bloc. */
  protected readonly announcement = new LiveMessage<Notice>();

  /** Rôles de `listUnpaidRides` : sans eux, aucune lecture n'est lancée et rien n'est affiché. */
  protected readonly canRead = computed(() => this.auth.hasAnyRole(UNPAID_RIDE_ROLES));
  /** Rôles de `getRide` : la date ouvre le détail de la course. */
  protected readonly canOpenDetail = computed(() => this.auth.hasAnyRole(RIDE_READ_ROLES));
  /** Course dont le volet de détail est ouvert. */
  protected readonly detailing = signal<Ride | null>(null);

  protected readonly errorKey = errorMessageKey;
  protected readonly xof = exactXof;
  protected readonly driverName = rideDriverName;
  protected readonly methodKey = ridePaymentMethodKey;
  protected readonly statusKey = paymentStatusKey;

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.stopAccessCheck();
      this.request?.unsubscribe();
      this.announcement.cancel();
    });
  }

  ngOnInit(): void {
    if (this.canRead()) {
      this.load();
    }
  }

  /** Première page avec les filtres appliqués (aussi « Actualiser » et « Réessayer »). */
  protected load(): void {
    this.announcement.set({ key: 'unpaidRides.loading' });
    this.state.set(INITIAL);
    this.request?.unsubscribe();
    this.request = this.paymentApi
      .listUnpaidRides({ ...this.applied, limit: UNPAID_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          this.readAt.set(new Date());
          this.state.set({
            ...INITIAL,
            kind: 'loaded',
            items: page.items,
            nextCursor: page.nextCursor,
          });
          this.announcement.set(this.summary(page.items.length));
        },
        error: (failure: unknown) => {
          this.state.set({ ...INITIAL, kind: 'error', error: toApiError(failure) });
          this.announcement.set(null);
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), avec les mêmes filtres, ajoutée sous la liste. */
  protected loadMore(): void {
    const current = this.state();
    if (current.kind !== 'loaded' || !current.nextCursor || current.loadingMore) {
      return;
    }
    const cursor = current.nextCursor;
    this.state.set({ ...current, error: null, loadingMore: true });
    this.request?.unsubscribe();
    this.request = this.paymentApi
      .listUnpaidRides({ ...this.applied, cursor, limit: UNPAID_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.state();
          // Une course déjà affichée (passée entre deux pages) n'est pas répétée.
          const shown = new Set(latest.items.map((item) => item.ride.id));
          this.state.set({
            ...latest,
            items: [...latest.items, ...page.items.filter((item) => !shown.has(item.ride.id))],
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
        },
        error: (failure: unknown) => {
          this.state.set({
            ...this.state(),
            error: toApiError(failure),
            retry: 'more',
            loadingMore: false,
          });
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

  protected applyFilters(): void {
    const { overdue, paymentMethod } = this.filters.getRawValue();
    const applied: UnpaidFilters = {};
    if (overdue) {
      applied.overdue = overdue === 'true';
    }
    if (paymentMethod) {
      applied.paymentMethod = paymentMethod;
    }
    this.applied = applied;
    this.filtered.set(Object.keys(applied).length > 0);
    this.load();
  }

  protected resetFilters(): void {
    this.filters.reset();
    this.applied = {};
    this.filtered.set(false);
    this.load();
  }

  protected openDetail(item: UnpaidRide): void {
    this.detailing.set(item.ride);
    this.stopAccessCheck();
    this.accessTimer = setInterval(
      () => this.checkDetailAccess(),
      UNPAID_ACCESS_CHECK_SECONDS * 1000,
    );
  }

  /**
   * Contrôle d'accès à chaque tour du minuteur, volet ouvert : la course du volet est relue par
   * `getRide` (mêmes rôles que la liste) et la réponse est jetée. Sur 401 ou 403, le volet est
   * fermé (`RideDetail` détruit), la liste et les données qu'elle porte sont effacées de l'écran
   * et de l'état, et l'état d'erreur de la page s'affiche, sans autre contrôle. Toute autre
   * erreur laisse le volet ouvert : le tour suivant réessaie. Aucun contrôle onglet masqué.
   */
  private checkDetailAccess(): void {
    const target = this.detailing();
    if (!target || this.accessCheck || this.document.visibilityState === 'hidden') {
      return;
    }
    const check = new Subscription();
    this.accessCheck = check;
    check.add(
      this.rideApi.getRide(target.id).subscribe({
        next: () => this.endCheck(check),
        error: (failure: unknown) => {
          this.endCheck(check);
          const error = toApiError(failure);
          if (!isAccessRefusal(error) || this.detailing()?.id !== target.id) {
            return;
          }
          this.stopAccessCheck();
          this.detailing.set(null);
          this.request?.unsubscribe();
          this.state.set({ ...INITIAL, kind: 'error', error });
          this.readAt.set(null);
          this.announcement.set(null);
          this.focusError();
        },
      }),
    );
  }

  /** Volet fermé par un refus : le focus passe au message d'erreur (`role="alert"`), pas à `body`. */
  private focusError(): void {
    afterNextRender(
      () => {
        this.host.nativeElement.querySelector<HTMLElement>('[data-testid="unpaid-error"]')?.focus();
      },
      { injector: this.injector },
    );
  }

  private endCheck(check: Subscription): void {
    if (this.accessCheck === check) {
      this.accessCheck = undefined;
    }
  }

  /** Arrête le minuteur et abandonne le contrôle en vol. */
  private stopAccessCheck(): void {
    clearInterval(this.accessTimer);
    this.accessTimer = undefined;
    this.accessCheck?.unsubscribe();
    this.accessCheck = undefined;
  }

  /** Volet fermé : le focus revient à la date de la course, ou à défaut à « Actualiser ». */
  protected closeDetail(): void {
    const target = this.detailing();
    if (!target) {
      return;
    }
    this.stopAccessCheck();
    this.detailing.set(null);
    afterNextRender(
      () => {
        const root = this.host.nativeElement;
        const active = root.ownerDocument.activeElement;
        if (active && active !== root.ownerDocument.body && root.contains(active)) {
          return;
        }
        const button =
          Array.from(root.querySelectorAll<HTMLElement>('[data-unpaid-detail]')).find(
            (item) => item.dataset['unpaidDetail'] === target.id,
          ) ?? root.querySelector<HTMLElement>('[data-testid="unpaid-refresh"]');
        button?.focus();
      },
      { injector: this.injector },
    );
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Résumé de lecture : aucune, une ou plusieurs courses affichées. */
  protected readAtKey(count: number): string {
    if (count === 0) {
      return 'unpaidRides.readAtNone';
    }
    return count === 1 ? 'unpaidRides.readAtOne' : 'unpaidRides.readAtMany';
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  private summary(count: number): Notice {
    return {
      key: this.readAtKey(count),
      params: { count: String(count), at: formatDakarDateTime(this.readAt()) },
    };
  }
}
