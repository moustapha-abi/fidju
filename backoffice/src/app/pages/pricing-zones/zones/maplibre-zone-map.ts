import {
  addProtocol,
  AttributionControl,
  GeoJSONSource,
  Map as MapLibreMap,
  MapMouseEvent,
  Marker,
  NavigationControl,
  setWorkerUrl,
} from 'maplibre-gl';
import { Protocol } from 'pmtiles';

import { Position, Zone } from '../../../api/zone.models';
import { PolygonDraft } from './polygon-draft';
import { ZoneMapOptions, ZoneMapView } from './zone-map-adapter';
import {
  attributionHtml,
  BASEMAP_SOURCE,
  DRAFT_SOURCE,
  draftFeatures,
  MAP_VIEW,
  zoneFeatures,
  zoneMapStyle,
  ZONES_SOURCE,
} from './zone-map-style';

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

const VERTEX_CLASS = 'fj-vertex';

/**
 * Carte MapLibre GL des zones (L1-TRK-03) sur le fond de carte servi sous `/carte/` par la
 * recette. Non couverte par les tests unitaires (WebGL) : l'écran passe par `ZoneMapView`.
 */
export async function createMapLibreZoneMap(options: ZoneMapOptions): Promise<ZoneMapView> {
  const { container, origin, texts, events } = options;
  await loadStylesheet(origin);
  setWorkerUrl(`${origin}${MAPLIBRE_WORKER_PATH}`);
  if (!pmtilesRegistered) {
    addProtocol('pmtiles', new Protocol().tile);
    pmtilesRegistered = true;
  }

  const map = new MapLibreMap({
    container,
    style: zoneMapStyle(origin),
    center: [...MAP_VIEW.center],
    zoom: MAP_VIEW.zoom,
    minZoom: MAP_VIEW.minZoom,
    maxZoom: MAP_VIEW.maxZoom,
    maxBounds: [[...MAP_VIEW.maxBounds[0]], [...MAP_VIEW.maxBounds[1]]],
    // Carte à plat, nord en haut : rotation et inclinaison inutiles pour tracer une zone.
    dragRotate: false,
    pitchWithRotate: false,
    touchPitch: false,
    attributionControl: false,
    locale: {
      'Map.Title': texts.mapLabel,
      'NavigationControl.ZoomIn': texts.zoomIn,
      'NavigationControl.ZoomOut': texts.zoomOut,
      'NavigationControl.ResetBearing': texts.resetBearing,
      'AttributionControl.ToggleAttribution': texts.toggleAttribution,
    },
  });
  map.touchZoomRotate.disableRotation();
  map.keyboard.disableRotation();
  map.addControl(new NavigationControl({ showCompass: false }), 'top-right');
  // Attribution OpenStreetMap toujours dépliée (ODbL), quelle que soit la largeur de la carte.
  map.addControl(
    new AttributionControl({
      compact: false,
      customAttribution: attributionHtml(texts.attribution),
    }),
    'bottom-right',
  );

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
      events.basemapFailed();
    }
  });

  await new Promise<void>((resolve) => map.once('load', () => resolve()));

  let drafting = false;
  let markers: Marker[] = [];

  map.on('click', (event: MapMouseEvent) => {
    const target = event.originalEvent.target;
    if (target instanceof Element && target.closest(`.${VERTEX_CLASS}`)) {
      return;
    }
    if (drafting) {
      events.mapClicked([event.lngLat.lng, event.lngLat.lat]);
      return;
    }
    const [feature] = map.queryRenderedFeatures(event.point, { layers: ['zones-fill'] });
    const id = feature?.properties?.['id'];
    if (typeof id === 'string') {
      events.zoneClicked(id);
    }
  });
  map.on('mouseenter', 'zones-fill', () => {
    if (!drafting) map.getCanvas().style.cursor = 'pointer';
  });
  map.on('mouseleave', 'zones-fill', () => {
    map.getCanvas().style.cursor = drafting ? 'crosshair' : '';
  });

  function source(id: string): GeoJSONSource | undefined {
    return map.getSource<GeoJSONSource>(id);
  }

  function vertexElement(index: number): HTMLElement {
    const element = document.createElement('div');
    element.className = VERTEX_CLASS;
    // Le tracé au clavier passe par la liste des sommets du volet : ces poignées sont pour la
    // souris et le doigt seulement.
    element.setAttribute('aria-hidden', 'true');
    element.title = texts.vertex(index + 1);
    const dot = document.createElement('span');
    dot.className = 'fj-vertex-dot';
    dot.textContent = String(index + 1);
    element.append(dot);
    element.addEventListener('click', (event) => {
      event.stopPropagation();
      events.vertexClicked(index);
    });
    return element;
  }

  function showMarkers(draft: PolygonDraft | null): void {
    const vertices = draft?.vertices ?? [];
    if (markers.length !== vertices.length) {
      markers.forEach((marker) => marker.remove());
      markers = vertices.map((_, index) => {
        const marker = new Marker({ element: vertexElement(index), draggable: true });
        marker.on('dragend', () => {
          const { lng, lat } = marker.getLngLat();
          events.vertexMoved(index, [lng, lat]);
        });
        return marker;
      });
      markers.forEach((marker, index) => marker.setLngLat([...vertices[index]]).addTo(map));
    } else {
      markers.forEach((marker, index) => marker.setLngLat([...vertices[index]]));
    }
    markers.forEach((marker, index) =>
      marker.getElement().classList.toggle('fj-vertex-selected', draft?.selected === index),
    );
  }

  return {
    showZones(zones: readonly Zone[], selectedId: string | null): void {
      source(ZONES_SOURCE)?.setData(zoneFeatures(zones, selectedId));
    },
    showDraft(draft: PolygonDraft | null): void {
      drafting = draft !== null;
      map.getCanvas().style.cursor = drafting ? 'crosshair' : '';
      source(DRAFT_SOURCE)?.setData(draftFeatures(draft));
      // Noms des zones masqués pendant le tracé : ils gêneraient la pose des sommets.
      map.setLayoutProperty('zones-label', 'visibility', drafting ? 'none' : 'visible');
      showMarkers(draft);
    },
    fitBounds(bounds: readonly [Position, Position]): void {
      map.fitBounds([[...bounds[0]], [...bounds[1]]], { padding: 48, maxZoom: 16 });
    },
    centerOn(position: Position): void {
      map.easeTo({ center: [...position] });
    },
    center(): Position {
      const { lng, lat } = map.getCenter();
      return [lng, lat];
    },
    destroy(): void {
      markers.forEach((marker) => marker.remove());
      markers = [];
      map.remove();
    },
  };
}
