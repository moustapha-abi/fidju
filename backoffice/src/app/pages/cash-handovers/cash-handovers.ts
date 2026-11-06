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
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { catchError, from, map, mergeMap, of, Subscription } from 'rxjs';

import { CashHandoverListQuery, DriverApi } from '../../api/driver-api.service';
import {
  CASH_HANDOVER_STATUSES,
  CashHandover,
  CashHandoverStatus,
  Driver,
  ShiftSummary,
} from '../../api/driver.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { DakarDateTimePipe, formatDakarDateTime, IntegerPipe } from '../../shared/format.pipes';
import { LiveMessage } from '../../shared/live-message';
import { CashHandoverDetail } from './cash-handover-detail/cash-handover-detail';
import { cashAmount, cashStatusClass, cashStatusKey, driverName } from './cash-format';

/** Taille d'une page de remises (`limit`, de 1 à 100 dans le contrat). */
export const CASH_HANDOVER_PAGE_SIZE = 20;

/**
 * Lectures simultanées au plus des récapitulatifs de service (`getShiftSummary`), qui donnent le
 * véhicule de chaque ligne : le contrat ne le met pas dans la remise.
 */
export const SHIFT_SUMMARY_CONCURRENCY = 4;

/** Statut lu par défaut : les remises à valider (L1-DRV-02). */
export const DEFAULT_CASH_STATUS: CashHandoverStatus = 'PENDING_VALIDATION';

/** Filtres appliqués : paramètres de `listCashHandovers` sans curseur ni taille de page. */
type CashFilters = Pick<CashHandoverListQuery, 'status' | 'driverId'>;

const DEFAULT_FILTERS: CashFilters = { status: DEFAULT_CASH_STATUS };

interface HandoversState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly CashHandover[];
  readonly nextCursor: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
}

const INITIAL_HANDOVERS: HandoversState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
};

/** Récapitulatif du service d'une ligne, lu à part (`getShiftSummary`). */
export type ShiftInfo =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly summary: ShiftSummary }
  | { readonly kind: 'error' };

type DriversState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly items: readonly Driver[] }
  | { readonly kind: 'error' };

interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/**
 * « Caisse » (L1-DRV-02, parties 3a et 3b) : remises de caisse créées par le système à la
 * fermeture de chaque service (ADR 0012), à valider par défaut, filtrées au besoin sur le statut
 * et le chauffeur, page par page (`listCashHandovers`). Le gestionnaire de flotte valide une
 * remise depuis son détail (`validateCashHandover`) ; la liste se met à jour aussitôt.
 *
 * Le contrat ne donne dans la remise que les identifiants du service et du chauffeur. Le nom du
 * chauffeur vient de `listDrivers` (lu une fois, toutes pages) ; le véhicule, du récapitulatif du
 * service (`getShiftSummary`), lu pour chaque ligne affichée, quelques-uns à la fois. Un échec de
 * ces lectures n'empêche pas la liste : la cellule le dit.
 *
 * Le détail s'ouvre dans un volet et relit la remise à jour (`getCashHandover`).
 */
@Component({
  selector: 'fj-cash-handovers',
  imports: [
    TranslatePipe,
    ReactiveFormsModule,
    DakarDateTimePipe,
    IntegerPipe,
    ErrorAlert,
    Drawer,
    CashHandoverDetail,
  ],
  templateUrl: './cash-handovers.html',
  // Blocs, filtres, tableau et états communs avec « Chauffeurs et services ».
  styleUrls: ['../drivers-shifts/drivers-shifts.css', './cash-handovers.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CashHandovers implements OnInit {
  private readonly driverApi = inject(DriverApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private request?: Subscription;
  private driversRequest?: Subscription;
  private readonly shiftRequests = new Set<Subscription>();

  protected readonly statuses = CASH_HANDOVER_STATUSES;

  protected readonly filters = inject(NonNullableFormBuilder).group({
    status: DEFAULT_CASH_STATUS as CashHandoverStatus | '',
    driverId: '',
  });

  /** Filtres de la liste affichée, repris par « Afficher plus ». */
  private applied: CashFilters = DEFAULT_FILTERS;
  /** Vrai dès que les filtres diffèrent du réglage par défaut (remises à valider). */
  protected readonly filtered = signal(false);
  /** Statut de la liste affichée, pour le message de liste vide. */
  protected readonly appliedStatus = signal<CashHandoverStatus | null>(DEFAULT_CASH_STATUS);

  protected readonly handovers = signal<HandoversState>(INITIAL_HANDOVERS);
  protected readonly shiftInfos = signal<ReadonlyMap<string, ShiftInfo>>(new Map());
  protected readonly drivers = signal<DriversState>({ kind: 'loading' });
  protected readonly readAt = signal<Date | null>(null);
  protected readonly announcement = new LiveMessage<Notice>();

  /** Remise ouverte dans le volet de détail. */
  protected readonly detailing = signal<CashHandover | null>(null);
  /** Validation en cours dans le volet : il ne se ferme pas. */
  protected readonly validating = signal(false);
  /**
   * Une validation a échoué sans réponse sûre (coupure, erreur serveur) : la remise a pu être
   * validée ; la liste est relue à la fermeture du volet.
   */
  protected validationOutcomeUnknown = false;

  protected readonly driverItems = computed(() => {
    const state = this.drivers();
    return state.kind === 'loaded' ? state.items : [];
  });

  private readonly driversById = computed(
    () => new Map(this.driverItems().map((item) => [item.id, item])),
  );

  protected readonly errorKey = errorMessageKey;
  protected readonly statusKey = cashStatusKey;
  protected readonly statusClass = cashStatusClass;
  protected readonly amount = cashAmount;
  protected readonly nameOf = driverName;

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.request?.unsubscribe();
      this.driversRequest?.unsubscribe();
      this.dropShiftRequests();
      this.announcement.cancel();
    });
  }

  ngOnInit(): void {
    this.loadDrivers();
    this.load();
  }

  /** Chauffeurs, pour leur nom et le filtre (`listDrivers`, toutes les pages). */
  protected loadDrivers(): void {
    this.drivers.set({ kind: 'loading' });
    this.driversRequest?.unsubscribe();
    this.driversRequest = this.driverApi.listAllDrivers().subscribe({
      next: (items) => this.drivers.set({ kind: 'loaded', items }),
      error: () => this.drivers.set({ kind: 'error' }),
    });
  }

  /**
   * Première page avec les filtres appliqués (« Actualiser » compris). Toute requête encore en
   * cours est abandonnée : ses lignes ne rejoignent jamais la nouvelle liste.
   */
  protected load(): void {
    this.handovers.set({ ...INITIAL_HANDOVERS });
    this.announcement.set({ key: 'cash.loading' });
    this.request?.unsubscribe();
    this.dropShiftRequests();
    this.shiftInfos.set(new Map());
    this.request = this.driverApi
      .listCashHandovers({ ...this.applied, limit: CASH_HANDOVER_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          this.readAt.set(new Date());
          this.handovers.set({
            ...INITIAL_HANDOVERS,
            kind: 'loaded',
            items: page.items,
            nextCursor: page.nextCursor,
          });
          this.announcement.set(this.summary(page.items.length));
          this.loadShifts(page.items);
        },
        error: (failure: unknown) => {
          this.handovers.set({ ...INITIAL_HANDOVERS, kind: 'error', error: toApiError(failure) });
          // Le message d'erreur s'annonce de lui-même (`role="alert"`).
          this.announcement.set(null);
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), avec les mêmes filtres, ajoutée sous la liste. */
  protected loadMore(): void {
    const state = this.handovers();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    this.handovers.set({ ...state, error: null, loadingMore: true });
    this.request?.unsubscribe();
    this.request = this.driverApi
      .listCashHandovers({ ...this.applied, cursor, limit: CASH_HANDOVER_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.handovers();
          const items = [...latest.items, ...page.items];
          this.handovers.set({
            ...latest,
            items,
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
          this.announcement.set(this.summary(items.length));
          this.loadShifts(page.items);
        },
        error: (failure: unknown) =>
          this.handovers.set({
            ...this.handovers(),
            error: toApiError(failure),
            retry: 'more',
            loadingMore: false,
          }),
      });
  }

  protected retry(): void {
    if (this.handovers().retry === 'more') {
      this.loadMore();
    } else {
      this.load();
    }
  }

  protected applyFilters(): void {
    const { status, driverId } = this.filters.getRawValue();
    this.applied = {
      ...(status ? { status } : {}),
      ...(driverId ? { driverId } : {}),
    };
    this.appliedStatus.set(status || null);
    this.filtered.set(status !== DEFAULT_CASH_STATUS || driverId !== '');
    this.load();
  }

  /** Retour au réglage par défaut : remises à valider, tous les chauffeurs. */
  protected resetFilters(): void {
    this.filters.reset();
    this.applied = DEFAULT_FILTERS;
    this.appliedStatus.set(DEFAULT_CASH_STATUS);
    this.filtered.set(false);
    this.load();
  }

  /** Relit le récapitulatif d'un service dont la lecture a échoué. */
  protected retryShift(shiftId: string): void {
    this.fetchShifts([shiftId]);
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected openDetail(item: CashHandover): void {
    this.detailing.set(item);
  }

  protected closeDetail(): void {
    const target = this.detailing();
    if (!target || this.validating()) {
      return;
    }
    this.detailing.set(null);
    if (this.validationOutcomeUnknown) {
      this.validationOutcomeUnknown = false;
      this.load();
    }
    this.restoreFocus(target.id);
  }

  /**
   * Remise validée dans le volet (ou trouvée déjà validée) : elle quitte la liste des remises à
   * valider ; dans une liste qui garde les remises validées, sa ligne est remplacée.
   *
   * Si elle était la dernière ligne affichée et qu'une page suivante existe, la liste est relue
   * depuis le début : « Aucune remise à valider » serait faux, et « Afficher plus » disparaîtrait
   * avec le tableau. Le curseur est opaque : rien ne garantit qu'il reste juste après le retrait
   * des lignes validées, d'où la relecture plutôt que la page suivante.
   */
  protected handoverValidated(updated: CashHandover): void {
    this.validationOutcomeUnknown = false;
    const state = this.handovers();
    if (!state.items.some((item) => item.id === updated.id)) {
      return;
    }
    const keep = this.appliedStatus() === null || this.appliedStatus() === updated.status;
    const items = keep
      ? state.items.map((item) => (item.id === updated.id ? updated : item))
      : state.items.filter((item) => item.id !== updated.id);
    if (items.length === 0 && state.nextCursor) {
      this.load();
      return;
    }
    this.handovers.set({ ...state, items });
  }

  /** Chauffeur connu du back-office, ou `null` (liste non lue ou chauffeur absent). */
  protected driverOf(item: CashHandover): Driver | null {
    return this.driversById().get(item.driverId) ?? null;
  }

  protected shiftOf(item: CashHandover): ShiftInfo {
    return this.shiftInfos().get(item.shiftId) ?? { kind: 'loading' };
  }

  protected readAtKey(count: number): string {
    if (count === 0) {
      return 'cash.readAtNone';
    }
    return count === 1 ? 'cash.readAtOne' : 'cash.readAtMany';
  }

  protected readAtText(): string {
    return formatDakarDateTime(this.readAt());
  }

  /** Message de la liste vide selon le statut lu et la présence d'un filtre. */
  protected emptyKey(): string {
    if (this.filtered()) {
      return 'cash.emptyFiltered';
    }
    return this.appliedStatus() === 'PENDING_VALIDATION' ? 'cash.emptyPending' : 'cash.empty';
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  /** Récapitulatifs des services des lignes reçues, sans relire ceux déjà connus. */
  private loadShifts(items: readonly CashHandover[]): void {
    const known = this.shiftInfos();
    const ids = [...new Set(items.map((item) => item.shiftId))].filter((id) => !known.has(id));
    this.fetchShifts(ids);
  }

  private fetchShifts(ids: readonly string[]): void {
    if (ids.length === 0) {
      return;
    }
    const pending = new Map(this.shiftInfos());
    for (const id of ids) {
      pending.set(id, { kind: 'loading' });
    }
    this.shiftInfos.set(pending);
    const subscription = from(ids)
      .pipe(
        mergeMap(
          (id) =>
            this.driverApi.getShiftSummary(id).pipe(
              map((summary): [string, ShiftInfo] => [id, { kind: 'loaded', summary }]),
              catchError(() => of<[string, ShiftInfo]>([id, { kind: 'error' }])),
            ),
          SHIFT_SUMMARY_CONCURRENCY,
        ),
      )
      .subscribe({
        next: ([id, info]) => {
          const next = new Map(this.shiftInfos());
          next.set(id, info);
          this.shiftInfos.set(next);
        },
        complete: () => this.shiftRequests.delete(subscription),
      });
    this.shiftRequests.add(subscription);
  }

  private dropShiftRequests(): void {
    for (const subscription of this.shiftRequests) {
      subscription.unsubscribe();
    }
    this.shiftRequests.clear();
  }

  /**
   * Volet fermé : le volet rend le focus au bouton qui l'a ouvert. Si ce bouton a disparu (liste
   * relue entre-temps), le focus va à « Actualiser ».
   */
  private restoreFocus(handoverId: string): void {
    afterNextRender(
      () => {
        const root = this.host.nativeElement;
        const active = root.ownerDocument.activeElement;
        if (active && active !== root.ownerDocument.body && root.contains(active)) {
          return;
        }
        const target =
          Array.from(root.querySelectorAll<HTMLElement>('[data-cash-detail]')).find(
            (item) => item.dataset['cashDetail'] === handoverId,
          ) ?? root.querySelector<HTMLElement>('[data-testid="cash-refresh"]');
        target?.focus();
      },
      { injector: this.injector },
    );
  }

  private summary(count: number): Notice {
    return {
      key: this.readAtKey(count),
      params: { count: String(count), at: this.readAtText() },
    };
  }
}
