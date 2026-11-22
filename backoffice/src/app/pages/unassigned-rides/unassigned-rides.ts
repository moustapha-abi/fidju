import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  OnInit,
  signal,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { Router } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { DispatchApi } from '../../api/dispatch-api.service';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { Ride } from '../../api/ride.models';
import { AuthService } from '../../auth/auth.service';
import { BackofficeRole } from '../../auth/roles';
import { Drawer } from '../../shared/drawer';
import { ErrorAlert } from '../../shared/error-alert';
import { LiveMessage } from '../../shared/live-message';
import { DakarDateTimePipe, formatDakarDateTime, IntegerPipe } from '../../shared/format.pipes';
import { CancelRideForm } from '../rides/cancel-ride/cancel-ride-form';
import {
  exactXof,
  formatPhoneNumber,
  rideDriverName,
  rideOriginKey,
  isRideAnonymized,
  ridePlaceLabel,
} from '../rides/ride-format';
import { AssignRideForm, RideAssigned } from './assign-ride/assign-ride-form';
import { waitingTime } from './waiting-time';
import { BackHome } from '../../shared/back-home';

/**
 * Rôles du contrat (`x-roles`) de `listUnassignedRides` et `assignRideManually` : l'opérateur
 * seul. `cancelRide` est aussi réservé à l'opérateur au back-office.
 */
export const UNASSIGNED_RIDE_ROLES: readonly BackofficeRole[] = ['OPERATOR'];

/** Taille d'une page de demandes (`limit`, de 1 à 100 dans le contrat). */
export const UNASSIGNED_PAGE_SIZE = 20;

/**
 * Relecture automatique de la première page, en secondes. Choix d'affichage, pas une règle
 * métier : avec 3 tricycles, une demande nouvelle apparaît sans geste de l'opérateur, en attendant
 * la diffusion des courses par WebSocket.
 */
export const UNASSIGNED_REFRESH_SECONDS = 30;

interface UnassignedState {
  readonly kind: 'loading' | 'loaded' | 'error';
  readonly items: readonly Ride[];
  readonly nextCursor: string | null;
  /** Échec du premier chargement ou d'« Afficher plus ». */
  readonly error: ApiError | null;
  /** Requête à relancer après un échec : première page ou page suivante. */
  readonly retry: 'first' | 'more';
  /** « Afficher plus » en cours. */
  readonly loadingMore: boolean;
  /** Plus d'une page affichée : la relecture automatique est suspendue. */
  readonly extraPages: boolean;
}

const INITIAL_STATE: UnassignedState = {
  kind: 'loading',
  items: [],
  nextCursor: null,
  error: null,
  retry: 'first',
  loadingMore: false,
  extraPages: false,
};

/** Refus d'accès : la relecture automatique les traite comme une lecture de l'opérateur (#175). */
function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

/** Annonce de la page : clé de traduction et paramètres. */
interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/**
 * « Demandes sans chauffeur » (L1-DSP-02, partie 2b) : courses au statut `DISPATCH_OPERATEUR`, des
 * plus anciennes aux plus récentes (`listUnassignedRides`), avec l'heure de la demande et
 * l'attente, le trajet, le client et le montant dû.
 *
 * L'opérateur attribue une course à un chauffeur disponible (volet « Attribuer la course »,
 * `assignRideManually`) ou l'annule avec un motif (volet d'annulation de L1-RID-04, réutilisé). La
 * course traitée quitte la liste.
 *
 * Mise à jour : bouton « Actualiser » et relecture automatique de la première page toutes les
 * `UNASSIGNED_REFRESH_SECONDS` secondes, suspendue pendant qu'un volet est ouvert, qu'une lecture
 * est en cours, que plusieurs pages sont affichées ou que l'onglet est masqué. Une relecture
 * automatique n'efface pas la liste pendant la lecture ; elle n'est annoncée au lecteur d'écran
 * que si le nombre de demandes change. Le premier échec après une relecture réussie est annoncé
 * une fois, sans alerte.
 *
 * Aucune coordonnée, aucune note de chauffeur (ADR 0033) ; le numéro du client n'est affiché que
 * si le serveur le sert, et n'est jamais journalisé.
 */
@Component({
  selector: 'fj-unassigned-rides',
  imports: [
    BackHome,
    TranslatePipe,
    DakarDateTimePipe,
    IntegerPipe,
    ErrorAlert,
    Drawer,
    AssignRideForm,
    CancelRideForm,
  ],
  templateUrl: './unassigned-rides.html',
  styleUrls: ['../rides/rides.css', './unassigned-rides.css'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class UnassignedRides implements OnInit {
  private readonly dispatchApi = inject(DispatchApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);
  private readonly translate = inject(TranslateService);
  private request?: Subscription;
  /** Contrôle d'accès du volet ouvert (`probeAccess`), sans effet sur la liste. */
  private accessProbe?: Subscription;
  /** Lecture en cours lancée par le minuteur, pas par l'opérateur. */
  private silentRequest = false;

  protected readonly refreshSeconds = UNASSIGNED_REFRESH_SECONDS;
  /**
   * Relecture automatique suspendue par un refus d'accès (401 ou 403) : l'indication de la
   * relecture toutes les 30 secondes laisserait croire qu'elle continue.
   */
  protected readonly refreshPaused = computed(() => isAccessRefusal(this.state().error));

  protected readonly state = signal<UnassignedState>(INITIAL_STATE);
  /** Heure de la dernière lecture réussie de la première page. */
  protected readonly readAt = signal<Date | null>(null);
  /** Heure de référence de l'attente, avancée à chaque lecture et à chaque tour du minuteur. */
  protected readonly now = signal(new Date());
  /** La dernière relecture automatique a échoué : la liste affichée peut être dépassée. */
  protected readonly autoFailed = signal(false);
  /** Texte annoncé par la zone `aria-live` du bloc (résumé de lecture ou changement). */
  protected readonly announcement = new LiveMessage<Notice>();

  /** Course dont le volet « Attribuer la course » est ouvert. */
  protected readonly assigning = signal<Ride | null>(null);
  protected readonly savingAssign = signal(false);
  /** Un envoi d'attribution a échoué sans issue connue : liste relue à la fermeture du volet. */
  protected assignOutcomeUnknown = false;

  /** Course dont le volet « Annuler la course » est ouvert. */
  protected readonly cancelling = signal<Ride | null>(null);
  /** Course relue par son identifiant après un refus `RIDE_NOT_CANCELLABLE` (`getRide`). */
  protected readonly cancelRefreshed = signal<Ride | null>(null);
  /** Course montrée dans le volet d'annulation : relue si possible, sinon celle de l'ouverture. */
  protected readonly cancelView = computed(() => {
    const target = this.cancelling();
    if (!target) {
      return null;
    }
    const refreshed = this.cancelRefreshed();
    return refreshed?.id === target.id ? refreshed : target;
  });
  protected readonly savingCancel = signal(false);
  protected cancelOutcomeUnknown = false;

  /** Dernière attribution ou annulation réussie, annoncée par la zone d'état de la page. */
  protected readonly notice = signal<Notice | null>(null);

  protected readonly errorKey = errorMessageKey;
  protected readonly originKey = rideOriginKey;
  protected readonly phone = formatPhoneNumber;
  protected readonly xof = exactXof;
  protected readonly placeLabel = ridePlaceLabel;
  protected readonly anonymized = isRideAnonymized;

  constructor() {
    const timer = setInterval(() => this.tick(), UNASSIGNED_REFRESH_SECONDS * 1000);
    inject(DestroyRef).onDestroy(() => {
      clearInterval(timer);
      this.announcement.cancel();
      this.request?.unsubscribe();
      this.accessProbe?.unsubscribe();
    });
  }

  ngOnInit(): void {
    this.loadRides();
  }

  /**
   * Départ cité dans le nom accessible des actions : il distingue deux demandes de la même minute
   * sans nommer le client (minimisation).
   */
  protected pickupName(item: Ride): string {
    return ridePlaceLabel(item.pickup) || this.translate.instant('rides.table.noPlaceLabel');
  }

  /** Attente affichée pour une course, d'après l'heure de référence. */
  protected waiting(item: Ride) {
    return waitingTime(item.createdAt, this.now());
  }

  /**
   * Première page (aussi « Actualiser » et « Réessayer ») : liste effacée pendant la lecture, et
   * résumé annoncé à la fin. Toute requête encore en cours est abandonnée.
   */
  protected loadRides(): void {
    this.silentRequest = false;
    this.autoFailed.set(false);
    this.announce({ key: 'unassigned.loading' });
    this.state.set({ ...INITIAL_STATE });
    this.request?.unsubscribe();
    this.request = this.dispatchApi.listUnassignedRides({ limit: UNASSIGNED_PAGE_SIZE }).subscribe({
      next: (page) => {
        this.firstPageRead(page.items, page.nextCursor);
        this.announce(this.summary(page.items.length));
      },
      error: (failure: unknown) => {
        this.state.set({ ...INITIAL_STATE, kind: 'error', error: toApiError(failure) });
        this.announce(null);
      },
    });
  }

  /** Page suivante (curseur `nextCursor`), ajoutée sous la liste. */
  protected loadMore(): void {
    const current = this.state();
    if (current.kind !== 'loaded' || !current.nextCursor || current.loadingMore) {
      return;
    }
    const cursor = current.nextCursor;
    this.silentRequest = false;
    this.state.set({ ...current, error: null, loadingMore: true });
    this.request?.unsubscribe();
    this.request = this.dispatchApi
      .listUnassignedRides({ cursor, limit: UNASSIGNED_PAGE_SIZE })
      .subscribe({
        next: (page) => {
          const latest = this.state();
          // Une demande déjà affichée (la file a avancé entre deux pages) n'est pas répétée.
          const known = new Set(latest.items.map((item) => item.id));
          this.state.set({
            ...latest,
            items: [...latest.items, ...page.items.filter((item) => !known.has(item.id))],
            nextCursor: page.nextCursor,
            loadingMore: false,
            extraPages: true,
          });
          // La note visible « relecture suspendue » n'est pas une zone annoncée : la suspension est
          // annoncée ici, en une seule annonce avec le chargement de la page suivante, la première
          // fois seulement (les pages suivantes ne la répètent pas).
          if (!latest.extraPages) {
            this.announce({ key: 'unassigned.announce.morePaused' });
          }
        },
        error: (failure: unknown) =>
          this.state.set({
            ...this.state(),
            error: toApiError(failure),
            retry: 'more',
            loadingMore: false,
          }),
      });
  }

  protected retry(): void {
    if (this.state().retry === 'more') {
      this.loadMore();
    } else {
      this.loadRides();
    }
  }

  protected openAssign(item: Ride): void {
    this.dropSilentRefresh();
    this.notice.set(null);
    this.savingAssign.set(false);
    this.assignOutcomeUnknown = false;
    this.assigning.set(item);
  }

  protected closeAssign(): void {
    const target = this.assigning();
    if (this.savingAssign() || !target) {
      return;
    }
    this.stopProbe();
    this.assigning.set(null);
    if (this.assignOutcomeUnknown) {
      this.assignOutcomeUnknown = false;
      this.loadRides();
    }
    this.restoreFocus(target.id);
  }

  /** Course attribuée : elle quitte la liste, le volet se ferme et la page l'annonce. */
  protected rideAssigned({ ride, driver }: RideAssigned): void {
    const target = this.assigning();
    this.stopProbe();
    this.savingAssign.set(false);
    this.assignOutcomeUnknown = false;
    this.assigning.set(null);
    this.removeRide(ride.id);
    const name =
      rideDriverName(ride) || [driver.firstName, driver.lastName].filter(Boolean).join(' ');
    this.notice.set({ key: 'unassigned.notice.assigned', params: { driver: name } });
    this.restoreFocus(target?.id ?? ride.id);
  }

  protected openCancel(item: Ride): void {
    this.dropSilentRefresh();
    this.notice.set(null);
    this.savingCancel.set(false);
    this.cancelOutcomeUnknown = false;
    this.cancelRefreshed.set(null);
    this.cancelling.set(item);
  }

  protected closeCancel(): void {
    const target = this.cancelling();
    if (this.savingCancel() || !target) {
      return;
    }
    this.stopProbe();
    this.cancelling.set(null);
    this.cancelRefreshed.set(null);
    if (this.cancelOutcomeUnknown) {
      this.cancelOutcomeUnknown = false;
      this.loadRides();
    }
    this.restoreFocus(target.id);
  }

  /** Course annulée : elle quitte la liste, le volet se ferme et la page l'annonce. */
  protected rideCancelled(updated: Ride): void {
    const target = this.cancelling();
    this.stopProbe();
    this.savingCancel.set(false);
    this.cancelOutcomeUnknown = false;
    this.cancelling.set(null);
    this.cancelRefreshed.set(null);
    this.removeRide(updated.id);
    this.notice.set({ key: 'unassigned.notice.cancelled' });
    this.restoreFocus(target?.id ?? updated.id);
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Erreur de la page suivante sans les messages de champ reçus du serveur. */
  protected withoutFieldMessages(error: ApiError): ApiError {
    return { ...error, fieldErrors: [] };
  }

  /** Résumé de lecture : aucune, une ou plusieurs demandes en attente. */
  protected summaryKey(count: number): string {
    if (count === 0) {
      return 'unassigned.readAtNone';
    }
    return count === 1 ? 'unassigned.readAtOne' : 'unassigned.readAtMany';
  }

  /**
   * Tour du minuteur : l'attente avance, puis la première page est relue sans effacer la liste si
   * rien ne s'y oppose (volet ouvert, lecture en cours, y compris une relecture automatique
   * précédente encore sans réponse, plusieurs pages, onglet masqué).
   */
  private tick(): void {
    this.now.set(new Date());
    // Volet ouvert : la liste n'est pas relue derrière lui, mais l'accès est contrôlé à la même
    // cadence, pour qu'un refus ne reste pas invisible.
    if (this.assigning() !== null || this.cancelling() !== null) {
      this.probeAccess();
      return;
    }
    const current = this.state();
    const busy =
      current.kind === 'loading' ||
      isAccessRefusal(current.error) ||
      this.silentRequest ||
      current.loadingMore ||
      current.extraPages ||
      this.document.visibilityState === 'hidden';
    if (busy) {
      return;
    }
    this.silentRefresh();
  }

  /**
   * Contrôle d'accès pendant qu'un volet est ouvert (« Attribuer » ou « Annuler la course ») : la
   * première ligne de la file est relue (`listUnassignedRides`, même rôle que l'attribution), et la
   * réponse est écartée : le volet et la liste ne changent pas. Sur un refus 401 ou 403 (rôle
   * retiré, session close), le volet est fermé, la liste et les données du client effacées de
   * l'écran (`accessRefused`). Toute autre erreur est ignorée : le tour suivant réessaie. Pas de
   * contrôle pendant un envoi : sa réponse dit déjà si l'accès est refusé.
   */
  private probeAccess(): void {
    if (
      this.accessProbe ||
      this.savingAssign() ||
      this.savingCancel() ||
      this.document.visibilityState === 'hidden'
    ) {
      return;
    }
    const watched = this.assigning() ?? this.cancelling();
    const probe = new Subscription();
    this.accessProbe = probe;
    const request = this.dispatchApi.listUnassignedRides({ limit: 1 }).subscribe({
      next: () => this.endProbe(probe),
      error: (failure: unknown) => {
        this.endProbe(probe);
        const error = toApiError(failure);
        const stillWatched = (this.assigning() ?? this.cancelling()) === watched;
        if (isAccessRefusal(error) && stillWatched && watched !== null) {
          this.accessRefused(error);
        }
      },
    });
    probe.add(request);
  }

  /** Volet fermé : le contrôle d'accès en cours n'a plus d'objet, il est abandonné. */
  private stopProbe(): void {
    this.accessProbe?.unsubscribe();
    this.accessProbe = undefined;
  }

  private endProbe(probe: Subscription): void {
    if (this.accessProbe === probe) {
      this.accessProbe = undefined;
    }
  }

  /**
   * Refus d'accès (401 ou 403) venu d'un contrôle, d'un envoi ou d'une requête d'un volet : les
   * volets sont fermés (choix et motif abandonnés, jamais renvoyés), la liste et le nom et le
   * numéro du client effacés, et l'erreur affichée avec « Se reconnecter » (401) ou « Retour à
   * l'accueil » (403).
   */
  protected accessRefused(error: ApiError): void {
    this.stopProbe();
    this.assigning.set(null);
    this.cancelling.set(null);
    this.cancelRefreshed.set(null);
    this.savingAssign.set(false);
    this.savingCancel.set(false);
    this.assignOutcomeUnknown = false;
    this.cancelOutcomeUnknown = false;
    this.notice.set(null);
    this.silentRequest = false;
    this.request?.unsubscribe();
    this.request = undefined;
    this.state.set({ ...INITIAL_STATE, kind: 'error', error });
    this.announce(null);
  }

  /**
   * Une relecture automatique lancée avant l'ouverture d'un volet est abandonnée : sa réponse,
   * arrivée après une attribution ou une annulation, remettrait la course traitée dans la liste.
   */
  private dropSilentRefresh(): void {
    if (!this.silentRequest) {
      return;
    }
    this.silentRequest = false;
    this.request?.unsubscribe();
    this.request = undefined;
  }

  private silentRefresh(): void {
    const before = this.state().kind === 'loaded' ? this.state().items.length : null;
    this.silentRequest = true;
    this.request?.unsubscribe();
    this.request = this.dispatchApi.listUnassignedRides({ limit: UNASSIGNED_PAGE_SIZE }).subscribe({
      next: (page) => {
        if (!this.silentRequest) {
          return;
        }
        this.silentRequest = false;
        this.autoFailed.set(false);
        this.firstPageRead(page.items, page.nextCursor);
        if (before !== page.items.length) {
          this.announce(this.changed(page.items.length));
        }
      },
      error: (failure: unknown) => {
        this.silentRequest = false;
        const error = toApiError(failure);
        if (isAccessRefusal(error)) {
          // Rôle retiré ou session close pendant que la page est ouverte : comme une lecture de
          // l'opérateur en échec, la liste est effacée et l'erreur affichée (#175).
          this.state.set({ ...INITIAL_STATE, kind: 'error', error });
          this.announce(null);
          return;
        }
        // La liste affichée reste. Le premier échec après une relecture réussie est annoncé une
        // fois, sans alerte ; un échec répété ne réannonce rien.
        if (this.state().kind === 'loaded' && !this.autoFailed()) {
          this.autoFailed.set(true);
          this.announce({ key: 'unassigned.autoFailed' });
        }
      },
    });
  }

  /**
   * Zone d'annonce du bloc : vidée, puis remplie après un court délai, pour qu'un message
   * identique au précédent soit annoncé de nouveau (`LiveMessage`).
   */
  private announce(notice: Notice | null): void {
    this.announcement.set(notice);
  }

  private firstPageRead(items: readonly Ride[], nextCursor: string | null): void {
    const at = new Date();
    this.readAt.set(at);
    this.now.set(at);
    this.state.set({ ...INITIAL_STATE, kind: 'loaded', items, nextCursor });
  }

  private summary(count: number): Notice {
    return {
      key: this.summaryKey(count),
      params: { count: String(count), at: this.formatReadAt() },
    };
  }

  private changed(count: number): Notice {
    const key =
      count === 0
        ? 'unassigned.announce.changedNone'
        : count === 1
          ? 'unassigned.announce.changedOne'
          : 'unassigned.announce.changedMany';
    return { key, params: { count: String(count) } };
  }

  private formatReadAt(): string {
    return formatDakarDateTime(this.readAt());
  }

  private removeRide(rideId: string): void {
    const current = this.state();
    this.state.set({ ...current, items: current.items.filter((item) => item.id !== rideId) });
  }

  /**
   * Volet fermé : le volet rend le focus au bouton qui l'a ouvert. Si ce bouton a disparu (course
   * attribuée ou annulée, liste relue), le focus va au premier « Attribuer » restant, ou à défaut
   * à « Actualiser ».
   */
  private restoreFocus(rideId: string): void {
    afterNextRender(
      () => {
        const active = this.document.activeElement;
        if (active && active !== this.document.body && this.host.nativeElement.contains(active)) {
          return;
        }
        const root = this.host.nativeElement;
        const target =
          Array.from(root.querySelectorAll<HTMLElement>('[data-assign-ride]')).find(
            (item) => item.dataset['assignRide'] === rideId,
          ) ??
          root.querySelector<HTMLElement>('[data-assign-ride]') ??
          root.querySelector<HTMLElement>('[data-testid="unassigned-refresh"]');
        target?.focus();
      },
      { injector: this.injector },
    );
  }
}
