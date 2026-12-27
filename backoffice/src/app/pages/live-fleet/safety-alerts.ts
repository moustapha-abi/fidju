import {
  afterNextRender,
  afterRenderEffect,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { DOCUMENT, NgTemplateOutlet } from '@angular/common';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';

import { Alert } from '../../api/alert.models';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { Drawer } from '../../shared/drawer';
import { formatDakarDateTime } from '../../shared/format.pipes';
import {
  ALERT_ACKNOWLEDGE_ROLES,
  acknowledgementComment,
  acknowledgerRoleKey,
} from '../alert-acknowledgement/alert-acknowledgement';
import { AlertAcknowledgementForm } from '../alert-acknowledgement/alert-acknowledgement-form';
import { RideDetail } from '../rides/ride-detail/ride-detail';
import { FleetAlertsStore } from './fleet-alerts-store';
import { heldSafetyCount, isHeldSafety, isLostHeldSafety } from './held-safety';
import { driverName, formatPositionTime, positionAge } from './live-fleet-format';

/**
 * Rôles du contrat (`x-roles`) de `getRide` et `listRideEvents` : le lien vers la course n'est
 * proposé qu'à eux. Confort d'affichage : l'API reste la seule garantie.
 */
export const RIDE_READ_ROLES: readonly BackofficeRole[] = ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'];

/** Nombre de lignes au-delà duquel seules les alertes accusées défilent (proposition 67). */
export const SAFETY_VISIBLE_ROWS = 3;

/** Marge basse ajoutée à une ligne dépliée (`.safety-card-expanded`, feuille de style). */
const EXPANDED_PADDING_PX = 3;

/**
 * Bandeau compact « Alertes de sécurité » de la « Flotte en direct » (L1-SAF-01, issue #771,
 * proposition 67 de `docs/design/README.md`), au-dessus de la carte : une ligne par alerte `SAFETY`
 * ouverte ou prise en charge, alimentée par le `FleetAlertsStore` de l'écran (`/topic/alerts` et
 * `listAlerts`). Il n'affiche que ce que le serveur rend : quels rôles reçoivent ces alertes reste
 * une question ouverte (issue #291, R2), tranchée côté serveur par les `x-roles` du contrat.
 *
 * Ligne repliée : immatriculation, numéro, statut, heure de déclenchement à Dakar avec « par le
 * passager » ou « par le chauffeur » (`raisedBy.role` seul, rien sans auteur), ancienneté, heure du
 * SMS d'escalade, puis « Détails », « Accuser réception » (rôles d'`acknowledgeAlert`), « Voir sur
 * la carte » (ou « Position inconnue ») et « Voir la course » (rôles de `getRide`). « Détails »
 * déplie les noms (jamais de numéro de téléphone), la position relevée, l'accusé et son
 * commentaire ; une seule alerte dépliée à la fois.
 *
 * Jusqu'à trois alertes, une seule liste dans l'ordre reçu. Au-delà, les alertes à accuser sont
 * toutes affichées en tête, hors de toute zone qui défile ; les alertes accusées suivent dans une
 * liste qui défile et occupe ce qui reste des trois lignes, une ligne au moins.
 *
 * Alertes de sécurité gardées sur un téléphone (`HELD_SAFETY_ALERT`, proposition 69) : ligne
 * blanche à contour en tirets, chauffeur, véhicule, nombre, heure de la plus ancienne et échéance ;
 * ni « Détails », ni carte, ni course, ni passager. « Prendre en charge » tant qu'elle est en cours,
 * « Accuser réception » quand elle est perdue, mêmes rôles que pour les alertes reçues. Elles
 * viennent toujours après les alertes reçues du même groupe (à traiter, puis prises en charge).
 *
 * Annonce : une alerte de sécurité apparue est annoncée tout de suite (zone `aria-live="assertive"`,
 * `FleetAlertsStore.urgent`), par immatriculation, sans nom ni position. Les textes reçus du
 * serveur (noms, commentaire) passent par l'interpolation d'Angular, jamais par `innerHTML`.
 */
@Component({
  selector: 'fj-safety-alerts',
  imports: [NgTemplateOutlet, TranslatePipe, Drawer, AlertAcknowledgementForm, RideDetail],
  templateUrl: './safety-alerts.html',
  styleUrls: ['./safety-alerts.css', './safety-alerts-card.css', './held-safety-card.css'],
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

  /**
   * Alertes à afficher, les reçues puis les gardées, chacune dans l'ordre du serveur : rien tant
   * que la liste n'est pas lue, ni après un échec de lecture.
   */
  protected readonly items = computed(() =>
    this.store.state().kind === 'loaded'
      ? [...this.store.safety(), ...this.store.heldSafety()]
      : [],
  );
  protected readonly toAcknowledgeCount = computed(
    () => this.items().filter((alert) => alert.status === 'OPEN' && !isHeldSafety(alert)).length,
  );
  protected readonly heldToHandleCount = computed(
    () => this.items().filter((alert) => alert.status === 'OPEN' && isHeldSafety(alert)).length,
  );

  /**
   * Répartition des lignes : `fixed` n'est jamais dans une zone qui défile ; `scrollable` (au-delà
   * de trois alertes, les accusées) en montre `visible` à la fois.
   */
  protected readonly rows = computed(() => {
    const items = this.items();
    if (items.length <= SAFETY_VISIBLE_ROWS) {
      return { fixed: items, scrollable: [] as readonly Alert[], visible: 0 };
    }
    const fixed = items.filter((alert) => alert.status === 'OPEN');
    const scrollable = items.filter((alert) => alert.status !== 'OPEN');
    const visible = Math.min(scrollable.length, Math.max(1, SAFETY_VISIBLE_ROWS - fixed.length));
    return { fixed, scrollable, visible };
  });

  /** Alerte dépliée par « Détails » ; une seule à la fois. */
  readonly expandedId = signal<string | null>(null);
  /** Hauteur mesurée de la liste qui défile ; `null` : celle de la feuille de style. */
  protected readonly scrollableHeight = signal<number | null>(null);

  protected readonly canAcknowledge = computed(() => this.auth.hasAnyRole(ALERT_ACKNOWLEDGE_ROLES));
  protected readonly canReadRide = computed(() => this.auth.hasAnyRole(RIDE_READ_ROLES));

  /** Alerte telle qu'elle était à l'ouverture du volet d'accusé de réception. */
  private readonly chosen = signal<Alert | null>(null);
  /** Alerte du volet ; une alerte gardée y suit les changements reçus (perdue entre-temps). */
  protected readonly acknowledging = computed(() => {
    const chosen = this.chosen();
    return chosen && isHeldSafety(chosen)
      ? (this.items().find((item) => item.id === chosen.id) ?? chosen)
      : chosen;
  });
  protected readonly acknowledgeBusy = signal(false);
  /** Alerte dont le détail de la course est ouvert. */
  protected readonly viewingRide = signal<Alert | null>(null);
  private rereadOnClose = false;
  private lastFocused: HTMLElement | null = null;

  constructor() {
    // Lignes plus hautes que prévu (texte agrandi, retour à la ligne) ou ligne dépliée : la liste
    // qui défile est remesurée pour montrer des lignes entières.
    afterRenderEffect(() => {
      this.rows();
      this.expandedId();
      untracked(() => this.measureScrollable());
    });
    const view = this.document.defaultView;
    const remeasure = () => this.measureScrollable();
    view?.addEventListener('resize', remeasure);
    inject(DestroyRef).onDestroy(() => view?.removeEventListener('resize', remeasure));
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

  /**
   * Hauteur que la ligne dépliée ajoute au bandeau : la carte ne change pas de taille quand une
   * alerte est dépliée (proposition 67).
   */
  expandedExtra(): number {
    const details = this.host.nativeElement.querySelector<HTMLElement>(
      '.safety-card-expanded .card-details',
    );
    return details ? details.offsetHeight + EXPANDED_PADDING_PX : 0;
  }

  protected toggleDetails(alert: Alert): void {
    this.expandedId.update((id) => (id === alert.id ? null : alert.id));
  }

  /** « par le passager » ou « par le chauffeur », d'après `raisedBy.role` seul ; sinon rien. */
  protected raisedByKey(alert: Alert): string | null {
    switch (alert.raisedBy?.role) {
      case 'PASSENGER':
        return 'liveFleet.safety.by.passenger';
      case 'DRIVER':
        return 'liveFleet.safety.by.driver';
      default:
        return null;
    }
  }

  private measureScrollable(): void {
    const list = this.host.nativeElement.querySelector<HTMLElement>('.safety-list-scrollable');
    const cards = list ? Array.from(list.querySelectorAll<HTMLElement>('.safety-card')) : [];
    const visible = this.rows().visible;
    const shown = cards.slice(0, visible);
    let height = shown.reduce((sum, card) => sum + card.offsetHeight, 0);
    if (!list || height === 0) {
      this.scrollableHeight.set(null);
      return;
    }
    height += (parseFloat(getComputedStyle(list).rowGap) || 0) * (shown.length - 1);
    const expanded = cards.findIndex((card) => card.classList.contains('safety-card-expanded'));
    if (expanded >= visible) {
      height += this.expandedExtra();
    }
    this.scrollableHeight.set(height);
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
    this.chosen.set(alert);
  }

  protected closeAcknowledgement(): void {
    if (this.acknowledgeBusy()) {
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

  /** Accusé enregistré : carte à jour, annonce, focus sur la carte, liste relue. */
  protected acknowledged(alert: Alert): void {
    this.acknowledgeBusy.set(false);
    this.chosen.set(null);
    this.rereadOnClose = false;
    this.store.replace(alert);
    if (isHeldSafety(alert)) {
      const key = isLostHeldSafety(alert) ? 'accused' : 'handled';
      this.store.announce({
        key: `liveFleet.held.announce.${key}`,
        params: { plate: this.plateOf(alert) },
      });
    } else {
      this.store.announce({
        key: 'liveFleet.safety.announce.acknowledged',
        params: { plate: this.plateOf(alert) },
      });
    }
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
      (this.translate.instant(
        isHeldSafety(alert)
          ? 'liveFleet.heldSafety.unknownVehicle'
          : 'liveFleet.alerts.unknownVehicle',
      ) as string)
    );
  }

  protected readonly held = isHeldSafety;
  protected readonly lost = isLostHeldSafety;
  protected readonly heldCount = heldSafetyCount;

  /** Heure de la plus ancienne alerte gardée (Africa/Dakar), ou « heure inconnue ». */
  protected heldTime(value: string | null | undefined): string {
    return (
      formatDakarDateTime(value) ||
      (this.translate.instant('liveFleet.heldSafety.unknownTime') as string)
    );
  }

  /**
   * Échéance : « Suppression à 72 h » ; dépassée sans nouveau signalement, la suppression n'est pas
   * affirmée ; alerte perdue, l'échéance seule.
   */
  protected heldDeadlineKey(alert: Alert): string {
    if (isLostHeldSafety(alert)) {
      return 'liveFleet.heldSafety.deadline';
    }
    return alert.heldExpiresAt && Date.parse(alert.heldExpiresAt) <= this.now().getTime()
      ? 'liveFleet.heldSafety.overdue'
      : 'liveFleet.heldSafety.suppression';
  }

  protected heldBadgeKey(alert: Alert): string {
    if (isLostHeldSafety(alert)) {
      return `liveFleet.heldSafety.outcome.${alert.heldSafetyOutcome}`;
    }
    return alert.status === 'OPEN'
      ? 'liveFleet.heldSafety.toHandle'
      : 'liveFleet.heldSafety.handled';
  }

  protected heldActionKey(alert: Alert): string {
    return isLostHeldSafety(alert) ? 'alertAck.submitSafety' : 'alertAck.submit';
  }

  protected heldActionLabelKey(alert: Alert): string {
    return isLostHeldSafety(alert)
      ? 'liveFleet.heldSafety.accuseLabel'
      : 'liveFleet.heldSafety.handleLabel';
  }

  protected drawerTitleKey(alert: Alert): string {
    if (!isHeldSafety(alert)) {
      return 'alertAck.titleSafety';
    }
    return isLostHeldSafety(alert)
      ? 'liveFleet.heldSafety.drawer.accuseTitle'
      : 'liveFleet.heldSafety.drawer.handleTitle';
  }

  /** Ligne « Prise en charge à … » et rôle de l'auteur, quand ils sont servis. */
  protected heldAckRole(alert: Alert): string {
    const key = acknowledgerRoleKey(alert);
    return key ? (this.translate.instant(key) as string) : '';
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

  /**
   * Comptes à part : « 1 alerte à accuser · 1 alerte gardée à traiter » (proposition 69, choix 4).
   * Quand plus rien n'attend un geste et qu'une alerte gardée reste prise en charge, la phrase
   * « Toutes les alertes de sécurité… » serait fausse : les alertes reçues accusées puis les gardées
   * prises en charge sont comptées (proposition 70).
   */
  protected summary(): string {
    const t = (key: string, count: number) => this.translate.instant(key, { count }) as string;
    const received = this.toAcknowledgeCount();
    const held = this.heldToHandleCount();
    const parts: string[] = [];
    if (received > 0) {
      parts.push(t(`liveFleet.safety.summary${received === 1 ? 'One' : 'Many'}`, received));
    }
    if (held > 0) {
      parts.push(t(`liveFleet.heldSafety.summary${held === 1 ? 'One' : 'Many'}`, held));
    }
    const handled = this.items().filter(
      (alert) => isHeldSafety(alert) && alert.status === 'ACKNOWLEDGED',
    ).length;
    if (parts.length === 0 && handled > 0) {
      const acknowledged = this.items().filter(
        (alert) => alert.type === 'SAFETY' && alert.status === 'ACKNOWLEDGED',
      ).length;
      if (acknowledged > 0) {
        const form = acknowledged === 1 ? 'One' : 'Many';
        parts.push(t(`liveFleet.safety.summaryAcknowledged${form}`, acknowledged));
      }
      parts.push(
        t(`liveFleet.heldSafety.summaryHandled${handled === 1 ? 'One' : 'Many'}`, handled),
      );
    }
    return parts.length > 0 ? parts.join(' · ') : t('liveFleet.safety.summaryNone', 0);
  }

  /**
   * Après un changement de la liste : si l'élément qui avait le focus a disparu et que le focus
   * n'est allé nulle part ailleurs, il va à la carte de l'alerte, ou au titre du bandeau, ou au titre de la page si le bandeau est vide.
   */
  private keepFocus(focused: HTMLElement): void {
    const alertId = focused.closest<HTMLElement>('[data-safety-alert]')?.dataset['safetyAlert'];
    const control = focused.dataset['testid'];
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        if (
          focused.isConnected ||
          (active instanceof HTMLElement && active !== this.document.body && active.isConnected)
        ) {
          return;
        }
        this.focusCard(alertId ?? null, control);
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

  /**
   * Focus sur la carte de l'alerte, ou sur le même geste (`control`) si la ligne a été recréée en
   * passant d'une liste à l'autre.
   */
  private focusCard(alertId: string | null, control?: string): void {
    const root = this.host.nativeElement;
    const card = Array.from(root.querySelectorAll<HTMLElement>('[data-safety-alert]')).find(
      (item) => alertId !== null && item.dataset['safetyAlert'] === alertId,
    );
    // Dernière alerte fermée : la carte et le titre du bandeau ont disparu avec lui ; le focus va
    // au titre de la page, qui reste affiché, plutôt que de retomber sur le corps de la page.
    const same = control
      ? Array.from(card?.querySelectorAll<HTMLElement>('[data-testid]') ?? []).find(
          (item) => item.dataset['testid'] === control,
        )
      : undefined;
    (
      same ??
      card ??
      root.querySelector<HTMLElement>('#safety-alerts-title') ??
      this.document.getElementById('live-fleet-title')
    )?.focus();
  }
}
