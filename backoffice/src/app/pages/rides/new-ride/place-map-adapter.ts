import { InjectionToken } from '@angular/core';

import { Position } from '../../../api/zone.models';

/** Lieu de la course placé sur la carte. */
export type PlaceRole = 'pickup' | 'dropoff';

/** Points déjà placés (`[lng, lat]`), ou `null`. */
export interface PlacedPoints {
  readonly pickup: Position | null;
  readonly dropoff: Position | null;
}

/**
 * Carte des lieux d'une nouvelle course vue par le formulaire : un petit adaptateur, pour que le
 * formulaire et ses tests ne dépendent ni de MapLibre GL ni de WebGL (même principe que la carte
 * des zones). L'implémentation réelle (`maplibre-place-map.ts`) n'est chargée qu'à l'ouverture.
 */
export interface PlaceMapView {
  /** Repères du départ et de la destination. */
  showPoints(points: PlacedPoints): void;
  /** Centre actuel de la carte (repère en croix, pour placer un point au clavier). */
  center(): Position;
  /**
   * Lieu choisi dans la liste des repères : les deux lieux placés sont cadrés ensemble (sans
   * zoomer davantage) ; un seul lieu placé est ramené dans la vue s'il en est sorti.
   */
  reveal(points: PlacedPoints): void;
  destroy(): void;
}

export interface PlaceMapEvents {
  /** Clic sur la carte. */
  mapClicked(position: Position): void;
  /** Le fond de carte (tuiles ou glyphes de `/carte/`) n'a pas pu être lu. */
  basemapFailed(): void;
}

/** Textes de la carte, déjà traduits (`fr.json`). */
export interface PlaceMapTexts {
  readonly mapLabel: string;
  /** Attribution OpenStreetMap, obligatoire (ODbL). */
  readonly attribution: string;
  readonly zoomIn: string;
  readonly zoomOut: string;
  readonly resetBearing: string;
  readonly toggleAttribution: string;
  /** Lettre et nom du repère de chaque lieu. */
  readonly markers: Record<PlaceRole, { readonly letter: string; readonly name: string }>;
}

export interface PlaceMapOptions {
  readonly container: HTMLElement;
  /** Origine du back-office : le fond de carte est servi sous `/carte/` sur la même origine. */
  readonly origin: string;
  readonly texts: PlaceMapTexts;
  readonly events: PlaceMapEvents;
}

export type PlaceMapFactory = (options: PlaceMapOptions) => Promise<PlaceMapView>;

/** Fabrique de la carte : MapLibre GL, chargé à la demande (paquet séparé du reste de l'écran). */
export const PLACE_MAP_FACTORY = new InjectionToken<PlaceMapFactory>('PLACE_MAP_FACTORY', {
  providedIn: 'root',
  factory: () => (options) =>
    import('./maplibre-place-map').then((module) => module.createMapLibrePlaceMap(options)),
});
