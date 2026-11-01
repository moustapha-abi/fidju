import {
  AttributionControl,
  GeoJSONSource,
  Map as MapLibreMap,
  MapMouseEvent,
  Marker,
  NavigationControl,
} from 'maplibre-gl';

import { Position, Zone } from '../../../api/zone.models';
import { prepareMapLibre, watchBasemap } from './maplibre-setup';
import { PolygonDraft } from './polygon-draft';
import { ZoneMapOptions, ZoneMapView } from './zone-map-adapter';
import {
  attributionHtml,
  DRAFT_SOURCE,
  draftFeatures,
  MAP_VIEW,
  zoneFeatures,
  zoneMapStyle,
  ZONES_SOURCE,
} from './zone-map-style';

const VERTEX_CLASS = 'fj-vertex';

/**
 * Carte MapLibre GL des zones (L1-TRK-03) sur le fond de carte servi sous `/carte/` par la
 * recette. Non couverte par les tests unitaires (WebGL) : l'écran passe par `ZoneMapView`.
 */
export async function createMapLibreZoneMap(options: ZoneMapOptions): Promise<ZoneMapView> {
  const { container, origin, texts, events } = options;
  await prepareMapLibre(origin);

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

  watchBasemap(map, () => events.basemapFailed());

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
