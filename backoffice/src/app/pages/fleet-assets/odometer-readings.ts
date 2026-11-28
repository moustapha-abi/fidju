import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { FleetApi } from '../../api/fleet-api.service';
import {
  Actor,
  ODOMETER_READING_SOURCES,
  OdometerReading,
  OdometerReadingCorrection,
  Vehicle,
} from '../../api/fleet.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole, isBackofficeRole } from '../../auth/roles';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { DakarDateTimePipe, formatDakarDateTime, IntegerPipe } from '../../shared/format.pipes';
import { OdometerCorrectionForm } from './odometer-correction-form';
import { OdometerReadingForm } from './odometer-reading-form';
import { BackHome } from '../../shared/back-home';

/** `x-roles` de `listOdometerReadings` et de `recordOdometerReading`. */
export const ODOMETER_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER', 'ADMIN'];
/** `x-roles` de `correctOdometerReading` : gestionnaire de flotte seul (L1-FLT-02). */
export const ODOMETER_CORRECT_ROLES: readonly BackofficeRole[] = ['FLEET_MANAGER'];
export const ODOMETER_PAGE_SIZE = 20;

interface ReadingsState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly OdometerReading[];
  readonly nextCursor: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  readonly loadingMore: boolean;
}

const INITIAL_READINGS: ReadingsState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
};

/** Volet ouvert : saisie d'un relevé ou correction d'un relevé valide. */
type Panel =
  | { readonly kind: 'record'; readonly vehicle: Vehicle }
  | { readonly kind: 'correction'; readonly vehicle: Vehicle; readonly reading: OdometerReading };

/** Dernière action réussie, annoncée par la zone d'état de la section. */
type Notice =
  | { readonly kind: 'recorded'; readonly km: number; readonly plate: string }
  | {
      readonly kind: 'corrected';
      readonly date: string;
      readonly plate: string;
      readonly oldKm: number;
      readonly newKm: number;
      readonly vehicleKm: number;
    };

/**
 * Relevés de kilométrage d'un véhicule (L1-FLT-02, partie 5b), section de « Véhicules et
 * tablettes » : historique du plus récent au plus ancien (tri du serveur), avec les relevés
 * invalidés par une correction (barrés, avec motif, auteur, heure et lien vers le relevé de
 * remplacement). Saisie d'un relevé manuel par le gestionnaire de flotte et l'administrateur ;
 * correction d'un relevé valide par le gestionnaire de flotte seul (`x-roles` du contrat). L'API
 * reste la seule garantie : l'interface ne fait que suivre les rôles.
 */
@Component({
  selector: 'fj-odometer-readings',
  imports: [
    BackHome,
    TranslatePipe,
    DakarDateTimePipe,
    IntegerPipe,
    Drawer,
    ErrorAlert,
    OdometerReadingForm,
    OdometerCorrectionForm,
  ],
  templateUrl: './odometer-readings.html',
  styleUrls: ['./fleet-assets.css', './odometer-readings.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OdometerReadings {
  /** Véhicules de l'écran : choix du véhicule et kilométrage actuel. */
  readonly vehicles = input<readonly Vehicle[]>([]);
  /** Un refus du serveur montre que la liste des véhicules n'est plus à jour. */
  readonly vehiclesStale = output<void>();
  /**
   * Relevé saisi ou corrigé : kilométrage du véhicule, échéances d'entretien et, après une
   * correction, kilométrage d'un entretien réalisé ont pu changer.
   */
  readonly changed = output<void>();

  private readonly api = inject(FleetApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  private readonly heading = viewChild<ElementRef<HTMLElement>>('heading');
  private request?: Subscription;
  /** Correction d'issue inconnue (coupure, erreur serveur) : liste relue à la fermeture. */
  private outcomeUnknown = false;
  /** Relevé qui reçoit le focus après la prochaine lecture de la liste. */
  private focusAfterLoad: string | null = null;

  protected readonly allowed = computed(() => this.auth.hasAnyRole(ODOMETER_ROLES));
  protected readonly canCorrect = computed(() => this.auth.hasAnyRole(ODOMETER_CORRECT_ROLES));
  protected readonly readings = signal<ReadingsState>(INITIAL_READINGS);
  protected readonly panel = signal<Panel | null>(null);
  /** Enregistrement du volet en cours : fermeture refusée (« Annuler », « Fermer », Échap). */
  protected readonly saving = signal(false);
  protected readonly notice = signal<Notice | null>(null);

  /** Véhicule choisi ; vide ou disparu de la liste : le premier véhicule. */
  private readonly selected = signal('');
  protected readonly vehicleId = computed(() => {
    const vehicles = this.vehicles();
    const selected = this.selected();
    return vehicles.some((vehicle) => vehicle.id === selected) ? selected : (vehicles[0]?.id ?? '');
  });
  protected readonly vehicle = computed(
    () => this.vehicles().find((item) => item.id === this.vehicleId()) ?? null,
  );

  private readonly readingsById = computed(
    () => new Map(this.readings().items.map((reading) => [reading.id, reading])),
  );

  protected readonly errorKey = errorMessageKey;

  constructor() {
    effect(() => {
      const vehicleId = this.vehicleId();
      const allowed = this.allowed();
      untracked(() => {
        if (allowed && vehicleId) {
          this.load();
        }
      });
    });
  }

  /**
   * Affiche les relevés d'un véhicule (bouton « Relevés » de la liste des véhicules) et place le
   * focus sur le titre de la section.
   */
  show(vehicleId: string): void {
    if (vehicleId !== this.vehicleId()) {
      this.notice.set(null);
      this.selected.set(vehicleId);
    } else {
      // Même véhicule : l'effet ne se relance pas, la liste est relue ici.
      this.refresh();
    }
    afterNextRender(() => this.heading()?.nativeElement.focus(), { injector: this.injector });
  }

  /**
   * Relit la première page du véhicule affiché, par exemple après un entretien enregistré, qui
   * ajoute un relevé d'origine « entretien ».
   */
  refresh(): void {
    if (this.allowed() && this.vehicleId()) {
      this.load();
    }
  }

  protected choose(vehicleId: string): void {
    this.notice.set(null);
    this.selected.set(vehicleId);
  }

  /**
   * Première page du véhicule choisi. Toute requête encore en cours est abandonnée : ses lignes
   * ne rejoignent jamais la nouvelle liste.
   */
  protected load(): void {
    const vehicleId = this.vehicleId();
    this.request?.unsubscribe();
    if (!vehicleId) {
      return;
    }
    this.readings.set({ ...INITIAL_READINGS });
    this.request = this.api
      .listOdometerReadings(vehicleId, { limit: ODOMETER_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          this.readings.set({
            ...INITIAL_READINGS,
            kind: 'loaded',
            items: page.items,
            nextCursor: page.nextCursor,
          });
          this.restorePendingFocus();
        },
        error: (failure: unknown) => {
          this.focusAfterLoad = null;
          this.readings.set({ ...INITIAL_READINGS, kind: 'error', error: toApiError(failure) });
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), ajoutée sous la liste. */
  protected loadMore(): void {
    const state = this.readings();
    const vehicleId = this.vehicleId();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore || !vehicleId) {
      return;
    }
    const cursor = state.nextCursor;
    this.readings.set({ ...state, error: null, loadingMore: true });
    this.request?.unsubscribe();
    this.request = this.api
      .listOdometerReadings(vehicleId, { cursor, limit: ODOMETER_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.readings();
          this.readings.set({
            ...latest,
            items: [...latest.items, ...page.items],
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
        },
        error: (failure: unknown) =>
          this.readings.set({
            ...this.readings(),
            error: toApiError(failure),
            retry: 'more',
            loadingMore: false,
          }),
      });
  }

  protected retry(): void {
    if (this.readings().retry === 'more') {
      this.loadMore();
    } else {
      this.load();
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  protected openRecord(): void {
    const vehicle = this.vehicle();
    if (!vehicle) {
      return;
    }
    this.open({ kind: 'record', vehicle });
  }

  protected openCorrection(reading: OdometerReading): void {
    const vehicle = this.vehicle();
    if (!vehicle || !this.canCorrect() || reading.status !== 'VALID') {
      return;
    }
    this.open({ kind: 'correction', vehicle, reading });
  }

  /**
   * Fermeture refusée pendant l'enregistrement : la réponse doit encore recharger la liste, et
   * une nouvelle saisie identique partirait avec une autre clé d'idempotence (doublon).
   */
  protected close(): void {
    if (this.saving()) {
      return;
    }
    this.panel.set(null);
    if (this.outcomeUnknown) {
      // La correction a pu être enregistrée : la liste et le kilométrage du véhicule sont relus.
      this.outcomeUnknown = false;
      this.load();
      this.changed.emit();
    }
  }

  protected uncertain(): void {
    this.outcomeUnknown = true;
  }

  /** Relevé ou véhicule changé entre-temps : liste et véhicules relus, volet laissé ouvert. */
  protected stale(): void {
    this.load();
    this.vehiclesStale.emit();
  }

  protected recorded(reading: OdometerReading): void {
    this.saving.set(false);
    this.panel.set(null);
    this.notice.set({
      kind: 'recorded',
      km: reading.odometerKm,
      plate: this.vehicle()?.plateNumber ?? '',
    });
    this.focusAfterLoad = reading.id;
    this.load();
    this.changed.emit();
  }

  /**
   * Correction enregistrée : la liste est relue (le relevé corrigé y apparaît invalidé, le
   * relevé de remplacement à côté), le focus va au relevé de remplacement, et l'écran relit le
   * kilométrage du véhicule et les échéances d'entretien.
   */
  protected corrected(result: OdometerReadingCorrection): void {
    this.saving.set(false);
    this.outcomeUnknown = false;
    this.panel.set(null);
    this.notice.set({
      kind: 'corrected',
      date: formatDakarDateTime(result.invalidatedReading.recordedAt),
      plate: this.vehicle()?.plateNumber ?? '',
      oldKm: result.invalidatedReading.odometerKm,
      newKm: result.replacementReading.odometerKm,
      vehicleKm: result.vehicleOdometerKm,
    });
    this.focusAfterLoad = result.replacementReading.id;
    this.load();
    this.changed.emit();
  }

  protected replacementOf(reading: OdometerReading): OdometerReading | null {
    const id = reading.invalidation?.replacementReadingId;
    return id ? (this.readingsById().get(id) ?? null) : null;
  }

  protected correctedBy(reading: OdometerReading): OdometerReading | null {
    const id = reading.correctsReadingId;
    return id ? (this.readingsById().get(id) ?? null) : null;
  }

  /** Clé du libellé de l'origine ; une origine inconnue du contrat a son propre libellé. */
  protected sourceKey(reading: OdometerReading): string {
    return ODOMETER_READING_SOURCES.includes(reading.source)
      ? `odometer.source.${reading.source}`
      : 'odometer.source.unknown';
  }

  protected isInvalidated(reading: OdometerReading): boolean {
    return reading.status === 'INVALIDATED';
  }

  /**
   * Rôle de l'auteur, en minuscule au milieu de la phrase « Par : … » (les libellés `roles.*`
   * servent d'intitulés) ; une action du système ou un rôle hors back-office à part.
   */
  protected roleKey(actor: Actor): string {
    if (actor.role === 'SYSTEM') {
      return 'odometer.reading.role.system';
    }
    return isBackofficeRole(actor.role)
      ? `odometer.reading.role.${actor.role}`
      : 'odometer.reading.role.otherRole';
  }

  /** Place le focus sur la ligne d'un relevé de la liste (relevé de remplacement ou invalidé). */
  protected focusReading(readingId: string): void {
    this.rowOf(readingId)?.focus();
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  private open(panel: Panel): void {
    this.notice.set(null);
    this.saving.set(false);
    this.outcomeUnknown = false;
    this.panel.set(panel);
  }

  private restorePendingFocus(): void {
    const pending = this.focusAfterLoad;
    this.focusAfterLoad = null;
    if (!pending) {
      return;
    }
    // Après la fermeture du volet, qui rend d'abord le focus au bouton qui l'a ouvert.
    afterNextRender(() => (this.rowOf(pending) ?? this.heading()?.nativeElement)?.focus(), {
      injector: this.injector,
    });
  }

  private rowOf(readingId: string): HTMLElement | null {
    return (
      Array.from(
        this.host.nativeElement.querySelectorAll<HTMLElement>('[data-odometer-reading]'),
      ).find((row) => row.dataset['odometerReading'] === readingId) ?? null
    );
  }
}
