import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  OnInit,
  signal,
  viewChild,
  WritableSignal,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable } from 'rxjs';

import { FleetApi } from '../../api/fleet-api.service';
import { isRevoked, Tablet, Vehicle } from '../../api/fleet.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { Drawer } from '../../shared/drawer';
import { DakarDateTimePipe, IntegerPipe } from '../../shared/format.pipes';
import { MaintenanceDueAlerts, MaintenancePlanTarget } from './maintenance-due-alerts';
import { MaintenancePlans } from './maintenance-plans';
import { MaintenanceRecords } from './maintenance-records';
import { ODOMETER_ROLES, OdometerReadings } from './odometer-readings';
import { TabletAssociation } from './tablet-association';
import { TabletForm } from './tablet-form';
import { TabletRevocation } from './tablet-revocation';
import { VehicleForm } from './vehicle-form';
import { BackHome } from '../../shared/back-home';

/** Rôles du contrat (`x-roles`) pour la lecture des tablettes et pour toute écriture. */
export const TABLET_READ_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'SUPPORT', 'ADMIN'];
export const FLEET_WRITE_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];
/** `x-roles` de `revokeTablet` (contrat 3.3.0, ADR 0041 point 1). */
export const TABLET_REVOKE_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

type ListState<T> =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly items: readonly T[] }
  | { readonly kind: 'error'; readonly error: ApiError };

/** Volet ouvert : un seul à la fois. */
type Panel =
  | { readonly kind: 'vehicle'; readonly vehicle: Vehicle | null }
  | { readonly kind: 'tablet'; readonly tablet: Tablet | null }
  | { readonly kind: 'association'; readonly tabletId: string }
  | { readonly kind: 'revocation'; readonly tablet: Tablet };

/**
 * « Véhicules et tablettes » (L1-FLT-01) : liste des tricycles et de leurs tablettes,
 * enregistrement, modification, association et dissociation ; puis les plans d'entretien des
 * véhicules et les entretiens réalisés (L1-FLT-02, sections `fj-maintenance-plans` et
 * `fj-maintenance-records`), et les relevés de kilométrage d'un véhicule avec leur correction
 * (L1-FLT-02, section `fj-odometer-readings`). Révocation d'une tablette volée (L1-TRK-01, ADR 0041), définitive,
 * sans levée. L'écriture n'est proposée qu'au
 * gestionnaire de flotte et à l'administrateur ; l'API refuse de toute façon les autres rôles.
 *
 * En tête, les alertes « entretien dû » ouvertes (L1-FLT-02, partie 6c, `fj-maintenance-due-alerts`),
 * avec un badge « Entretien dû » sur la ligne de chaque véhicule concerné et l'accès direct au plan
 * d'entretien dans sa section.
 */
@Component({
  selector: 'fj-fleet-assets',
  imports: [
    BackHome,
    TranslatePipe,
    DakarDateTimePipe,
    IntegerPipe,
    Drawer,
    VehicleForm,
    TabletForm,
    TabletAssociation,
    TabletRevocation,
    MaintenanceDueAlerts,
    MaintenancePlans,
    MaintenanceRecords,
    OdometerReadings,
  ],
  templateUrl: './fleet-assets.html',
  styleUrls: ['./fleet-assets.css', './fleet-assets-vehicles.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FleetAssets implements OnInit {
  private readonly api = inject(FleetApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly maintenanceDue = viewChild(MaintenanceDueAlerts);
  private readonly maintenancePlans = viewChild(MaintenancePlans);
  private readonly maintenanceRecords = viewChild(MaintenanceRecords);
  private readonly odometerReadings = viewChild(OdometerReadings);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  /** Révocation d'issue inconnue (coupure, erreur serveur) : liste relue à la fermeture. */
  private revocationOutcomeUnknown = false;
  /** Tablette dont la ligne reprend le focus après la prochaine lecture de la liste. */
  private focusAfterTabletsLoad: string | null = null;

  protected readonly canWrite = computed(() => this.auth.hasAnyRole(FLEET_WRITE_ROLES));
  protected readonly canReadTablets = computed(() => this.auth.hasAnyRole(TABLET_READ_ROLES));
  protected readonly canRevoke = computed(() => this.auth.hasAnyRole(TABLET_REVOKE_ROLES));
  protected readonly canReadOdometer = computed(() => this.auth.hasAnyRole(ODOMETER_ROLES));
  protected readonly isRevoked = isRevoked;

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

  /** Véhicules qui ont une alerte « entretien dû » ouverte ou prise en charge. */
  protected readonly dueVehicleIds = computed(
    () => this.maintenanceDue()?.dueVehicleIds() ?? new Set<string>(),
  );

  protected readonly errorKey = errorMessageKey;

  ngOnInit(): void {
    this.refreshAll();
  }

  protected loadVehicles(): void {
    this.load(this.api.listAllVehicles(), this.vehicles);
  }

  protected loadTablets(): void {
    this.load(this.api.listAllTablets(), this.tablets, () => this.restorePendingFocus());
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
    this.revocationOutcomeUnknown = false;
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
    const current = this.panel();
    this.panel.set(null);
    if (current?.kind !== 'revocation') {
      return;
    }
    // Le bouton « Révoquer » qui a ouvert le volet a pu disparaître (tablette relue entre-temps).
    this.restoreTabletFocus(current.tablet.id);
    if (this.revocationOutcomeUnknown) {
      // La tablette a pu être révoquée : liste relue, et focus rendu à sa ligne si besoin.
      this.revocationOutcomeUnknown = false;
      this.focusAfterTabletsLoad = current.tablet.id;
      this.loadTablets();
    }
  }

  protected revocationUncertain(): void {
    this.revocationOutcomeUnknown = true;
  }

  /** Tablette disparue pendant la révocation (`404`) : liste relue, volet laissé ouvert. */
  protected revocationStale(): void {
    this.loadTablets();
  }

  /**
   * Tablette révoquée : sa ligne prend aussitôt la fiche renvoyée (badge « Révoquée », plus de
   * bouton « Révoquer » ni « Associer »), le focus va à « Modifier » sur cette ligne, puis la
   * liste est relue.
   */
  protected tabletRevoked(tablet: Tablet): void {
    this.saving.set(false);
    this.revocationOutcomeUnknown = false;
    this.panel.set(null);
    this.replaceTablet(tablet);
    this.notice.set({ key: 'fleet.notice.tabletRevoked', params: { imei: tablet.imei } });
    this.restoreTabletFocus(tablet.id);
    this.focusAfterTabletsLoad = tablet.id;
    this.loadTablets();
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
   * l'échéance de son plan. Véhicules, plans et relevés (relevé d'origine « entretien ») sont
   * relus.
   */
  protected maintenanceRecorded(): void {
    this.loadVehicles();
    this.maintenancePlans()?.refresh();
    this.odometerReadings()?.refresh();
    this.maintenanceDue()?.refresh();
  }

  /** Plan créé ou modifié : son échéance a pu ouvrir ou fermer une alerte « entretien dû ». */
  protected maintenancePlanChanged(): void {
    this.maintenanceDue()?.refresh();
  }

  /** « Voir le plan d'entretien » d'une alerte : la section des plans affiche ce plan. */
  protected showMaintenancePlan(target: MaintenancePlanTarget): void {
    this.maintenancePlans()?.showPlan(target.vehicleId, target.planId);
  }

  /**
   * Relevé de kilométrage saisi ou corrigé : le kilométrage du véhicule, les échéances des plans
   * et, après la correction d'un relevé d'entretien, le kilométrage de l'entretien ont changé.
   */
  protected odometerChanged(): void {
    this.loadVehicles();
    this.maintenancePlans()?.refresh();
    this.maintenanceRecords()?.refresh();
    this.maintenanceDue()?.refresh();
  }

  /** Bouton « Relevés » d'un véhicule : la section des relevés affiche ce véhicule. */
  protected showReadings(vehicle: Vehicle): void {
    this.odometerReadings()?.show(vehicle.id);
  }

  /** Premier chargement : état « chargement ». Rechargement : la liste reste affichée. */
  private load<T>(
    request: Observable<T[]>,
    state: WritableSignal<ListState<T>>,
    settled?: () => void,
  ): void {
    if (state().kind !== 'loaded') {
      state.set({ kind: 'loading' });
    }
    request.subscribe({
      next: (items) => {
        state.set({ kind: 'loaded', items });
        settled?.();
      },
      error: (failure: unknown) => {
        state.set({ kind: 'error', error: toApiError(failure) });
        settled?.();
      },
    });
  }

  private replaceTablet(updated: Tablet): void {
    const state = this.tablets();
    if (state.kind !== 'loaded') {
      return;
    }
    this.tablets.set({
      kind: 'loaded',
      items: state.items.map((item) => (item.id === updated.id ? updated : item)),
    });
  }

  private restorePendingFocus(): void {
    const pending = this.focusAfterTabletsLoad;
    this.focusAfterTabletsLoad = null;
    if (pending) {
      this.restoreTabletFocus(pending);
    }
  }

  /**
   * Volet fermé : le volet rend le focus au bouton qui l'a ouvert. Si ce bouton a disparu
   * (tablette révoquée, liste relue), le focus va à « Modifier » sur la ligne de la tablette, à
   * défaut au bouton « Ajouter une tablette ». Un focus encore dans la page n'est pas déplacé.
   */
  private restoreTabletFocus(tabletId: string): void {
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        const root = this.host.nativeElement;
        if (active && active !== this.document.body && root.contains(active)) {
          return;
        }
        const target =
          Array.from(root.querySelectorAll<HTMLElement>('[data-edit-tablet]')).find(
            (item) => item.dataset['editTablet'] === tabletId,
          ) ?? root.querySelector<HTMLElement>('[data-add-tablet]');
        target?.focus();
      },
      { injector: this.injector },
    );
  }
}

function itemsOf<T>(state: ListState<T>): readonly T[] {
  return state.kind === 'loaded' ? state.items : [];
}

function errorOf<T>(state: ListState<T>): ApiError | null {
  return state.kind === 'error' ? state.error : null;
}
