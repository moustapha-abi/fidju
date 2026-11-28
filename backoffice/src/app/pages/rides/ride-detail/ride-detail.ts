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

import { ApiError, toApiError } from '../../../api/problem';
import { RideApi } from '../../../api/ride-api.service';
import { Ride } from '../../../api/ride.models';
import { AuthService } from '../../../auth/auth.service';
import { ErrorAlert } from '../../../shared/error-alert';
import { focusErrorAlertIn } from '../../../shared/error-focus';
import { DakarDateTimePipe, IntegerPipe } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import {
  exactXof,
  rideCancelledByKey,
  rideDriverName,
  rideOriginKey,
  ridePaymentMethodKey,
  isRideAnonymized,
  ridePlaceLabel,
  rideStatusKey,
} from '../ride-format';
import { RideHistory } from './ride-history';
import { RidePayments } from './ride-payments';

type DetailState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly ride: Ride }
  | { readonly kind: 'error'; readonly error: ApiError };

/** Étapes de la course, dans l'ordre du cycle, avec leur horodatage dans le schéma `Ride`. */
const STEPS = [
  { field: 'createdAt', key: 'rides.detail.steps.createdAt' },
  { field: 'acceptedAt', key: 'rides.detail.steps.acceptedAt' },
  { field: 'arrivedAt', key: 'rides.detail.steps.arrivedAt' },
  { field: 'startedAt', key: 'rides.detail.steps.startedAt' },
  { field: 'completedAt', key: 'rides.detail.steps.completedAt' },
  { field: 'paidAt', key: 'rides.detail.steps.paidAt' },
  { field: 'cancelledAt', key: 'rides.detail.steps.cancelledAt' },
] as const satisfies readonly { field: keyof Ride; key: string }[];

/**
 * Détail d'une course (L1-RID-04, partie 3 ; décision du product owner titulaire du 2 novembre
 * 2026) : la course est relue par son identifiant (`getRide`) à l'ouverture du volet, pour montrer
 * son état à jour, quelle que soit la ligne de la liste.
 *
 * Affiche ce que le contrat sert au back-office et qui sert à l'exploitation : statut, origine,
 * étapes horodatées (fuseau `Africa/Dakar`), départ et destination (libellés, jamais de
 * coordonnées), chauffeur et véhicule, montants en FCFA entiers et mode de paiement prévu. Ni la
 * note du chauffeur (ADR 0033), ni le client : la liste le montre déjà.
 *
 * Pour une course annulée, le bloc « Annulation » donne le motif, le rôle de l'auteur (jamais son
 * identifiant), le statut au moment de l'annulation et l'heure. Le motif est un texte libre : il
 * n'est rendu que par l'interpolation d'Angular (jamais `innerHTML`) et n'est jamais journalisé.
 *
 * Erreurs : message choisi par le statut, sans texte reçu du serveur ; réessai sauf refus 403 ou
 * course introuvable (404), reconnexion après un 401. Le volet se ferme toujours par « Fermer ».
 *
 * Sous le récapitulatif du paiement, la section « Paiements » (`RidePayments`) liste les tentatives
 * de paiement de la course (`listRidePayments`) ; son échec reste dans sa section.
 *
 * Sous les étapes, la section « Historique » (`RideHistory`) liste les transitions de la course
 * (`listRideEvents`), lues une fois la course affichée ; son échec reste dans sa section.
 */
@Component({
  selector: 'fj-ride-detail',
  imports: [TranslatePipe, ErrorAlert, DakarDateTimePipe, IntegerPipe, RidePayments, RideHistory],
  templateUrl: './ride-detail.html',
  styleUrl: './ride-detail.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RideDetail implements OnInit {
  /** Identifiant de la course ouverte depuis la liste. */
  readonly rideId = input.required<string>();

  private readonly rideApi = inject(RideApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private request?: Subscription;

  protected readonly steps = STEPS;
  protected readonly statusKey = rideStatusKey;
  protected readonly originKey = rideOriginKey;
  protected readonly paymentMethodKey = ridePaymentMethodKey;
  protected readonly cancelledByKey = rideCancelledByKey;
  protected readonly placeLabel = ridePlaceLabel;
  protected readonly anonymized = isRideAnonymized;
  protected readonly driverName = rideDriverName;
  protected readonly xof = exactXof;

  protected readonly state = signal<DetailState>({ kind: 'loading' });
  /** Zone d'annonce du volet : chargement, puis détail affiché. */
  protected readonly announcement = new LiveMessage<string>();

  private readonly panel = viewChild.required<ElementRef<HTMLElement>>('panel');

  constructor() {
    // À l'ouverture, le focus va au détail, qui reste en place quel que soit l'état.
    afterNextRender(() => this.panel().nativeElement.focus());
    inject(DestroyRef).onDestroy(() => {
      this.announcement.cancel();
      this.request?.unsubscribe();
    });
  }

  ngOnInit(): void {
    this.load();
  }

  /** Lecture de la course (aussi « Réessayer ») ; le focus revient au détail. */
  protected retry(): void {
    this.load();
    afterNextRender(() => this.panel().nativeElement.focus(), { injector: this.injector });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Message de l'échec : une course introuvable a son propre message. */
  protected errorOverride(error: ApiError): string | null {
    return error.status === 404 ? 'rides.detail.notFound' : null;
  }

  /** Réessayer a un sens après une coupure, une erreur du serveur ou un refus passager. */
  protected canRetry(error: ApiError): boolean {
    return error.status !== 401 && error.status !== 403 && error.status !== 404;
  }

  private load(): void {
    this.request?.unsubscribe();
    this.state.set({ kind: 'loading' });
    this.announcement.set('rides.detail.loading');
    this.request = this.rideApi.getRide(this.rideId()).subscribe({
      next: (ride) => {
        this.state.set({ kind: 'loaded', ride });
        this.announcement.set('rides.detail.loaded');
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
}
