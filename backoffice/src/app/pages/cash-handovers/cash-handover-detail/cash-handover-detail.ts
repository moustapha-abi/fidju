import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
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

import { DriverApi } from '../../../api/driver-api.service';
import { CashHandover, Driver, Shift, ShiftSummary } from '../../../api/driver.models';
import { Actor } from '../../../api/fleet.models';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { isBackofficeRole } from '../../../auth/roles';
import { durationParts } from '../../../shared/dakar-time';
import { ErrorAlert } from '../../../shared/error-alert';
import { focusErrorAlertIn } from '../../../shared/error-focus';
import { DakarDateTimePipe, IntegerPipe } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import { CashHandoverPayments } from '../cash-handover-payments/cash-handover-payments';
import { CashHandoverValidationForm } from '../cash-handover-validation/cash-handover-validation-form';
import {
  CASH_HANDOVER_PAYMENT_ROLES,
  CASH_HANDOVER_VALIDATE_ROLES,
  cashAmount,
  cashStatusClass,
  cashStatusKey,
  declaredGap,
  driverName,
  gapOf,
  vehicleOf,
} from '../cash-format';

type ShiftState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly summary: ShiftSummary }
  | { readonly kind: 'error'; readonly error: ApiError };

/** Issue de la validation faite dans ce volet : validée, ou déjà validée entre-temps (`409`). */
type ValidationOutcome =
  { readonly kind: 'validated' } | { readonly kind: 'superseded'; readonly error: ApiError };

type DetailState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly handover: CashHandover }
  | { readonly kind: 'error'; readonly error: ApiError };

/**
 * Détail d'une remise de caisse (L1-DRV-02, parties 3a et 4b), relue par son identifiant à
 * l'ouverture du volet (`getCashHandover`), avec son véhicule (`CashHandover.vehicle`), puis le
 * récapitulatif de son service (`getShiftSummary`) pour les heures et les courses du service.
 *
 * Montre ce que le contrat expose : statut, nombre de courses payées en espèces, montant attendu
 * (calculé par le serveur), somme déclarée par le chauffeur à l'encaissement et l'écart entre les
 * deux ; pour une remise validée, le montant remis, l'écart, le commentaire, l'auteur et l'heure
 * de la validation.
 *
 * Au gestionnaire de flotte et à l'administrateur, seuls rôles du contrat pour
 * `listCashHandoverPayments`, il montre aussi les encaissements en espèces de la remise, avec
 * l'écart et le motif saisis à chaque encaissement (critère 3). Aucun autre rôle ne lance cette
 * lecture.
 *
 * Une remise à valider montre au gestionnaire de flotte, seul rôle du contrat pour
 * `validateCashHandover`, le formulaire de validation (partie 3b) ; les autres rôles qui lisent
 * les remises (administrateur) la voient en lecture seule. Après la validation, le détail montre
 * la remise renvoyée par le serveur, validée, et prévient la liste.
 *
 * Le commentaire est un texte libre : interpolation seule, jamais `innerHTML`.
 */
@Component({
  selector: 'fj-cash-handover-detail',
  imports: [
    TranslatePipe,
    ErrorAlert,
    DakarDateTimePipe,
    IntegerPipe,
    CashHandoverValidationForm,
    CashHandoverPayments,
  ],
  templateUrl: './cash-handover-detail.html',
  styleUrl: './cash-handover-detail.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CashHandoverDetail implements OnInit {
  /** Identifiant de la remise ouverte depuis la liste. */
  readonly handoverId = input.required<string>();
  /** Chauffeur de la remise, déjà lu par la liste ; `null` s'il n'est pas connu. */
  readonly driver = input<Driver | null>(null);
  /** Remise validée depuis ce volet, ou trouvée déjà validée (`409`) : la liste se met à jour. */
  readonly validated = output<CashHandover>();
  /** Validation en cours : le volet ne se ferme pas. */
  readonly busy = output<boolean>();
  /** Validation dont l'issue est inconnue (coupure, erreur serveur) : la liste sera relue. */
  readonly uncertain = output<void>();

  private readonly driverApi = inject(DriverApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private request?: Subscription;
  private shiftRequest?: Subscription;

  protected readonly state = signal<DetailState>({ kind: 'loading' });
  protected readonly shift = signal<ShiftState>({ kind: 'loading' });
  /** Zone d'annonce du volet : chargement, puis détail affiché. */
  protected readonly announcement = new LiveMessage<string>();
  /** Issue de la validation faite dans ce volet, affichée au-dessus de la validation enregistrée. */
  protected readonly outcome = signal<ValidationOutcome | null>(null);
  /** Le compte peut valider une remise (`x-roles` de `validateCashHandover`). */
  protected readonly canValidate = computed(() =>
    this.auth.hasAnyRole(CASH_HANDOVER_VALIDATE_ROLES),
  );
  /** Le compte lit les encaissements de la remise (`x-roles` de `listCashHandoverPayments`). */
  protected readonly canReadPayments = computed(() =>
    this.auth.hasAnyRole(CASH_HANDOVER_PAYMENT_ROLES),
  );

  protected readonly statusKey = cashStatusKey;
  protected readonly statusClass = cashStatusClass;
  protected readonly amount = cashAmount;
  protected readonly gap = gapOf;
  protected readonly declaredGap = declaredGap;
  protected readonly nameOf = driverName;
  protected readonly vehicleOf = vehicleOf;

  private readonly panel = viewChild.required<ElementRef<HTMLElement>>('panel');
  private readonly successNotice = viewChild<ElementRef<HTMLElement>>('successNotice');

  constructor() {
    // À l'ouverture, le focus va au détail, qui reste en place quel que soit l'état.
    afterNextRender(() => this.panel().nativeElement.focus());
    inject(DestroyRef).onDestroy(() => {
      this.announcement.cancel();
      this.request?.unsubscribe();
      this.shiftRequest?.unsubscribe();
    });
  }

  ngOnInit(): void {
    this.load();
  }

  /** Lecture de la remise (aussi « Réessayer ») ; le focus revient au détail. */
  protected retry(): void {
    this.load();
    afterNextRender(() => this.panel().nativeElement.focus(), { injector: this.injector });
  }

  /** Relit le récapitulatif du service seul, après un échec. */
  protected retryShift(): void {
    const state = this.state();
    if (state.kind === 'loaded') {
      this.loadShift(state.handover.shiftId);
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /**
   * Remise validée par le serveur : le détail la montre telle qu'il l'a renvoyée, et le focus va
   * au message de succès, le formulaire ayant disparu.
   */
  protected onValidated(handover: CashHandover): void {
    this.state.set({ kind: 'loaded', handover });
    this.outcome.set({ kind: 'validated' });
    this.validated.emit(handover);
    afterNextRender(() => this.successNotice()?.nativeElement.focus(), {
      injector: this.injector,
    });
  }

  /**
   * Remise déjà validée (`409 CASH_HANDOVER_ALREADY_VALIDATED`), relue par le formulaire : le
   * détail montre la validation enregistrée, sous le message du refus. Le volet place le focus
   * sur ce message à la fin de l'envoi.
   */
  protected onSuperseded(event: { handover: CashHandover; error: ApiError }): void {
    this.state.set({ kind: 'loaded', handover: event.handover });
    this.outcome.set({ kind: 'superseded', error: event.error });
    this.validated.emit(event.handover);
  }

  /** Remise relue par le formulaire après un refus, toujours à valider : la saisie est gardée. */
  protected onRefreshed(handover: CashHandover): void {
    this.state.set({ kind: 'loaded', handover });
  }

  /** Message de l'échec : une remise introuvable a son propre message. */
  protected errorOverride(error: ApiError): string | null {
    return error.status === 404 ? 'cash.detail.notFound' : null;
  }

  /** Réessayer a un sens après une coupure ou une erreur du serveur. */
  protected canRetry(error: ApiError): boolean {
    return error.status !== 401 && error.status !== 403 && error.status !== 404;
  }

  protected duration(shift: Shift): { hours: number; minutes: string } | null {
    const parts = durationParts(shift.startedAt, shift.endedAt);
    return parts ? { hours: parts.hours, minutes: String(parts.minutes).padStart(2, '0') } : null;
  }

  /** Auteur de la validation : son nom affiché, sinon le libellé de son rôle. */
  protected validatorKey(actor: Actor): { key: string; params?: Record<string, string> } {
    if (actor.displayName?.trim()) {
      return { key: 'cash.detail.validatedByName', params: { name: actor.displayName.trim() } };
    }
    return isBackofficeRole(actor.role)
      ? { key: `roles.${actor.role}` }
      : { key: 'cash.detail.validatedByUnknown' };
  }

  private load(): void {
    this.outcome.set(null);
    this.request?.unsubscribe();
    this.shiftRequest?.unsubscribe();
    this.state.set({ kind: 'loading' });
    this.shift.set({ kind: 'loading' });
    this.announcement.set('cash.detail.loading');
    this.request = this.driverApi.getCashHandover(this.handoverId()).subscribe({
      next: (handover) => {
        this.state.set({ kind: 'loaded', handover });
        this.announcement.set('cash.detail.loaded');
        this.loadShift(handover.shiftId);
      },
      error: (failure: unknown) => {
        // Les messages reçus du serveur ne sont jamais affichés tels quels.
        this.state.set({ kind: 'error', error: { ...toApiError(failure), fieldErrors: [] } });
        // Le message d'erreur porte seul l'annonce, par le focus (`ErrorAlert` dans un volet).
        this.announcement.set(null);
        afterNextRender(() => focusErrorAlertIn(this.panel().nativeElement)?.focus(), {
          injector: this.injector,
        });
      },
    });
  }

  private loadShift(shiftId: string): void {
    this.shiftRequest?.unsubscribe();
    this.shift.set({ kind: 'loading' });
    this.shiftRequest = this.driverApi.getShiftSummary(shiftId).subscribe({
      next: (summary) => this.shift.set({ kind: 'loaded', summary }),
      error: (failure: unknown) =>
        this.shift.set({ kind: 'error', error: { ...toApiError(failure), fieldErrors: [] } }),
    });
  }
}
