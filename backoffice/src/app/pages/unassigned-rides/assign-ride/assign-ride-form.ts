import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  OnInit,
  output,
  signal,
  untracked,
} from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DispatchApi, ManualAssignment } from '../../../api/dispatch-api.service';
import { DriverApi } from '../../../api/driver-api.service';
import { Driver } from '../../../api/driver.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, errorMessageKey, isAccessDenied, toApiError } from '../../../api/problem';
import { Ride } from '../../../api/ride.models';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { DakarDateTimePipe } from '../../../shared/format.pipes';
import { formatPhoneNumber, isRideAnonymized, ridePlaceLabel } from '../../rides/ride-format';

/** Taille d'une page de chauffeurs disponibles (`limit` maximal du contrat). */
export const AVAILABLE_DRIVERS_PAGE_SIZE = 100;

/** Course attribuée : réponse du serveur et chauffeur choisi, pour l'annonce de la page. */
export interface RideAssigned {
  readonly ride: Ride;
  readonly driver: Driver;
}

interface DriversState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly Driver[];
  readonly nextCursor: string | null;
  readonly error: ApiError | null;
  readonly loadingMore: boolean;
}

const INITIAL_DRIVERS: DriversState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  loadingMore: false,
};

/** Échec après lequel le serveur a pu attribuer la course (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/**
 * Refus définitif : la course ne peut plus être attribuée depuis ce volet (elle n'attend plus
 * l'opérateur, elle a disparu). Il ne reste qu'à fermer.
 */
function isFinalRefusal(error: ApiError): boolean {
  return error.code === 'RIDE_NOT_AWAITING_OPERATOR' || error.status === 404;
}

/**
 * « Attribuer la course » (L1-DSP-02, partie 2b) : l'opérateur choisit un chauffeur parmi ceux qui
 * sont en service et disponibles (`listDrivers?availability=AVAILABLE`), puis attribue la course
 * (`assignRideManually`).
 *
 * Les chauffeurs sont montrés dans l'ordre du serveur (tri par nom), sans note ni classement par
 * note (ADR 0033) : le client ne lit pas `averageRating` (retiré par `DriverApi`) et ne trie pas la
 * liste. Le numéro du chauffeur n'est pas affiché (minimisation).
 *
 * Une `Idempotency-Key` par choix : la même à chaque renvoi du même chauffeur après une coupure,
 * une erreur serveur ou une requête encore en cours, pour que la course ne soit attribuée qu'une
 * fois ; une nouvelle après un refus mémorisé ou si l'opérateur change de chauffeur.
 *
 * Refus du serveur :
 * - `409 RIDE_NOT_AWAITING_OPERATOR` : la course a été attribuée ou annulée entre-temps ; le parent
 *   relit la liste des demandes et le volet ne propose plus que « Fermer » ;
 * - `409 DRIVER_NOT_AVAILABLE` : le chauffeur a pris une course ou fermé son service ; la liste des
 *   chauffeurs disponibles est relue et l'opérateur en choisit un autre.
 */
@Component({
  selector: 'fj-assign-ride-form',
  imports: [ReactiveFormsModule, TranslatePipe, ErrorAlert, BusyButton, DakarDateTimePipe],
  templateUrl: './assign-ride-form.html',
  styleUrls: ['../../rides/cancel-ride/cancel-ride-form.css', './assign-ride-form.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AssignRideForm implements OnInit {
  /** Course à attribuer, telle qu'elle est affichée dans la liste. */
  readonly ride = input.required<Ride>();
  /**
   * La course attend toujours l'opérateur (statut `DISPATCH_OPERATEUR`), d'après le dernier état
   * poussé par le direct. Faux : le choix du chauffeur disparaît, le volet dit que la course n'est
   * plus à attribuer et ne propose plus que « Fermer ». Pendant un envoi, l'état poussé de
   * l'attribution en cours n'est pas pris pour une attribution venue d'ailleurs.
   */
  readonly awaiting = input(true);
  /** Course attribuée : la réponse du serveur, au statut `ACCEPTEE`, et le chauffeur choisi. */
  readonly saved = output<RideAssigned>();
  /** L'opérateur renonce, ou ferme le volet après un refus définitif. */
  readonly dismissed = output<void>();
  /** Envoi en cours : le parent empêche la fermeture du volet. */
  readonly busy = output<boolean>();
  /** Échec dont l'issue est inconnue : la course a pu être attribuée ; le parent relit la liste. */
  readonly uncertain = output<void>();
  /** La course n'attend plus l'opérateur (ou a disparu) : le parent relit la liste. */
  readonly stale = output<void>();
  /**
   * Refus d'accès (401 ou 403) d'une requête du volet : le parent ferme le volet et efface les
   * données (client compris) de l'écran ; le choix n'est jamais renvoyé.
   */
  readonly denied = output<ApiError>();

  private readonly dispatchApi = inject(DispatchApi);
  private readonly driverApi = inject(DriverApi);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  private readonly key = new IdempotencyKey();
  private driversRequest?: Subscription;

  protected readonly placeLabel = ridePlaceLabel;
  protected readonly anonymized = isRideAnonymized;
  protected readonly phone = formatPhoneNumber;
  protected readonly errorKey = errorMessageKey;

  protected readonly form = inject(NonNullableFormBuilder).group({
    driverId: ['', Validators.required],
  });

  protected readonly drivers = signal<DriversState>(INITIAL_DRIVERS);

  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  /** Message propre à l'attribution, à la place de celui du code d'erreur. */
  protected readonly errorMessage = signal<string | null>(null);
  /** Refus définitif : plus d'attribution possible depuis ce volet. */
  protected readonly closedOut = signal(false);
  /** Envoi tenté sans chauffeur choisi. */
  protected readonly missingChoice = signal(false);

  /**
   * Plus d'attribution possible depuis ce volet : refus définitif du serveur, ou course qui
   * n'attend plus l'opérateur d'après le direct.
   */
  protected readonly unavailable = computed(
    () => this.closedOut() || (!this.awaiting() && !this.saving()),
  );
  /** La course n'attend plus l'opérateur d'après le direct, sans refus du serveur. */
  protected readonly noLongerAwaiting = computed(() => !this.awaiting() && !this.closedOut());

  /** Un seul libellé par état : celui du bouton occupé est celui qu'annonce le volet (#145). */
  protected readonly submitKey = computed(() =>
    this.saving() ? 'common.saving' : 'unassigned.assign.confirm',
  );

  /** Aucun chauffeur proposé (lecture en cours, échec ou liste vide) : rien à attribuer. */
  protected readonly noDriverListed = computed(() => this.drivers().items.length === 0);

  constructor() {
    const choice = this.form.controls.driverId.valueChanges.subscribe(() =>
      this.missingChoice.set(false),
    );
    // Course prise ailleurs pendant que le volet est ouvert : le choix du chauffeur disparaît, et le
    // focus (sur un chauffeur, ou sur « Attribuer ») passe au message, qui sinon le perdrait.
    effect(() => {
      if (this.noLongerAwaiting() && this.unavailable()) {
        untracked(() =>
          afterNextRender(
            () =>
              this.host.nativeElement
                .querySelector<HTMLElement>('[data-testid="assign-no-longer-awaiting"]')
                ?.focus(),
            { injector: this.injector },
          ),
        );
      }
    });
    inject(DestroyRef).onDestroy(() => {
      choice.unsubscribe();
      this.driversRequest?.unsubscribe();
    });
  }

  ngOnInit(): void {
    this.loadDrivers();
  }

  /** Première page des chauffeurs disponibles (aussi « Actualiser les chauffeurs »). */
  protected loadDrivers(): void {
    this.drivers.set({ ...INITIAL_DRIVERS });
    this.driversRequest?.unsubscribe();
    this.driversRequest = this.driverApi
      .listDrivers({ availability: 'AVAILABLE', limit: AVAILABLE_DRIVERS_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const items = page.items.filter(isAssignable);
          this.drivers.set({
            ...INITIAL_DRIVERS,
            kind: 'loaded',
            items,
            nextCursor: page.nextCursor,
          });
          this.keepChoiceIfListed(items);
        },
        error: (failure: unknown) => {
          const error = toApiError(failure);
          if (isAccessDenied(error)) {
            this.denied.emit(error);
            return;
          }
          this.drivers.set({ ...INITIAL_DRIVERS, kind: 'error', error });
        },
      });
  }

  /** Page suivante des chauffeurs disponibles, ajoutée sous la liste. */
  protected loadMoreDrivers(): void {
    const state = this.drivers();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    this.drivers.set({ ...state, error: null, loadingMore: true });
    this.driversRequest?.unsubscribe();
    this.driversRequest = this.driverApi
      .listDrivers({
        availability: 'AVAILABLE',
        limit: AVAILABLE_DRIVERS_PAGE_SIZE,
        cursor: state.nextCursor,
      })
      .subscribe({
        next: (page) => {
          const latest = this.drivers();
          this.drivers.set({
            ...latest,
            items: [...latest.items, ...page.items.filter(isAssignable)],
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
        },
        error: (failure: unknown) => {
          const error = toApiError(failure);
          if (isAccessDenied(error)) {
            this.denied.emit(error);
            return;
          }
          this.drivers.set({ ...this.drivers(), error, loadingMore: false });
        },
      });
  }

  /** Nom affiché du chauffeur : prénom et nom. */
  protected driverName(driver: Driver): string {
    return [driver.firstName, driver.lastName].filter((part) => !!part?.trim()).join(' ');
  }

  protected submit(): void {
    if (this.saving() || this.unavailable() || this.noDriverListed()) {
      return;
    }
    this.error.set(null);
    this.errorMessage.set(null);
    const driverId = this.form.controls.driverId.value;
    const driver = this.drivers().items.find((item) => item.id === driverId);
    if (!driver) {
      this.missingChoice.set(true);
      this.focusFirstChoice();
      return;
    }
    const rideId = this.ride().id;
    const body: ManualAssignment = { driverId };
    this.saving.set(true);
    this.busy.emit(true);
    this.dispatchApi.assignRideManually(rideId, body, this.key.for({ rideId, ...body })).subscribe({
      next: (ride) => {
        this.key.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit({ ride, driver });
      },
      error: (failure: unknown) => this.failed(toApiError(failure)),
    });
  }

  /** Erreur sans les messages de champ reçus du serveur, jamais recopiés à l'écran. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  private failed(error: ApiError): void {
    // Clé gardée sans réponse, après une 5xx, une 429 ou une requête encore en cours.
    this.key.afterFailure(error);
    this.saving.set(false);
    if (isAccessDenied(error)) {
      this.busy.emit(false);
      this.denied.emit(error);
      return;
    }
    if (isOutcomeUnknown(error)) {
      this.uncertain.emit();
    }
    let messageKey: string | null = null;
    if (error.code === 'RIDE_NOT_AWAITING_OPERATOR') {
      messageKey = 'unassigned.assign.rideGone';
      this.stale.emit();
    } else if (error.status === 404) {
      messageKey = 'unassigned.assign.rideNotFound';
      this.stale.emit();
    } else if (error.code === 'DRIVER_NOT_AVAILABLE') {
      messageKey = 'unassigned.assign.driverGone';
      this.form.controls.driverId.setValue('', { emitEvent: false });
      this.loadDrivers();
    }
    this.closedOut.set(isFinalRefusal(error));
    // Les messages reçus ne sont jamais affichés tels quels.
    this.error.set({ ...error, fieldErrors: [] });
    this.errorMessage.set(messageKey);
    // Fin de l'envoi : le volet place le focus sur le message d'erreur, seule annonce de l'échec.
    this.busy.emit(false);
  }

  /** Le choix reste coché s'il figure encore dans la liste relue ; sinon il est effacé. */
  private keepChoiceIfListed(items: readonly Driver[]): void {
    const control = this.form.controls.driverId;
    if (control.value && !items.some((item) => item.id === control.value)) {
      control.setValue('', { emitEvent: false });
    }
  }

  private focusFirstChoice(): void {
    this.host.nativeElement
      .querySelector<HTMLElement>('input[type="radio"], [data-drivers-state]')
      ?.focus();
  }
}

/**
 * Chauffeur proposé : disponible et actif. Le serveur filtre déjà sur la disponibilité demandée ;
 * le client écarte par prudence tout élément qui ne la porterait pas. Aucun autre critère, et
 * jamais la note (ADR 0033).
 */
function isAssignable(driver: Driver): boolean {
  return driver.availability === 'AVAILABLE' && driver.enabled !== false;
}
