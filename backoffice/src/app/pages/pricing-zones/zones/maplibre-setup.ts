import { addProtocol, LngLat, Map as MapLibreMap, MapOptions, setWorkerUrl } from 'maplibre-gl';
import { Protocol } from 'pmtiles';

import { constrainView, fitZoom, MAP_VIEW, MapSize } from './map-view';
import { BASEMAP_SOURCE } from './zone-map-style';

/**
 * Préparation commune aux cartes MapLibre du back-office (zones, lieux d'une nouvelle course).
 * Non couverte par les tests unitaires (WebGL) : les écrans passent par leurs adaptateurs.
 */

/**
 * Fil de calcul de MapLibre, copié du paquet `maplibre-gl` dans le build du back-office
 * (`angular.json`) et servi par lui : la CSP du back-office (`worker-src 'self'`) refuse les
 * adresses `blob:` et toute autre origine.
 */
export const MAPLIBRE_WORKER_PATH = '/maplibre/maplibre-gl-worker.mjs';

/**
 * Feuille de style de MapLibre, produite à part par le build (`angular.json`, `inject: false`) :
 * chargée avec la carte seulement, elle ne pèse pas sur le premier affichage du back-office.
 */
export const MAPLIBRE_STYLESHEET_PATH = '/maplibre-gl.css';

function loadStylesheet(origin: string): Promise<void> {
  if (document.querySelector('link[data-fj-maplibre]')) {
    return Promise.resolve();
  }
  return new Promise((resolve, reject) => {
    const link = document.createElement('link');
    link.rel = 'stylesheet';
    link.href = `${origin}${MAPLIBRE_STYLESHEET_PATH}`;
    link.dataset['fjMaplibre'] = '';
    link.onload = () => resolve();
    link.onerror = () => {
      link.remove();
      reject(new Error('Feuille de style de la carte non chargée'));
    };
    document.head.append(link);
  });
}

/** Protocole `pmtiles://`, enregistré une seule fois pour toute l'application. */
let pmtilesRegistered = false;

/** Image vide donnée aux icônes du style Protomaps : aucune icône n'est servie (pas de sprite). */
const EMPTY_IMAGE = { width: 1, height: 1, data: new Uint8Array(4) };

function containerSize(container: HTMLElement): MapSize {
  return { width: container.clientWidth, height: container.clientHeight };
}

/**
 * Options de vue communes (`MAP_VIEW`) : ouverture sur Ziguinchor ville, déplacement dans
 * l'emprise du fond de carte et dézoom jusqu'au département entier, selon la taille de la carte
 * (`constrainView`, qui remplace la contrainte de `maxBounds` de MapLibre).
 */
export function mapViewOptions(container: HTMLElement): Partial<MapOptions> {
  return {
    center: [...MAP_VIEW.center],
    zoom: MAP_VIEW.zoom,
    minZoom: fitZoom(containerSize(container)),
    maxZoom: MAP_VIEW.maxZoom,
    maxBounds: [[...MAP_VIEW.maxBounds[0]], [...MAP_VIEW.maxBounds[1]]],
    transformConstrain: (lngLat, zoom) => {
      const view = constrainView([lngLat.lng, lngLat.lat], zoom, containerSize(container));
      return { center: new LngLat(view.center[0], view.center[1]), zoom: view.zoom };
    },
  };
}

/**
 * Zoom minimal suivi quand la carte change de taille : le bouton « Dézoomer » se désactive au
 * zoom où le département entier est visible.
 */
export function followMapSize(map: MapLibreMap): void {
  map.on('resize', () => map.setMinZoom(fitZoom(containerSize(map.getContainer()))));
}

/** Feuille de style, fil de calcul et protocole `pmtiles://`, avant toute création de carte. */
export async function prepareMapLibre(origin: string): Promise<void> {
  await loadStylesheet(origin);
  setWorkerUrl(`${origin}${MAPLIBRE_WORKER_PATH}`);
  if (!pmtilesRegistered) {
    addProtocol('pmtiles', new Protocol().tile);
    pmtilesRegistered = true;
  }
}

/**
 * Écouteurs communs : icônes manquantes du fond remplacées par une image vide, et échec de
 * lecture du fond de carte (tuiles ou glyphes de `/carte/`) signalé une seule fois.
 */
export function watchBasemap(map: MapLibreMap, basemapFailed: () => void): void {
  map.on('styleimagemissing', (event: { id: string }) => {
    if (!map.hasImage(event.id)) {
      map.addImage(event.id, EMPTY_IMAGE);
    }
  });
  let basemapReported = false;
  map.on('error', (event) => {
    // Erreur de source : MapLibre y joint `sourceId` ; erreur de glyphes : l'adresse lue.
    const sourceId = (event as { sourceId?: unknown }).sourceId;
    const message = event.error?.message ?? '';
    if (!basemapReported && (sourceId === BASEMAP_SOURCE || message.includes('/carte/'))) {
      basemapReported = true;
      basemapFailed();
    }
  });
}
