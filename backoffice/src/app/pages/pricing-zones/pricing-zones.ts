import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  OnInit,
  signal,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { PricingApi } from '../../api/pricing-api.service';
import { Actor, ACTOR_ROLES, Fare, FareRecord, isExactAmount } from '../../api/pricing.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { DakarDateTimePipe, IntegerPipe } from '../../shared/format.pipes';
import { FareAmountPipe } from './fare-amount';
import { FareForm } from './fare-form';
import { ZonesSection } from './zones/zones-section';
import { BackHome } from '../../shared/back-home';

/** Rôles du contrat (`x-roles`) de `updateFare` et de `listFareHistory`. */
export const FARE_ADMIN_ROLES: readonly BackofficeRole[] = ['ADMIN'];

/** Taille d'une page de l'historique (`limit`, de 1 à 100 dans le contrat). */
export const FARE_HISTORY_PAGE_SIZE = 20;

type FareState =
  | { readonly kind: 'loading' }
  | { readonly kind: 'loaded'; readonly fare: Fare }
  | { readonly kind: 'error'; readonly error: ApiError };

interface HistoryState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly FareRecord[];
  readonly nextCursor: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
  /**
   * Première page relue alors que des lignes sont affichées (après un enregistrement) :
   * « Afficher plus » reste inactif, car le curseur affiché appartient à l'ancien chargement.
   */
  readonly reloading: boolean;
}

const EMPTY_HISTORY: HistoryState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
  reloading: false,
};

/**
 * « Tarifs et zones » (L1-PRC-01, partie back-office ; ADR 0007) : tarif unique en vigueur pour
 * tous les rôles du back-office ; modification et historique pour l'administrateur seulement.
 * Les zones (L1-TRK-03) ont leur propre composant, `ZonesSection`.
 */
@Component({
  selector: 'fj-pricing-zones',
  imports: [
    BackHome,
    TranslatePipe,
    DakarDateTimePipe,
    FareAmountPipe,
    Drawer,
    ErrorAlert,
    FareForm,
    ZonesSection,
  ],
  templateUrl: './pricing-zones.html',
  styleUrl: './pricing-zones.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PricingZones implements OnInit {
  private readonly api = inject(PricingApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private fareRequest?: Subscription;
  private historyRequest?: Subscription;

  protected readonly isAdmin = computed(() => this.auth.hasAnyRole(FARE_ADMIN_ROLES));

  protected readonly fare = signal<FareState>({ kind: 'loading' });
  protected readonly history = signal<HistoryState>(EMPTY_HISTORY);
  protected readonly editing = signal(false);
  /** Enregistrement du nouveau tarif en cours : le volet ne peut pas être fermé. */
  protected readonly saving = signal(false);
  /**
   * Un envoi du volet ouvert a échoué sans issue connue : le tarif a pu changer côté serveur,
   * la page est relue à la fermeture du volet.
   */
  protected outcomeUnknown = false;
  /** Dernière modification réussie, annoncée par la zone d'état de la page. */
  protected readonly notice = signal<{ key: string; params: Record<string, string> } | null>(null);

  protected readonly currentFare = computed(() => {
    const state = this.fare();
    return state.kind === 'loaded' ? state.fare : null;
  });
  protected readonly fareError = computed(() => {
    const state = this.fare();
    return state.kind === 'error' ? state.error : null;
  });

  protected readonly errorKey = errorMessageKey;
  protected readonly isExact = isExactAmount;

  ngOnInit(): void {
    this.loadFare();
    if (this.isAdmin()) {
      this.loadHistory();
    }
  }

  protected loadFare(): void {
    if (this.fare().kind !== 'loaded') {
      this.fare.set({ kind: 'loading' });
    }
    this.fareRequest?.unsubscribe();
    this.fareRequest = this.api.getCurrentFare().subscribe({
      next: (fare) => this.fare.set({ kind: 'loaded', fare }),
      error: (failure: unknown) => this.fare.set({ kind: 'error', error: toApiError(failure) }),
    });
  }

  /**
   * Première page de l'historique ; au rechargement, le tableau reste affiché, sans « Afficher
   * plus » actif jusqu'à la réponse. Toute requête de l'historique encore en cours (« Afficher
   * plus ») est abandonnée : ses lignes ne sont jamais ajoutées à la nouvelle liste.
   */
  protected loadHistory(): void {
    const current = this.history();
    this.history.set(
      current.kind === 'loaded'
        ? { ...current, error: null, loadingMore: false, reloading: true }
        : { ...EMPTY_HISTORY },
    );
    this.historyRequest?.unsubscribe();
    this.historyRequest = this.api.listFareHistory({ limit: FARE_HISTORY_PAGE_SIZE }).subscribe({
      next: (page) =>
        this.history.set({
          kind: 'loaded',
          items: page.items,
          nextCursor: page.nextCursor,
          error: null,
          retry: 'first',
          loadingMore: false,
          reloading: false,
        }),
      error: (failure: unknown) => {
        const error = toApiError(failure);
        const state = this.history();
        this.history.set(
          state.kind === 'loaded'
            ? { ...state, error, retry: 'first', reloading: false }
            : { ...EMPTY_HISTORY, kind: 'error', error },
        );
      },
    });
  }

  /** Page suivante (curseur `nextCursor`), ajoutée sous les lignes déjà affichées. */
  protected loadMore(): void {
    const state = this.history();
    if (state.kind !== 'loaded' || !state.nextCursor || state.loadingMore || state.reloading) {
      return;
    }
    const cursor = state.nextCursor;
    this.history.set({ ...state, error: null, loadingMore: true });
    this.historyRequest?.unsubscribe();
    this.historyRequest = this.api
      .listFareHistory({ cursor, limit: FARE_HISTORY_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.history();
          this.history.set({
            ...latest,
            items: [...latest.items, ...page.items],
            nextCursor: page.nextCursor,
            loadingMore: false,
          });
        },
        error: (failure: unknown) =>
          this.history.set({
            ...this.history(),
            error: toApiError(failure),
            retry: 'more',
            loadingMore: false,
          }),
      });
  }

  /** Nouvel essai de la requête de l'historique qui a échoué. */
  protected retryHistory(): void {
    if (this.history().retry === 'more') {
      this.loadMore();
    } else {
      this.loadHistory();
    }
  }

  protected openEditor(): void {
    this.notice.set(null);
    this.saving.set(false);
    this.outcomeUnknown = false;
    this.editing.set(true);
  }

  /**
   * Fermeture refusée pendant l'enregistrement : sa réponse doit encore recharger la page. Après
   * un échec d'issue inconnue, tarif et historique sont relus, car le serveur a pu enregistrer.
   */
  protected closeEditor(): void {
    if (this.saving()) {
      return;
    }
    this.editing.set(false);
    if (this.outcomeUnknown) {
      this.outcomeUnknown = false;
      this.refresh();
    }
  }

  /** Nouveau tarif enregistré : tarif en vigueur et historique relus auprès du serveur. */
  protected fareSaved(record: FareRecord): void {
    this.saving.set(false);
    this.outcomeUnknown = false;
    this.editing.set(false);
    this.fare.set({ kind: 'loaded', fare: record });
    // Montant de la réponse annoncé seulement s'il est exact (voir `isExactAmount`).
    this.notice.set(
      isExactAmount(record.priceXof)
        ? {
            key: 'pricing.notice.updated',
            params: { amount: new IntegerPipe().transform(record.priceXof) },
          }
        : { key: 'pricing.notice.updatedUnavailable', params: {} },
    );
    this.loadFare();
    this.loadHistory();
  }

  /** Après un conflit, le tarif affiché (et dans la confirmation) est relu. */
  protected refresh(): void {
    this.loadFare();
    if (this.isAdmin()) {
      this.loadHistory();
    }
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /**
   * Auteur d'une version du tarif, d'après `Actor` seulement : nom affiché s'il est fourni, sinon
   * le rôle. Aucune autre donnée n'est recherchée.
   */
  protected authorName(actor: Actor): string | null {
    const name = typeof actor.displayName === 'string' ? actor.displayName.trim() : '';
    return name || null;
  }

  protected roleKey(actor: Actor): string {
    return ACTOR_ROLES.includes(actor.role)
      ? `pricing.actorRole.${actor.role}`
      : 'pricing.actorRole.unknown';
  }

  /** Erreur de l'historique sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }
}
