import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  OnInit,
  signal,
  viewChild,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { Router } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { Alert } from '../../api/alert.models';
import { ApiError, errorMessageKey, toApiError } from '../../api/problem';
import { TrackingApi } from '../../api/tracking-api.service';
import { VehicleLiveStatus } from '../../api/tracking.models';
import { ZoneApi } from '../../api/zone-api.service';
import { Zone } from '../../api/zone.models';
import { AuthService } from '../../auth/auth.service';
import { BACKOFFICE_ROLES, BackofficeRole } from '../../auth/roles';
import { LiveMessage } from '../../shared/live-message';
import { AlertMapMarker, FleetMapMarker } from './fleet-map-adapter';
import { FleetMap } from './fleet-map';
import {
  availabilityKey,
  driverName,
  formatPositionTime,
  markerState,
  positionAge,
} from './live-fleet-format';
import { SilentTabletAlerts } from './silent-tablet-alerts';
import { SilentTabletAlertsStore } from './silent-tablet-alerts-store';

/** Rôles du contrat (`x-roles`) de `listLatestVehiclePositions` : tous ceux du back-office. */
export const LIVE_FLEET_READ_ROLES: readonly BackofficeRole[] = BACKOFFICE_ROLES;

/**
 * Relecture automatique de l'état des véhicules et des alertes « tablette silencieuse », en
 * secondes.
 *
 * Critère de L1-TRK-01 : « La position affichée au back-office a moins de 10 s de retard quand le
 * réseau est disponible et que le tricycle est en service. » Tant que la diffusion par WebSocket
 * (`/topic/fleet/positions`, `docs/api/websocket.md`) n'existe pas, ce retard est la somme de deux
 * attentes : celle de la tablette (cadence d'envoi en service, paramètre d'administration encore à
 * fixer, puis réseau et traitement par le cœur) et celle de cet écran (au plus un intervalle de
 * relecture, plus la durée de la requête). 5 secondes laissent l'autre moitié du budget de 10 s à
 * la tablette ; la relecture restera le repli du temps réel quand celui-ci arrivera. Une lecture
 * coûte une requête légère (3 tricycles au pilote, une seule page).
 *
 * Les alertes « tablette silencieuse » (L1-TRK-02) sont relues au même rythme, tant que la
 * diffusion `/topic/alerts` (`docs/api/websocket.md` § 3.3) n'est pas publiée par le cœur.
 */
export const LIVE_FLEET_REFRESH_SECONDS = 5;

type FleetKind = 'loading' | 'loaded' | 'error';

interface FleetState {
  readonly kind: FleetKind;
  readonly items: readonly VehicleLiveStatus[];
  /** Échec de la lecture affichée en erreur (premier chargement, ou refus 401 et 403). */
  readonly error: ApiError | null;
}

const INITIAL: FleetState = { kind: 'loading', items: [], error: null };

/** Annonce de la page : clé de traduction et paramètres. */
interface Notice {
  readonly key: string;
  readonly params?: Record<string, string>;
}

/** Refus d'accès : la relecture automatique les traite comme une lecture de l'opérateur (#175). */
function isAccessRefusal(error: ApiError | null): boolean {
  return error?.status === 401 || error?.status === 403;
}

/**
 * « Flotte en direct » (maquette 5, L1-TRK-01 partie 2b) : carte de Ziguinchor avec la zone de
 * service et un repère par tricycle qui a une position, et liste des véhicules à côté
 * (immatriculation, chauffeur, état, heure et ancienneté de la dernière position, badge « Tablette
 * silencieuse »). Un clic sur un véhicule de la liste centre la carte sur lui.
 *
 * Mise à jour : tous les véhicules (toutes les pages de `listLatestVehiclePositions`) sont relus
 * toutes les `LIVE_FLEET_REFRESH_SECONDS` secondes, sans effacer la liste. La relecture est
 * suspendue tant que l'onglet est masqué (et reprend aussitôt à son retour), arrêtée quand la page
 * est quittée, et jamais lancée tant que la précédente n'a pas répondu. Elle ne touche ni au focus
 * ni au défilement, et ne crée aucun événement de l'utilisateur. Une relecture refusée (401, 403)
 * est traitée comme une lecture de l'opérateur : liste effacée, message d'erreur, et « Se
 * reconnecter » pour une 401 (#175). Tout autre échec garde la liste et n'est annoncé qu'une fois.
 *
 * Annonces mesurées : le résultat du chargement, le premier échec d'une relecture, le retour à la
 * normale, et les changements d'état d'un véhicule (pas ses déplacements). Jamais de nom de
 * chauffeur ni de coordonnée dans une annonce.
 *
 * Aucune note du chauffeur (ADR 0018 et 0033), aucune coordonnée brute affichée. Les positions
 * hors service ne sont jamais servies par l'API (ADR 0011) : un tricycle hors service garde sa
 * dernière position de service, grisée sur la carte.
 *
 * Tablettes silencieuses (L1-TRK-02, partie 2) : panneau au-dessus de la liste des véhicules
 * (`SilentTabletAlerts`), relu au même rythme, et dernière position connue de chaque alerte
 * dessinée sur la carte par un cercle en pointillé ; choisir une alerte centre la carte sur cette
 * position. Le panneau annonce lui-même les tablettes devenues silencieuses ou de nouveau actives :
 * la liste des véhicules ne les annonce plus, pour ne pas les dire deux fois. Chaque alerte à
 * traiter porte « Prendre en charge » (`acknowledgeAlert`), sauf pour le support.
 *
 * Hors de cet écran pour le moment (maquette 5) : « Créer une course pour un client », demandes
 * sans chauffeur, remises de caisse, autres alertes et bouton « Appeler ».
 */
@Component({
  selector: 'fj-live-fleet',
  imports: [TranslatePipe, FleetMap, SilentTabletAlerts],
  providers: [SilentTabletAlertsStore],
  templateUrl: './live-fleet.html',
  styleUrl: './live-fleet.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LiveFleet implements OnInit {
  private readonly trackingApi = inject(TrackingApi);
  private readonly zoneApi = inject(ZoneApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);
  private readonly map = viewChild(FleetMap);
  /** Alertes « tablette silencieuse » ouvertes ou prises en charge. */
  private readonly alerts = inject(SilentTabletAlertsStore);
  private request?: Subscription;
  private zonesRequest?: Subscription;
  /** Lecture en cours lancée par le minuteur, pas par l'opérateur. */
  private silentRequest = false;

  protected readonly refreshSeconds = LIVE_FLEET_REFRESH_SECONDS;

  protected readonly fleet = signal<FleetState>(INITIAL);
  /** Heure de la dernière lecture réussie. */
  protected readonly readAt = signal<Date | null>(null);
  /** Heure de référence des anciennetés, avancée à chaque tour du minuteur. */
  protected readonly now = signal(new Date());
  /** La dernière relecture automatique a échoué : la liste affichée peut être dépassée. */
  protected readonly autoFailed = signal(false);
  /** Véhicule choisi dans la liste ou sur la carte. */
  protected readonly selectedId = signal<string | null>(null);
  /** Alerte choisie dans le panneau des tablettes silencieuses. */
  private readonly chosenAlertId = signal<string | null>(null);
  /** Alerte choisie, tant qu'elle est encore affichée avec une position. */
  protected readonly selectedAlertId = computed(() => {
    const chosen = this.chosenAlertId();
    return this.alerts.state().items.some((alert) => alert.id === chosen && alert.position)
      ? chosen
      : null;
  });
  /** Zones de service dessinées sur la carte. */
  protected readonly zones = signal<readonly Zone[]>([]);
  protected readonly zonesFailed = signal(false);
  /** Seule zone annoncée de la page (`aria-live` polie). */
  protected readonly announcement = new LiveMessage<Notice>();

  protected readonly errorKey = errorMessageKey;
  protected readonly stateKey = availabilityKey;
  protected readonly stateClass = markerState;
  protected readonly driverName = driverName;

  /** Nombre de véhicules sans position, pour la note sous la carte. */
  protected readonly withoutPosition = computed(
    () => this.fleet().items.filter((item) => !item.lastPosition).length,
  );

  /** Repères de la carte : véhicules qui ont une position, états écrits en clair. */
  protected readonly markers = computed<readonly FleetMapMarker[]>(() => {
    const now = this.now();
    return this.fleet()
      .items.filter((item) => item.lastPosition)
      .map((item) => this.marker(item, now));
  });

  /** Dernières positions connues des tablettes silencieuses ; aucune pour une alerte sans position. */
  protected readonly alertMarkers = computed<readonly AlertMapMarker[]>(() => {
    const now = this.now();
    return this.alerts
      .state()
      .items.filter((alert) => alert.position)
      .map((alert) => this.alertMarker(alert, now));
  });

  constructor() {
    const timer = setInterval(() => this.tick(), LIVE_FLEET_REFRESH_SECONDS * 1000);
    // Retour sur l'onglet : relecture aussitôt, sans attendre le tour suivant du minuteur.
    const onVisibility = () => {
      if (this.document.visibilityState === 'visible') {
        this.tick();
      }
    };
    this.document.addEventListener('visibilitychange', onVisibility);
    inject(DestroyRef).onDestroy(() => {
      clearInterval(timer);
      this.document.removeEventListener('visibilitychange', onVisibility);
      this.announcement.cancel();
      this.request?.unsubscribe();
      this.zonesRequest?.unsubscribe();
    });
  }

  ngOnInit(): void {
    this.load();
    this.alerts.load();
    this.loadZones();
  }

  /**
   * Lecture de tous les véhicules par l'opérateur (ouverture de la page, « Réessayer ») : liste
   * effacée pendant la lecture, résultat annoncé à la fin. Une relecture automatique en cours est
   * abandonnée.
   */
  protected load(): void {
    this.silentRequest = false;
    this.autoFailed.set(false);
    this.announce({ key: 'liveFleet.loading' });
    this.fleet.set(INITIAL);
    this.request?.unsubscribe();
    this.request = this.trackingApi.listAllLatestVehiclePositions().subscribe({
      next: (items) => {
        this.read(items);
        this.announce(this.summary(items.length));
      },
      error: (failure: unknown) => this.fail(toApiError(failure)),
    });
  }

  protected reconnect(): void {
    this.auth.login(this.router.url);
  }

  /** Ligne de la liste choisie : la carte se centre sur le véhicule, s'il a une position. */
  protected select(item: VehicleLiveStatus): void {
    const position = item.lastPosition?.point;
    if (!position) {
      return;
    }
    this.chosenAlertId.set(null);
    this.selectedId.set(item.vehicle.id);
    this.map()?.centerOn([position.lng, position.lat]);
  }

  /** Alerte choisie dans le panneau : la carte se centre sur sa dernière position connue. */
  protected locateAlert(alert: Alert): void {
    const position = alert.position;
    if (!position) {
      return;
    }
    this.selectedId.set(null);
    this.chosenAlertId.set(alert.id);
    this.map()?.centerOn([position.lng, position.lat]);
  }

  /** Repère choisi sur la carte : la ligne du véhicule est mise en avant, sans déplacer le focus. */
  protected vehicleClicked(vehicleId: string): void {
    this.chosenAlertId.set(null);
    this.selectedId.set(vehicleId);
  }

  protected positionTime(item: VehicleLiveStatus): string {
    return formatPositionTime(item.lastPosition?.recordedAt, this.now());
  }

  protected positionAge(item: VehicleLiveStatus) {
    return positionAge(item.lastPosition?.recordedAt, this.now());
  }

  protected readAtKey(count: number): string {
    if (count === 0) {
      return 'liveFleet.readAtNone';
    }
    return count === 1 ? 'liveFleet.readAtOne' : 'liveFleet.readAtMany';
  }

  protected readAtText(): string {
    return formatPositionTime(this.readAt()?.toISOString(), this.now());
  }

  /**
   * Tour du minuteur : l'ancienneté des positions avance ; puis tous les véhicules et les alertes
   * sont relus sans effacer les listes, sauf si l'onglet est masqué. Chaque liste est passée si sa
   * lecture est en cours (y compris la relecture précédente encore sans réponse : jamais deux
   * requêtes à la fois) ou si son accès a été refusé (l'opérateur se reconnecte ou change de page).
   */
  private tick(): void {
    this.now.set(new Date());
    if (this.document.visibilityState === 'hidden') {
      return;
    }
    this.alerts.refresh();
    const current = this.fleet();
    const busy = current.kind === 'loading' || this.silentRequest || isAccessRefusal(current.error);
    if (!busy) {
      this.silentRefresh();
    }
  }

  private silentRefresh(): void {
    const before = this.fleet();
    this.silentRequest = true;
    this.request?.unsubscribe();
    this.request = this.trackingApi.listAllLatestVehiclePositions().subscribe({
      next: (items) => {
        if (!this.silentRequest) {
          return;
        }
        this.silentRequest = false;
        const recovered = this.autoFailed();
        this.autoFailed.set(false);
        this.read(items);
        if (before.kind !== 'loaded') {
          // Relecture réussie après un échec du chargement : la liste apparaît, résultat annoncé.
          this.announce(this.summary(items.length));
          return;
        }
        const changes = this.changes(before.items, items);
        if (changes.length > 0) {
          this.announce({
            key: 'liveFleet.announce.changed',
            params: { changes: changes.join(' ; ') },
          });
        } else if (recovered) {
          this.announce({ key: 'liveFleet.announce.recovered' });
        }
      },
      error: (failure: unknown) => {
        this.silentRequest = false;
        const error = toApiError(failure);
        if (isAccessRefusal(error)) {
          // Rôle retiré ou session close pendant que la page est ouverte : les données déjà lues ne
          // restent pas à l'écran (#175).
          this.fail(error);
          return;
        }
        // La liste affichée reste. Le premier échec après une lecture réussie est annoncé une fois,
        // sans alerte ; un échec répété ne réannonce rien.
        if (this.fleet().kind === 'loaded' && !this.autoFailed()) {
          this.autoFailed.set(true);
          this.announce({ key: 'liveFleet.autoFailed' });
        }
      },
    });
  }

  /** Lecture réussie : liste remplacée, choix gardé si le véhicule est toujours là. */
  private read(items: readonly VehicleLiveStatus[]): void {
    const at = new Date();
    this.readAt.set(at);
    this.now.set(at);
    this.fleet.set({ kind: 'loaded', items, error: null });
    const selected = this.selectedId();
    if (selected && !items.some((item) => item.vehicle.id === selected && item.lastPosition)) {
      this.selectedId.set(null);
    }
  }

  /**
   * Échec affiché en erreur : liste et choix effacés. Le message d'erreur (`role="alert"`) s'annonce
   * de lui-même : la zone d'annonce est vidée, pour une seule annonce par échec.
   */
  private fail(error: ApiError): void {
    this.autoFailed.set(false);
    this.selectedId.set(null);
    this.fleet.set({ kind: 'error', items: [], error });
    this.announce(null);
  }

  private loadZones(): void {
    this.zonesRequest = this.zoneApi.listAllZones().subscribe({
      next: (zones) => this.zones.set(zones.filter((zone) => zone.type === 'SERVICE')),
      error: () => this.zonesFailed.set(true),
    });
  }

  private announce(notice: Notice | null): void {
    this.announcement.set(notice);
  }

  private summary(count: number): Notice {
    return { key: this.readAtKey(count), params: { count: String(count), at: this.readAtText() } };
  }

  /**
   * Changements à annoncer après une relecture : état d'un véhicule, véhicules ajoutés ou retirés.
   * Les déplacements ne sont pas annoncés, ni la tablette silencieuse, annoncée par son panneau.
   */
  private changes(
    before: readonly VehicleLiveStatus[],
    after: readonly VehicleLiveStatus[],
  ): string[] {
    const t = (key: string, params?: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const previous = new Map(before.map((item) => [item.vehicle.id, item]));
    const changes: string[] = [];
    for (const item of after) {
      const old = previous.get(item.vehicle.id);
      if (!old) {
        continue;
      }
      const plate = item.vehicle.plateNumber;
      if (markerState(old.availability) !== markerState(item.availability)) {
        const state = t(`liveFleet.announce.state.${markerState(item.availability)}`);
        changes.push(t('liveFleet.announce.vehicle', { plate, change: state }));
      }
    }
    const sameSet =
      before.length === after.length && after.every((item) => previous.has(item.vehicle.id));
    if (!sameSet) {
      const key =
        after.length === 0
          ? 'liveFleet.announce.countNone'
          : after.length === 1
            ? 'liveFleet.announce.countOne'
            : 'liveFleet.announce.countMany';
      changes.push(t(key, { count: String(after.length) }));
    }
    return changes;
  }

  private marker(item: VehicleLiveStatus, now: Date): FleetMapMarker {
    const t = (key: string, params?: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const point = item.lastPosition?.point ?? { lat: 0, lng: 0 };
    const state = markerState(item.availability);
    const stateText = t(availabilityKey(item.availability));
    return {
      id: item.vehicle.id,
      position: [point.lng, point.lat],
      fleetNumber: item.vehicle.fleetNumber || null,
      plateNumber: item.vehicle.plateNumber,
      state,
      stateText,
      silentText: item.silent ? t('liveFleet.silent') : null,
      dimmed: state === 'OFF_DUTY' || item.silent,
      title: t('liveFleet.map.markerTitle', {
        plate: item.vehicle.plateNumber,
        state: stateText,
        at: formatPositionTime(item.lastPosition?.recordedAt, now),
      }),
    };
  }

  private alertMarker(alert: Alert, now: Date): AlertMapMarker {
    const t = (key: string, params?: Record<string, string>) =>
      this.translate.instant(key, params) as string;
    const point = alert.position ?? { lat: 0, lng: 0 };
    const plate = alert.vehicle?.plateNumber || t('liveFleet.alerts.unknownVehicle');
    const at = formatPositionTime(alert.positionRecordedAt, now);
    return {
      id: alert.id,
      position: [point.lng, point.lat],
      label: t('liveFleet.alerts.map.label'),
      title: at
        ? t('liveFleet.alerts.map.title', { plate, at })
        : t('liveFleet.alerts.map.titleNoTime', { plate }),
    };
  }
}
