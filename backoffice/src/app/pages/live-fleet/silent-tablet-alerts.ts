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
import { Router } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';

import { Alert } from '../../api/alert.models';
import { errorMessageKey } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { Drawer } from '../../shared/drawer';
import {
  ALERT_ACKNOWLEDGE_ROLES,
  acknowledgementComment,
  acknowledgerRoleKey,
} from '../alert-acknowledgement/alert-acknowledgement';
import { AlertAcknowledgementForm } from '../alert-acknowledgement/alert-acknowledgement-form';
import { driverName, formatPositionTime, positionAge } from './live-fleet-format';
import { FleetAlertsStore } from './fleet-alerts-store';
import { BackHome } from '../../shared/back-home';

/**
 * Panneau « Tablettes silencieuses » de la « Flotte en direct » (L1-TRK-02) : une ligne
 * par alerte `TABLET_SILENT` ouverte ou prise en charge, avec le véhicule (immatriculation et
 * numéro), le chauffeur (prénom et nom de `DriverSummary`, rien d'autre), l'heure de début de
 * l'alerte et l'heure de la dernière position connue, dans le fuseau `Africa/Dakar`. Choisir une
 * alerte centre la carte sur sa dernière position connue ; une alerte sans position l'écrit
 * (« Dernière position inconnue ») et ne déplace pas la carte.
 *
 * Prise en charge (`acknowledgeAlert`) : chaque alerte `OPEN` porte « Prendre en charge » pour
 * les rôles du contrat (`ALERT_ACKNOWLEDGE_ROLES` : opérateur, gestionnaire de flotte,
 * administrateur ; pas le support). Le bouton ouvre un volet avec un commentaire facultatif.
 * Après succès, la ligne prend l'alerte rendue par le serveur (« Prise en charge », rôle de
 * l'auteur, heure à Dakar, commentaire), la prise en charge est annoncée, le focus va à la ligne
 * de l'alerte et la liste est relue. Après un refus qui dit que l'alerte a changé (`409`, `404`)
 * ou un échec d'issue inconnue, la liste est relue.
 *
 * Focus : quand la liste change (message de `/topic/alerts`, relecture) et que l'élément qui avait
 * le focus disparaît, le focus va à la ligne de l'alerte, ou au titre du panneau (`keepFocus`).
 *
 * Aucune coordonnée brute affichée. Les textes reçus du serveur (commentaire compris) passent par
 * l'interpolation d'Angular, jamais par `innerHTML`.
 */
@Component({
  selector: 'fj-silent-tablet-alerts',
  imports: [BackHome, TranslatePipe, Drawer, AlertAcknowledgementForm],
  templateUrl: './silent-tablet-alerts.html',
  styleUrl: './silent-tablet-alerts.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(focusin)': 'focusTracked($event)' },
})
export class SilentTabletAlerts {
  protected readonly store = inject(FleetAlertsStore);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  private readonly translate = inject(TranslateService);

  /** Heure de référence des anciennetés, avancée par l'écran à chaque tour du minuteur. */
  readonly now = input.required<Date>();
  /** Alerte choisie, mise en avant. */
  readonly selectedId = input<string | null>(null);
  /** Alerte choisie qui a une dernière position connue : l'écran centre la carte sur elle. */
  readonly located = output<Alert>();

  protected readonly errorKey = errorMessageKey;
  protected readonly driverName = driverName;
  private readonly acknowledgerRoleKey = acknowledgerRoleKey;
  protected readonly acknowledgementComment = acknowledgementComment;

  /** « Prendre en charge » proposé au compte (rôles du contrat de `acknowledgeAlert`). */
  protected readonly canAcknowledge = computed(() => this.auth.hasAnyRole(ALERT_ACKNOWLEDGE_ROLES));
  /** Alerte dont le volet de prise en charge est ouvert. */
  protected readonly acknowledging = signal<Alert | null>(null);
  protected readonly acknowledgeBusy = signal(false);
  /** L'alerte a pu changer pendant que le volet était ouvert : la liste est relue à la fermeture. */
  private rereadOnClose = false;
  /** Dernier élément du panneau qui a pris le focus. */
  private lastFocused: HTMLElement | null = null;

  constructor() {
    // Liste changée (message de /topic/alerts ou relecture) : l'élément qui avait le focus a pu
    // disparaître (« Prendre en charge » d'une alerte prise en charge ailleurs, ligne d'une alerte
    // fermée). Le focus va alors à la ligne de l'alerte, ou au titre du panneau.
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

  protected choose(alert: Alert): void {
    if (alert.position) {
      this.located.emit(alert);
    }
  }

  protected openAcknowledgement(alert: Alert): void {
    this.rereadOnClose = false;
    this.acknowledgeBusy.set(false);
    this.acknowledging.set(alert);
  }

  /** « Annuler », « Fermer » ou Échap : le volet se ferme, le focus revient au bouton. */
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

  /** Prise en charge enregistrée : ligne à jour, annonce, focus sur la ligne, liste relue. */
  protected acknowledged(alert: Alert): void {
    this.acknowledgeBusy.set(false);
    this.acknowledging.set(null);
    this.rereadOnClose = false;
    this.store.replace(alert);
    this.store.announce({
      key: 'liveFleet.alerts.announce.acknowledged',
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

  /** Immatriculation, ou « Véhicule inconnu ». */
  protected plateOf(alert: Alert): string {
    return (
      alert.vehicle?.plateNumber ||
      (this.translate.instant('liveFleet.alerts.unknownVehicle') as string)
    );
  }

  protected reload(): void {
    this.store.load();
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected time(value: string | null | undefined): string {
    return formatPositionTime(value, this.now());
  }

  protected age(value: string | null | undefined) {
    return positionAge(value, this.now());
  }

  protected statusKey(alert: Alert): string {
    return alert.status === 'OPEN' || alert.status === 'ACKNOWLEDGED'
      ? `liveFleet.alerts.status.${alert.status}`
      : 'liveFleet.alerts.status.unknown';
  }

  /** Ligne « Prise en charge » : heure à Dakar et rôle de l'auteur, quand ils sont servis. */
  protected ackLine(alert: Alert): { key: string; params: Record<string, string> } {
    const at = this.time(alert.acknowledgedAt);
    const roleKey = this.acknowledgerRoleKey(alert);
    const role = roleKey ? (this.translate.instant(roleKey) as string) : '';
    if (at) {
      return {
        key: role ? 'liveFleet.alerts.ackAtBy' : 'liveFleet.alerts.ackAt',
        params: { at, role },
      };
    }
    return {
      key: role ? 'liveFleet.alerts.ackBy' : 'liveFleet.alerts.ackNoTime',
      params: { role },
    };
  }

  /**
   * Résumé sous le titre : en direct, la liste est à jour sans relecture (« à jour en direct ») ;
   * sinon, heure de la dernière lecture.
   */
  protected readAtKey(count: number): string {
    const prefix = this.store.live() ? 'liveFleet.alerts.live' : 'liveFleet.alerts.readAt';
    if (count === 0) {
      return `${prefix}None`;
    }
    return count === 1 ? `${prefix}One` : `${prefix}Many`;
  }

  protected readAtText(): string {
    return formatPositionTime(this.store.readAt()?.toISOString(), this.now());
  }

  /**
   * Après un changement de la liste : si l'élément qui avait le focus a disparu et que le focus
   * n'est allé nulle part ailleurs, il va à la ligne de l'alerte, ou au titre du panneau si la
   * ligne a disparu aussi. Rien si l'élément est toujours là.
   */
  private keepFocus(focused: HTMLElement): void {
    const alertId =
      focused.dataset['alert'] ??
      focused.dataset['ackAlert'] ??
      focused.closest('li')?.querySelector<HTMLElement>('[data-alert]')?.dataset['alert'] ??
      null;
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        if (
          focused.isConnected ||
          (active instanceof HTMLElement && active !== this.document.body && active.isConnected)
        ) {
          return;
        }
        const root = this.host.nativeElement;
        const row = Array.from(root.querySelectorAll<HTMLElement>('[data-alert]')).find(
          (item) => alertId !== null && item.dataset['alert'] === alertId,
        );
        (row ?? root.querySelector<HTMLElement>('#silent-alerts-title'))?.focus();
      },
      { injector: this.injector },
    );
  }

  /**
   * Après la fermeture du volet : le volet rend le focus au bouton qui l'a ouvert ; si ce bouton a
   * disparu (alerte prise en charge, close ou relue entre-temps), le focus va à la ligne de
   * l'alerte, ou à défaut au titre du panneau.
   */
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
        const row = Array.from(root.querySelectorAll<HTMLElement>('[data-alert]')).find(
          (item) => alertId !== null && item.dataset['alert'] === alertId,
        );
        (row ?? root.querySelector<HTMLElement>('#silent-alerts-title'))?.focus();
      },
      { injector: this.injector },
    );
  }
}
