import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { FleetApi } from '../../api/fleet-api.service';
import { Tablet, Vehicle } from '../../api/fleet.models';
import { IdempotencyKey } from '../../api/idempotency';
import { ApiError, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BusyButton } from '../../shared/busy-button';
import { ErrorAlert } from '../../shared/error-alert';

/** Échec après lequel le serveur a pu révoquer la tablette (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/**
 * Refus définitif depuis ce volet : action interdite au compte (`403`) ou tablette disparue
 * (`404`). Il ne reste qu'à fermer le volet.
 */
function isFinalRefusal(error: ApiError): boolean {
  return error.status === 403 || error.status === 404;
}

/**
 * « Révoquer la tablette » (L1-TRK-01, ADR 0040 point 9, ADR 0041 points 1 et 2) : confirmation
 * avant `revokeTablet`, avec le rappel de la tablette et de ce que la révocation entraîne. La
 * révocation est définitive : le contrat ne prévoit aucune levée. Une `Idempotency-Key` par
 * tablette, gardée pour un renvoi après une coupure, une erreur serveur ou une requête encore en
 * cours ; la route est de toute façon idempotente côté cœur.
 */
@Component({
  selector: 'fj-tablet-revocation',
  imports: [TranslatePipe, ErrorAlert, BusyButton],
  templateUrl: './tablet-revocation.html',
  styleUrl: './tablet-revocation.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TabletRevocation {
  /** Tablette à révoquer, telle qu'elle est affichée dans la liste. */
  readonly tablet = input.required<Tablet>();
  /** Véhicule associé, déjà résolu par la liste ; `null` sans véhicule ou véhicule inconnu. */
  readonly vehicle = input<Vehicle | null>(null);

  readonly revoked = output<Tablet>();
  readonly dismissed = output<void>();
  readonly busy = output<boolean>();
  /** Échec dont l'issue est inconnue : la tablette a pu être révoquée ; le parent relit la liste. */
  readonly uncertain = output<void>();
  /** Tablette disparue (`404`) : le parent relit la liste. */
  readonly stale = output<void>();

  private readonly api = inject(FleetApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly closedOut = signal(false);

  protected readonly submitKey = computed(() =>
    this.saving() ? 'common.saving' : 'fleet.revocation.confirm',
  );

  protected submit(event: Event): void {
    // Aucun envoi natif du formulaire : la confirmation passe par l'API seulement.
    event.preventDefault();
    if (this.saving() || this.closedOut()) {
      return;
    }
    this.error.set(null);
    const id = this.tablet().id;
    this.saving.set(true);
    this.busy.emit(true);
    this.api.revokeTablet(id, this.key.for({ revoke: id })).subscribe({
      next: (tablet) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.revoked.emit(tablet);
      },
      error: (failure: unknown) => this.failed(toApiError(failure)),
    });
  }

  /**
   * Message propre à la révocation quand l'écran en sait plus que le statut seul ; sinon, celui
   * déduit du code ou du statut (`fj-error-alert`). Aucun texte reçu du serveur n'est affiché.
   */
  protected messageKey(error: ApiError): string | null {
    if (error.status === 403 && (error.code === null || error.code === 'FORBIDDEN')) {
      return 'fleet.revocation.forbidden';
    }
    if (error.status === 404) {
      return 'fleet.revocation.notFound';
    }
    if (error.status === 0) {
      return 'fleet.revocation.network';
    }
    if (isOutcomeUnknown(error)) {
      // 5xx, 429, requête encore en cours : la révocation a pu être enregistrée.
      return 'fleet.revocation.uncertain';
    }
    return null;
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private failed(error: ApiError): void {
    this.key.afterFailure(error);
    this.saving.set(false);
    if (isOutcomeUnknown(error)) {
      this.uncertain.emit();
    }
    if (error.status === 404) {
      this.stale.emit();
    }
    this.closedOut.set(isFinalRefusal(error));
    // Aucun message de champ reçu du serveur : la route n'a pas de corps.
    this.error.set({ ...error, fieldErrors: [] });
    this.busy.emit(false);
  }
}
