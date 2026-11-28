import { layers, namedFlavor } from '@protomaps/basemaps';
import type { MapOptions } from 'maplibre-gl';

import { Position, Zone } from '../../../api/zone.models';
import { PolygonDraft } from './polygon-draft';

/*
 * Style de la carte des zones : fond de carte auto-hébergé sous `/carte/` (infra/recette/README.md,
 * « Fond de carte », section « Pour l'agent backoffice ») et calques des zones aux couleurs de la
 * charte (docs/design/charte.md, § 2 et § 7). Aucun service de carte tiers.
 */

/** Style MapLibre complet (objet, pas adresse). */
export type StyleSpecification = Exclude<MapOptions['style'], string | undefined>;
type LayerSpecification = StyleSpecification['layers'][number];

/** Entités GeoJSON (RFC 7946) dessinées par la carte : polygones et lignes seulement. */
export type Geometry =
  { type: 'Polygon'; coordinates: number[][][] } | { type: 'LineString'; coordinates: number[][] };

export interface FeatureCollection {
  type: 'FeatureCollection';
  features: { type: 'Feature'; properties: Record<string, unknown>; geometry: Geometry }[];
}

/** Couleurs de la charte (les peintures de MapLibre ne lisent pas les variables CSS). */
export const MAP_COLORS = {
  /** Fond de carte `--carte`. */
  background: '#eef0e6',
  yellow: '#f6c21c',
  black: '#141414',
  green: '#1b7a2e',
} as const;

export const BASEMAP_SOURCE = 'protomaps';
export const ZONES_SOURCE = 'fidju-zones';
export const DRAFT_SOURCE = 'fidju-draft';

/** Lien de l'attribution OpenStreetMap (simple lien de navigation, aucune ressource chargée). */
export const OSM_COPYRIGHT_URL = 'https://www.openstreetmap.org/copyright';

export function pmtilesUrl(origin: string): string {
  return `pmtiles://${origin}/carte/ziguinchor.pmtiles`;
}

export function glyphsUrl(origin: string): string {
  return `${origin}/carte/polices/{fontstack}/{range}.pbf`;
}

/** Attribution HTML de la carte : texte traduit, échappé, et lien vers la page de copyright. */
export function attributionHtml(text: string): string {
  const escaped = text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
  return `<a href="${OSM_COPYRIGHT_URL}" target="_blank" rel="noopener noreferrer">${escaped}</a>`;
}

/** Options du style de carte. */
export interface ZoneMapStyleOptions {
  /**
   * Nom de chaque zone écrit en son centre (calque `zones-label`, par défaut). `false` sur une
   * carte dont les repères occupent la zone (« Flotte en direct ») : le nom y chevaucherait les
   * tricycles, il est donné hors de la carte, dans la légende.
   */
  readonly zoneLabels?: boolean;
}

/** Nom de la zone, en son centre. */
function zoneLabelLayer(): LayerSpecification {
  return {
    id: 'zones-label',
    type: 'symbol',
    source: ZONES_SOURCE,
    layout: {
      'text-field': ['get', 'name'],
      'text-font': ['Noto Sans Medium'],
      'text-size': 14,
    },
    paint: {
      'text-color': MAP_COLORS.black,
      'text-halo-color': '#ffffff',
      'text-halo-width': 2,
    },
  } as LayerSpecification;
}

/** Calques des zones existantes et du tracé, au-dessus du fond. */
function zoneLayers(zoneLabels: boolean): LayerSpecification[] {
  const isService = ['==', ['get', 'type'], 'SERVICE'];
  const color = ['case', isService, MAP_COLORS.green, MAP_COLORS.black];
  const selected = ['==', ['get', 'selected'], true];
  return [
    {
      id: 'zones-fill',
      type: 'fill',
      source: ZONES_SOURCE,
      paint: {
        'fill-color': color,
        // Zone de service : remplissage vert à 5 % (charte § 7), plus soutenu si elle est choisie.
        'fill-opacity': ['case', selected, 0.16, ['case', isService, 0.05, 0.1]],
      },
    },
    {
      // Zone de service : contour en pointillé (charte § 7).
      id: 'zones-line-service',
      type: 'line',
      source: ZONES_SOURCE,
      filter: isService,
      layout: { 'line-join': 'round' },
      paint: {
        'line-color': MAP_COLORS.green,
        'line-width': ['case', selected, 4, 2.5],
        'line-dasharray': [2, 1.5],
      },
    },
    {
      // Zone interdite : contour noir continu, distinct de la zone de service sans la couleur.
      id: 'zones-line-forbidden',
      type: 'line',
      source: ZONES_SOURCE,
      filter: ['!', isService],
      layout: { 'line-join': 'round' },
      paint: {
        'line-color': MAP_COLORS.black,
        'line-width': ['case', selected, 4, 2.5],
      },
    },
    ...(zoneLabels ? [zoneLabelLayer()] : []),
    {
      id: 'draft-fill',
      type: 'fill',
      source: DRAFT_SOURCE,
      filter: ['==', ['geometry-type'], 'Polygon'],
      paint: { 'fill-color': MAP_COLORS.yellow, 'fill-opacity': 0.3 },
    },
    {
      // Jaune sur fond clair : contour noir, pour un contraste d'au moins 3:1 (charte § 2).
      id: 'draft-line',
      type: 'line',
      source: DRAFT_SOURCE,
      layout: { 'line-join': 'round', 'line-cap': 'round' },
      paint: { 'line-color': MAP_COLORS.black, 'line-width': 3 },
    },
  ] as LayerSpecification[];
}

/**
 * Style complet : couches du fond Protomaps (schéma v4, `@protomaps/basemaps` 5), aux couleurs
 * de fond de la charte, puis calques des zones. Pas de `sprite` : aucune icône n'est servie.
 */
export function zoneMapStyle(
  origin: string,
  options: ZoneMapStyleOptions = {},
): StyleSpecification {
  const flavor = {
    ...namedFlavor('light'),
    background: MAP_COLORS.background,
    earth: MAP_COLORS.background,
  };
  return {
    version: 8,
    glyphs: glyphsUrl(origin),
    sources: {
      [BASEMAP_SOURCE]: { type: 'vector', url: pmtilesUrl(origin) },
      [ZONES_SOURCE]: { type: 'geojson', data: zoneFeatures([], null) },
      [DRAFT_SOURCE]: { type: 'geojson', data: draftFeatures(null) },
    },
    layers: [
      ...(layers(BASEMAP_SOURCE, flavor, { lang: 'fr' }) as LayerSpecification[]),
      ...zoneLayers(options.zoneLabels ?? true),
    ],
  };
}

function ring(positions: readonly Position[]): number[][] {
  return positions.map(([lng, lat]) => [lng, lat]);
}

/** Zones existantes en entités GeoJSON (`id`, `name`, `type`, `selected`). */
export function zoneFeatures(zones: readonly Zone[], selectedId: string | null): FeatureCollection {
  return {
    type: 'FeatureCollection',
    features: zones.map((zone) => ({
      type: 'Feature',
      properties: {
        id: zone.id,
        name: zone.name,
        type: zone.type,
        selected: zone.id === selectedId,
      },
      geometry: { type: 'Polygon', coordinates: zone.geometry.coordinates.map(ring) },
    })),
  };
}

/**
 * Tracé en entités GeoJSON : le polygone fermé dès 3 sommets (avec ses trous), sinon la ligne
 * des sommets déjà posés.
 */
export function draftFeatures(draft: PolygonDraft | null): FeatureCollection {
  const vertices = draft?.vertices ?? [];
  let geometry: Geometry | null = null;
  if (vertices.length >= 3) {
    geometry = {
      type: 'Polygon',
      coordinates: [ring([...vertices, vertices[0]]), ...(draft?.holes ?? []).map(ring)],
    };
  } else if (vertices.length === 2) {
    geometry = { type: 'LineString', coordinates: ring(vertices) };
  }
  return {
    type: 'FeatureCollection',
    features: geometry ? [{ type: 'Feature', properties: {}, geometry }] : [],
  };
}
