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
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { FleetApi } from '../../api/fleet-api.service';
import { MAINTENANCE_DUE_STATUSES, MaintenancePlan, Vehicle } from '../../api/fleet.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { CalendarDayPipe, IntegerPipe } from '../../shared/format.pipes';
import { MaintenancePlanForm } from './maintenance-plan-form';
import { BackHome } from '../../shared/back-home';

/**
 * Rôles du contrat (`x-roles`) des quatre opérations des plans d'entretien : lecture comme
 * écriture.
 */
export const MAINTENANCE_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

/** Taille d'une page de plans (`limit`, de 1 à 100 dans le contrat). */
export const MAINTENANCE_PAGE_SIZE = 20;

interface PlansState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly MaintenancePlan[];
  readonly nextCursor: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  readonly loadingMore: boolean;
}

const INITIAL_PLANS: PlansState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
};

/**
 * Plans d'entretien des véhicules (L1-FLT-02, partie 2), section de « Véhicules et tablettes » :
 * liste par échéance la plus proche, filtre par véhicule, planification et modification. Les
 * quatre opérations sont réservées au gestionnaire de flotte et à l'administrateur : pour les
 * autres rôles, la section l'indique et n'appelle pas l'API.
 */
@Component({
  selector: 'fj-maintenance-plans',
  imports: [
    BackHome,
    TranslatePipe,
    CalendarDayPipe,
    IntegerPipe,
    Drawer,
    ErrorAlert,
    MaintenancePlanForm,
  ],
  templateUrl: './maintenance-plans.html',
  styleUrls: ['./fleet-assets.css', './maintenance-plans.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class MaintenancePlans implements OnInit {
  /** Véhicules de l'écran : libellés, filtre et choix du véhicule à la planification. */
  readonly vehicles = input<readonly Vehicle[]>([]);
  /** Un refus du serveur montre que la liste des véhicules n'est plus à jour. */
  readonly vehiclesStale = output<void>();
  /** Plan créé ou modifié : son échéance, donc l'alerte « entretien dû », a pu changer. */
  readonly changed = output<void>();

  private readonly api = inject(FleetApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  private readonly heading = viewChild<ElementRef<HTMLElement>>('heading');
  private request?: Subscription;
  /** Plan qui reçoit le focus après la prochaine lecture (« Voir le plan d'entretien »). */
  private focusAfterLoad: string | null = null;

  protected readonly allowed = computed(() => this.auth.hasAnyRole(MAINTENANCE_ROLES));
  protected readonly plans = signal<PlansState>(INITIAL_PLANS);
  /** Filtre par véhicule ; vide : tous les véhicules. */
  protected readonly vehicleFilter = signal('');
  /** Volet ouvert : `null` pour une planification, le plan pour une modification. */
  protected readonly panel = signal<{ readonly plan: MaintenancePlan | null } | null>(null);
  /** Enregistrement du volet en cours : fermeture refusée (« Annuler », « Fermer », Échap). */
  protected readonly saving = signal(false);
  protected readonly notice = signal<{ key: string; params?: Record<string, string> } | null>(null);

  private readonly vehiclesById = computed(
    () => new Map(this.vehicles().map((vehicle) => [vehicle.id, vehicle])),
  );

  protected readonly errorKey = errorMessageKey;

  ngOnInit(): void {
    if (this.allowed()) {
      this.load();
    }
  }

  /** Relecture demandée par la page (entretien enregistré : échéances recalculées). */
  refresh(): void {
    if (this.allowed()) {
      this.load();
    }
  }

  /**
   * « Voir le plan d'entretien » d'une alerte « entretien dû » : la liste est filtrée sur le
   * véhicule et relue, puis le focus va à la ligne du plan (mise en avant par son contour), ou au
   * titre de la section si le plan n'est pas sur la première page.
   */
  showPlan(vehicleId: string, planId: string): void {
    if (!this.allowed()) {
      return;
    }
    this.vehicleFilter.set(vehicleId);
    this.notice.set(null);
    this.focusAfterLoad = planId;
    this.load();
  }

  /**
   * Première page, avec le filtre appliqué. Toute requête encore en cours est abandonnée : ses
   * lignes ne rejoignent jamais la nouvelle liste.
   */
  protected load(): void {
    this.plans.set({ ...INITIAL_PLANS });
    this.request?.unsubscribe();
    this.request = this.api
      .listMaintenancePlans({ ...this.query(), limit: MAINTENANCE_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          this.plans.set({
            ...INITIAL_PLANS,
            kind: 'loaded',
            items: page.items,
            nextCursor: page.nextCursor,
          });
          this.restorePendingFocus();
        },
        error: (failure: unknown) => {
          this.plans.set({ ...INITIAL_PLANS, kind: 'error', error: toApiError(failure) });
          this.restorePendingFocus();
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), avec le même filtre, ajoutée sous la liste. */
  protected loadMore(): void {
    const state = this.plans();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    this.plans.set({ ...state, error: null, loadingMore: true });
    this.request?.unsubscribe();
    this.request = this.api
      .listMaintenancePlans({ ...this.query(), cursor, limit: MAINTENANCE_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.plans();
          this.plans.set({
            ...latest,
            items: [...latest.items, ...page.items],
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
        },
        error: (failure: unknown) =>
          this.plans.set({
            ...this.plans(),
            error: toApiError(failure),
            retry: 'more',
            loadingMore: false,
          }),
      });
  }

  protected retry(): void {
    if (this.plans().retry === 'more') {
      this.loadMore();
    } else {
      this.load();
    }
  }

  protected filterBy(vehicleId: string): void {
    this.focusAfterLoad = null;
    this.vehicleFilter.set(vehicleId);
    this.notice.set(null);
    this.load();
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected open(plan: MaintenancePlan | null): void {
    this.notice.set(null);
    this.saving.set(false);
    this.panel.set({ plan });
  }

  /**
   * Fermeture refusée pendant l'enregistrement : la réponse doit encore recharger la liste, et
   * une nouvelle planification identique partirait avec une autre clé d'idempotence (doublon).
   */
  protected close(): void {
    if (this.saving()) {
      return;
    }
    this.panel.set(null);
  }

  protected saved(plan: MaintenancePlan, created: boolean): void {
    this.saving.set(false);
    this.panel.set(null);
    this.notice.set({
      key: created ? 'maintenance.notice.created' : 'maintenance.notice.updated',
      params: { label: plan.label },
    });
    this.load();
    this.changed.emit();
  }

  /** Plan ou véhicule changé entre-temps : listes rechargées, volet laissé ouvert. */
  protected stale(): void {
    this.vehiclesStale.emit();
    this.load();
  }

  protected vehicleOf(plan: MaintenancePlan): Vehicle | null {
    return this.vehiclesById().get(plan.vehicleId) ?? null;
  }

  protected statusKey(status: string): string {
    return (MAINTENANCE_DUE_STATUSES as readonly string[]).includes(status)
      ? `maintenance.status.${status}`
      : 'maintenance.status.unknown';
  }

  /** Kilomètres restants, ou dépassement, en valeur positive pour l'affichage. */
  protected remaining(plan: MaintenancePlan): { key: string; km: number } | null {
    const remaining = plan.remainingKm;
    if (remaining === null || remaining === undefined) {
      return null;
    }
    if (remaining > 0) {
      return { key: 'maintenance.plan.remainingKm', km: remaining };
    }
    return remaining === 0
      ? { key: 'maintenance.plan.reachedKm', km: 0 }
      : { key: 'maintenance.plan.overdueKm', km: -remaining };
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  /** Focus demandé par `showPlan` : ligne du plan, à défaut titre de la section. */
  private restorePendingFocus(): void {
    const pending = this.focusAfterLoad;
    this.focusAfterLoad = null;
    if (!pending) {
      return;
    }
    afterNextRender(
      () => {
        const row = Array.from(
          this.host.nativeElement.querySelectorAll<HTMLElement>('[data-maintenance-plan]'),
        ).find((item) => item.dataset['maintenancePlan'] === pending);
        (row ?? this.heading()?.nativeElement)?.focus();
      },
      { injector: this.injector },
    );
  }

  private query(): { vehicleId?: string } {
    const vehicleId = this.vehicleFilter();
    return vehicleId ? { vehicleId } : {};
  }
}
