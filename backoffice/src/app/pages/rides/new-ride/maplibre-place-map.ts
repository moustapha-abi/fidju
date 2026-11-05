import {
  AttributionControl,
  LngLatBounds,
  Map as MapLibreMap,
  MapMouseEvent,
  Marker,
  NavigationControl,
} from 'maplibre-gl';

import { Position } from '../../../api/zone.models';
import { prepareMapLibre, watchBasemap } from '../../pricing-zones/zones/maplibre-setup';
import { attributionHtml, MAP_VIEW, zoneMapStyle } from '../../pricing-zones/zones/zone-map-style';
import { PlacedPoints, PlaceMapOptions, PlaceMapView, PlaceRole } from './place-map-adapter';

const ROLES: readonly PlaceRole[] = ['pickup', 'dropoff'];

/**
 * Carte MapLibre GL des lieux d'une nouvelle course, sur le fond de carte de Ziguinchor servi
 * sous `/carte/` (même style que la carte des zones). Non couverte par les tests unitaires
 * (WebGL) : le formulaire passe par `PlaceMapView`.
 */
export async function createMapLibrePlaceMap(options: PlaceMapOptions): Promise<PlaceMapView> {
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
  map.addControl(
    new AttributionControl({
      compact: false,
      customAttribution: attributionHtml(texts.attribution),
    }),
    'bottom-right',
  );
  watchBasemap(map, () => events.basemapFailed());

  await new Promise<void>((resolve) => map.once('load', () => resolve()));
  map.getCanvas().style.cursor = 'crosshair';
  map.on('click', (event: MapMouseEvent) =>
    events.mapClicked([event.lngLat.lng, event.lngLat.lat]),
  );

  /** Repères : lettre dans une pastille ; décor, le formulaire annonce les lieux en texte. */
  function markerElement(role: PlaceRole): HTMLElement {
    const element = document.createElement('div');
    element.className = `fj-place-marker fj-place-marker-${role}`;
    element.setAttribute('aria-hidden', 'true');
    element.title = texts.markers[role].name;
    element.textContent = texts.markers[role].letter;
    return element;
  }

  const markers = new Map<PlaceRole, Marker>();

  return {
    showPoints(points: PlacedPoints): void {
      for (const role of ROLES) {
        const position = points[role];
        const marker = markers.get(role);
        if (!position) {
          marker?.remove();
          markers.delete(role);
        } else if (marker) {
          marker.setLngLat([...position]);
        } else {
          markers.set(
            role,
            new Marker({ element: markerElement(role) }).setLngLat([...position]).addTo(map),
          );
        }
      }
    },
    center(): Position {
      const { lng, lat } = map.getCenter();
      return [lng, lat];
    },
    reveal(points: PlacedPoints): void {
      const { pickup, dropoff } = points;
      if (pickup && dropoff) {
        // Les deux lieux cadrés, sans zoomer au-delà de la vue actuelle.
        const bounds = new LngLatBounds([...pickup], [...pickup]).extend([...dropoff]);
        map.fitBounds(bounds, { padding: 64, maxZoom: map.getZoom(), duration: 300 });
        return;
      }
      const position = pickup ?? dropoff;
      if (position && !map.getBounds().contains([...position])) {
        map.easeTo({ center: [...position] });
      }
    },
    destroy(): void {
      markers.forEach((marker) => marker.remove());
      markers.clear();
      map.remove();
    },
  };
}
