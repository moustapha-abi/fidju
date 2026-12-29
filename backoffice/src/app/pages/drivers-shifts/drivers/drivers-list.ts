import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  OnInit,
  signal,
} from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable, Subscription } from 'rxjs';

import { DriverApi, DriverListQuery } from '../../../api/driver-api.service';
import { Driver, DriverAvailability } from '../../../api/driver.models';
import { PageInfo } from '../../../api/fleet.models';
import { ApiError, errorMessageKey, toApiError } from '../../../api/problem';
import { AuthService } from '../../../auth/auth.service';
import { BackofficeRole } from '../../../auth/roles';
import { ErrorAlert } from '../../../shared/error-alert';
import { formatDakarDateTime } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import { BackHome } from '../../../shared/back-home';
import { DRIVER_DOCUMENT_ROLES } from '../../driver-file/driver-file-format';

/** Rôles du contrat (`x-roles`) de `listDrivers`. */
export const DRIVER_READ_ROLES: readonly BackofficeRole[] = [
  'OPERATOR',
  'FLEET_MANAGER',
  'SUPPORT',
  'ADMIN',
];

/**
 * Rôles qui voient la note moyenne du chauffeur (ADR 0033, arbitrage du 31 octobre 2026) : le
 * serveur ne la renvoie qu'à eux. Pour l'opérateur et le support, ni colonne ni note.
 */
export const DRIVER_RATING_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];

/** Disponibilités du contrat (`DriverAvailability`), dans l'ordre du filtre. */
export const DRIVER_AVAILABILITIES: readonly DriverAvailability[] = [
  'AVAILABLE',
  'ON_RIDE',
  'OFF_DUTY',
];

/** Taille d'une page de chauffeurs (`limit`, de 1 à 100 dans le contrat). */
export const DRIVER_PAGE_SIZE = 20;

/** Ligne affichée : chauffeur, avec la note moyenne pour le gestionnaire et l'administrateur. */
type DriverRow = Driver & { readonly averageRating?: number | null };

interface DriversState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly DriverRow[];
  readonly nextCursor: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
}

const INITIAL_DRIVERS: DriversState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
};

interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/** Note au format de la charte : une décimale, virgule (« 4,8 »). Valeur affichée telle quelle. */
const RATING = new Intl.NumberFormat('fr-FR', {
  minimumFractionDigits: 1,
  maximumFractionDigits: 1,
});

/**
 * « Chauffeurs et services », partie chauffeurs (L1-DSP-02, partie 2c) : chauffeurs et leur
 * disponibilité, triés par nom par le serveur (`listDrivers`), filtrés au besoin sur la
 * disponibilité, page par page. Lecture seule.
 *
 * La note moyenne n'est montrée qu'au gestionnaire de flotte et à l'administrateur
 * (`DRIVER_RATING_ROLES`), telle que le serveur la renvoie ; elle ne sert jamais au tri. Le numéro
 * de téléphone du chauffeur n'est ni gardé ni affiché (le client d'API l'écarte).
 */
@Component({
  selector: 'fj-drivers-list',
  imports: [BackHome, TranslatePipe, ReactiveFormsModule, ErrorAlert, RouterLink],
  templateUrl: './drivers-list.html',
  styleUrls: ['../drivers-shifts.css', './drivers-list.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DriversList implements OnInit {
  private readonly driverApi = inject(DriverApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private request?: Subscription;

  protected readonly availabilities = DRIVER_AVAILABILITIES;

  protected readonly filters = inject(NonNullableFormBuilder).group({
    availability: '' as DriverAvailability | '',
  });

  /** Filtre de la liste affichée, repris par « Afficher plus ». */
  private applied: Pick<DriverListQuery, 'availability'> = {};
  protected readonly filtered = signal(false);

  protected readonly drivers = signal<DriversState>(INITIAL_DRIVERS);
  protected readonly readAt = signal<Date | null>(null);
  protected readonly announcement = new LiveMessage<Notice>();

  /** Note moyenne : gestionnaire de flotte et administrateur seulement (ADR 0033). */
  protected readonly showRating = computed(() => this.auth.hasAnyRole(DRIVER_RATING_ROLES));

  /** Dossier du chauffeur : gestionnaire de flotte et administrateur seulement (L1-DRV-03). */
  protected readonly showFile = computed(() => this.auth.hasAnyRole(DRIVER_DOCUMENT_ROLES));

  protected readonly errorKey = errorMessageKey;

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.request?.unsubscribe();
      this.announcement.cancel();
    });
  }

  ngOnInit(): void {
    this.load();
  }

  /**
   * Première page avec le filtre appliqué (« Actualiser » compris). Toute requête encore en cours
   * est abandonnée : ses lignes ne rejoignent jamais la nouvelle liste.
   */
  protected load(): void {
    this.drivers.set({ ...INITIAL_DRIVERS });
    this.announcement.set({ key: 'shifts.drivers.loading' });
    this.request?.unsubscribe();
    this.request = this.page({ ...this.applied, limit: DRIVER_PAGE_SIZE }).subscribe({
      next: (page) => {
        this.readAt.set(new Date());
        this.drivers.set({
          ...INITIAL_DRIVERS,
          kind: 'loaded',
          items: page.items,
          nextCursor: page.nextCursor,
        });
        this.announcement.set(this.summary(page.items.length));
      },
      error: (failure: unknown) => {
        this.drivers.set({ ...INITIAL_DRIVERS, kind: 'error', error: toApiError(failure) });
        // Le message d'erreur s'annonce de lui-même (`role="alert"`).
        this.announcement.set(null);
      },
    });
  }

  /** Page suivante (curseur `nextCursor`), avec le même filtre, ajoutée sous la liste. */
  protected loadMore(): void {
    const state = this.drivers();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    this.drivers.set({ ...state, error: null, loadingMore: true });
    this.request?.unsubscribe();
    this.request = this.page({ ...this.applied, cursor, limit: DRIVER_PAGE_SIZE }).subscribe({
      next: (page) => {
        const latest = this.drivers();
        const items = [...latest.items, ...page.items];
        this.drivers.set({
          ...latest,
          items,
          nextCursor: page.nextCursor,
          loadingMore: false,
        });
        this.announcement.set(this.summary(items.length));
      },
      error: (failure: unknown) =>
        this.drivers.set({
          ...this.drivers(),
          error: toApiError(failure),
          retry: 'more',
          loadingMore: false,
        }),
    });
  }

  protected retry(): void {
    if (this.drivers().retry === 'more') {
      this.loadMore();
    } else {
      this.load();
    }
  }

  protected applyFilters(): void {
    const { availability } = this.filters.getRawValue();
    this.applied = availability ? { availability } : {};
    this.filtered.set(availability !== '');
    this.load();
  }

  protected resetFilters(): void {
    this.filters.reset();
    this.applied = {};
    this.filtered.set(false);
    this.load();
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected availabilityKey(availability: string): string {
    return (DRIVER_AVAILABILITIES as readonly string[]).includes(availability)
      ? `shifts.drivers.availability.${availability}`
      : 'shifts.drivers.availability.unknown';
  }

  /** Classe de la pastille : `availability-unknown` pour toute valeur hors contrat. */
  protected availabilityClass(availability: string): string {
    return (DRIVER_AVAILABILITIES as readonly string[]).includes(availability)
      ? `availability-${availability}`
      : 'availability-unknown';
  }

  protected readAtKey(count: number): string {
    if (count === 0) {
      return 'shifts.drivers.readAtNone';
    }
    return count === 1 ? 'shifts.drivers.readAtOne' : 'shifts.drivers.readAtMany';
  }

  protected readAtText(): string {
    return formatDakarDateTime(this.readAt());
  }

  /**
   * Note reçue au format « 4,8 » (virgule, une décimale), ou `null` (moins de 5 notes, ou valeur
   * absente). La valeur est déjà au dixième (contrôlée par le client d'API) : rien n'est arrondi.
   */
  protected rating(row: DriverRow): string | null {
    const value = row.averageRating;
    return typeof value === 'number' ? RATING.format(value) : null;
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  /**
   * Une page de chauffeurs. Le gestionnaire et l'administrateur lisent la note ; pour les autres
   * rôles, le client d'API la retire de chaque élément, même si le serveur l'envoyait.
   */
  private page(query: DriverListQuery): Observable<PageInfo & { items: DriverRow[] }> {
    return this.showRating()
      ? this.driverApi.listDriversWithRating(query)
      : this.driverApi.listDrivers(query);
  }

  private summary(count: number): Notice {
    return {
      key: this.readAtKey(count),
      params: { count: String(count), at: this.readAtText() },
    };
  }
}
