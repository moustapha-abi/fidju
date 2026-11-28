import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  input,
  OnInit,
  output,
  signal,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DriverApi, PlannedShiftListQuery } from '../../../api/driver-api.service';
import {
  Driver,
  PLANNED_SHIFT_STATUSES,
  PlannedShift,
  PlannedShiftStatus,
} from '../../../api/driver.models';
import { Vehicle } from '../../../api/fleet.models';
import { ApiError, errorMessageKey, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { dakarDay, dakarDayStartUtc } from '../../../shared/dakar-time';
import { Drawer } from '../../../shared/drawer';
import { ErrorAlert } from '../../../shared/error-alert';
import { DakarDateTimePipe } from '../../../shared/format.pipes';
import { CancelPlannedShiftForm } from './cancel-planned-shift-form';
import { PlannedShiftForm } from './planned-shift-form';
import {
  isUpcoming,
  PLANNING_CLOCK,
  plannedShiftDriverName,
  plannedShiftStatusKey,
} from './planning-format';
import { BackHome } from '../../../shared/back-home';

/** Taille d'une page de créneaux (`limit`, de 1 à 100 dans le contrat). */
export const PLANNED_SHIFT_PAGE_SIZE = 20;

/** Filtres appliqués : paramètres de `listPlannedShifts` sans curseur ni taille de page. */
type PlanningFilters = Omit<PlannedShiftListQuery, 'cursor' | 'limit'>;

interface PlanningState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly PlannedShift[];
  readonly nextCursor: string | null;
  readonly error: ApiError | null;
  readonly retry: 'first' | 'more';
  readonly loadingMore: boolean;
}

const INITIAL_PLANNING: PlanningState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
};

type DriversState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly items: readonly Driver[] }
  | { readonly kind: 'error' };

type PeriodError = 'invalidFrom' | 'invalidTo' | 'toBeforeFrom';

/**
 * Planning des services (L1-DRV-04, partie 2), dans « Chauffeurs et services », pour le
 * gestionnaire de flotte et l'administrateur (`listPlannedShifts`, `createPlannedShift`,
 * `updatePlannedShift`, `cancelPlannedShift`). Créneaux à partir d'aujourd'hui (heure de Dakar)
 * par défaut, filtrés par chauffeur, véhicule, statut et période, page par page. Un créneau à
 * venir se modifie ou s'annule depuis sa ligne.
 *
 * Les véhicules viennent de l'écran (déjà lus pour le filtre des services) ; les chauffeurs sont
 * lus ici (`listDrivers`, note moyenne écartée par le client).
 */
@Component({
  selector: 'fj-planned-shifts',
  imports: [
    BackHome,
    TranslatePipe,
    ReactiveFormsModule,
    DakarDateTimePipe,
    ErrorAlert,
    Drawer,
    PlannedShiftForm,
    CancelPlannedShiftForm,
  ],
  templateUrl: './planned-shifts.html',
  // Mêmes blocs, filtres et tableau que la liste des services, plus ce qui est propre au planning.
  styleUrls: ['../drivers-shifts.css', './planned-shifts.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PlannedShifts implements OnInit {
  /** Véhicules lus par l'écran (`listVehicles`). */
  readonly vehicles = input<readonly Vehicle[]>([]);
  /** Lecture des véhicules en échec. */
  readonly vehiclesFailed = input(false);
  /** Demande à l'écran de relire les véhicules (véhicule refusé ou inconnu). */
  readonly reloadVehicles = output<void>();

  private readonly api = inject(DriverApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private readonly clock = inject(PLANNING_CLOCK);
  private planningRequest?: Subscription;
  private driversRequest?: Subscription;

  protected readonly statuses = PLANNED_SHIFT_STATUSES;
  protected readonly statusKey = plannedShiftStatusKey;
  protected readonly errorKey = errorMessageKey;

  /** Jour proposé par défaut : aujourd'hui à Dakar. */
  private readonly today = dakarDay(this.clock());

  protected readonly filters = inject(NonNullableFormBuilder).group({
    driverId: '',
    vehicleId: '',
    status: '' as PlannedShiftStatus | '',
    from: this.today,
    to: '',
  });

  private applied: PlanningFilters = { from: dakarDayStartUtc(this.today) ?? undefined };
  /** Filtres autres que ceux par défaut (à partir d'aujourd'hui). */
  protected readonly filtered = signal(false);
  protected readonly periodError = signal<PeriodError | null>(null);

  protected readonly planning = signal<PlanningState>(INITIAL_PLANNING);
  protected readonly drivers = signal<DriversState>({ kind: 'loading' });
  protected readonly driverItems = computed(() => {
    const state = this.drivers();
    return state.kind === 'loaded' ? state.items : [];
  });

  /** Volet « Planifier un créneau » ouvert. */
  protected readonly creating = signal(false);
  protected readonly savingCreate = signal(false);
  private createOutcomeUnknown = false;

  /** Créneau dont le volet « Modifier le créneau » est ouvert, tel qu'il était à l'ouverture. */
  protected readonly editing = signal<PlannedShift | null>(null);
  protected readonly savingEdit = signal(false);
  private editOutcomeUnknown = false;
  /** Créneau à qui rendre le focus quand la liste relue s'affiche (après une modification). */
  private focusAfterLoad: string | null = null;

  /** Créneau dont le volet « Annuler le créneau » est ouvert. */
  protected readonly cancelling = signal<PlannedShift | null>(null);
  protected readonly savingCancel = signal(false);
  private cancelOutcomeUnknown = false;
  /** Créneau relu par son identifiant après un refus `PLANNED_SHIFT_NOT_EDITABLE`. */
  private readonly cancelRefreshed = signal<PlannedShift | null>(null);
  /**
   * Créneau montré dans le volet : d'abord celui relu après un refus, puis celui de la liste s'il y
   * est, sinon celui de l'ouverture du volet.
   */
  protected readonly cancelView = computed(() => {
    const target = this.cancelling();
    if (!target) {
      return null;
    }
    const refreshed = this.cancelRefreshed();
    if (refreshed?.id === target.id) {
      return refreshed;
    }
    return this.planning().items.find((item) => item.id === target.id) ?? target;
  });

  /** Dernière création ou annulation réussie, annoncée par la zone d'état de la section. */
  protected readonly notice = signal<string | null>(null);

  ngOnInit(): void {
    this.loadDrivers();
    this.loadPlanning();
  }

  protected loadDrivers(): void {
    this.drivers.set({ kind: 'loading' });
    this.driversRequest?.unsubscribe();
    this.driversRequest = this.api.listAllDrivers().subscribe({
      next: (items) => this.drivers.set({ kind: 'loaded', items }),
      error: () => this.drivers.set({ kind: 'error' }),
    });
  }

  /** Première page avec les filtres appliqués ; toute requête en cours est abandonnée. */
  protected loadPlanning(): void {
    this.planning.set({ ...INITIAL_PLANNING });
    this.planningRequest?.unsubscribe();
    this.planningRequest = this.api
      .listPlannedShifts({ ...this.applied, limit: PLANNED_SHIFT_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          this.planning.set({
            ...INITIAL_PLANNING,
            kind: 'loaded',
            items: page.items,
            nextCursor: page.nextCursor,
          });
          this.restorePendingFocus();
        },
        error: (failure: unknown) => {
          this.planning.set({ ...INITIAL_PLANNING, kind: 'error', error: toApiError(failure) });
          this.restorePendingFocus();
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), avec les mêmes filtres, ajoutée sous la liste. */
  protected loadMore(): void {
    const state = this.planning();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    this.planning.set({ ...state, error: null, loadingMore: true });
    this.planningRequest?.unsubscribe();
    this.planningRequest = this.api
      .listPlannedShifts({ ...this.applied, cursor, limit: PLANNED_SHIFT_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.planning();
          this.planning.set({
            ...latest,
            items: [...latest.items, ...page.items],
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
        },
        error: (failure: unknown) =>
          this.planning.set({
            ...this.planning(),
            error: toApiError(failure),
            retry: 'more',
            loadingMore: false,
          }),
      });
  }

  protected retryPlanning(): void {
    if (this.planning().retry === 'more') {
      this.loadMore();
    } else {
      this.loadPlanning();
    }
  }

  /**
   * Filtres appliqués. La période se lit en jours civils de Dakar, comme pour les services : « du »
   * donne le début de ce jour (borne incluse), « au » le début du lendemain (borne exclue).
   */
  protected applyFilters(): void {
    const { driverId, vehicleId, status, from, to } = this.filters.getRawValue();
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
      ...(driverId ? { driverId } : {}),
      ...(vehicleId ? { vehicleId } : {}),
      ...(status ? { status } : {}),
      ...(fromUtc ? { from: fromUtc } : {}),
      ...(toUtc ? { to: toUtc } : {}),
    };
    this.filtered.set(!!(driverId || vehicleId || status || to || from !== this.today));
    this.loadPlanning();
  }

  /** Retour aux filtres par défaut : créneaux à partir d'aujourd'hui. */
  protected resetFilters(): void {
    this.filters.reset();
    this.periodError.set(null);
    this.applied = { from: dakarDayStartUtc(this.today) ?? undefined };
    this.filtered.set(false);
    this.loadPlanning();
  }

  protected driverName(item: PlannedShift): string | null {
    return plannedShiftDriverName(item, this.driverItems());
  }

  /** Modification et annulation proposées : créneau `PLANNED` dont le début n'est pas atteint. */
  protected changeable(item: PlannedShift): boolean {
    return isUpcoming(item, this.clock());
  }

  protected openCreate(): void {
    this.notice.set(null);
    this.savingCreate.set(false);
    this.createOutcomeUnknown = false;
    this.creating.set(true);
  }

  protected closeCreate(): void {
    if (this.savingCreate()) {
      return;
    }
    this.creating.set(false);
    if (this.createOutcomeUnknown) {
      this.createOutcomeUnknown = false;
      this.loadPlanning();
    }
  }

  /** Créneau planifié : volet fermé, filtres par défaut et liste relue, annonce de la création. */
  protected created(): void {
    this.savingCreate.set(false);
    this.createOutcomeUnknown = false;
    this.creating.set(false);
    this.notice.set('plannedShifts.notice.created');
    this.resetFilters();
  }

  protected createUncertain(): void {
    this.createOutcomeUnknown = true;
  }

  protected openEdit(item: PlannedShift): void {
    this.notice.set(null);
    this.savingEdit.set(false);
    this.editOutcomeUnknown = false;
    this.editing.set(item);
  }

  protected closeEdit(): void {
    const target = this.editing();
    if (this.savingEdit() || !target) {
      return;
    }
    this.editing.set(null);
    if (this.editOutcomeUnknown) {
      this.editOutcomeUnknown = false;
      this.reloadAndFocus(target.id);
      return;
    }
    this.restoreFocus(target.id);
  }

  protected editUncertain(): void {
    this.editOutcomeUnknown = true;
  }

  /**
   * Créneau modifié : volet fermé, annonce de la modification, liste relue avec les mêmes filtres
   * (le début a pu changer, et l'ordre avec lui), puis focus rendu au créneau.
   */
  protected edited(updated: PlannedShift): void {
    this.savingEdit.set(false);
    this.editOutcomeUnknown = false;
    this.editing.set(null);
    this.notice.set('plannedShifts.notice.updated');
    this.reloadAndFocus(updated.id);
  }

  /** Créneau relu après un refus de modification : sa ligne est mise à jour. */
  protected editRefreshed(updated: PlannedShift): void {
    this.replace(updated);
  }

  private reloadAndFocus(plannedShiftId: string): void {
    this.focusAfterLoad = plannedShiftId;
    this.loadPlanning();
  }

  private restorePendingFocus(): void {
    const pending = this.focusAfterLoad;
    this.focusAfterLoad = null;
    if (pending) {
      this.restoreFocus(pending);
    }
  }

  protected openCancel(item: PlannedShift): void {
    this.notice.set(null);
    this.savingCancel.set(false);
    this.cancelOutcomeUnknown = false;
    this.cancelRefreshed.set(null);
    this.cancelling.set(item);
  }

  protected closeCancel(): void {
    const target = this.cancelling();
    if (this.savingCancel() || !target) {
      return;
    }
    this.cancelling.set(null);
    this.cancelRefreshed.set(null);
    if (this.cancelOutcomeUnknown) {
      this.cancelOutcomeUnknown = false;
      this.loadPlanning();
    }
    this.restoreFocus(target.id);
  }

  protected cancelUncertain(): void {
    this.cancelOutcomeUnknown = true;
  }

  /** Créneau annulé : sa ligne prend le créneau renvoyé (« Annulé »), sans relire la liste. */
  protected cancelled(updated: PlannedShift): void {
    const target = this.cancelling();
    this.savingCancel.set(false);
    this.cancelOutcomeUnknown = false;
    this.cancelling.set(null);
    this.cancelRefreshed.set(null);
    this.replace(updated);
    this.notice.set('plannedShifts.notice.cancelled');
    this.restoreFocus(target?.id ?? updated.id);
  }

  /** Créneau relu après un refus : montré dans le volet, et sa ligne est mise à jour. */
  protected refreshed(updated: PlannedShift): void {
    this.cancelRefreshed.set(updated);
    this.replace(updated);
  }

  private replace(updated: PlannedShift): void {
    const state = this.planning();
    this.planning.set({
      ...state,
      items: state.items.map((item) => (item.id === updated.id ? updated : item)),
    });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  /**
   * Volet fermé : le volet rend le focus au bouton qui l'a ouvert. Si ce bouton a disparu (créneau
   * annulé, liste relue), le focus va à l'action « Modifier » du créneau, à défaut à sa ligne, ou
   * enfin au bouton de création.
   */
  private restoreFocus(plannedShiftId: string): void {
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        if (active && active !== this.document.body && this.host.nativeElement.contains(active)) {
          return;
        }
        const root = this.host.nativeElement;
        const target =
          Array.from(root.querySelectorAll<HTMLElement>('[data-edit-planned-shift]')).find(
            (item) => item.dataset['editPlannedShift'] === plannedShiftId,
          ) ??
          Array.from(root.querySelectorAll<HTMLElement>('[data-planned-shift-row]')).find(
            (item) => item.dataset['plannedShiftRow'] === plannedShiftId,
          ) ??
          root.querySelector<HTMLElement>('[data-testid="planning-create"]');
        target?.focus();
      },
      { injector: this.injector },
    );
  }
}
