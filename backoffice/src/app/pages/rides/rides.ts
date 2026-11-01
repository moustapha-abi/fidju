import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  OnInit,
  signal,
} from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { RideApi, RideListQuery } from '../../api/ride-api.service';
import { Ride, RIDE_STATUSES, RideStatus } from '../../api/ride.models';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { DakarDateTimePipe, IntegerPipe } from '../../shared/format.pipes';
import { NewRideForm } from './new-ride/new-ride-form';
import { exactXof, formatPhoneNumber, rideOriginKey, rideStatusKey } from './ride-format';

/** Rôles du back-office dans le contrat (`x-roles`) de `listRides` : sans ADMIN. */
export const RIDE_READ_ROLES: readonly BackofficeRole[] = ['OPERATOR', 'FLEET_MANAGER', 'SUPPORT'];

/** Rôles du contrat (`x-roles`) de `createOperatorRide` : l'opérateur seul. */
export const RIDE_CREATE_ROLES: readonly BackofficeRole[] = ['OPERATOR'];

/** Taille d'une page de courses (`limit`, de 1 à 100 dans le contrat). */
export const RIDE_PAGE_SIZE = 20;

/** Filtres appliqués : paramètres de `listRides` sans curseur ni taille de page. */
type RideFilters = Pick<RideListQuery, 'status'>;

interface RidesState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly Ride[];
  readonly nextCursor: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
}

const INITIAL_RIDES: RidesState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
};

/**
 * « Courses » (L1-RID-03, partie 3) : toutes les courses, de la plus récente à la plus ancienne,
 * avec leur origine (hélée, opérateur, app), filtrées par statut et lues page par page. Lecture
 * seule. Pas de mise à jour en direct tant que le cœur ne diffuse pas les courses par WebSocket :
 * la liste se relit avec le bouton « Actualiser », qui affiche l'heure de la dernière lecture.
 *
 * Aucune coordonnée, aucune note du chauffeur (ADR 0033) ; le numéro du client n'est affiché que
 * si le serveur le sert au rôle connecté, et n'est jamais journalisé.
 *
 * L'opérateur crée ici une course pour un client qui appelle (L1-RID-02, partie 3) : volet
 * « Nouvelle course », puis liste relue sans filtre, la nouvelle course en tête.
 */
@Component({
  selector: 'fj-rides',
  imports: [
    TranslatePipe,
    ReactiveFormsModule,
    DakarDateTimePipe,
    IntegerPipe,
    ErrorAlert,
    Drawer,
    NewRideForm,
  ],
  templateUrl: './rides.html',
  styleUrl: './rides.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Rides implements OnInit {
  private readonly rideApi = inject(RideApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private ridesRequest?: Subscription;

  protected readonly statuses = RIDE_STATUSES;

  protected readonly filters = inject(NonNullableFormBuilder).group({
    status: '' as RideStatus | '',
  });

  /** Filtres de la liste affichée, repris par « Afficher plus » et « Actualiser ». */
  private applied: RideFilters = {};
  protected readonly filtered = signal(false);

  protected readonly rides = signal<RidesState>(INITIAL_RIDES);
  /** Heure de la dernière lecture réussie de la première page. */
  protected readonly readAt = signal<Date | null>(null);

  protected readonly canCreate = computed(() => this.auth.hasAnyRole(RIDE_CREATE_ROLES));
  /** Volet « Nouvelle course » ouvert. */
  protected readonly creating = signal(false);
  /** Création en cours : le volet ne peut pas être fermé. */
  protected readonly savingRide = signal(false);
  /**
   * Un envoi du volet ouvert a échoué sans issue connue : la course a pu être créée, la liste est
   * relue à la fermeture du volet.
   */
  protected outcomeUnknown = false;
  /** Dernière création réussie, annoncée par la zone d'état de la page. */
  protected readonly notice = signal<string | null>(null);

  protected readonly errorKey = errorMessageKey;
  protected readonly statusKey = rideStatusKey;
  protected readonly originKey = rideOriginKey;
  protected readonly phone = formatPhoneNumber;
  protected readonly xof = exactXof;

  ngOnInit(): void {
    this.loadRides();
  }

  /**
   * Première page avec les filtres appliqués (aussi « Actualiser »). Toute requête encore en cours
   * (« Afficher plus » compris) est abandonnée : ses lignes ne rejoignent jamais la nouvelle liste.
   */
  protected loadRides(): void {
    this.rides.set({ ...INITIAL_RIDES });
    this.ridesRequest?.unsubscribe();
    this.ridesRequest = this.rideApi
      .listRides({ ...this.applied, limit: RIDE_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          this.readAt.set(new Date());
          this.rides.set({
            ...INITIAL_RIDES,
            kind: 'loaded',
            items: page.items,
            nextCursor: page.nextCursor,
          });
        },
        error: (failure: unknown) =>
          this.rides.set({ ...INITIAL_RIDES, kind: 'error', error: toApiError(failure) }),
      });
  }

  /** Page suivante (curseur `nextCursor`), avec les mêmes filtres, ajoutée sous la liste. */
  protected loadMore(): void {
    const state = this.rides();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    this.rides.set({ ...state, error: null, loadingMore: true });
    this.ridesRequest?.unsubscribe();
    this.ridesRequest = this.rideApi
      .listRides({ ...this.applied, cursor, limit: RIDE_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.rides();
          this.rides.set({
            ...latest,
            items: [...latest.items, ...page.items],
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
        },
        error: (failure: unknown) =>
          this.rides.set({
            ...this.rides(),
            error: toApiError(failure),
            retry: 'more',
            loadingMore: false,
          }),
      });
  }

  protected retryRides(): void {
    if (this.rides().retry === 'more') {
      this.loadMore();
    } else {
      this.loadRides();
    }
  }

  protected applyFilters(): void {
    const { status } = this.filters.getRawValue();
    this.applied = status ? { status: [status] } : {};
    this.filtered.set(Object.keys(this.applied).length > 0);
    this.loadRides();
  }

  protected resetFilters(): void {
    this.filters.reset();
    this.applied = {};
    this.filtered.set(false);
    this.loadRides();
  }

  protected openCreate(): void {
    this.notice.set(null);
    this.savingRide.set(false);
    this.outcomeUnknown = false;
    this.creating.set(true);
  }

  /** Fermeture refusée pendant la création ; après un échec d'issue inconnue, liste relue. */
  protected closeCreate(): void {
    if (this.savingRide()) {
      return;
    }
    this.creating.set(false);
    if (this.outcomeUnknown) {
      this.outcomeUnknown = false;
      this.loadRides();
    }
  }

  /**
   * Course créée : volet fermé, filtre effacé (la course est `DEMANDEE` ou déjà `RECHERCHE`) et
   * liste relue, la nouvelle course en tête. Le numéro du client n'est pas repris dans l'annonce.
   */
  protected rideCreated(): void {
    this.savingRide.set(false);
    this.outcomeUnknown = false;
    this.creating.set(false);
    this.notice.set('rides.notice.created');
    this.filters.reset();
    this.applied = {};
    this.filtered.set(false);
    this.loadRides();
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Prénom et nom du chauffeur (le nom n'est servi qu'au back-office). */
  protected driverName(item: Ride): string {
    const driver = item.driver;
    if (!driver) {
      return '';
    }
    return [driver.firstName, driver.lastName].filter((part) => !!part).join(' ');
  }

  /** Libellé d'un lieu ; jamais ses coordonnées. */
  protected placeLabel(place: Ride['pickup'] | null | undefined): string {
    return place?.label?.trim() ?? '';
  }

  /** Résumé annoncé après une lecture : aucune, une ou plusieurs courses affichées. */
  protected readAtKey(count: number): string {
    if (count === 0) {
      return 'rides.readAtNone';
    }
    return count === 1 ? 'rides.readAtOne' : 'rides.readAtMany';
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }
}
