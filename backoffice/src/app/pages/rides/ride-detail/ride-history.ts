import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  afterNextRender,
  inject,
  Injector,
  input,
  OnInit,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { ApiError, toApiError } from '../../../api/problem';
import { RideApi } from '../../../api/ride-api.service';
import { RideEvent } from '../../../api/ride.models';
import { AuthService } from '../../../auth/auth.service';
import { BackHome } from '../../../shared/back-home';
import { BusyButton } from '../../../shared/busy-button';
import { ErrorAlert } from '../../../shared/error-alert';
import { DakarDateTimePipe } from '../../../shared/format.pipes';
import { LiveMessage } from '../../../shared/live-message';
import {
  RIDE_HISTORY_ROLES,
  rideHistoryAuthorName,
  rideHistoryRoleKey,
  rideStatusKey,
} from '../ride-format';

/** Taille d'une page de l'historique (`limit`, de 1 à 100 dans le contrat ; 20 par défaut). */
export const RIDE_HISTORY_PAGE_SIZE = 20;

interface HistoryState {
  readonly kind: 'loading' | 'loaded' | 'error';
  /** Événements affichés, par `sequence` croissant. */
  readonly items: readonly RideEvent[];
  readonly nextCursor: string | null;
  /** Échec de la première page ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
}

const INITIAL: HistoryState = {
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

/**
 * Historique d'une course (L1-RID-04), dans son volet de détail : une ligne par transition lue par
 * `listRideEvents`, par `sequence` croissant, page par page (« Afficher plus » suit `nextCursor`).
 *
 * Chaque ligne donne l'heure de l'action (`occurredAt`, à l'heure de Dakar), le statut précédent
 * et le nouveau statut (pour la création, le seul statut atteint) et l'auteur : nom affiché s'il
 * est fourni, sinon le rôle ; « Système » pour une action du système.
 *
 * Minimisation : ni `position` (position GPS), ni `actor.userId`, ni `recordedAt` ne sont
 * affichés ; le motif (`reason`) non plus : celui d'une annulation reste dans le bloc
 * « Annulation » du détail. Le nom d'un passager n'est pas affiché (le volet ne montre pas le
 * client). Tout texte reçu est rendu par l'interpolation d'Angular, jamais `innerHTML`.
 *
 * Un échec de l'historique reste dans cette section : le reste du volet est déjà affiché. Le
 * message s'annonce de lui-même (`role="alert"`, une seule annonce), sans prendre le focus.
 */
@Component({
  selector: 'fj-ride-history',
  imports: [BackHome, TranslatePipe, ErrorAlert, DakarDateTimePipe, BusyButton],
  templateUrl: './ride-history.html',
  // Sections, titres et états communs avec le détail de la course.
  styleUrls: ['./ride-detail.css', './ride-history.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RideHistory implements OnInit {
  /** Course affichée dans le volet. */
  readonly rideId = input.required<string>();
  /**
   * `version` de la course affichée : elle avance à chaque transition de statut, c'est-à-dire à
   * chaque événement du journal (`RideEvent.sequence`). Quand elle change, l'historique est relu
   * sans être effacé ; `null` : l'historique n'est lu qu'à l'ouverture.
   */
  readonly version = input<number | null>(null);

  private readonly rideApi = inject(RideApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private request?: Subscription;
  /** Relecture de la première page sans effacer l'historique (`version` avancée). */
  private silentRequest?: Subscription;
  /** La `version` a changé pendant une lecture : une relecture la suit. */
  private stale = false;
  /** Dernière `version` vue, `undefined` avant la première. */
  private lastVersion: number | null | undefined;

  protected readonly state = signal<HistoryState>(INITIAL);
  /** Zone d'annonce de la section : chargement, puis nombre de changements affichés. */
  protected readonly announcement = new LiveMessage<Notice>();

  /** Le compte lit l'historique (`x-roles` de `listRideEvents` au back-office). */
  protected readonly allowed = computed(() => this.auth.hasAnyRole(RIDE_HISTORY_ROLES));

  protected readonly statusKey = rideStatusKey;
  protected readonly roleKey = rideHistoryRoleKey;
  protected readonly authorName = rideHistoryAuthorName;

  private readonly moreButton = viewChild<ElementRef<HTMLButtonElement>>('moreButton');

  constructor() {
    // Première valeur : l'historique est lu à l'ouverture (`ngOnInit`). Une `version` plus
    // récente le fait relire.
    effect(() => {
      const version = this.version();
      untracked(() => {
        const first = this.lastVersion === undefined;
        const changed = version !== null && version !== this.lastVersion;
        this.lastVersion = version;
        if (!first && changed) {
          this.refresh();
        }
      });
    });
    inject(DestroyRef).onDestroy(() => {
      this.request?.unsubscribe();
      this.silentRequest?.unsubscribe();
      this.announcement.cancel();
    });
  }

  ngOnInit(): void {
    this.load();
  }

  protected countKey(count: number): string {
    return count === 1 ? 'rides.detail.history.countOne' : 'rides.detail.history.countMany';
  }

  /** Première page (aussi « Réessayer » après l'échec de la première page). */
  protected load(): void {
    this.request?.unsubscribe();
    this.silentRequest?.unsubscribe();
    this.silentRequest = undefined;
    this.stale = false;
    if (!this.allowed()) {
      return;
    }
    this.state.set(INITIAL);
    this.announcement.set({ key: 'rides.detail.history.loading' });
    this.request = this.rideApi
      .listRideEvents(this.rideId(), { limit: RIDE_HISTORY_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const items = merge([], page.items);
          this.state.set({ ...INITIAL, kind: 'loaded', items, nextCursor: page.nextCursor });
          this.announcement.set(this.summary(items.length));
          this.refreshIfStale();
        },
        error: (failure: unknown) => {
          // Les messages reçus du serveur ne sont jamais affichés tels quels.
          this.state.set({ ...INITIAL, kind: 'error', error: cleaned(failure) });
          // Le message d'erreur s'annonce de lui-même (`role="alert"`).
          this.announcement.set(null);
        },
      });
  }

  /** Page suivante (curseur `nextCursor`), ajoutée sous les changements déjà affichés. */
  protected loadMore(): void {
    const state = this.state();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore) {
      return;
    }
    const cursor = state.nextCursor;
    const firstNew = state.items.length;
    this.state.set({ ...state, error: null, loadingMore: true });
    this.announcement.set({ key: 'rides.detail.history.loadingMore' });
    // Une relecture en cours est abandonnée : elle est refaite après « Afficher plus ».
    if (this.silentRequest) {
      this.silentRequest.unsubscribe();
      this.silentRequest = undefined;
      this.stale = true;
    }
    this.request?.unsubscribe();
    this.request = this.rideApi
      .listRideEvents(this.rideId(), { cursor, limit: RIDE_HISTORY_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.state();
          const items = merge(latest.items, page.items);
          const buttonHadFocus = hasFocus(this.moreButton()?.nativeElement);
          this.state.set({ ...latest, items, nextCursor: page.nextCursor, loadingMore: false });
          this.announcement.set(this.summary(items.length));
          // Le bouton a disparu avec la dernière page : le focus va au premier changement ajouté.
          if (buttonHadFocus && !page.nextCursor) {
            this.focusItem(firstNew);
          }
          this.refreshIfStale();
        },
        error: (failure: unknown) => {
          this.state.set({
            ...this.state(),
            error: cleaned(failure),
            retry: 'more',
            loadingMore: false,
          });
          this.announcement.set(null);
        },
      });
  }

  /**
   * Relecture de la première page après un changement de `version`, sans effacer l'historique ni
   * l'annoncer (le changement de statut l'est déjà par le détail). Les événements reçus sont
   * fusionnés sans doublon (même `id`). Pendant une lecture, elle attend la fin de celle-ci. Un
   * refus 401 ou 403 remplace l'historique par le message d'erreur ; toute autre erreur laisse
   * l'historique affiché, la `version` suivante le relira.
   */
  private refresh(): void {
    const current = this.state();
    if (!this.allowed() || current.kind === 'error') {
      return;
    }
    if (current.kind === 'loading' || current.loadingMore || this.silentRequest) {
      this.stale = true;
      return;
    }
    this.silentRequest = this.rideApi
      .listRideEvents(this.rideId(), { limit: RIDE_HISTORY_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          this.silentRequest = undefined;
          const latest = this.state();
          if (latest.kind === 'loaded') {
            const items = merge(latest.items, page.items);
            // Plus d'une page déjà affichée : le curseur de « Afficher plus » reste celui de la
            // dernière page lue ; sinon celui de la première page, qui peut avoir une suite.
            const keepCursor =
              latest.nextCursor !== null && latest.items.length > page.items.length;
            this.state.set({
              ...latest,
              items,
              nextCursor: keepCursor ? latest.nextCursor : page.nextCursor,
            });
          }
          this.refreshIfStale();
        },
        error: (failure: unknown) => {
          this.silentRequest = undefined;
          const error = cleaned(failure);
          if (error.status === 401 || error.status === 403) {
            this.state.set({ ...INITIAL, kind: 'error', error });
            this.announcement.set(null);
            return;
          }
          this.refreshIfStale();
        },
      });
  }

  private refreshIfStale(): void {
    if (this.stale) {
      this.stale = false;
      this.refresh();
    }
  }

  protected retry(): void {
    if (this.state().retry === 'more') {
      this.loadMore();
    } else {
      this.load();
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Message de l'échec : un historique introuvable (404) a son propre message, neutre. */
  protected errorOverride(error: ApiError): string | null {
    return error.status === 404 ? 'rides.detail.history.notFound' : null;
  }

  /** Réessayer a un sens après une coupure ou une erreur du serveur. */
  protected canRetry(error: ApiError): boolean {
    return error.status !== 401 && error.status !== 403 && error.status !== 404;
  }

  private summary(count: number): Notice {
    if (count === 0) {
      return { key: 'rides.detail.history.empty' };
    }
    return { key: this.countKey(count), params: { count: String(count) } };
  }

  private focusItem(index: number): void {
    afterNextRender(
      () =>
        this.host.nativeElement
          .querySelectorAll<HTMLElement>('[data-ride-event]')
          .item(index)
          ?.focus(),
      { injector: this.injector },
    );
  }
}

/** Erreur sans les messages de champ reçus du serveur. */
function cleaned(failure: unknown): ApiError {
  return { ...toApiError(failure), fieldErrors: [] };
}

/**
 * Événements déjà affichés et page reçue, sans doublon (même `id`), par `sequence` croissant : le
 * serveur sert déjà cet ordre, le tri ne fait que le garantir.
 */
function merge(shown: readonly RideEvent[], page: readonly RideEvent[]): RideEvent[] {
  const seen = new Set(shown.map((event) => event.id));
  const merged = [...shown];
  for (const event of page) {
    if (!seen.has(event.id)) {
      seen.add(event.id);
      merged.push(event);
    }
  }
  return merged.sort((a, b) => a.sequence - b.sequence);
}

function hasFocus(element: HTMLElement | undefined): boolean {
  return !!element && element.ownerDocument.activeElement === element;
}
