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
  signal,
  untracked,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { Router } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';

import { Alert, HeldActionCount } from '../../api/alert.models';
import { errorMessageKey } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackHome } from '../../shared/back-home';
import { Drawer } from '../../shared/drawer';
import { formatDakarDateTime } from '../../shared/format.pipes';
import {
  acknowledgementComment,
  acknowledgerRoleKey,
  hasExpiredActions,
} from '../alert-acknowledgement/alert-acknowledgement';
import { AlertAcknowledgementForm } from '../alert-acknowledgement/alert-acknowledgement-form';
import { HeldActionsStore } from './held-actions-store';
import { driverName, formatPositionTime, positionAge } from './live-fleet-format';

/**
 * Panneau « Actions gardées sur un téléphone » (L1-DRV-01, proposition 68), en tête de la colonne
 * de droite de la « Flotte en direct », affiché au seul gestionnaire de flotte. Une carte par
 * alerte : chauffeur, véhicule, nombres par type, heure de la plus ancienne et échéance de
 * 72 heures (`Africa/Dakar`). Ni montant, ni course, ni motif, ni passager, ni position : la carte
 * n'est pas cliquable. Sans suppression, « Prendre en charge » (bouton secondaire) ; avec des
 * actions supprimées, « Accuser réception », par le volet commun.
 *
 * Une alerte de sécurité gardée ou supprimée (proposition 69) est mise en avant en tête de la carte,
 * dans un bloc rouge clair, et retirée de la liste des types. Son accusé ici ne vaut pas pour la
 * ligne du bandeau des alertes de sécurité.
 *
 * Quand elle est seule, gardée ou supprimée (proposition 70), ni titre ni liste vide : le bloc rouge
 * porte le nombre, et la consigne ou la phrase de suppression parle de l'alerte. Chaque partie
 * (gardées, supprimées) suit cette règle séparément.
 */
@Component({
  selector: 'fj-held-actions',
  imports: [BackHome, TranslatePipe, Drawer, AlertAcknowledgementForm],
  templateUrl: './held-actions.html',
  styleUrls: ['./silent-tablet-alerts.css', './held-actions.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(focusin)': 'focusTracked($event)' },
})
export class HeldActions {
  protected readonly store = inject(HeldActionsStore);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  private readonly translate = inject(TranslateService);

  /** Heure de référence des anciennetés et de l'échéance. */
  readonly now = input.required<Date>();

  protected readonly errorKey = errorMessageKey;
  protected readonly driverName = driverName;
  protected readonly comment = acknowledgementComment;
  protected readonly expired = hasExpiredActions;

  /** Alertes de sécurité parmi des nombres, mises en avant à part (proposition 69). */
  protected safetyCount(counts: Alert['heldActions']): number {
    return counts?.find((entry) => entry.type === 'SAFETY_ALERT')?.count ?? 0;
  }

  /** Autres types : l'alerte de sécurité n'y est pas comptée une seconde fois. */
  protected others(counts: Alert['heldActions']): HeldActionCount[] {
    return (counts ?? []).filter((entry) => entry.type !== 'SAFETY_ALERT');
  }

  /**
   * Nombre d'alertes de sécurité quand elles sont les seules entrées, sinon 0 : la liste des types
   * serait vide, et les textes parlent alors de l'alerte et non des actions (proposition 70).
   */
  protected onlySafetyCount(counts: Alert['heldActions']): number {
    return this.others(counts).length === 0 ? this.safetyCount(counts) : 0;
  }

  /** Suffixe des clés de traduction au singulier ou au pluriel. */
  protected form(count: number): 'One' | 'Many' {
    return count === 1 ? 'One' : 'Many';
  }

  protected readonly dateTime = formatDakarDateTime;

  /** Alerte telle qu'elle était à l'ouverture du volet. */
  private readonly chosen = signal<Alert | null>(null);
  /** Alerte du volet, à jour des nombres reçus depuis son ouverture. */
  protected readonly acknowledging = computed(() => {
    const chosen = this.chosen();
    return chosen && (this.store.state().items.find((item) => item.id === chosen.id) ?? chosen);
  });
  protected readonly busy = signal(false);
  private rereadOnClose = false;
  private lastFocused: HTMLElement | null = null;

  constructor() {
    // Carte ou bouton disparu avec le focus : il va à la carte, ou au titre du panneau.
    effect(() => {
      this.store.state();
      untracked(() => {
        const focused = this.lastFocused;
        if (focused) {
          this.afterRender(() => {
            if (!focused.isConnected && !this.focusElsewhere()) {
              this.focusAlert(focused.dataset['ackAlert'] ?? focused.dataset['alert'] ?? null);
            }
          });
        }
      });
    });
  }

  protected focusTracked(event: FocusEvent): void {
    this.lastFocused = event.target instanceof HTMLElement ? event.target : null;
  }

  protected open(alert: Alert): void {
    this.rereadOnClose = false;
    this.busy.set(false);
    this.chosen.set(alert);
  }

  protected close(): void {
    if (this.busy()) {
      return;
    }
    const alertId = this.chosen()?.id ?? null;
    this.chosen.set(null);
    if (this.rereadOnClose) {
      this.rereadOnClose = false;
      this.store.refresh(true);
    }
    this.restoreFocus(alertId);
  }

  protected acknowledged(alert: Alert): void {
    this.busy.set(false);
    this.chosen.set(null);
    this.rereadOnClose = false;
    this.store.replace(alert);
    // Une alerte close par l'accusé est annoncée par le magasin (« alerte close »).
    if (alert.status === 'ACKNOWLEDGED') {
      this.store.announceAcknowledged(alert);
    }
    this.store.refresh(true);
    this.restoreFocus(alert.id);
  }

  protected stale(): void {
    this.store.refresh(true);
  }

  protected uncertain(): void {
    this.rereadOnClose = true;
  }

  protected nameOf(alert: Alert): string {
    return (
      driverName(alert.driver) ?? (this.translate.instant('liveFleet.held.thisDriver') as string)
    );
  }

  /** Échéance passée sans nouveau signalement : la suppression n'est pas affirmée. */
  protected overdue(alert: Alert): boolean {
    return !!alert.heldExpiresAt && Date.parse(alert.heldExpiresAt) <= this.now().getTime();
  }

  protected age(value: string | null | undefined) {
    return positionAge(value, this.now());
  }

  protected statusKey(alert: Alert): string {
    if (alert.status === 'ACKNOWLEDGED') {
      return this.expired(alert)
        ? 'liveFleet.held.status.accused'
        : 'liveFleet.alerts.status.ACKNOWLEDGED';
    }
    return this.expired(alert) ? 'liveFleet.held.status.toAccuse' : 'liveFleet.alerts.status.OPEN';
  }

  protected ackLine(alert: Alert): { key: string; params: Record<string, string> } {
    const at = formatPositionTime(alert.acknowledgedAt, this.now());
    const roleKey = acknowledgerRoleKey(alert);
    const role = roleKey ? (this.translate.instant(roleKey) as string) : '';
    const prefix = this.expired(alert) ? 'liveFleet.held.accused' : 'liveFleet.alerts.ack';
    if (at) {
      return { key: `${prefix}${role ? 'AtBy' : 'At'}`, params: { at, role } };
    }
    return { key: `${prefix}${role ? 'By' : 'NoTime'}`, params: { role } };
  }

  protected readAtKey(count: number): string {
    const prefix = `liveFleet.alerts.${this.store.mode() === 'live' ? 'live' : 'readAt'}`;
    if (count === 0) {
      return `${prefix}None`;
    }
    return count === 1 ? `${prefix}One` : `${prefix}Many`;
  }

  protected readAtText(): string {
    return formatPositionTime(this.store.readAt()?.toISOString(), this.now());
  }

  protected reload(): void {
    this.store.load();
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private afterRender(action: () => void): void {
    afterNextRender(action, { injector: this.injector });
  }

  private focusElsewhere(): boolean {
    const active = this.document.activeElement;
    return active instanceof HTMLElement && active !== this.document.body && active.isConnected;
  }

  private focusAlert(alertId: string | null): void {
    const root = this.host.nativeElement;
    const card = Array.from(root.querySelectorAll<HTMLElement>('[data-alert]')).find(
      (item) => item.dataset['alert'] === alertId,
    );
    (card ?? root.querySelector<HTMLElement>('#held-actions-title'))?.focus();
  }

  /** Après le volet : le bouton d'origine s'il existe encore, sinon la carte ou le titre. */
  private restoreFocus(alertId: string | null): void {
    this.afterRender(() => {
      const active = this.document.activeElement;
      if (!(this.focusElsewhere() && this.host.nativeElement.contains(active))) {
        this.focusAlert(alertId);
      }
    });
  }
}
