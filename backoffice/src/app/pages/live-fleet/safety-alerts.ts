import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';

import { Alert } from '../../api/alert.models';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { Drawer } from '../../shared/drawer';
import {
  ALERT_ACKNOWLEDGE_ROLES,
  acknowledgementComment,
  acknowledgerRoleKey,
} from '../alert-acknowledgement/alert-acknowledgement';
import { AlertAcknowledgementForm } from '../alert-acknowledgement/alert-acknowledgement-form';
import { RideDetail } from '../rides/ride-detail/ride-detail';
import { FleetAlertsStore } from './fleet-alerts-store';
import { driverName, formatPositionTime, positionAge } from './live-fleet-format';

/**
 * Rôles du contrat (`x-roles`) de `getRide` et `listRideEvents` : le lien vers la course n'est
 * proposé qu'à eux. Confort d'affichage : l'API reste la seule garantie.
 */
export const RIDE_READ_ROLES: readonly BackofficeRole[] = ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'];

/**
 * Bandeau « Alertes de sécurité » de la « Flotte en direct » (L1-SAF-01, partie 3a), en tête de
 * l'écran : une carte par alerte `SAFETY` ouverte ou prise en charge, dans l'ordre d'arrivée de la
 * liste (de la plus récente à la plus ancienne), alimentée par le `FleetAlertsStore` de l'écran
 * (`/topic/alerts` et `listAlerts`). Il n'affiche que ce que le serveur rend : quels rôles
 * reçoivent ces alertes reste une question ouverte (issue #291, R2), tranchée côté serveur par les
 * `x-roles` du contrat, jamais ici.
 *
 * Chaque carte donne : qui a déclenché l'alerte (rôle et nom d'affichage), le passager (nom
 * d'affichage seul, jamais de numéro de téléphone), le chauffeur, le véhicule, l'heure de
 * déclenchement à Dakar, la position (« Voir sur la carte » centre la carte sur son repère rouge)
 * avec son heure, et, si le serveur la sert, l'heure du SMS d'escalade. « Voir la course » ouvre le
 * détail de la course (`RideDetail`) pour les rôles qui lisent `getRide`.
 *
 * Accusé de réception (`acknowledgeAlert`) : « Accuser réception » pour les rôles du contrat
 * (`ALERT_ACKNOWLEDGE_ROLES`), dans le volet commun (`AlertAcknowledgementForm`) : commentaire
 * facultatif, avec la consigne « Ne notez aucun détail médical ». Après l'accusé, la carte passe en
 * blanc cerclé de rouge et donne le statut, l'auteur (rôle) et l'heure. Pas de compte rendu
 * structuré (question ouverte de l'issue #59).
 *
 * Annonce : une alerte de sécurité apparue est annoncée tout de suite (zone `aria-live="assertive"`,
 * `FleetAlertsStore.urgent`), par immatriculation, sans nom ni position. Les textes reçus du
 * serveur (noms, commentaire) passent par l'interpolation d'Angular, jamais par `innerHTML`.
 */
@Component({
  selector: 'fj-safety-alerts',
  imports: [TranslatePipe, Drawer, AlertAcknowledgementForm, RideDetail],
  templateUrl: './safety-alerts.html',
  styleUrl: './safety-alerts.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(focusin)': 'focusTracked($event)' },
})
export class SafetyAlerts {
  protected readonly store = inject(FleetAlertsStore);
  private readonly auth = inject(AuthService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  private readonly translate = inject(TranslateService);

  /** Heure de référence des anciennetés, avancée par l'écran à chaque tour du minuteur. */
  readonly now = input.required<Date>();
  /** Alerte choisie, mise en avant. */
  readonly selectedId = input<string | null>(null);
  /** « Voir sur la carte » : l'écran centre la carte sur la position de l'alerte. */
  readonly located = output<Alert>();

  protected readonly driverName = driverName;
  protected readonly acknowledgementComment = acknowledgementComment;

  /** Alertes à afficher : rien tant que la liste n'est pas lue, ni après un échec de lecture. */
  protected readonly items = computed(() =>
    this.store.state().kind === 'loaded' ? this.store.safety() : [],
  );
  protected readonly toAcknowledgeCount = computed(
    () => this.items().filter((alert) => alert.status === 'OPEN').length,
  );

  protected readonly canAcknowledge = computed(() => this.auth.hasAnyRole(ALERT_ACKNOWLEDGE_ROLES));
  protected readonly canReadRide = computed(() => this.auth.hasAnyRole(RIDE_READ_ROLES));

  /** Alerte dont le volet d'accusé de réception est ouvert. */
  protected readonly acknowledging = signal<Alert | null>(null);
  protected readonly acknowledgeBusy = signal(false);
  /** Alerte dont le détail de la course est ouvert. */
  protected readonly viewingRide = signal<Alert | null>(null);
  private rereadOnClose = false;
  private lastFocused: HTMLElement | null = null;

  constructor() {
    // Liste changée : l'élément qui avait le focus a pu disparaître (« Accuser réception » d'une
    // alerte accusée depuis un autre poste). Le focus va alors à la carte de l'alerte.
    effect(() => {
      this.store.state();
      untracked(() => {
        const focused = this.lastFocused;
        if (focused) {
          this.keepFocus(focused);
        }
      });
    });
  }

  protected focusTracked(event: FocusEvent): void {
    this.lastFocused = event.target instanceof HTMLElement ? event.target : null;
  }

  protected locate(alert: Alert): void {
    if (alert.position) {
      this.located.emit(alert);
    }
  }

  protected openAcknowledgement(alert: Alert): void {
    this.rereadOnClose = false;
    this.acknowledgeBusy.set(false);
    this.acknowledging.set(alert);
  }

  protected closeAcknowledgement(): void {
    if (this.acknowledgeBusy()) {
      return;
    }
    const alertId = this.acknowledging()?.id ?? null;
    this.acknowledging.set(null);
    if (this.rereadOnClose) {
      this.rereadOnClose = false;
      this.store.refresh(true);
    }
    this.restoreFocus(alertId);
  }

  /** Accusé enregistré : carte à jour, annonce, focus sur la carte, liste relue. */
  protected acknowledged(alert: Alert): void {
    this.acknowledgeBusy.set(false);
    this.acknowledging.set(null);
    this.rereadOnClose = false;
    this.store.replace(alert);
    this.store.announce({
      key: 'liveFleet.safety.announce.acknowledged',
      params: { plate: this.plateOf(alert) },
    });
    this.store.refresh(true);
    this.restoreFocus(alert.id);
  }

  /** `409` ou `404` : la liste est relue tout de suite ; le volet garde le message. */
  protected staleAcknowledgement(): void {
    this.store.refresh(true);
  }

  /** Échec d'issue inconnue : la liste sera relue à la fermeture du volet. */
  protected uncertainAcknowledgement(): void {
    this.rereadOnClose = true;
  }

  protected openRide(alert: Alert): void {
    this.viewingRide.set(alert);
  }

  protected closeRide(): void {
    const alertId = this.viewingRide()?.id ?? null;
    this.viewingRide.set(null);
    this.restoreFocus(alertId);
  }

  protected plateOf(alert: Alert): string {
    return (
      alert.vehicle?.plateNumber ||
      (this.translate.instant('liveFleet.alerts.unknownVehicle') as string)
    );
  }

  protected time(value: string | null | undefined): string {
    return formatPositionTime(value, this.now());
  }

  protected age(value: string | null | undefined) {
    return positionAge(value, this.now());
  }

  /** Rôle de l'auteur du déclenchement, en clair. */
  protected raisedByRole(alert: Alert): string | null {
    const role = alert.raisedBy?.role;
    return role ? (this.translate.instant(`alertAck.actorRole.${role}`) as string) : null;
  }

  /** Ligne « Réception accusée » : heure à Dakar et rôle de l'auteur, quand ils sont servis. */
  protected ackLine(alert: Alert): { key: string; params: Record<string, string> } {
    const at = this.time(alert.acknowledgedAt);
    const roleKey = acknowledgerRoleKey(alert);
    const role = roleKey ? (this.translate.instant(roleKey) as string) : '';
    if (at) {
      return {
        key: role ? 'liveFleet.safety.ackAtBy' : 'liveFleet.safety.ackAt',
        params: { at, role },
      };
    }
    return {
      key: role ? 'liveFleet.safety.ackBy' : 'liveFleet.safety.ackNoTime',
      params: { role },
    };
  }

  protected summaryKey(): string {
    const count = this.toAcknowledgeCount();
    if (count === 0) {
      return 'liveFleet.safety.summaryNone';
    }
    return count === 1 ? 'liveFleet.safety.summaryOne' : 'liveFleet.safety.summaryMany';
  }

  /**
   * Après un changement de la liste : si l'élément qui avait le focus a disparu et que le focus
   * n'est allé nulle part ailleurs, il va à la carte de l'alerte, ou au titre du bandeau, ou au titre de la page si le bandeau est vide.
   */
  private keepFocus(focused: HTMLElement): void {
    const alertId = focused.closest<HTMLElement>('[data-safety-alert]')?.dataset['safetyAlert'];
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        if (
          focused.isConnected ||
          (active instanceof HTMLElement && active !== this.document.body && active.isConnected)
        ) {
          return;
        }
        this.focusCard(alertId ?? null);
      },
      { injector: this.injector },
    );
  }

  /** Après la fermeture d'un volet : le focus revient à la carte si le bouton a disparu. */
  private restoreFocus(alertId: string | null): void {
    afterNextRender(
      () => {
        const root = this.host.nativeElement;
        const active = this.document.activeElement;
        if (
          active instanceof HTMLElement &&
          active !== this.document.body &&
          root.contains(active)
        ) {
          return;
        }
        this.focusCard(alertId);
      },
      { injector: this.injector },
    );
  }

  private focusCard(alertId: string | null): void {
    const root = this.host.nativeElement;
    const card = Array.from(root.querySelectorAll<HTMLElement>('[data-safety-alert]')).find(
      (item) => alertId !== null && item.dataset['safetyAlert'] === alertId,
    );
    // Dernière alerte fermée : la carte et le titre du bandeau ont disparu avec lui ; le focus va
    // au titre de la page, qui reste affiché, plutôt que de retomber sur le corps de la page.
    (
      card ??
      root.querySelector<HTMLElement>('#safety-alerts-title') ??
      this.document.getElementById('live-fleet-title')
    )?.focus();
  }
}
