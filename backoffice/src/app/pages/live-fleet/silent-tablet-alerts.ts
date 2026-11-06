import { ChangeDetectionStrategy, Component, inject, input, output } from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { Alert } from '../../api/alert.models';
import { errorMessageKey } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { driverName, formatPositionTime, positionAge } from './live-fleet-format';
import { SilentTabletAlertsStore } from './silent-tablet-alerts-store';

/**
 * Panneau « Tablettes silencieuses » de la « Flotte en direct » (L1-TRK-02, partie 2) : une ligne
 * par alerte `TABLET_SILENT` ouverte ou prise en charge, avec le véhicule (immatriculation et
 * numéro), le chauffeur (prénom et nom de `DriverSummary`, rien d'autre), l'heure de début de
 * l'alerte et l'heure de la dernière position connue, dans le fuseau `Africa/Dakar`. Choisir une
 * alerte centre la carte sur sa dernière position connue ; une alerte sans position l'écrit
 * (« Dernière position inconnue ») et ne déplace pas la carte.
 *
 * Aucune coordonnée brute affichée. Les textes reçus du serveur passent par l'interpolation
 * d'Angular, jamais par `innerHTML`. Pas de bouton « Prendre en charge » : `acknowledgeAlert`
 * n'est pas encore servi par le cœur.
 */
@Component({
  selector: 'fj-silent-tablet-alerts',
  imports: [TranslatePipe],
  templateUrl: './silent-tablet-alerts.html',
  styleUrl: './silent-tablet-alerts.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SilentTabletAlerts {
  protected readonly store = inject(SilentTabletAlertsStore);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  /** Heure de référence des anciennetés, avancée par l'écran à chaque tour du minuteur. */
  readonly now = input.required<Date>();
  /** Alerte choisie, mise en avant. */
  readonly selectedId = input<string | null>(null);
  /** Alerte choisie qui a une dernière position connue : l'écran centre la carte sur elle. */
  readonly located = output<Alert>();

  protected readonly errorKey = errorMessageKey;
  protected readonly driverName = driverName;

  protected choose(alert: Alert): void {
    if (alert.position) {
      this.located.emit(alert);
    }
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

  protected readAtKey(count: number): string {
    if (count === 0) {
      return 'liveFleet.alerts.readAtNone';
    }
    return count === 1 ? 'liveFleet.alerts.readAtOne' : 'liveFleet.alerts.readAtMany';
  }

  protected readAtText(): string {
    return formatPositionTime(this.store.readAt()?.toISOString(), this.now());
  }
}
