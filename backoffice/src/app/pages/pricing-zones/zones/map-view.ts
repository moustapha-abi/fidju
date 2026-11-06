import { Position } from '../../../api/zone.models';

/*
 * Vue commune des cartes du back-office (« Tarifs et zones », « Flotte en direct », « Nouvelle
 * course ») : ouverture sur Ziguinchor ville, déplacement et dézoom jusqu'au département entier
 * (L1-TRK-04, partie 2). Fonctions pures, testées sans WebGL ; `maplibre-setup.ts` les branche sur
 * MapLibre.
 */

/**
 * Emprise du fond de carte `/carte/ziguinchor.pmtiles`, ordre ouest, sud, est, nord : le
 * département de Ziguinchor (relation OSM 5568936 : 12,36 à 12,65 N, −16,54 à −15,89 E) plus une
 * marge de 0,02° de chaque côté. Recopie de `EMPRISE` dans `infra/recette/carte/extraire.py` (et
 * du README de la recette, « Fond de carte ») : `map-view.spec.ts` relit ce script et échoue si
 * les deux valeurs divergent.
 */
export const BASEMAP_EXTENT = [-16.56, 12.34, -15.87, 12.67] as const;

/** Taille d'une tuile vectorielle dans MapLibre : le monde entier mesure 512 × 2^zoom pixels. */
export const TILE_SIZE = 512;

/**
 * Vue des cartes : ouverture centrée sur Ziguinchor ville au zoom 13 (inchangée), déplacement
 * limité à l'emprise du fond de carte (`maxBounds`).
 *
 * `minZoom` n'est qu'un plancher. Le dézoom s'arrête en réalité au zoom où l'emprise du fond de
 * carte remplit la carte sur l'un de ses deux axes (`fitZoom`, d'après la taille de la carte) :
 * l'emprise, donc le département entier, est alors visible, et la carte ne montre jamais une
 * bande hors des tuiles servies. Calcul, pour une carte de W × H pixels et une emprise de
 * Δx × Δy (fractions du monde en projection de Mercator : Δx = 0,69° / 360°, Δy ≈ 0,338° / 360°
 * à cette latitude) : la carte montre W / (512 × 2^z) du monde en largeur, d'où
 * fitZoom = log2(min(W / Δx, H / Δy) / 512).
 *
 * À 1280 px de large (menu de 264 px, marges de 40 px : contenu de 936 px), largeur de la carte
 * qui limite : « Tarifs et zones » 496 × 560 px (volet de 380 px) → zoom 8,98 ; « Flotte en
 * direct » 580 × 480 px (liste de 336 px, fenêtre de 800 px de haut) → 9,21 ; « Nouvelle course »
 * 416 × 280 px (volet de 460 px) → 8,73, et 8,67 avec une barre de défilement de 15 px. Le plancher
 * de 8,5 reste sous ces valeurs : c'est bien `fitZoom` qui s'applique. Les tuiles des zooms 0 à 15
 * sont servies, celles des zooms 0 à 10 bien plus larges que l'emprise : aucun zoom de cette plage
 * n'affiche une carte vide.
 */
export const MAP_VIEW = {
  center: [-16.27, 12.57] as Position,
  maxBounds: [
    [BASEMAP_EXTENT[0], BASEMAP_EXTENT[1]],
    [BASEMAP_EXTENT[2], BASEMAP_EXTENT[3]],
  ] as [Position, Position],
  zoom: 13,
  minZoom: 8.5,
  maxZoom: 18,
} as const;

/** Taille de la carte en pixels CSS. */
export interface MapSize {
  width: number;
  height: number;
}

/** Abscisse de Mercator, de 0 (180° O) à 1 (180° E). */
export function mercatorX(lng: number): number {
  return (180 + lng) / 360;
}

/** Ordonnée de Mercator, de 0 (nord) à 1 (sud). */
export function mercatorY(lat: number): number {
  return (180 - (180 / Math.PI) * Math.log(Math.tan(Math.PI / 4 + (lat * Math.PI) / 360))) / 360;
}

function lngFromMercatorX(x: number): number {
  return x * 360 - 180;
}

function latFromMercatorY(y: number): number {
  return (360 / Math.PI) * Math.atan(Math.exp(((180 - y * 360) * Math.PI) / 180)) - 90;
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(Math.max(value, min), max);
}

/**
 * Zoom minimal d'une carte de cette taille : celui où l'emprise du fond de carte remplit la carte
 * sur un axe, jamais sous le plancher `MAP_VIEW.minZoom`.
 */
export function fitZoom(size: MapSize, view: typeof MAP_VIEW = MAP_VIEW): number {
  const [[west, south], [east, north]] = view.maxBounds;
  const spanX = mercatorX(east) - mercatorX(west);
  const spanY = mercatorY(south) - mercatorY(north);
  if (size.width <= 0 || size.height <= 0) {
    return view.minZoom;
  }
  const zoom = Math.log2(Math.min(size.width / spanX, size.height / spanY) / TILE_SIZE);
  return clamp(zoom, view.minZoom, view.maxZoom);
}

/** Centre d'un axe : la vue reste dans l'emprise, ou centrée sur elle si elle est plus large. */
function constrainAxis(value: number, min: number, max: number, halfView: number): number {
  if (max - min <= 2 * halfView) {
    return (min + max) / 2;
  }
  return clamp(value, min + halfView, max - halfView);
}

/**
 * Contrainte de la vue, à la place de celle de MapLibre : avec `maxBounds`, MapLibre zoome
 * jusqu'à ce que la carte entière tienne dans l'emprise, sur les deux axes ; l'emprise du
 * département, deux fois plus large que haute, ne tiendrait jamais dans une carte presque carrée.
 * Ici, le zoom reste entre `fitZoom` et `maxZoom`, et, sur chaque axe, la vue reste dans l'emprise
 * quand elle est plus petite qu'elle, ou centrée sur l'emprise quand elle est plus grande.
 */
export function constrainView(
  center: Position,
  zoom: number,
  size: MapSize,
  view: typeof MAP_VIEW = MAP_VIEW,
): { center: Position; zoom: number } {
  const constrainedZoom = clamp(zoom, fitZoom(size, view), view.maxZoom);
  const world = TILE_SIZE * 2 ** constrainedZoom;
  const [[west, south], [east, north]] = view.maxBounds;
  const x = constrainAxis(
    mercatorX(center[0]),
    mercatorX(west),
    mercatorX(east),
    size.width / 2 / world,
  );
  const y = constrainAxis(
    mercatorY(center[1]),
    mercatorY(north),
    mercatorY(south),
    size.height / 2 / world,
  );
  return { center: [lngFromMercatorX(x), latFromMercatorY(y)], zoom: constrainedZoom };
}
