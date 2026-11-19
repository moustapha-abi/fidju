import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  OnInit,
  output,
  signal,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { FleetApi } from '../../api/fleet-api.service';
import { Actor, MaintenancePlan, MaintenanceRecord, Vehicle } from '../../api/fleet.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { isBackofficeRole } from '../../auth/roles';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { DakarDateTimePipe, formatDakarDateTime, IntegerPipe } from '../../shared/format.pipes';
import { MaintenanceRecordForm } from './maintenance-record-form';
import { MAINTENANCE_PAGE_SIZE, MAINTENANCE_ROLES } from './maintenance-plans';
import { BackHome } from '../../shared/back-home';

interface RecordsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly MaintenanceRecord[];
  readonly nextCursor: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  readonly loadingMore: boolean;
}

const INITIAL_RECORDS: RecordsState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
};

/** Dernier entretien enregistré, annoncé par la zone d'état de la section. */
interface Notice {
  readonly date: string;
  readonly vehicleId: string;
  readonly plate: string;
}

/**
 * Entretiens réalisés (L1-FLT-02, partie 4), section de « Véhicules et tablettes » : historique
 * du plus récent au plus ancien (tri du serveur), filtre par véhicule, enregistrement d'un
 * entretien réalisé. Le statut du véhicule ne change pas à l'enregistrement (contrat,
 * `recordMaintenance`) : un véhicule resté `MAINTENANCE` se remet en service par sa
 * modification (`updateVehicle`), proposée après l'enregistrement. Lecture et écriture sont
 * réservées au gestionnaire de flotte et à l'administrateur.
 */
@Component({
  selector: 'fj-maintenance-records',
  imports: [
    BackHome,
    TranslatePipe,
    DakarDateTimePipe,
    IntegerPipe,
    Drawer,
    ErrorAlert,
    MaintenanceRecordForm,
  ],
  templateUrl: './maintenance-records.html',
  styleUrl: './fleet-assets.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class MaintenanceRecords implements OnInit {
  /** Véhicules de l'écran : libellés, filtre et choix du véhicule à l'enregistrement. */
  readonly vehicles = input<readonly Vehicle[]>([]);
  /** Un refus du serveur montre que la liste des véhicules n'est plus à jour. */
  readonly vehiclesStale = output<void>();
  /** Entretien enregistré : kilométrage du véhicule et échéances des plans ont changé. */
  readonly recorded = output<MaintenanceRecord>();
  /** Le gestionnaire veut modifier le véhicule (remise au statut `ACTIVE`). */
  readonly editVehicle = output<Vehicle>();

  private readonly api = inject(FleetApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private request?: Subscription;

  protected readonly allowed = computed(() => this.auth.hasAnyRole(MAINTENANCE_ROLES));
  protected readonly records = signal<RecordsState>(INITIAL_RECORDS);
  /** Plans d'entretien connus, pour le libellé du plan lié ; vide si leur lecture échoue. */
  private readonly plans = signal<readonly MaintenancePlan[]>([]);
  /** Filtre par véhicule ; vide : tous les véhicules. */
  protected readonly vehicleFilter = signal('');
  protected readonly panelOpen = signal(false);
  /** Enregistrement du volet en cours : fermeture refusée (« Annuler », « Fermer », Échap). */
  protected readonly saving = signal(false);
  protected readonly notice = signal<Notice | null>(null);

  private readonly vehiclesById = computed(
    () => new Map(this.vehicles().map((vehicle) => [vehicle.id, vehicle])),
  );
  private readonly plansById = computed(() => new Map(this.plans().map((plan) => [plan.id, plan])));

  /** Véhicule du dernier entretien enregistré, s'il est toujours au statut `MAINTENANCE`. */
  protected readonly vehicleInMaintenance = computed(() => {
    const notice = this.notice();
    const vehicle = notice ? this.vehiclesById().get(notice.vehicleId) : undefined;
    return vehicle?.status === 'MAINTENANCE' ? vehicle : null;
  });

  protected readonly errorKey = errorMessageKey;

  ngOnInit(): void {
    if (this.allowed()) {
      this.load();
      this.loadPlans();
    }
  }

  /** Relecture demandée par l'écran (kilométrage d'un entretien corrigé, par exemple). */
  refresh(): void {
    if (this.allowed()) {
      this.load();
    }
  }

  /**
   * Première page, avec le filtre appliqué. Toute requête encore en cours est abandonnée : ses
   * lignes ne rejoignent jamais la nouvelle liste.
   */
  protected load(): void {
    this.records.set({ ...INITIAL_RECORDS });
    this.request?.unsubscribe();
    this.request = this.api
      .listMaintenanceRecords({ ...this.query(), limit: MAINTENANCE_PAGE_SIZE })
      .subscribe({
        next: (page) =>
          this.records.set({
            ...INITIAL_RECORDS,
            kind: 'loaded',
            items: page.items,
            nextCursor: page.nextCursor,
          }),
        error: (failure: unknown) =>
          this.records.set({ ...INITIAL_RECORDS, kind: 'error', error: toApiError(failure) }),
      });
  }

  /** Page suivante (curseur `nextCursor`), avec le même filtre, ajoutée sous la liste. */
  protected loadMore(): void {
    const state = this.records();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    this.records.set({ ...state, error: null, loadingMore: true });
    this.request?.unsubscribe();
    this.request = this.api
      .listMaintenanceRecords({ ...this.query(), cursor, limit: MAINTENANCE_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.records();
          this.records.set({
            ...latest,
            items: [...latest.items, ...page.items],
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
        },
        error: (failure: unknown) =>
          this.records.set({
            ...this.records(),
            error: toApiError(failure),
            retry: 'more',
            loadingMore: false,
          }),
      });
  }

  protected retry(): void {
    if (this.records().retry === 'more') {
      this.loadMore();
    } else {
      this.load();
    }
  }

  protected filterBy(vehicleId: string): void {
    this.vehicleFilter.set(vehicleId);
    this.notice.set(null);
    this.load();
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected open(): void {
    this.notice.set(null);
    this.saving.set(false);
    this.panelOpen.set(true);
  }

  /**
   * Fermeture refusée pendant l'enregistrement : la réponse doit encore recharger la liste, et
   * une nouvelle saisie identique partirait avec une autre clé d'idempotence (doublon).
   */
  protected close(): void {
    if (this.saving()) {
      return;
    }
    this.panelOpen.set(false);
  }

  protected saved(record: MaintenanceRecord): void {
    this.saving.set(false);
    this.panelOpen.set(false);
    this.notice.set({
      date: formatDakarDateTime(record.performedAt),
      vehicleId: record.vehicleId,
      plate: this.vehiclesById().get(record.vehicleId)?.plateNumber ?? '',
    });
    this.recorded.emit(record);
    this.load();
    this.loadPlans();
  }

  /** Véhicule ou plan changé entre-temps : listes rechargées, volet laissé ouvert. */
  protected stale(): void {
    this.vehiclesStale.emit();
    this.loadPlans();
  }

  protected vehicleOf(record: MaintenanceRecord): Vehicle | null {
    return this.vehiclesById().get(record.vehicleId) ?? null;
  }

  protected planOf(record: MaintenanceRecord): MaintenancePlan | null {
    return record.maintenancePlanId
      ? (this.plansById().get(record.maintenancePlanId) ?? null)
      : null;
  }

  /** Rôle de l'auteur, en clair ; une action du système ou un rôle hors back-office à part. */
  protected roleKey(actor: Actor): string {
    if (actor.role === 'SYSTEM') {
      return 'maintenanceRecords.record.system';
    }
    return isBackofficeRole(actor.role)
      ? `roles.${actor.role}`
      : 'maintenanceRecords.record.otherRole';
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  /** Plans de la flotte, pour nommer le plan lié ; un échec laisse le libellé générique. */
  private loadPlans(): void {
    this.api.listAllMaintenancePlans().subscribe({
      next: (plans) => this.plans.set(plans),
      error: () => this.plans.set([]),
    });
  }

  private query(): { vehicleId?: string } {
    const vehicleId = this.vehicleFilter();
    return vehicleId ? { vehicleId } : {};
  }
}
