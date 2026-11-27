import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  input,
  OnInit,
  signal,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DispatchApi } from '../../api/dispatch-api.service';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { LiveMessage } from '../../shared/live-message';
import {
  UNASSIGNED_PAGE_SIZE,
  UNASSIGNED_REFRESH_SECONDS,
  UNASSIGNED_RIDE_ROLES,
} from '../unassigned-rides/unassigned-rides';
import { waitingTime } from '../unassigned-rides/waiting-time';

/** Résumé lu : nombre de demandes de la première page, suite éventuelle, plus ancienne demande. */
interface Summary {
  readonly count: number;
  /** D'autres pages existent : le nombre est un minimum, les pages suivantes ne sont pas lues. */
  readonly more: boolean;
  /** Heure de la plus ancienne demande (`Ride.createdAt`), sans autre donnée de la course. */
  readonly oldestAt: string | null;
}

interface SummaryState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly summary: Summary | null;
  readonly error: ApiError | null;
}

/** Refus d'accès : la relecture s'arrête, comme dans l'écran « Demandes sans chauffeur ». */
function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

/**
 * Plus ancienne heure de demande de la page, sans compter sur l'ordre servi. Le contrat sert la file
 * « des plus anciennes aux plus récentes » (`listUnassignedRides`) : la plus ancienne demande de toute
 * la file est donc sur la première page, même quand d'autres pages existent (nombre « ou plus »).
 */
function oldestCreatedAt(items: readonly { createdAt: string }[]): string | null {
  let oldest: { at: string; time: number } | null = null;
  for (const item of items) {
    const time = new Date(item.createdAt).getTime();
    if (!Number.isNaN(time) && (oldest === null || time < oldest.time)) {
      oldest = { at: item.createdAt, time };
    }
  }
  return oldest?.at ?? null;
}

/**
 * Résumé « Demandes sans chauffeur » de la « Flotte en direct » (L1-DSP-02, maquette 5) : nombre de
 * demandes en attente, attente de la plus ancienne et lien vers l'écran « Demandes sans chauffeur »,
 * où se font le détail, l'attribution et l'annulation.
 *
 * Réservé aux rôles de `listUnassignedRides` (`UNASSIGNED_RIDE_ROLES`, l'opérateur seul) : l'écran
 * n'affiche ce composant qu'à ces rôles, qui sont aussi les seuls à lire l'API. Première page
 * seulement (`UNASSIGNED_PAGE_SIZE`) : si d'autres pages existent, le nombre est donné « ou plus »,
 * sans les parcourir. Relue toutes les `UNASSIGNED_REFRESH_SECONDS` secondes, sauf onglet masqué,
 * lecture en cours ou accès refusé (401, 403 : relecture arrêtée, mode « suspendu »).
 *
 * Minimisation : jamais de nom, de numéro, de lieu ni d'identifiant de client ou de course ; seules
 * les heures de demande sont lues. Une seule zone annoncée : le changement du nombre, jamais la
 * première lecture ni l'avance de l'attente ; l'échec s'annonce de lui-même (`role="alert"`).
 */
@Component({
  selector: 'fj-unassigned-summary',
  imports: [RouterLink, TranslatePipe],
  templateUrl: './unassigned-summary.html',
  styleUrl: './unassigned-summary.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class UnassignedSummary implements OnInit {
  private readonly dispatchApi = inject(DispatchApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly document = inject(DOCUMENT);
  private request?: Subscription;
  /** Lecture lancée par le minuteur : le résumé affiché n'est pas effacé pendant qu'elle court. */
  private silentRequest = false;

  /** Heure de référence de l'attente, avancée par l'écran. */
  readonly now = input.required<Date>();

  protected readonly errorKey = errorMessageKey;
  protected readonly state = signal<SummaryState>({ kind: 'loading', summary: null, error: null });
  /** Relecture arrêtée par un refus d'accès. */
  protected readonly refreshPaused = computed(() => isAccessRefusal(this.state().error));
  protected readonly announcement = new LiveMessage<{ key: string; params: { count: number } }>();

  /** Attente de la plus ancienne demande, d'après l'heure de référence. */
  protected readonly oldestWaiting = computed(() => {
    const at = this.state().summary?.oldestAt;
    return at ? waitingTime(at, this.now()) : null;
  });

  constructor() {
    const timer = setInterval(() => this.tick(), UNASSIGNED_REFRESH_SECONDS * 1000);
    inject(DestroyRef).onDestroy(() => {
      clearInterval(timer);
      this.announcement.cancel();
      this.request?.unsubscribe();
    });
  }

  ngOnInit(): void {
    // Défense en profondeur : sans le rôle, aucune lecture (l'écran n'affiche pas le composant).
    if (this.auth.hasAnyRole(UNASSIGNED_RIDE_ROLES)) {
      this.load();
    }
  }

  protected countKey(summary: Summary): string {
    if (summary.more) {
      return 'liveFleet.unassigned.countMore';
    }
    return summary.count === 1 ? 'liveFleet.unassigned.countOne' : 'liveFleet.unassigned.countMany';
  }

  /** Lecture de l'opérateur (ouverture, « Réessayer ») : le résumé est effacé pendant la lecture. */
  protected load(): void {
    this.silentRequest = false;
    this.state.set({ kind: 'loading', summary: null, error: null });
    this.read(false);
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  private tick(): void {
    const current = this.state();
    if (
      current.kind === 'loading' ||
      isAccessRefusal(current.error) ||
      this.silentRequest ||
      this.document.visibilityState === 'hidden' ||
      !this.auth.hasAnyRole(UNASSIGNED_RIDE_ROLES)
    ) {
      return;
    }
    this.silentRequest = true;
    this.read(true);
  }

  private read(silent: boolean): void {
    this.request?.unsubscribe();
    this.request = this.dispatchApi.listUnassignedRides({ limit: UNASSIGNED_PAGE_SIZE }).subscribe({
      next: (page) => {
        this.silentRequest = false;
        const before = this.state().summary;
        const summary: Summary = {
          count: page.items.length,
          more: page.nextCursor !== null,
          oldestAt: oldestCreatedAt(page.items),
        };
        this.state.set({ kind: 'loaded', summary, error: null });
        if (before && (before.count !== summary.count || before.more !== summary.more)) {
          this.announcement.set({
            key: this.changedKey(summary),
            params: { count: summary.count },
          });
        }
      },
      error: (failure: unknown) => {
        this.silentRequest = false;
        const error = toApiError(failure);
        if (silent && !isAccessRefusal(error)) {
          // Le dernier résumé lu reste affiché ; le tour suivant réessaie.
          return;
        }
        this.state.set({ kind: 'error', summary: null, error });
      },
    });
  }

  private changedKey(summary: Summary): string {
    if (summary.more) {
      return 'liveFleet.unassigned.announce.changedMore';
    }
    if (summary.count === 0) {
      return 'liveFleet.unassigned.announce.changedNone';
    }
    return summary.count === 1
      ? 'liveFleet.unassigned.announce.changedOne'
      : 'liveFleet.unassigned.announce.changedMany';
  }
}
