import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  OnInit,
  signal,
  viewChild,
  WritableSignal,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable } from 'rxjs';

import { FleetApi } from '../../api/fleet-api.service';
import { Tablet, Vehicle } from '../../api/fleet.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { Drawer } from '../../shared/drawer';
import { DakarDateTimePipe, IntegerPipe } from '../../shared/format.pipes';
import { MaintenancePlans } from './maintenance-plans';
import { MaintenanceRecords } from './maintenance-records';
import { TabletAssociation } from './tablet-association';
import { TabletForm } from './tablet-form';
import { VehicleForm } from './vehicle-form';

/** Rôles du contrat (`x-roles`) pour la lecture des tablettes et pour toute écriture. */
export const TABLET_READ_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'SUPPORT', 'ADMIN'];
export const FLEET_WRITE_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

type ListState<T> =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly items: readonly T[] }
  | { readonly kind: 'error'; readonly error: ApiError };

/** Volet ouvert : un seul à la fois. */
type Panel =
  | { readonly kind: 'vehicle'; readonly vehicle: Vehicle | null }
  | { readonly kind: 'tablet'; readonly tablet: Tablet | null }
  | { readonly kind: 'association'; readonly tabletId: string };

/**
 * « Véhicules et tablettes » (L1-FLT-01) : liste des tricycles et de leurs tablettes,
 * enregistrement, modification, association et dissociation ; puis les plans d'entretien des
 * véhicules et les entretiens réalisés (L1-FLT-02, sections `fj-maintenance-plans` et
 * `fj-maintenance-records`). L'écriture n'est proposée qu'au
 * gestionnaire de flotte et à l'administrateur ; l'API refuse de toute façon les autres rôles.
 */
@Component({
  selector: 'fj-fleet-assets',
  imports: [
    TranslatePipe,
    DakarDateTimePipe,
    IntegerPipe,
    Drawer,
    VehicleForm,
    TabletForm,
    TabletAssociation,
    MaintenancePlans,
    MaintenanceRecords,
  ],
  templateUrl: './fleet-assets.html',
  styleUrl: './fleet-assets.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FleetAssets implements OnInit {
  private readonly api = inject(FleetApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly maintenancePlans = viewChild(MaintenancePlans);

  protected readonly canWrite = computed(() => this.auth.hasAnyRole(FLEET_WRITE_ROLES));
  protected readonly canReadTablets = computed(() => this.auth.hasAnyRole(TABLET_READ_ROLES));

  protected readonly vehicles = signal<ListState<Vehicle>>({ kind: 'loading' });
  protected readonly tablets = signal<ListState<Tablet>>({ kind: 'loading' });
  protected readonly panel = signal<Panel | null>(null);
  /** Enregistrement du volet en cours : fermeture refusée (« Annuler », « Fermer », Échap). */
  protected readonly saving = signal(false);
  /** Dernière action réussie, annoncée par la zone d'état de la page. */
  protected readonly notice = signal<{ key: string; params?: Record<string, string> } | null>(null);

  protected readonly vehicleItems = computed(() => itemsOf(this.vehicles()));
  protected readonly tabletItems = computed(() => itemsOf(this.tablets()));
  private readonly vehiclesById = computed(
    () => new Map(this.vehicleItems().map((vehicle) => [vehicle.id, vehicle])),
  );
  private readonly tabletsById = computed(
    () => new Map(this.tabletItems().map((tablet) => [tablet.id, tablet])),
  );

  protected readonly vehiclesError = computed(() => errorOf(this.vehicles()));
  protected readonly tabletsError = computed(() => errorOf(this.tablets()));

  /** Tablette du volet d'association, relue dans la liste à chaque rechargement. */
  protected readonly associationTablet = computed(() => {
    const panel = this.panel();
    return panel?.kind === 'association' ? (this.tabletsById().get(panel.tabletId) ?? null) : null;
  });

  protected readonly errorKey = errorMessageKey;

  ngOnInit(): void {
    this.refreshAll();
  }

  protected loadVehicles(): void {
    this.load(this.api.listAllVehicles(), this.vehicles);
  }

  protected loadTablets(): void {
    this.load(this.api.listAllTablets(), this.tablets);
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Tablette associée à un véhicule : IMEI si la liste des tablettes est lisible. */
  protected tabletOf(vehicle: Vehicle): Tablet | null {
    return vehicle.tabletId ? (this.tabletsById().get(vehicle.tabletId) ?? null) : null;
  }

  protected vehicleOf(tablet: Tablet): Vehicle | null {
    return tablet.vehicleId ? (this.vehiclesById().get(tablet.vehicleId) ?? null) : null;
  }

  protected open(panel: Panel): void {
    this.notice.set(null);
    this.saving.set(false);
    this.panel.set(panel);
  }

  /**
   * Fermeture refusée pendant l'enregistrement : la réponse doit encore recharger la liste, et
   * une nouvelle saisie identique partirait avec une autre clé d'idempotence (doublon).
   */
  protected close(): void {
    if (this.saving()) {
      return;
    }
    this.panel.set(null);
  }

  protected vehicleSaved(vehicle: Vehicle, created: boolean): void {
    this.saving.set(false);
    this.panel.set(null);
    this.notice.set({
      key: created ? 'fleet.notice.vehicleCreated' : 'fleet.notice.vehicleUpdated',
      params: { plate: vehicle.plateNumber },
    });
    this.loadVehicles();
  }

  protected tabletSaved(tablet: Tablet, created: boolean): void {
    this.saving.set(false);
    this.panel.set(null);
    this.notice.set({
      key: created ? 'fleet.notice.tabletCreated' : 'fleet.notice.tabletUpdated',
      params: { imei: tablet.imei },
    });
    this.loadTablets();
  }

  /** La tablette ou le véhicule a changé entre-temps : listes rechargées, volet laissé ouvert. */
  protected refreshAll(): void {
    this.loadVehicles();
    if (this.canReadTablets()) {
      this.loadTablets();
    }
  }

  protected associationDone(tablet: Tablet): void {
    this.saving.set(false);
    this.panel.set(null);
    const vehicle = this.vehicleOf(tablet);
    this.notice.set(
      tablet.vehicleId
        ? {
            key: 'fleet.notice.tabletAssigned',
            params: { imei: tablet.imei, plate: vehicle?.plateNumber ?? '' },
          }
        : { key: 'fleet.notice.tabletUnassigned', params: { imei: tablet.imei } },
    );
    // L'association change la tablette et le véhicule.
    this.refreshAll();
  }

  /**
   * Entretien enregistré : il devient le dernier relevé du véhicule et peut recalculer
   * l'échéance de son plan. Véhicules et plans sont relus.
   */
  protected maintenanceRecorded(): void {
    this.loadVehicles();
    this.maintenancePlans()?.refresh();
  }

  /** Premier chargement : état « chargement ». Rechargement : la liste reste affichée. */
  private load<T>(request: Observable<T[]>, state: WritableSignal<ListState<T>>): void {
    if (state().kind !== 'loaded') {
      state.set({ kind: 'loading' });
    }
    request.subscribe({
      next: (items) => state.set({ kind: 'loaded', items }),
      error: (failure: unknown) => state.set({ kind: 'error', error: toApiError(failure) }),
    });
  }
}

function itemsOf<T>(state: ListState<T>): readonly T[] {
  return state.kind === 'loaded' ? state.items : [];
}

function errorOf<T>(state: ListState<T>): ApiError | null {
  return state.kind === 'error' ? state.error : null;
}
