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
import { Subscription } from 'rxjs';

import { AlertApi } from '../../api/alert-api.service';
import { ACTIVE_ALERT_STATUSES, Alert, AlertType } from '../../api/alert.models';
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
 * requête, pour un compte sans aucun de ces rôles. La nature de l'entretien vient de l'alerte
 * elle-même (`Alert.maintenancePlanLabel`, contrat 3.6.0) : les quatre rôles la voient, sans
 * aucune lecture des plans d'entretien. Seul « Voir le plan d'entretien » reste réservé au
 * gestionnaire de flotte et à l'administrateur, qui ont accès aux plans (`listMaintenancePlans`).
 * Libellé absent (`null` ou vide, hors contrat pour ce type) : une ligne sobre « nature non
 * indiquée », sans masquer l'alerte.
 *
 * Lecture : à l'ouverture de la page, avec « Actualiser », et quand la page le demande par
 * `refresh()` (entretien enregistré, relevé saisi ou corrigé, plan modifié). Pas de minuteur : la
 * page n'en a pas, et une relecture périodique renouvellerait la session sans geste de
 * l'utilisateur (30 minutes sans activité, ADR 0034, point 2). Le serveur ouvre et ferme les
 * alertes après coup (traitement asynchrone) : une alerte peut n'apparaître ou ne disparaître
 * qu'à la lecture suivante. Un refus (401, 403) efface la liste.
 *
 * Pas encore de bouton « Prendre en charge » : `acknowledgeAlert` est servi par le cœur et
 * proposé dans « Flotte en direct » ; il viendra ici dans une partie suivante, avec le même volet
 * (`AlertAcknowledgementForm`). Aucune règle d'échéance n'est calculée ici : seul le serveur ouvre
 * l'alerte.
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
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private request?: Subscription;

  protected readonly allowed = computed(() => this.auth.hasAnyRole(ALERT_READ_ROLES));
  protected readonly canSeePlans = computed(() => this.auth.hasAnyRole(MAINTENANCE_ROLES));

  protected readonly state = signal<DueAlertsState>(INITIAL);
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

  /** Nature de l'entretien portée par l'alerte ; `null` si le serveur ne l'indique pas. */
  protected natureOf(alert: Alert): string | null {
    return alert.maintenancePlanLabel?.trim() || null;
  }

  protected statusKey(alert: Alert): string {
    return alert.status === 'OPEN' || alert.status === 'ACKNOWLEDGED'
      ? `maintenanceDue.status.${alert.status}`
      : 'maintenanceDue.status.unknown';
  }

  /**
   * Lit les alertes, nature de l'entretien comprise. Une lecture en cours est abandonnée : sa
   * réponse ne remplace jamais la nouvelle.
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
    this.request = this.alerts
      .listAllAlerts({
        status: ACTIVE_ALERT_STATUSES,
        type: [MAINTENANCE_DUE_ALERT_TYPE],
      })
      .subscribe({
        next: (items) => {
          this.reading.set(false);
          this.readAt.set(new Date());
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
          this.announcement.set(null);
          // Le message (`role="alert"`) s'annonce de lui-même.
          this.state.set({ kind: 'error', items: [], error: toApiError(failure) });
        },
      });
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
