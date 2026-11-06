import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  input,
  OnInit,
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
import { DakarDateTimePipe, IntegerPipe } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import {
  cashAmount,
  cashStatusClass,
  cashStatusKey,
  declaredGap,
  driverName,
  gapOf,
} from '../cash-format';

type ShiftState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly summary: ShiftSummary }
  | { readonly kind: 'error'; readonly error: ApiError };

type DetailState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly handover: CashHandover }
  | { readonly kind: 'error'; readonly error: ApiError };

/**
 * Détail d'une remise de caisse (L1-DRV-02, partie 3a), relue par son identifiant à l'ouverture
 * du volet (`getCashHandover`), puis le récapitulatif de son service (`getShiftSummary`) pour le
 * véhicule, les heures et les courses du service.
 *
 * Montre ce que le contrat expose : statut, nombre de courses payées en espèces, montant attendu
 * (calculé par le serveur), somme déclarée par le chauffeur à l'encaissement et l'écart entre les
 * deux ; pour une remise validée, le montant remis, l'écart, le commentaire, l'auteur et l'heure
 * de la validation. Lecture seule : aucune action de validation à ce stade.
 *
 * Le commentaire est un texte libre : interpolation seule, jamais `innerHTML`.
 */
@Component({
  selector: 'fj-cash-handover-detail',
  imports: [TranslatePipe, ErrorAlert, DakarDateTimePipe, IntegerPipe],
  templateUrl: './cash-handover-detail.html',
  styleUrl: './cash-handover-detail.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CashHandoverDetail implements OnInit {
  /** Identifiant de la remise ouverte depuis la liste. */
  readonly handoverId = input.required<string>();
  /** Chauffeur de la remise, déjà lu par la liste ; `null` s'il n'est pas connu. */
  readonly driver = input<Driver | null>(null);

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

  protected readonly statusKey = cashStatusKey;
  protected readonly statusClass = cashStatusClass;
  protected readonly amount = cashAmount;
  protected readonly gap = gapOf;
  protected readonly declaredGap = declaredGap;
  protected readonly nameOf = driverName;

  private readonly panel = viewChild.required<ElementRef<HTMLElement>>('panel');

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
        afterNextRender(
          () =>
            this.panel().nativeElement.querySelector<HTMLElement>('[data-fj-error-alert]')?.focus(),
          { injector: this.injector },
        );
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
