import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  OnInit,
  output,
  signal,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { catchError, forkJoin, map, Observable, of, Subscription } from 'rxjs';

import { AlertApi } from '../../api/alert-api.service';
import { ACTIVE_ALERT_STATUSES, Alert, AlertType } from '../../api/alert.models';
import { FleetApi } from '../../api/fleet-api.service';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { DakarDateTimePipe } from '../../shared/format.pipes';
import { LiveMessage } from '../../shared/live-message';
import { maintenanceDueLines } from './maintenance-due-format';
import { MAINTENANCE_ROLES } from './maintenance-plans';

/** Type d'alerte suivi par la section (L1-FLT-02, partie 6c). */
export const MAINTENANCE_DUE_ALERT_TYPE: AlertType = 'MAINTENANCE_DUE';

/**
 * Rôles du contrat (`x-roles`) de `listAlerts` ; le serveur sert `MAINTENANCE_DUE` à chacun d'eux
 * (seuls `DRIVER_LICENSE_EXPIRING`, `OFF_DUTY_MOVEMENT` et `OFF_SCHEDULE_SHIFT` sont restreints).
 */
export const ALERT_READ_ROLES: readonly BackofficeRole[] = [
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
  'ADMIN',
];

/** Plan d'entretien visé par « Voir le plan d'entretien ». */
export interface MaintenancePlanTarget {
  readonly vehicleId: string;
  readonly planId: string;
}

interface DueAlertsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  /** Alertes ouvertes ou prises en charge, dans l'ordre du serveur (plus récente d'abord). */
  readonly items: readonly Alert[];
  readonly error: ApiError | null;
}

interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/** Nature des entretiens par plan ; `null` : non lue (rôle sans accès aux plans, ou échec). */
type PlanLabels = ReadonlyMap<string, string> | null;

const INITIAL: DueAlertsState = { kind: 'loading', items: [], error: null };

function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

/** Le serveur filtre déjà par type et par statut ; le filtre est répété ici par prudence. */
function isActiveMaintenanceDue(alert: Alert): boolean {
  return (
    alert.type === MAINTENANCE_DUE_ALERT_TYPE &&
    (ACTIVE_ALERT_STATUSES as readonly string[]).includes(alert.status)
  );
}

/**
 * « Entretiens dus » (L1-FLT-02, partie 6c), en tête de « Véhicules et tablettes » : une carte
 * par alerte `MAINTENANCE_DUE` ouverte (`OPEN`) ou prise en charge (`ACKNOWLEDGED`), avec le
 * véhicule (immatriculation et numéro), l'échéance recopiée par le serveur (kilométrage et/ou date)
 * et l'heure d'ouverture de l'alerte, à l'heure de Dakar. Mêmes cartes jaunes que les tablettes
 * silencieuses de « Flotte en direct ».
 *
 * Rôles : la section suit `listAlerts` (les quatre rôles du back-office) et ne s'affiche pas, sans
 * requête, pour un compte sans aucun de ces rôles. La nature de l'entretien et « Voir le plan
 * d'entretien » viennent des plans d'entretien, réservés au gestionnaire de flotte et à
 * l'administrateur (`listMaintenancePlans`) : les autres rôles voient l'alerte sans eux, et
 * `listMaintenancePlans` n'est jamais appelée pour eux. Le schéma `Alert` ne porte pas la nature :
 * elle est relue dans les plans (une lecture de toutes les pages, jamais une requête par alerte).
 * Un échec de cette seule lecture laisse les alertes affichées, sans la nature, avec un message.
 *
 * Lecture : à l'ouverture de la page, avec « Actualiser », et quand la page le demande par
 * `refresh()` (entretien enregistré, relevé saisi ou corrigé, plan modifié). Pas de minuteur : la
 * page n'en a pas, et une relecture périodique renouvellerait la session sans geste de
 * l'utilisateur (30 minutes sans activité, ADR 0034, point 2). Le serveur ouvre et ferme les
 * alertes après coup (traitement asynchrone) : une alerte peut n'apparaître ou ne disparaître
 * qu'à la lecture suivante. Un refus (401, 403) efface la liste.
 *
 * Pas de bouton « Prendre en charge » : `acknowledgeAlert` est au contrat, mais pas encore servi
 * par le cœur. Aucune règle d'échéance n'est calculée ici : seul le serveur ouvre l'alerte.
 */
@Component({
  selector: 'fj-maintenance-due-alerts',
  imports: [TranslatePipe, DakarDateTimePipe],
  templateUrl: './maintenance-due-alerts.html',
  styleUrls: ['./fleet-assets.css', './maintenance-due-alerts.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class MaintenanceDueAlerts implements OnInit {
  /** « Voir le plan d'entretien » : la page affiche le plan dans sa section. */
  readonly planRequested = output<MaintenancePlanTarget>();

  private readonly alerts = inject(AlertApi);
  private readonly fleet = inject(FleetApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private request?: Subscription;

  protected readonly allowed = computed(() => this.auth.hasAnyRole(ALERT_READ_ROLES));
  protected readonly canSeePlans = computed(() => this.auth.hasAnyRole(MAINTENANCE_ROLES));

  protected readonly state = signal<DueAlertsState>(INITIAL);
  protected readonly labels = signal<PlanLabels>(null);
  /** Lecture des plans échouée : alertes affichées sans la nature de l'entretien. */
  protected readonly labelsFailed = signal(false);
  protected readonly readAt = signal<Date | null>(null);
  /** Lecture en cours alors qu'une liste est déjà affichée. */
  protected readonly reading = signal(false);
  protected readonly announcement = new LiveMessage<Notice>();

  /** Véhicules qui ont un entretien dû : badge sur leur ligne du tableau des véhicules. */
  readonly dueVehicleIds = computed(
    () =>
      new Set(
        this.state()
          .items.map((alert) => alert.vehicle?.id)
          .filter((id): id is string => !!id),
      ) as ReadonlySet<string>,
  );

  protected readonly errorKey = errorMessageKey;
  protected readonly dueLines = maintenanceDueLines;

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.announcement.cancel();
      this.request?.unsubscribe();
    });
  }

  ngOnInit(): void {
    if (this.allowed()) {
      this.read(true);
    }
  }

  /**
   * Relecture demandée par la page après un changement qui peut ouvrir ou fermer une alerte. La
   * liste affichée reste pendant la lecture ; sans effet après un refus d'accès.
   */
  refresh(): void {
    if (this.allowed() && !isAccessRefusal(this.state().error)) {
      this.read(false);
    }
  }

  /** « Actualiser » et « Réessayer » : relecture annoncée ; sans effet pendant une lecture. */
  protected reload(): void {
    if (!this.reading()) {
      this.read(true);
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected showPlan(alert: Alert): void {
    const vehicleId = alert.vehicle?.id;
    const planId = alert.maintenancePlanId;
    if (vehicleId && planId) {
      this.planRequested.emit({ vehicleId, planId });
    }
  }

  /** Nature de l'entretien du plan de l'alerte, si les plans ont été lus et le plan trouvé. */
  protected labelOf(alert: Alert): string | null {
    const planId = alert.maintenancePlanId;
    return planId ? (this.labels()?.get(planId) ?? null) : null;
  }

  protected statusKey(alert: Alert): string {
    return alert.status === 'OPEN' || alert.status === 'ACKNOWLEDGED'
      ? `maintenanceDue.status.${alert.status}`
      : 'maintenanceDue.status.unknown';
  }

  /**
   * Lit les alertes et, pour le gestionnaire de flotte et l'administrateur, la nature des
   * entretiens. Une lecture en cours est abandonnée : sa réponse ne remplace jamais la nouvelle.
   */
  private read(announce: boolean): void {
    this.request?.unsubscribe();
    if (this.state().kind !== 'loaded') {
      this.state.set(INITIAL);
    } else {
      this.reading.set(true);
    }
    if (announce) {
      this.announcement.set(null);
    }
    this.request = forkJoin([
      this.alerts.listAllAlerts({
        status: ACTIVE_ALERT_STATUSES,
        type: [MAINTENANCE_DUE_ALERT_TYPE],
      }),
      this.planLabels(),
    ]).subscribe({
      next: ([items, labels]) => {
        this.reading.set(false);
        this.readAt.set(new Date());
        this.labels.set(labels === 'failed' ? null : labels);
        this.labelsFailed.set(labels === 'failed');
        this.state.set({
          kind: 'loaded',
          items: items.filter(isActiveMaintenanceDue),
          error: null,
        });
        if (announce) {
          this.announcement.set(this.summary());
        }
      },
      error: (failure: unknown) => {
        this.reading.set(false);
        this.labels.set(null);
        this.labelsFailed.set(false);
        this.announcement.set(null);
        // Le message (`role="alert"`) s'annonce de lui-même.
        this.state.set({ kind: 'error', items: [], error: toApiError(failure) });
      },
    });
  }

  /**
   * Nature des entretiens par plan, lue seulement pour les rôles qui ont accès aux plans. Un
   * échec n'empêche pas d'afficher les alertes.
   */
  private planLabels(): Observable<PlanLabels | 'failed'> {
    if (!this.canSeePlans()) {
      return of(null);
    }
    return this.fleet.listAllMaintenancePlans().pipe(
      map((plans) => new Map(plans.map((plan) => [plan.id, plan.label])) as PlanLabels),
      catchError(() => of('failed' as const)),
    );
  }

  private summary(): Notice {
    const count = this.state().items.length;
    if (count === 0) {
      return { key: 'maintenanceDue.announce.none' };
    }
    return {
      key: count === 1 ? 'maintenanceDue.announce.one' : 'maintenanceDue.announce.many',
      params: { count: String(count) },
    };
  }
}
