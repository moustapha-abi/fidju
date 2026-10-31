import { InjectionToken } from '@angular/core';

import { Position, Zone } from '../../../api/zone.models';
import { PolygonDraft } from './polygon-draft';

/**
 * Carte des zones vue par l'écran : un petit adaptateur, pour que l'écran et ses tests ne
 * dépendent ni de MapLibre GL ni de WebGL. L'implémentation réelle (`maplibre-zone-map.ts`)
 * n'est chargée qu'à l'ouverture de la carte ; les tests fournissent une carte simulée.
 */
export interface ZoneMapView {
  /** Zones dessinées (hors zone en cours de modification), la zone choisie mise en avant. */
  showZones(zones: readonly Zone[], selectedId: string | null): void;
  /** Tracé en cours (sommets déplaçables), ou aucun. */
  showDraft(draft: PolygonDraft | null): void;
  /** Cadre la carte sur une emprise `[[ouest, sud], [est, nord]]`. */
  fitBounds(bounds: readonly [Position, Position]): void;
  /** Centre la carte sur une position, sans changer le zoom. */
  centerOn(position: Position): void;
  /** Centre actuel de la carte (repère en croix du tracé au clavier). */
  center(): Position;
  destroy(): void;
}

/** Ce que la carte signale à l'écran. */
export interface ZoneMapEvents {
  /** Clic sur la carte (hors sommet). */
  mapClicked(position: Position): void;
  /** Sommet du tracé déplacé à la souris ou au doigt. */
  vertexMoved(index: number, position: Position): void;
  /** Sommet du tracé choisi. */
  vertexClicked(index: number): void;
  /** Zone choisie sur la carte (hors tracé). */
  zoneClicked(zoneId: string): void;
  /** Le fond de carte (tuiles ou glyphes de `/carte/`) n'a pas pu être lu. */
  basemapFailed(): void;
}

/** Textes de la carte, déjà traduits (`fr.json`). */
export interface ZoneMapTexts {
  /** Nom accessible du canevas de la carte. */
  readonly mapLabel: string;
  /** Attribution OpenStreetMap, obligatoire (ODbL). */
  readonly attribution: string;
  readonly zoomIn: string;
  readonly zoomOut: string;
  readonly resetBearing: string;
  readonly toggleAttribution: string;
  /** Nom accessible d'un sommet, `{{index}}` remplacé par son numéro. */
  readonly vertex: (index: number) => string;
}

export interface ZoneMapOptions {
  readonly container: HTMLElement;
  /** Origine du back-office : le fond de carte est servi sous `/carte/` sur la même origine. */
  readonly origin: string;
  readonly texts: ZoneMapTexts;
  readonly events: ZoneMapEvents;
}

export type ZoneMapFactory = (options: ZoneMapOptions) => Promise<ZoneMapView>;

/** Fabrique de la carte : MapLibre GL, chargé à la demande (paquet séparé du reste de l'écran). */
export const ZONE_MAP_FACTORY = new InjectionToken<ZoneMapFactory>('ZONE_MAP_FACTORY', {
  providedIn: 'root',
  factory: () => (options) =>
    import('./maplibre-zone-map').then((module) => module.createMapLibreZoneMap(options)),
});
