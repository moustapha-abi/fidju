import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  output,
  signal,
  viewChild,
} from '@angular/core';
import {
  FormControl,
  NonNullableFormBuilder,
  ReactiveFormsModule,
  Validators,
} from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { IdempotencyKey } from '../../../api/idempotency';
import { PricingApi } from '../../../api/pricing-api.service';
import { PriceEstimate, PriceEstimateRequest } from '../../../api/pricing.models';
import { ApiError, isAccessDenied, toApiError } from '../../../api/problem';
import { RideApi } from '../../../api/ride-api.service';
import {
  Landmark,
  OPERATOR_RIDE_LIMITS,
  OperatorRideCreate,
  Place,
  Point,
  Ride,
} from '../../../api/ride.models';
import { Position } from '../../../api/zone.models';
import { AuthService } from '../../../auth/auth.service';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { focusErrorAlertIn } from '../../../shared/error-focus';
import { FieldMessage } from '../../../shared/field-message';
import { phoneDigits, phoneValidator, SENEGAL_PREFIX } from '../../../shared/phone';
import { DakarDateTimePipe, IntegerPipe } from '../../../shared/format.pipes';
import { exactXof } from '../ride-format';
import { LandmarkCatalog } from './landmark-catalog';
import { LandmarkPicker } from './landmark-picker';
import { PlaceRole } from './place-map-adapter';
import { PlaceMap } from './place-map';

/** Repris par les tests et par les écrans qui saisissent un numéro (`shared/phone`). */
export { phoneDigits, SENEGAL_PREFIX };

/** Coordonnées arrondies au millionième de degré (une dizaine de centimètres). */
function toPoint([lng, lat]: Position): Point {
  const round = (value: number) => Math.round(value * 1e6) / 1e6;
  return { lat: round(lat), lng: round(lng) };
}

/** Échec après lequel le serveur a pu créer la course (ou le fait encore). */
function isOutcomeUnknown(error: ApiError): boolean {
  return (
    error.status === 0 ||
    error.status >= 500 ||
    error.status === 429 ||
    error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
  );
}

/** Annonce de la zone `aria-live` du formulaire : clé de `fr.json` et paramètres. */
interface Announcement {
  readonly key: string;
  readonly params?: Record<string, unknown>;
}

/**
 * « Nouvelle course » (L1-RID-02, parties 3 et 4b) : course saisie par l'opérateur pour un client
 * qui appelle. Deux temps : « Afficher le tarif » demande une estimation (`createPriceEstimate`)
 * pour le départ et la destination, puis « Créer la course » envoie `createOperatorRide` avec
 * l'identifiant de cette estimation. Déplacer un point efface le tarif.
 *
 * Chaque lieu se place sur la carte, ou se choisit parmi les repères locaux (`listLandmarks`,
 * partie 4b) : le repère choisi place le point sur la carte, remplit le libellé avec son nom et
 * son identifiant part dans `landmarkId` (schéma `Place`). Un clic sur la carte pour ce lieu
 * retire le repère ; modifier le libellé le garde (le point reste celui du repère).
 *
 * Chaque requête porte une `Idempotency-Key` (constat 10 de la conformité) : la même à chaque
 * renvoi du même corps après une coupure, une nouvelle dès que la saisie change.
 *
 * Le numéro du client est une donnée personnelle : il n'est ni journalisé ni gardé dans le
 * stockage du navigateur, et aucun message du serveur n'est recopié à l'écran (il pourrait le
 * contenir) : seul le champ refusé est signalé.
 */
@Component({
  selector: 'fj-new-ride-form',
  imports: [
    ReactiveFormsModule,
    TranslatePipe,
    FieldMessage,
    ErrorAlert,
    BusyButton,
    IntegerPipe,
    DakarDateTimePipe,
    PlaceMap,
    LandmarkPicker,
  ],
  providers: [LandmarkCatalog],
  templateUrl: './new-ride-form.html',
  styleUrl: './new-ride-form.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class NewRideForm {
  readonly saved = output<Ride>();
  readonly cancelled = output<void>();
  /** Création en cours : le parent empêche la fermeture du volet. */
  readonly busy = output<boolean>();
  /** Échec dont l'issue est inconnue : la course a pu être créée ; le parent relit la liste. */
  readonly uncertain = output<void>();
  /**
   * Refus d'accès (401 ou 403) d'une requête du volet : le parent ferme le volet et efface les
   * données de l'écran ; la saisie n'est jamais renvoyée.
   */
  readonly denied = output<ApiError>();

  private readonly pricingApi = inject(PricingApi);
  private readonly rideApi = inject(RideApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly estimateKey = new IdempotencyKey();
  private readonly rideKey = new IdempotencyKey();
  private estimateRequest?: Subscription;

  protected readonly roles: readonly PlaceRole[] = ['pickup', 'dropoff'];
  protected readonly limits = OPERATOR_RIDE_LIMITS;
  protected readonly prefix = SENEGAL_PREFIX;

  protected readonly form = inject(NonNullableFormBuilder).group({
    customerPhone: ['', [Validators.required, phoneValidator]],
    customerName: ['', [Validators.maxLength(OPERATOR_RIDE_LIMITS.customerNameMax)]],
    pickupLabel: ['', [Validators.maxLength(OPERATOR_RIDE_LIMITS.placeLabelMax)]],
    dropoffLabel: ['', [Validators.maxLength(OPERATOR_RIDE_LIMITS.placeLabelMax)]],
    pickupPoint: new FormControl<Position | null>(null, Validators.required),
    dropoffPoint: new FormControl<Position | null>(null, Validators.required),
  });

  /** Lieu placé par un clic ou par « Placer au centre de la carte ». */
  protected readonly target = signal<PlaceRole>('pickup');
  protected readonly points = signal<{ pickup: Position | null; dropoff: Position | null }>({
    pickup: null,
    dropoff: null,
  });

  /** Repère choisi pour chaque lieu, `null` si le point a été placé sur la carte. */
  protected readonly landmarks = signal<{ pickup: Landmark | null; dropoff: Landmark | null }>({
    pickup: null,
    dropoff: null,
  });
  /** Liste des repères ouverte (une seule à la fois). */
  protected readonly landmarkPanel = signal<PlaceRole | null>(null);

  protected readonly estimate = signal<PriceEstimate | null>(null);
  protected readonly estimating = signal(false);
  protected readonly saving = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  /** Refus du serveur qui porte sur le numéro (`INVALID_PHONE_NUMBER` ou champ `customerPhone`). */
  protected readonly phoneRefused = signal(false);
  protected readonly announcement = signal<Announcement | null>(null);

  /** Tarif de l'estimation, s'il est exact ; sinon l'écran n'affiche pas de montant. */
  protected readonly price = computed(() => {
    const current = this.estimate();
    return current ? exactXof(current.priceXof) : null;
  });
  protected readonly amountDue = computed(() => {
    const current = this.estimate();
    return current && current.discountXof > 0 ? exactXof(current.amountDueXof) : null;
  });

  /**
   * Création possible : une estimation dont le montant est exact. Sans montant affichable, la
   * course n'est jamais créée (l'opérateur ne peut pas annoncer le tarif au client) ; le bouton
   * reste « Afficher le tarif » et redemande une estimation.
   */
  protected readonly canCreate = computed(() => this.estimate() !== null && this.price() !== null);

  /**
   * Libellé du bouton principal : tarif à afficher, puis création de la course. Pendant une
   * requête, il reprend le texte annoncé au même moment (volet ou formulaire) : un seul libellé
   * par état, comme dans les autres volets depuis #145.
   */
  protected readonly submitKey = computed(() => {
    if (this.canCreate()) {
      return this.saving() ? 'common.saving' : 'rides.new.create';
    }
    return this.estimating() ? 'rides.new.announce.estimating' : 'rides.new.showPrice';
  });

  private readonly phoneInput = viewChild.required<ElementRef<HTMLInputElement>>('phoneInput');
  private readonly nameInput = viewChild.required<ElementRef<HTMLInputElement>>('nameInput');
  private readonly targetPickup = viewChild.required<ElementRef<HTMLInputElement>>('targetPickup');
  private readonly targetDropoff =
    viewChild.required<ElementRef<HTMLInputElement>>('targetDropoff');
  private readonly map = viewChild(PlaceMap);
  private readonly priceCard = viewChild<ElementRef<HTMLElement>>('priceCard');
  private readonly formActions = viewChild.required<ElementRef<HTMLElement>>('formActions');
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  constructor() {
    const controls = this.form.controls;
    // Le tarif vaut pour les points estimés : déplacer un point l'efface.
    controls.pickupPoint.valueChanges.subscribe(() => this.clearEstimate());
    controls.dropoffPoint.valueChanges.subscribe(() => this.clearEstimate());
    controls.customerPhone.valueChanges.subscribe(() => this.phoneRefused.set(false));
    inject(DestroyRef).onDestroy(() => this.estimateRequest?.unsubscribe());
    afterNextRender(() => this.phoneInput().nativeElement.focus());
  }

  protected setTarget(role: PlaceRole): void {
    this.target.set(role);
  }

  /** Clic sur la carte : le lieu choisi (départ ou destination) y est placé. */
  protected placeAt(position: Position): void {
    this.setPoint(this.target(), position, null);
  }

  /**
   * Repère choisi dans la liste : point placé (et montré sur la carte), libellé rempli avec le nom
   * du repère, identifiant gardé pour `landmarkId`.
   */
  protected chooseLandmark(role: PlaceRole, landmark: Landmark): void {
    const position: Position = [landmark.point.lng, landmark.point.lat];
    const label =
      role === 'pickup' ? this.form.controls.pickupLabel : this.form.controls.dropoffLabel;
    label.setValue(landmark.name.slice(0, OPERATOR_RIDE_LIMITS.placeLabelMax));
    label.markAsTouched();
    this.setPoint(role, position, landmark);
    this.map()?.reveal(this.points());
  }

  /** Placement au clavier : le lieu choisi va au centre de la carte (repère en croix). */
  protected placeAtCenter(): void {
    const center = this.map()?.center();
    if (center) {
      this.placeAt(center);
    }
  }

  private setPoint(role: PlaceRole, position: Position, landmark: Landmark | null): void {
    const hadEstimate = this.estimate() !== null;
    this.points.update((points) => ({ ...points, [role]: position }));
    this.landmarks.update((landmarks) => ({ ...landmarks, [role]: landmark }));
    this.pointControl(role).setValue(position);
    this.pointControl(role).markAsTouched();
    const cleared = hadEstimate ? 'Cleared' : '';
    this.announcement.set(
      landmark
        ? { key: `rides.new.announce.${role}Landmark${cleared}`, params: { name: landmark.name } }
        : { key: `rides.new.announce.${role}Placed${cleared}` },
    );
    // Après le départ, la destination reste à placer : elle devient le lieu choisi.
    if (role === 'pickup' && this.points().dropoff === null) {
      this.target.set('dropoff');
    }
  }

  protected submit(): void {
    if (this.saving() || this.estimating()) {
      return;
    }
    this.error.set(null);
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      this.focusFirstInvalid();
      return;
    }
    if (this.canCreate()) {
      this.create();
    } else {
      this.requestEstimate();
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private requestEstimate(): void {
    const { pickupPoint, dropoffPoint } = this.form.getRawValue();
    if (!pickupPoint || !dropoffPoint) {
      return;
    }
    const body: PriceEstimateRequest = {
      pickup: toPoint(pickupPoint),
      dropoff: toPoint(dropoffPoint),
    };
    this.estimating.set(true);
    this.announcement.set({ key: 'rides.new.announce.estimating' });
    this.estimateRequest = this.pricingApi
      .createPriceEstimate(body, this.estimateKey.for(body))
      .subscribe({
        next: (estimate) => {
          this.estimateKey.reset();
          this.estimating.set(false);
          this.estimate.set(estimate);
          this.revealPrice();
          const price = exactXof(estimate.priceXof);
          this.announcement.set(
            price === null
              ? { key: 'rides.new.announce.estimateUnavailable' }
              : {
                  key: 'rides.new.announce.estimate',
                  params: { amount: new IntegerPipe().transform(price) },
                },
          );
        },
        error: (failure: unknown) => {
          const error = toApiError(failure);
          this.estimateKey.afterFailure(error);
          this.estimating.set(false);
          this.announcement.set(null);
          if (isAccessDenied(error)) {
            this.denied.emit(error);
            return;
          }
          this.showError(error);
          // Le volet n'est pas « occupé » pendant l'estimation : le focus va ici au message.
          this.focusErrorAlert();
        },
      });
  }

  private create(): void {
    const estimate = this.estimate();
    if (!estimate || this.price() === null) {
      return;
    }
    const body = this.createBody(estimate);
    this.saving.set(true);
    this.busy.emit(true);
    this.announcement.set(null);
    this.rideApi.createOperatorRide(body, this.rideKey.for(body)).subscribe({
      next: (ride) => {
        this.rideKey.reset();
        this.saving.set(false);
        this.busy.emit(false);
        this.saved.emit(ride);
      },
      error: (failure: unknown) => {
        const error = toApiError(failure);
        this.rideKey.afterFailure(error);
        this.saving.set(false);
        this.busy.emit(false);
        if (isAccessDenied(error)) {
          this.denied.emit(error);
          return;
        }
        if (isOutcomeUnknown(error)) {
          this.uncertain.emit();
        }
        if (error.code === 'ESTIMATE_EXPIRED') {
          // Tarif caduc (fin de validité ou tarif modifié) : il faut l'afficher à nouveau.
          this.estimate.set(null);
        }
        this.showError(error);
      },
    });
  }

  /**
   * Message général selon le code ou le statut ; les messages de champ du serveur ne sont pas
   * affichés (ils pourraient reprendre le numéro du client). Un refus du numéro est signalé
   * sous son champ.
   */
  private showError(error: ApiError): void {
    const onPhone =
      error.code === 'INVALID_PHONE_NUMBER' ||
      error.fieldErrors.some((fieldError) => fieldError.field === 'customerPhone');
    this.phoneRefused.set(onPhone);
    this.error.set({ ...error, fieldErrors: [] });
  }

  private createBody(estimate: PriceEstimate): OperatorRideCreate {
    const value = this.form.getRawValue();
    const name = value.customerName.trim();
    return {
      priceEstimateId: estimate.id,
      customerPhone: `${SENEGAL_PREFIX}${phoneDigits(value.customerPhone)}`,
      ...(name ? { customerName: name } : {}),
      pickup: this.place(estimate.pickup, value.pickupLabel, this.landmarks().pickup),
      dropoff: this.place(estimate.dropoff, value.dropoffLabel, this.landmarks().dropoff),
    };
  }

  /**
   * Point de l'estimation (celui contrôlé par le serveur), libellé saisi s'il y en a un, et
   * identifiant du repère choisi, s'il y en a un (`Place.landmarkId`).
   */
  private place(point: Point, label: string, landmark: Landmark | null): Place {
    const text = label.trim();
    return {
      point,
      ...(text ? { label: text } : {}),
      ...(landmark ? { landmarkId: landmark.id } : {}),
    };
  }

  private clearEstimate(): void {
    this.estimateRequest?.unsubscribe();
    this.estimating.set(false);
    this.estimate.set(null);
    this.error.set(null);
  }

  private pointControl(role: PlaceRole): FormControl<Position | null> {
    return role === 'pickup' ? this.form.controls.pickupPoint : this.form.controls.dropoffPoint;
  }

  private focusFirstInvalid(): void {
    const controls = this.form.controls;
    const target = controls.customerPhone.invalid
      ? this.phoneInput()
      : controls.customerName.invalid
        ? this.nameInput()
        : null;
    if (target) {
      target.nativeElement.focus();
      return;
    }
    if (controls.pickupLabel.invalid || controls.dropoffLabel.invalid) {
      const id = controls.pickupLabel.invalid ? 'new-ride-pickup-label' : 'new-ride-dropoff-label';
      this.host.nativeElement.querySelector<HTMLElement>(`#${id}`)?.focus();
      return;
    }
    // Point manquant : le lieu à placer devient le lieu choisi, et le focus va sur son choix.
    const role: PlaceRole = controls.pickupPoint.invalid ? 'pickup' : 'dropoff';
    this.target.set(role);
    (role === 'pickup' ? this.targetPickup() : this.targetDropoff()).nativeElement.focus();
  }

  /**
   * Tarif affiché : l'encart du prix et les boutons sont sous la carte, souvent hors de la vue
   * du volet. Ils y sont ramenés (constat 6 du design), sans déplacer le focus, resté sur le
   * bouton principal. `nearest` ne fait rien s'ils sont déjà visibles.
   */
  private revealPrice(): void {
    afterNextRender(
      () => {
        for (const target of [this.priceCard(), this.formActions()]) {
          target?.nativeElement.scrollIntoView({ block: 'nearest' });
        }
      },
      { injector: this.injector },
    );
  }

  /**
   * Focus sur le message de l'échec, qui porte seul son annonce. Le message des repères en échec
   * (`role="alert"`, déjà annoncé) n'est jamais visé : le focus le relirait (anomalie #128).
   */
  private focusErrorAlert(): void {
    afterNextRender(() => focusErrorAlertIn(this.host.nativeElement)?.focus(), {
      injector: this.injector,
    });
  }
}
