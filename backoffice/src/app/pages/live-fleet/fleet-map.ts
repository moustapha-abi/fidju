import {
  afterNextRender,
  afterRenderEffect,
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  input,
  output,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';

import { Position, Zone } from '../../api/zone.models';
import { boundsOf } from '../pricing-zones/zones/polygon-draft';
import {
  AlertMapMarker,
  FLEET_MAP_FACTORY,
  FleetMapMarker,
  FleetMapView,
} from './fleet-map-adapter';

type MapState = 'loading' | 'ready' | 'failed';

/**
 * Carte de « Flotte en direct » : zone de service, tricycles et dernières positions connues des
 * tablettes silencieuses. La carte elle-même passe par
 * `FLEET_MAP_FACTORY`. Elle est un décor pour les lecteurs d'écran (repères `aria-hidden`) : la
 * liste des véhicules, à côté, donne les mêmes informations en texte et se parcourt au clavier.
 */
@Component({
  selector: 'fj-fleet-map',
  imports: [TranslatePipe],
  host: { '[style.--fj-fleet-map-height]': "height() === null ? null : height() + 'px'" },
  template: `
    <div class="map-frame">
      <div #container class="map-canvas" data-testid="fleet-map"></div>
      @if (state() === 'loading') {
        <div class="map-overlay" role="status">
          <span class="spinner" aria-hidden="true"></span>
          <p>{{ 'liveFleet.map.loading' | translate }}</p>
        </div>
      } @else if (state() === 'failed') {
        <div class="map-overlay map-overlay-error" role="alert">
          <p>{{ 'liveFleet.map.failed' | translate }}</p>
        </div>
      }
      <!-- Bandeau en haut du cadre : visible sans défiler, à gauche des boutons de zoom. -->
      @if (basemapMissing()) {
        <p class="map-warning" role="status">{{ 'liveFleet.map.basemapFailed' | translate }}</p>
      }
    </div>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: 8px;
      min-width: 0;
    }
    .map-frame {
      position: relative;
      height: var(--fj-fleet-map-height, 560px);
      overflow: hidden;
      border-radius: 14px;
      background: var(--fj-map-bg);
      box-shadow: 0 0 0 1px var(--fj-border);
    }
    .map-canvas {
      position: absolute;
      inset: 0;
    }
    .map-overlay {
      position: absolute;
      inset: 0;
      display: flex;
      align-items: center;
      justify-content: center;
      gap: 12px;
      padding: 24px;
      background: var(--fj-map-bg);
      color: var(--fj-text);
      font-weight: 600;
      text-align: center;
    }
    .map-overlay p {
      margin: 0;
      max-width: 420px;
    }
    .map-overlay-error {
      background: var(--fj-red-light);
      color: var(--fj-red);
    }
    .map-warning {
      position: absolute;
      top: 10px;
      left: 10px;
      right: 68px;
      z-index: 2;
      margin: 0;
      font-size: 0.875rem;
      padding: 10px 14px;
      border-radius: 12px;
      background: var(--fj-yellow-light);
      box-shadow: inset 0 0 0 1.5px var(--fj-yellow);
      line-height: 1.45;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FleetMap {
  /** Zones de service. */
  readonly zones = input.required<readonly Zone[]>();
  /** Tricycles qui ont une position. */
  readonly markers = input.required<readonly FleetMapMarker[]>();
  readonly selectedId = input<string | null>(null);
  /** Dernières positions connues des tablettes silencieuses. */
  readonly alerts = input<readonly AlertMapMarker[]>([]);
  readonly selectedAlertId = input<string | null>(null);
  /** Hauteur imposée au cadre, en pixels ; `null` : celle de l'écran (`--fj-fleet-map-height`). */
  readonly height = input<number | null>(null);
  /**
   * Position à montrer (nouvelle alerte de sécurité) : après le redimensionnement, la carte se
   * recentre sur elle, au même zoom, seulement si elle est hors de la vue. Chaque valeur ne sert
   * qu'une fois.
   */
  readonly reveal = input<Position | null>(null);

  readonly vehicleClicked = output<string>();

  protected readonly state = signal<MapState>('loading');
  protected readonly basemapMissing = signal(false);

  private readonly container = viewChild.required<ElementRef<HTMLElement>>('container');
  private readonly factory = inject(FLEET_MAP_FACTORY);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);
  private readonly view = signal<FleetMapView | null>(null);
  private destroyed = false;
  /** La carte a déjà été cadrée sur la zone de service. */
  private framed = false;
  /** Dernière position de `reveal` déjà traitée. */
  private revealed: Position | null = null;

  constructor() {
    afterNextRender(() => void this.open());
    inject(DestroyRef).onDestroy(() => {
      this.destroyed = true;
      this.view()?.destroy();
    });
    // Après le rendu : le cadre a sa nouvelle hauteur quand la carte la lit.
    afterRenderEffect(() => {
      this.height();
      const reveal = this.reveal();
      const view = this.view();
      untracked(() => {
        view?.resize();
        if (view && reveal && reveal !== this.revealed) {
          this.revealed = reveal;
          if (!view.contains(reveal)) {
            view.panTo(reveal);
          }
        }
      });
    });
    effect(() => {
      const view = this.view();
      const zones = this.zones();
      untracked(() => {
        view?.showZones(zones);
        // Première vue cadrée sur la zone de service, une seule fois : ensuite, l'opérateur garde
        // le cadrage qu'il a choisi.
        const bounds = boundsOf(zones.flatMap((zone) => zone.geometry.coordinates[0] ?? []));
        if (view && bounds && !this.framed) {
          this.framed = true;
          view.fitBounds(bounds);
        }
      });
    });
    effect(() => {
      const view = this.view();
      const markers = this.markers();
      const selected = this.selectedId();
      untracked(() => view?.showVehicles(markers, selected));
    });
    effect(() => {
      const view = this.view();
      const alerts = this.alerts();
      const selected = this.selectedAlertId();
      untracked(() => view?.showAlerts(alerts, selected));
    });
  }

  /** Centre la carte sur une position ; sans effet tant que la carte n'est pas prête. */
  centerOn(position: Position): void {
    this.view()?.centerOn(position);
  }

  private async open(): Promise<void> {
    const t = (key: string) => this.translate.instant(key) as string;
    try {
      const view = await this.factory({
        container: this.container().nativeElement,
        origin: this.document.location.origin,
        texts: {
          mapLabel: t('liveFleet.map.label'),
          attribution: t('liveFleet.map.attribution'),
          zoomIn: t('liveFleet.map.zoomIn'),
          zoomOut: t('liveFleet.map.zoomOut'),
          resetBearing: t('liveFleet.map.resetBearing'),
          toggleAttribution: t('liveFleet.map.toggleAttribution'),
        },
        events: {
          vehicleClicked: (vehicleId) => this.vehicleClicked.emit(vehicleId),
          basemapFailed: () => this.basemapMissing.set(true),
        },
      });
      if (this.destroyed) {
        view.destroy();
        return;
      }
      this.view.set(view);
      this.state.set('ready');
    } catch {
      // Navigateur sans WebGL, ou script de la carte non chargé : la liste des véhicules reste.
      if (!this.destroyed) {
        this.state.set('failed');
      }
    }
  }
}
