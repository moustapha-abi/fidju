import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  OnDestroy,
  OnInit,
  signal,
} from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DriverApi, ShiftListQuery } from '../../api/driver-api.service';
import { Driver, Shift, SHIFT_STATUSES, ShiftStatus, ShiftSummary } from '../../api/driver.models';
import { FleetApi } from '../../api/fleet-api.service';
import { Vehicle } from '../../api/fleet.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { dakarDayStartUtc, durationParts } from '../../shared/dakar-time';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { DakarDateTimePipe, formatDakarDateTime, IntegerPipe } from '../../shared/format.pipes';
import { LiveMessage } from '../../shared/live-message';
import { DriverAlerts } from './driver-alerts/driver-alerts';
import { DriversList } from './drivers/drivers-list';
import { PlannedShifts } from './planning/planned-shifts';
import { driverDisplayName, PLANNED_SHIFT_ROLES } from './planning/planning-format';
import { BackHome } from '../../shared/back-home';
import { ShiftClose } from './shift-close/shift-close';

/** Rôles du contrat (`x-roles`) de `listShifts`. */
export const SHIFT_READ_ROLES: readonly BackofficeRole[] = ['OPERATOR', 'FLEET_MANAGER', 'ADMIN'];

/** Rôle du contrat (`x-roles`) de `closeShiftByManager` : l'administrateur n'est pas admis. */
export const SHIFT_CLOSE_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER'];

/** Taille d'une page de services (`limit`, de 1 à 100 dans le contrat). */
export const SHIFT_PAGE_SIZE = 20;

/** Filtres appliqués : paramètres de `listShifts` sans curseur ni taille de page. */
type ShiftFilters = Pick<ShiftListQuery, 'status' | 'vehicleId' | 'from' | 'to'>;

interface ShiftsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly Shift[];
  readonly nextCursor: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
}

const INITIAL_SHIFTS: ShiftsState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
};

type VehiclesState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly items: readonly Vehicle[] }
  | { readonly kind: 'error'; readonly error: ApiError };

/** Chauffeurs lus pour afficher leur nom ; un échec n'empêche jamais la liste des services. */
type DriversState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly items: readonly Driver[] }
  | { readonly kind: 'error'; readonly error: ApiError };

/** Erreur de saisie de la période, vérifiée avant tout appel à l'API. */
type PeriodError = 'invalidFrom' | 'invalidTo' | 'toBeforeFrom';

/**
 * « Chauffeurs et services », partie services (L1-DRV-01, partie 2) : liste des services ouverts
 * et fermés, filtrée par statut, véhicule et période, page par page. Le chauffeur est désigné par
 * son nom (`listDrivers`), à défaut par son identifiant (`driverId`). Seule action : le
 * gestionnaire de flotte ferme un service oublié, dans un volet (`ShiftClose`).
 *
 * En tête, les alertes chauffeurs (`DriverAlerts`, L1-DRV-03 et L1-DRV-04) : permis bientôt
 * expiré pour le gestionnaire de flotte et l'administrateur, prise de service hors planning pour
 * le seul gestionnaire de flotte.
 *
 * Au-dessus des services, le planning des services (L1-DRV-04), montré au seul gestionnaire de flotte et à
 * l'administrateur (`x-roles` des créneaux planifiés) : l'opérateur ne voit que les services.
 *
 * En dessous, la liste des chauffeurs et de leur disponibilité (`DriversList`, L1-DSP-02), note
 * moyenne comprise pour le gestionnaire de flotte et l'administrateur seulement.
 */
@Component({
  selector: 'fj-drivers-shifts',
  imports: [
    BackHome,
    TranslatePipe,
    ReactiveFormsModule,
    DakarDateTimePipe,
    IntegerPipe,
    ErrorAlert,
    DriverAlerts,
    PlannedShifts,
    DriversList,
    Drawer,
    ShiftClose,
  ],
  templateUrl: './drivers-shifts.html',
  styleUrl: './drivers-shifts.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DriversShifts implements OnInit, OnDestroy {
  private readonly driverApi = inject(DriverApi);
  private readonly fleetApi = inject(FleetApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  private shiftsRequest?: Subscription;
  private vehiclesRequest?: Subscription;
  private driversRequest?: Subscription;

  protected readonly statuses = SHIFT_STATUSES;

  protected readonly filters = inject(NonNullableFormBuilder).group({
    status: '' as ShiftStatus | '',
    vehicleId: '',
    from: '',
    to: '',
  });

  /** Filtres de la liste affichée, repris par « Afficher plus ». */
  private applied: ShiftFilters = {};
  protected readonly filtered = signal(false);
  protected readonly periodError = signal<PeriodError | null>(null);

  protected readonly shifts = signal<ShiftsState>(INITIAL_SHIFTS);
  protected readonly vehicles = signal<VehiclesState>({ kind: 'loading' });

  protected readonly drivers = signal<DriversState>({ kind: 'loading' });
  /** Erreur de lecture des chauffeurs, ou `null` tant qu'elle n'a pas échoué. */
  protected readonly driversFailure = computed<ApiError | null>(() => {
    const state = this.drivers();
    return state.kind === 'error' ? state.error : null;
  });
  private readonly driverItems = computed(() => {
    const state = this.drivers();
    return state.kind === 'loaded' ? state.items : [];
  });

  protected readonly vehicleItems = computed(() => {
    const state = this.vehicles();
    return state.kind === 'loaded' ? state.items : [];
  });

  protected readonly errorKey = errorMessageKey;

  /** Geste « Fermer le service » : gestionnaire de flotte seulement. */
  protected readonly canClose = computed(() => this.auth.hasAnyRole(SHIFT_CLOSE_ROLES));
  /** Service dont le volet de fermeture est ouvert. */
  protected readonly closing = signal<Shift | null>(null);
  protected readonly closeSending = signal(false);
  /** Réponse de la fermeture réussie, affichée par le volet. */
  protected readonly closeDone = signal<ShiftSummary | null>(null);
  /** La liste affichée est peut-être dépassée : relue à la fermeture du volet. */
  private listStale = false;
  /** Message de page après une fermeture réussie. */
  protected readonly closedNotice = new LiveMessage<{ name: string; plate: string }>();

  /** Planning des services : gestionnaire de flotte et administrateur seulement. */
  protected readonly canPlan = computed(() => this.auth.hasAnyRole(PLANNED_SHIFT_ROLES));

  ngOnInit(): void {
    this.loadVehicles();
    this.loadDrivers();
    this.loadShifts();
  }

  ngOnDestroy(): void {
    this.closedNotice.cancel();
  }

  protected openClose(shift: Shift): void {
    this.closedNotice.set(null);
    this.closeDone.set(null);
    this.listStale = false;
    this.closing.set(shift);
  }

  /** Jour et heure de Dakar de l'ouverture d'un service. */
  protected startedParts(shift: Shift): { day: string; time: string } {
    const [day, time] = formatDakarDateTime(shift.startedAt).split(' · ');
    return { day, time };
  }

  protected displayName(shift: Shift): string {
    return this.driverName(shift) ?? shift.driverId;
  }

  /** Dernier relevé du tricycle du service, `null` s'il n'est pas lu. */
  protected lastReading(shift: Shift): number | null {
    return this.vehicleItems().find((item) => item.id === shift.vehicle.id)?.odometerKm ?? null;
  }

  /** Fermeture réussie : la ligne prend la réponse du serveur, le relevé du tricycle aussi. */
  protected shiftClosed(summary: ShiftSummary): void {
    const closed = summary.shift;
    this.closeDone.set(summary);
    const state = this.shifts();
    const items =
      this.applied.status === 'OPEN'
        ? state.items.filter((item) => item.id !== closed.id)
        : state.items.map((item) => (item.id === closed.id ? closed : item));
    this.shifts.set({ ...state, items });
    // La liste filtrée sur « Ouvert » avec une page suivante est relue : une liste vide serait
    // fausse.
    if (items.length === 0 && state.nextCursor) {
      this.listStale = true;
    }
    const vehicles = this.vehicles();
    if (vehicles.kind === 'loaded' && typeof closed.endOdometerKm === 'number') {
      const odometerKm = closed.endOdometerKm;
      this.vehicles.set({
        kind: 'loaded',
        items: vehicles.items.map((item) =>
          item.id === closed.vehicle.id ? { ...item, odometerKm } : item,
        ),
      });
    }
  }

  protected closeListStale(): void {
    this.listStale = true;
  }

  /** Sortie du volet ; `refresh` relit la liste. */
  protected leaveClose(refresh = false): void {
    const shift = this.closing();
    if (!shift || this.closeSending()) {
      return;
    }
    const done = this.closeDone();
    this.closing.set(null);
    this.closeDone.set(null);
    if (done) {
      this.closedNotice.set({ name: this.displayName(shift), plate: shift.vehicle.plateNumber });
    }
    if (refresh || this.listStale) {
      this.listStale = false;
      this.loadShifts();
    }
    this.restoreFocus(shift.id);
  }

  /** Si le lien qui a ouvert le volet a disparu, le focus va au titre du bloc « Services ». */
  private restoreFocus(shiftId: string): void {
    afterNextRender(
      () => {
        const root = this.host.nativeElement;
        const link = Array.from(root.querySelectorAll<HTMLElement>('[data-shift-close]')).find(
          (item) => item.dataset['shiftClose'] === shiftId,
        );
        (link ?? root.querySelector<HTMLElement>('#shifts-title'))?.focus();
      },
      { injector: this.injector },
    );
  }

  /** Chauffeurs, toutes les pages de `listDrivers` (note moyenne jamais lue), pour les noms. */
  protected loadDrivers(): void {
    this.drivers.set({ kind: 'loading' });
    this.driversRequest?.unsubscribe();
    this.driversRequest = this.driverApi.listAllDrivers().subscribe({
      next: (items) => this.drivers.set({ kind: 'loaded', items }),
      error: (failure: unknown) => this.drivers.set({ kind: 'error', error: toApiError(failure) }),
    });
  }

  /** Nom du chauffeur d'un service, `null` s'il est inconnu (l'écran montre l'identifiant). */
  protected driverName(shift: Shift): string | null {
    return driverDisplayName(shift.driverId, null, this.driverItems());
  }

  /** Liste des véhicules du filtre (`listVehicles`, toutes les pages). */
  protected loadVehicles(): void {
    this.vehicles.set({ kind: 'loading' });
    this.vehiclesRequest?.unsubscribe();
    this.vehiclesRequest = this.fleetApi.listAllVehicles().subscribe({
      next: (items) => this.vehicles.set({ kind: 'loaded', items }),
      error: (failure: unknown) => this.vehicles.set({ kind: 'error', error: toApiError(failure) }),
    });
  }

  /**
   * Première page avec les filtres appliqués. Toute requête encore en cours (« Afficher plus »
   * compris) est abandonnée : ses lignes ne rejoignent jamais la nouvelle liste.
   */
  protected loadShifts(): void {
    this.closedNotice.set(null);
    this.shifts.set({ ...INITIAL_SHIFTS });
    this.shiftsRequest?.unsubscribe();
    this.shiftsRequest = this.driverApi
      .listShifts({ ...this.applied, limit: SHIFT_PAGE_SIZE })
      .subscribe({
        next: (page) =>
          this.shifts.set({
            ...INITIAL_SHIFTS,
            kind: 'loaded',
            items: page.items,
            nextCursor: page.nextCursor,
          }),
        error: (failure: unknown) =>
          this.shifts.set({ ...INITIAL_SHIFTS, kind: 'error', error: toApiError(failure) }),
      });
  }

  /** Page suivante (curseur `nextCursor`), avec les mêmes filtres, ajoutée sous la liste. */
  protected loadMore(): void {
    const state = this.shifts();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    this.shifts.set({ ...state, error: null, loadingMore: true });
    this.shiftsRequest?.unsubscribe();
    this.shiftsRequest = this.driverApi
      .listShifts({ ...this.applied, cursor, limit: SHIFT_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.shifts();
          this.shifts.set({
            ...latest,
            items: [...latest.items, ...page.items],
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
        },
        error: (failure: unknown) =>
          this.shifts.set({
            ...this.shifts(),
            error: toApiError(failure),
            retry: 'more',
            loadingMore: false,
          }),
      });
  }

  protected retryShifts(): void {
    if (this.shifts().retry === 'more') {
      this.loadMore();
    } else {
      this.loadShifts();
    }
  }

  /**
   * Filtres appliqués. La période se lit en jours civils de Dakar : « du » donne le début de ce
   * jour (borne incluse), « au » le début du lendemain (borne exclue du contrat), de sorte que le
   * dernier jour choisi est compris.
   */
  protected applyFilters(): void {
    const { status, vehicleId, from, to } = this.filters.getRawValue();
    const fromUtc = from ? dakarDayStartUtc(from) : null;
    const toUtc = to ? dakarDayStartUtc(to, 1) : null;
    if (from && !fromUtc) {
      this.periodError.set('invalidFrom');
      return;
    }
    if (to && !toUtc) {
      this.periodError.set('invalidTo');
      return;
    }
    if (fromUtc && toUtc && toUtc <= fromUtc) {
      this.periodError.set('toBeforeFrom');
      return;
    }
    this.periodError.set(null);
    this.applied = {
      ...(status ? { status } : {}),
      ...(vehicleId ? { vehicleId } : {}),
      ...(fromUtc ? { from: fromUtc } : {}),
      ...(toUtc ? { to: toUtc } : {}),
    };
    this.filtered.set(Object.keys(this.applied).length > 0);
    this.loadShifts();
  }

  protected resetFilters(): void {
    this.filters.reset();
    this.periodError.set(null);
    this.applied = {};
    this.filtered.set(false);
    this.loadShifts();
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected statusKey(status: string): string {
    return (SHIFT_STATUSES as readonly string[]).includes(status)
      ? `shifts.status.${status}`
      : 'shifts.status.unknown';
  }

  protected duration(shift: Shift): { hours: number; minutes: string } | null {
    if (shift.status !== 'CLOSED') {
      return null;
    }
    const parts = durationParts(shift.startedAt, shift.endedAt);
    return parts ? { hours: parts.hours, minutes: String(parts.minutes).padStart(2, '0') } : null;
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }
}
