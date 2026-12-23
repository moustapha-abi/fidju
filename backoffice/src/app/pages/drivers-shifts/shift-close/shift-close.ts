import { NgTemplateOutlet } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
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
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';

import { DriverApi } from '../../../api/driver-api.service';
import { PendingWaveRide, Shift, ShiftSummary } from '../../../api/driver.models';
import { IdempotencyKey } from '../../../api/idempotency';
import { ApiError, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BackHome } from '../../../shared/back-home';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { formatDakarDateTime, formatInteger, IntegerPipe } from '../../../shared/format.pipes';
import { formatPhoneNumber } from '../../../shared/phone';

/**
 * Étape du volet : saisie, confirmation, réussite, ou refus qui a son propre écran. Les autres
 * échecs (401, 404, 400, 5xx, requête encore en cours) restent à la confirmation, avec le message
 * commun du back-office.
 */
type Phase = 'edit' | 'confirm' | 'done' | 'already' | 'ride' | 'wave' | 'unknown' | 'forbidden';

/** Numéro du chauffeur : en cours de lecture, lu (`null` s'il n'est pas renseigné) ou non lu. */
type Phone =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly value: string | null }
  | { readonly kind: 'error' };

/** Les deux seuls contrôles du navigateur ; le serveur contrôle le kilométrage. */
type EntryError = 'empty' | 'notNumber';

/** Heure de Dakar (`10:42`) d'un instant, chaîne vide s'il est absent ou illisible. */
function dakarTime(instant: string | null | undefined): string {
  return formatDakarDateTime(instant).split(' · ')[1] ?? '';
}

/** Courses du refus `WAVE_PAYMENT_PENDING`, réduites aux champs du contrat, par échéance. */
function pendingRides(failure: unknown): PendingWaveRide[] {
  const body: unknown = failure instanceof HttpErrorResponse ? failure.error : null;
  const items = (body as { pendingWaveRides?: unknown } | null)?.pendingWaveRides;
  if (!Array.isArray(items)) {
    return [];
  }
  return (items as PendingWaveRide[])
    .filter((item) => typeof item?.rideId === 'string' && Number.isInteger(item.amountDueXof))
    .map(({ rideId, amountDueXof, mobilePaymentDeadlineAt }) => ({
      rideId,
      amountDueXof,
      mobilePaymentDeadlineAt,
    }))
    .sort((a, b) =>
      (a.mobilePaymentDeadlineAt ?? '').localeCompare(b.mobilePaymentDeadlineAt ?? ''),
    );
}

/**
 * Fermeture d'un service oublié par le gestionnaire de flotte (`closeShiftByManager`, ADR 0021,
 * maquette : proposition 64 de `docs/design/README.md`), en deux temps : saisie du kilométrage de
 * fin, puis relecture des effets, car un service fermé ne se rouvre pas.
 *
 * Une `Idempotency-Key` par saisie : la même après une réponse non reçue, une 5xx, une 429 ou une
 * requête encore en cours ; une nouvelle après un refus mémorisé ou si le kilométrage change.
 *
 * Le numéro du chauffeur est lu ici seulement, pour le joindre : il n'est ni journalisé, ni gardé
 * dans le stockage du navigateur, ni mis dans une URL.
 */
@Component({
  selector: 'fj-shift-close',
  imports: [
    NgTemplateOutlet,
    ReactiveFormsModule,
    RouterLink,
    TranslatePipe,
    BackHome,
    BusyButton,
    ErrorAlert,
    IntegerPipe,
  ],
  templateUrl: './shift-close.html',
  styleUrl: './shift-close.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ShiftClose implements OnInit {
  /** Service ouvert à fermer. */
  readonly shift = input.required<Shift>();
  readonly driverName = input.required<string>();
  /** Dernier relevé du tricycle dans la liste des véhicules, `null` s'il n'est pas connu. */
  readonly lastReadingKm = input<number | null>(null);
  /** La liste des véhicules n'a pas pu être lue. */
  readonly readingFailed = input(false);

  /** Envoi en cours : le volet ne se ferme pas. */
  readonly sending = output<boolean>();
  /** Service fermé : la réponse du serveur. */
  readonly closed = output<ShiftSummary>();
  /** Le service a pu changer côté serveur : la liste sera relue à la fermeture du volet. */
  readonly stale = output<void>();
  /** Retour à la liste demandé ; `refresh` la relit. */
  readonly leave = output<'list' | 'refresh'>();

  private readonly driverApi = inject(DriverApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);
  private readonly key = new IdempotencyKey();

  protected readonly form = inject(NonNullableFormBuilder).group({ endOdometerKm: '' });
  private readonly entry = toSignal(this.form.controls.endOdometerKm.valueChanges, {
    initialValue: '',
  });

  protected readonly phase = signal<Phase>('edit');
  protected readonly saving = signal(false);
  protected readonly entryError = signal<EntryError | null>(null);
  /** `422 ODOMETER_INVALID` reçu pour la valeur encore saisie. */
  protected readonly odometerRefused = signal(false);
  /** Échec montré avec le message commun. */
  protected readonly error = signal<ApiError | null>(null);
  protected readonly summary = signal<ShiftSummary | null>(null);
  protected readonly waveRides = signal<readonly PendingWaveRide[]>([]);
  protected readonly phone = signal<Phone>({ kind: 'loading' });

  protected readonly phoneText = computed(() => {
    const phone = this.phone();
    return phone.kind === 'loaded' ? formatPhoneNumber(phone.value) : '';
  });

  /** Kilométrage saisi. */
  protected readonly entered = computed(() => Number(this.entry().trim()));

  protected readonly sinceStart = computed(() => {
    const distance = this.entered() - this.shift().startOdometerKm;
    return distance >= 0 ? formatInteger(distance) : null;
  });

  /** Échéance la plus tardive des courses en attente, pour « au plus tard ». */
  protected readonly lastDeadline = computed(() =>
    dakarTime(this.waveRides().at(-1)?.mobilePaymentDeadlineAt),
  );

  protected readonly time = dakarTime;

  private readonly kmInput = viewChild<ElementRef<HTMLInputElement>>('kmInput');
  private readonly confirmHeading = viewChild<ElementRef<HTMLElement>>('confirmHeading');
  private readonly confirmButton = viewChild<ElementRef<HTMLButtonElement>>('confirmButton');
  private readonly handoverLink = viewChild<ElementRef<HTMLElement>>('handoverLink');

  constructor() {
    this.form.controls.endOdometerKm.valueChanges.subscribe(() => {
      this.entryError.set(null);
      this.odometerRefused.set(false);
    });
  }

  ngOnInit(): void {
    // Volet fermé avant la réponse : la lecture est abandonnée, pages suivantes comprises.
    this.driverApi
      .getDriverPhoneNumber(this.shift().driverId)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (value) => this.phone.set({ kind: 'loaded', value }),
        error: () => this.phone.set({ kind: 'error' }),
      });
  }

  /** Étape 1 : une valeur saisie, faite de chiffres seulement. */
  protected review(): void {
    const value = this.form.controls.endOdometerKm.value.trim();
    const failure = value === '' ? 'empty' : /^\d+$/.test(value) ? null : 'notNumber';
    this.entryError.set(failure);
    if (failure) {
      this.focus(this.kmInput);
      return;
    }
    this.error.set(null);
    this.odometerRefused.set(false);
    this.phase.set('confirm');
    this.focus(this.confirmHeading);
  }

  protected back(): void {
    this.error.set(null);
    this.phase.set('edit');
    this.focus(this.kmInput);
  }

  /** « Réessayer la fermeture » après un refus de course ou de paiement : retour à la relecture. */
  protected reviewAgain(): void {
    this.phase.set('confirm');
    this.focus(this.confirmHeading);
  }

  /** « Réessayer la fermeture » sans réponse : même demande, même clé, envoyée aussitôt. */
  protected resend(): void {
    this.phase.set('confirm');
    this.send();
    this.focus(this.confirmButton);
  }

  /** Étape 2 : envoi. */
  protected send(): void {
    if (this.saving() || this.phase() !== 'confirm') {
      return;
    }
    const shiftId = this.shift().id;
    const body = { endOdometerKm: this.entered() };
    this.saving.set(true);
    this.error.set(null);
    this.sending.emit(true);
    this.driverApi
      .closeShiftByManager(shiftId, body, this.key.for({ shiftId, ...body }))
      .subscribe({
        next: (summary) => {
          this.key.reset();
          this.summary.set(summary);
          this.saving.set(false);
          this.phase.set('done');
          this.closed.emit(summary);
          this.sending.emit(false);
          this.focus(this.handoverLink);
        },
        error: (failure: unknown) => this.failed(failure),
      });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private failed(failure: unknown): void {
    const error = toApiError(failure);
    this.key.afterFailure(error);
    this.saving.set(false);
    if (error.status === 0) {
      this.phase.set('unknown');
    } else if (error.status === 403) {
      this.phase.set('forbidden');
    } else if (error.code === 'NO_OPEN_SHIFT') {
      this.phase.set('already');
    } else if (error.code === 'RIDE_IN_PROGRESS') {
      this.phase.set('ride');
    } else if (error.code === 'WAVE_PAYMENT_PENDING') {
      this.waveRides.set(pendingRides(failure));
      this.phase.set('wave');
    } else if (error.code === 'ODOMETER_INVALID') {
      this.odometerRefused.set(true);
      this.phase.set('edit');
    } else {
      // Les messages de champ du serveur ne sont pas recopiés.
      this.error.set({ ...error, fieldErrors: [] });
    }
    if (error.status === 401 || error.status === 403) {
      this.phone.set({ kind: 'error' });
    }
    // Issue inconnue, service disparu ou déjà fermé : la liste affichée est dépassée.
    if (
      error.status === 0 ||
      error.status === 404 ||
      error.status >= 500 ||
      error.code === 'NO_OPEN_SHIFT' ||
      error.code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
    ) {
      this.stale.emit();
    }
    // Fin de l'envoi : le volet place le focus sur le message du refus.
    this.sending.emit(false);
  }

  private focus(target: () => ElementRef<HTMLElement> | undefined): void {
    afterNextRender(() => target()?.nativeElement.focus(), { injector: this.injector });
  }
}
