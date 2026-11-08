import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable } from 'rxjs';

import { AccountApi } from '../../../api/account-api.service';
import { User } from '../../../api/account.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BackofficeRole } from '../../../auth/roles';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { accountName } from '../account-format';

/** Rôles du contrat (`x-roles`) de `deactivateUser` et de `activateUser` : l'administrateur seul. */
export const ACCOUNT_STATUS_ROLES: readonly BackofficeRole[] = ['ADMIN'];

/** Échec après lequel le serveur a pu changer l'état du compte (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/** Refus de désactiver un chauffeur en course. */
function isRideInProgress(error: ApiError | null): boolean {
  return error?.status === 409 && error.code === 'RIDE_IN_PROGRESS';
}

/**
 * Refus définitif depuis ce volet : action interdite au compte connecté (`403`) ou compte
 * disparu (`404`). Il ne reste qu'à fermer le volet.
 */
function isFinalRefusal(error: ApiError): boolean {
  return error.status === 403 || error.status === 404;
}

/**
 * Confirmation de « Désactiver le compte » (`deactivateUser`) ou de « Réactiver le compte »
 * (`activateUser`), L1-ACC-02, issue #83. L'action dépend de l'état du compte affiché :
 * désactivation d'un compte actif, réactivation d'un compte désactivé. Le texte dit l'effet avant
 * l'envoi : sessions fermées et connexion refusée, ou connexion de nouveau possible.
 *
 * Aucune règle ajoutée à celles du serveur : ni refus de sa propre désactivation, ni protection
 * du dernier administrateur (question ouverte 2 de la PR #265), ni changement de la disponibilité
 * d'un chauffeur. Le serveur refuse seul la désactivation d'un chauffeur en course
 * (`409 RIDE_IN_PROGRESS`).
 *
 * `Idempotency-Key` (contrat, section « Idempotence ») : une clé par action et par compte, gardée
 * pour un renvoi après une coupure, une erreur du serveur ou une requête encore en cours (le
 * serveur n'a rien mémorisé ou traite encore la demande) ; une clé neuve après un refus mémorisé,
 * dont `409 RIDE_IN_PROGRESS` (question 4 de la PR #265), et après un succès. Un volet rouvert
 * part d'une clé neuve.
 */
@Component({
  selector: 'fj-account-status-change',
  imports: [TranslatePipe, ErrorAlert, BusyButton],
  templateUrl: './account-status-change.html',
  styleUrl: './account-status-change.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AccountStatusChange {
  /** Compte affiché dans le détail ; son état choisit l'action. */
  readonly user = input.required<User>();

  /** Compte renvoyé par le serveur après le changement d'état. */
  readonly changed = output<User>();
  readonly dismissed = output<void>();
  readonly busy = output<boolean>();
  /** Échec dont l'issue est inconnue : l'état du compte a pu changer ; la liste sera relue. */
  readonly uncertain = output<void>();
  /** Compte disparu (`404`) : la liste sera relue. */
  readonly stale = output<void>();
  /** Session expirée (`401`) ou droit refusé (`403`) : la page efface la liste. */
  readonly accessLost = output<ApiError>();

  private readonly api = inject(AccountApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  /** Action fixée à l'ouverture : l'état affiché ne change qu'après la réponse du serveur. */
  protected readonly deactivating = computed(() => this.user().enabled);
  protected readonly name = computed(() => accountName(this.user()));

  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly closedOut = signal(false);

  protected readonly textKeys = computed(() =>
    this.deactivating()
      ? {
          title: 'accounts.status.deactivate.title',
          effect: 'accounts.status.deactivate.effect',
          keep: 'accounts.status.deactivate.keep',
          confirm: 'accounts.status.deactivate.confirm',
        }
      : {
          title: 'accounts.status.activate.title',
          effect: 'accounts.status.activate.effect',
          keep: 'accounts.status.activate.keep',
          confirm: 'accounts.status.activate.confirm',
        },
  );

  protected readonly submitKey = computed(() =>
    this.saving() ? 'common.saving' : this.textKeys().confirm,
  );

  /** Chauffeur à désactiver : le refus pendant une course est rappelé avant l'envoi. */
  protected readonly driverNote = computed(
    () => this.deactivating() && this.user().roles.includes('DRIVER'),
  );

  /** Refus `409 RIDE_IN_PROGRESS` affiché : il dit déjà ce que rappelle la note chauffeur. */
  protected readonly rideInProgress = computed(() => isRideInProgress(this.error()));

  private readonly group = viewChild.required<ElementRef<HTMLElement>>('group');

  constructor() {
    // À l'ouverture, le focus va à la confirmation : le lecteur d'écran lit la question et l'effet.
    afterNextRender(() => this.group().nativeElement.focus());
  }

  protected submit(event: Event): void {
    // Aucun envoi natif du formulaire : la confirmation passe par l'API seulement.
    event.preventDefault();
    if (this.saving() || this.closedOut()) {
      return;
    }
    this.error.set(null);
    const current = this.user();
    const operation = this.deactivating() ? 'deactivate' : 'activate';
    const key = this.key.for({ operation, userId: current.id });
    const request: Observable<User> =
      operation === 'deactivate'
        ? this.api.deactivateUser(current.id, key)
        : this.api.activateUser(current.id, key);
    this.saving.set(true);
    this.busy.emit(true);
    request.subscribe({
      next: (updated) => {
        this.key.reset();
        this.saving.set(false);
        this.changed.emit(updated);
        this.busy.emit(false);
      },
      error: (failure: unknown) => this.failed(toApiError(failure)),
    });
  }

  /**
   * Message propre à l'action quand l'écran en sait plus que le statut seul ; sinon, celui déduit
   * du code ou du statut (`fj-error-alert`). Aucun texte reçu du serveur n'est affiché.
   */
  protected messageKey(error: ApiError): string | null {
    if (isRideInProgress(error)) {
      return 'accounts.status.rideInProgress';
    }
    if (error.status === 403 && (error.code === null || error.code === 'FORBIDDEN')) {
      return 'accounts.status.forbidden';
    }
    if (error.status === 404) {
      return 'accounts.status.notFound';
    }
    if (error.status === 0) {
      return this.deactivating()
        ? 'accounts.status.deactivate.network'
        : 'accounts.status.activate.network';
    }
    if (error.status >= 500) {
      // Erreur du serveur : le changement a pu être enregistré. Après un 429 ou une requête
      // encore en cours, le message du code (« patientez », « encore en cours ») convient mieux.
      return this.deactivating()
        ? 'accounts.status.deactivate.uncertain'
        : 'accounts.status.activate.uncertain';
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
    const shown: ApiError = { ...error, fieldErrors: [] };
    this.error.set(shown);
    if (error.status === 401 || error.status === 403) {
      this.accessLost.emit(shown);
    }
    this.busy.emit(false);
  }
}
