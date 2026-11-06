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

import { Position, Zone } from '../../../api/zone.models';
import { boundsOf, PolygonDraft } from './polygon-draft';
import { ZONE_MAP_FACTORY, ZoneMapView } from './zone-map-adapter';

type MapState = 'loading' | 'ready' | 'failed';

/**
 * Carte des zones de l'écran « Tarifs et zones » : zones existantes, tracé en cours et repère du
 * centre pour poser un sommet au clavier. La carte elle-même passe par `ZONE_MAP_FACTORY`.
 */
@Component({
  selector: 'fj-zone-map',
  imports: [TranslatePipe],
  template: `
    <div class="map-frame" [class.map-drafting]="draft() !== null">
      <div #container class="map-canvas" data-testid="zone-map"></div>
      @if (draft() !== null && state() === 'ready') {
        <span class="map-crosshair" aria-hidden="true"></span>
      }
      @if (state() === 'loading') {
        <div class="map-overlay" role="status">
          <span class="spinner" aria-hidden="true"></span>
          <p>{{ 'zones.map.loading' | translate }}</p>
        </div>
      } @else if (state() === 'failed') {
        <div class="map-overlay map-overlay-error" role="alert">
          <p>{{ 'zones.map.failed' | translate }}</p>
        </div>
      }
    </div>
    @if (basemapMissing()) {
      <p class="map-warning" role="status">{{ 'zones.map.basemapFailed' | translate }}</p>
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
      height: 560px;
      overflow: hidden;
      border-radius: 14px;
      background: var(--fj-map-bg);
      box-shadow: 0 0 0 1px var(--fj-border);
    }
    .map-canvas {
      position: absolute;
      inset: 0;
    }
    /* Repère du centre : un sommet posé « au centre de la carte » arrive ici. */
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
export class ZoneMap {
  readonly zones = input.required<readonly Zone[]>();
  readonly selectedZoneId = input<string | null>(null);
  /** Zone en cours de modification : elle n'est dessinée que par le tracé. */
  readonly editedZoneId = input<string | null>(null);
  /** Tracé en cours, ou `null` hors édition. */
  readonly draft = input<PolygonDraft | null>(null);

  readonly mapClicked = output<Position>();
  readonly vertexMoved = output<{ index: number; position: Position }>();
  readonly vertexClicked = output<number>();
  readonly zoneClicked = output<string>();

  protected readonly state = signal<MapState>('loading');
  protected readonly basemapMissing = signal(false);

  private readonly container = viewChild.required<ElementRef<HTMLElement>>('container');
  private readonly factory = inject(ZONE_MAP_FACTORY);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);
  private readonly view = signal<ZoneMapView | null>(null);
  private destroyed = false;

  constructor() {
    afterNextRender(() => void this.open());
    inject(DestroyRef).onDestroy(() => {
      this.destroyed = true;
      this.view()?.destroy();
    });
    effect(() => {
      const view = this.view();
      const edited = this.editedZoneId();
      const zones = this.zones().filter((zone) => zone.id !== edited);
      const selected = this.selectedZoneId();
      untracked(() => view?.showZones(zones, selected));
    });
    effect(() => {
      const view = this.view();
      const draft = this.draft();
      untracked(() => view?.showDraft(draft));
    });
  }

  /** Cadre la carte sur une zone. */
  fitZone(zone: Zone): void {
    const bounds = boundsOf(zone.geometry.coordinates[0] ?? []);
    if (bounds) {
      this.view()?.fitBounds(bounds);
    }
  }

  /** Cadre la carte sur un ensemble de positions (contour importé). */
  fitPositions(positions: readonly Position[]): void {
    const bounds = boundsOf(positions);
    if (bounds) {
      this.view()?.fitBounds(bounds);
    }
  }

  centerOn(position: Position): void {
    this.view()?.centerOn(position);
  }

  /** Centre de la carte, `null` tant qu'elle n'est pas prête. */
  center(): Position | null {
    return this.view()?.center() ?? null;
  }

  private async open(): Promise<void> {
    const t = (key: string, params?: Record<string, unknown>) =>
      this.translate.instant(key, params) as string;
    try {
      const view = await this.factory({
        container: this.container().nativeElement,
        origin: this.document.location.origin,
        texts: {
          mapLabel: t('zones.map.label'),
          attribution: t('zones.map.attribution'),
          zoomIn: t('zones.map.zoomIn'),
          zoomOut: t('zones.map.zoomOut'),
          resetBearing: t('zones.map.resetBearing'),
          toggleAttribution: t('zones.map.toggleAttribution'),
          vertex: (index) => t('zones.editor.vertexLabel', { index }),
        },
        events: {
          mapClicked: (position) => this.mapClicked.emit(position),
          vertexMoved: (index, position) => this.vertexMoved.emit({ index, position }),
          vertexClicked: (index) => this.vertexClicked.emit(index),
          zoneClicked: (zoneId) => this.zoneClicked.emit(zoneId),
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
      // Navigateur sans WebGL, ou script de la carte non chargé : la liste des zones reste utilisable.
      if (!this.destroyed) {
        this.state.set('failed');
      }
    }
  }
}
