import {
  afterNextRender,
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

import { Position } from '../../../api/zone.models';
import { PLACE_MAP_FACTORY, PlacedPoints, PlaceMapView } from './place-map-adapter';

type MapState = 'loading' | 'ready' | 'failed';

/**
 * Carte du formulaire « Nouvelle course » : repères du départ et de la destination, et repère en
 * croix au centre pour placer un point au clavier. La carte passe par `PLACE_MAP_FACTORY`.
 */
@Component({
  selector: 'fj-place-map',
  imports: [TranslatePipe],
  template: `
    <div class="map-frame">
      <div #container class="map-canvas" data-testid="place-map"></div>
      @if (state() === 'ready') {
        <span class="map-crosshair" aria-hidden="true"></span>
      } @else if (state() === 'loading') {
        <div class="map-overlay" role="status">
          <span class="spinner" aria-hidden="true"></span>
          <p>{{ 'rides.new.map.loading' | translate }}</p>
        </div>
      } @else {
        <div class="map-overlay map-overlay-error" role="alert">
          <p>{{ 'rides.new.map.failed' | translate }}</p>
        </div>
      }
    </div>
    @if (basemapMissing()) {
      <p class="map-warning" role="status">{{ 'rides.new.map.basemapFailed' | translate }}</p>
    }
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
      height: 280px;
      overflow: hidden;
      border-radius: 14px;
      background: var(--fj-map-bg);
      box-shadow: 0 0 0 1px var(--fj-border);
    }
    .map-canvas {
      position: absolute;
      inset: 0;
    }
    .map-crosshair {
      position: absolute;
      top: 50%;
      left: 50%;
      width: 36px;
      height: 36px;
      transform: translate(-50%, -50%);
      pointer-events: none;
      background:
        linear-gradient(var(--fj-black), var(--fj-black)) center / 3px 100% no-repeat,
        linear-gradient(var(--fj-black), var(--fj-black)) center / 100% 3px no-repeat;
      filter: drop-shadow(0 0 1.5px #fff) drop-shadow(0 0 1.5px #fff);
    }
    .map-overlay {
      position: absolute;
      inset: 0;
      display: flex;
      align-items: center;
      justify-content: center;
      gap: 12px;
      padding: 20px;
      background: var(--fj-map-bg);
      color: var(--fj-text);
      font-weight: 600;
      text-align: center;
    }
    .map-overlay p {
      margin: 0;
    }
    .map-overlay-error {
      background: var(--fj-red-light);
      color: var(--fj-red);
    }
    .map-warning {
      margin: 0;
      padding: 10px 14px;
      border-radius: 12px;
      background: var(--fj-yellow-light);
      box-shadow: inset 0 0 0 1.5px var(--fj-yellow);
      line-height: 1.45;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PlaceMap {
  readonly points = input.required<PlacedPoints>();
  readonly mapClicked = output<Position>();

  protected readonly state = signal<MapState>('loading');
  protected readonly basemapMissing = signal(false);

  private readonly container = viewChild.required<ElementRef<HTMLElement>>('container');
  private readonly factory = inject(PLACE_MAP_FACTORY);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);
  private readonly view = signal<PlaceMapView | null>(null);
  private destroyed = false;

  constructor() {
    afterNextRender(() => void this.open());
    inject(DestroyRef).onDestroy(() => {
      this.destroyed = true;
      this.view()?.destroy();
    });
    effect(() => {
      const view = this.view();
      const points = this.points();
      untracked(() => view?.showPoints(points));
    });
  }

  /**
   * Cadre les lieux placés : les deux s'ils le sont, sinon ramène le seul placé dans la vue.
   * Sans effet tant que la carte n'est pas prête.
   */
  reveal(points: PlacedPoints): void {
    this.view()?.reveal(points);
  }

  /** Centre de la carte, `null` tant qu'elle n'est pas prête. */
  center(): Position | null {
    return this.view()?.center() ?? null;
  }

  private async open(): Promise<void> {
    const t = (key: string) => this.translate.instant(key) as string;
    try {
      const view = await this.factory({
        container: this.container().nativeElement,
        origin: this.document.location.origin,
        texts: {
          mapLabel: t('rides.new.map.label'),
          attribution: t('zones.map.attribution'),
          zoomIn: t('zones.map.zoomIn'),
          zoomOut: t('zones.map.zoomOut'),
          resetBearing: t('zones.map.resetBearing'),
          toggleAttribution: t('zones.map.toggleAttribution'),
          markers: {
            pickup: { letter: t('rides.new.map.pickupLetter'), name: t('rides.new.pickup') },
            dropoff: { letter: t('rides.new.map.dropoffLetter'), name: t('rides.new.dropoff') },
          },
        },
        events: {
          mapClicked: (position) => this.mapClicked.emit(position),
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
      // Navigateur sans WebGL, ou script de la carte non chargé.
      if (!this.destroyed) {
        this.state.set('failed');
      }
    }
  }
}
