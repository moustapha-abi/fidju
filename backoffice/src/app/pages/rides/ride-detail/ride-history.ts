import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  afterNextRender,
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

  private readonly rideApi = inject(RideApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private request?: Subscription;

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
    inject(DestroyRef).onDestroy(() => {
      this.request?.unsubscribe();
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
