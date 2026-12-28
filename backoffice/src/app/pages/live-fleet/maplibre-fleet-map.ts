import {
  AttributionControl,
  GeoJSONSource,
  Map as MapLibreMap,
  Marker,
  NavigationControl,
} from 'maplibre-gl';

import { Zone } from '../../api/zone.models';
import {
  followMapSize,
  mapViewOptions,
  prepareMapLibre,
  watchBasemap,
} from '../pricing-zones/zones/maplibre-setup';
import {
  attributionHtml,
  zoneFeatures,
  zoneMapStyle,
  ZONES_SOURCE,
} from '../pricing-zones/zones/zone-map-style';
import { AlertMapMarker, FleetMapMarker, FleetMapOptions, FleetMapView } from './fleet-map-adapter';
import { fillAlertMarker, fillFleetMarker } from './fleet-marker-element';
import { FLEET_MARKER_OFFSET_X } from './fleet-marker-geometry';

/** Zoom minimal quand l'opérateur centre la carte sur un tricycle depuis la liste. */
const CENTER_MIN_ZOOM = 15;

/**
 * Carte MapLibre GL de « Flotte en direct » (L1-TRK-01), sur le fond de carte de Ziguinchor servi
 * sous `/carte/` : même style, même vue et mêmes calques de zones que la carte des zones, sauf le
 * nom de la zone, donné par la légende de l'écran pour ne pas masquer les repères. Non
 * couverte par les tests unitaires (WebGL) : l'écran passe par `FleetMapView`.
 */
export async function createMapLibreFleetMap(options: FleetMapOptions): Promise<FleetMapView> {
  const { container, origin, texts, events } = options;
  await prepareMapLibre(origin);

  const map = new MapLibreMap({
    container,
    // Sans le nom de la zone en son centre : il chevauchait les repères des tricycles (#263). La
    // légende de l'écran nomme la zone de service.
    style: zoneMapStyle(origin, { zoneLabels: false }),
    ...mapViewOptions(container),
    // Carte à plat, nord en haut, comme les autres cartes du back-office.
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
  followMapSize(map);

  await new Promise<void>((resolve) => map.once('load', () => resolve()));

  const markers = new Map<string, Marker>();
  const alertMarkers = new Map<string, Marker>();

  function element(id: string): HTMLElement {
    const created = document.createElement('div');
    created.setAttribute('aria-hidden', 'true');
    created.addEventListener('click', (event) => {
      event.stopPropagation();
      events.vehicleClicked(id);
    });
    return created;
  }

  return {
    showZones(zones: readonly Zone[]): void {
      map.getSource<GeoJSONSource>(ZONES_SOURCE)?.setData(zoneFeatures(zones, null));
    },
    showVehicles(list: readonly FleetMapMarker[], selectedId: string | null): void {
      const wanted = new Set(list.map((item) => item.id));
      for (const [id, marker] of markers) {
        if (!wanted.has(id)) {
          marker.remove();
          markers.delete(id);
        }
      }
      for (const item of list) {
        let marker = markers.get(item.id);
        if (!marker) {
          marker = new Marker({
            element: element(item.id),
            // Centre du disque sur la position, malgré la marge tactile à gauche du disque.
            anchor: 'left',
            offset: [FLEET_MARKER_OFFSET_X, 0],
          });
          marker.setLngLat([...item.position]).addTo(map);
          markers.set(item.id, marker);
        } else {
          marker.setLngLat([...item.position]);
        }
        fillFleetMarker(marker.getElement(), item, item.id === selectedId);
        // Le tricycle choisi passe au-dessus des autres.
        marker.getElement().style.zIndex = item.id === selectedId ? '2' : '1';
      }
    },
    showAlerts(list: readonly AlertMapMarker[], selectedId: string | null): void {
      const wanted = new Set(list.map((item) => item.id));
      for (const [id, marker] of alertMarkers) {
        if (!wanted.has(id)) {
          marker.remove();
          alertMarkers.delete(id);
        }
      }
      for (const item of list) {
        let marker = alertMarkers.get(item.id);
        if (!marker) {
          const created = document.createElement('div');
          created.setAttribute('aria-hidden', 'true');
          marker = new Marker({ element: created, anchor: 'center' });
          marker.setLngLat([...item.position]).addTo(map);
          alertMarkers.set(item.id, marker);
        } else {
          marker.setLngLat([...item.position]);
        }
        fillAlertMarker(marker.getElement(), item, item.id === selectedId);
        // Tablette silencieuse sous les tricycles (1 et 2) : le repère du tricycle reste lisible et
        // cliquable. Alerte de sécurité au-dessus de tout (3) : elle ne doit jamais être masquée.
        marker.getElement().style.zIndex = item.kind === 'safety' ? '3' : '0';
      }
    },
    fitBounds(bounds): void {
      map.fitBounds([[...bounds[0]], [...bounds[1]]], { padding: 32, maxZoom: 16, duration: 0 });
    },
    centerOn(position): void {
      map.easeTo({ center: [...position], zoom: Math.max(map.getZoom(), CENTER_MIN_ZOOM) });
    },
    contains(position): boolean {
      return map.getBounds().contains([...position]);
    },
    panTo(position): void {
      // Sans `essential` : MapLibre supprime l'animation avec `prefers-reduced-motion`, comme pour
      // `centerOn`.
      map.easeTo({ center: [...position] });
    },
    resize(): void {
      map.resize();
    },
    destroy(): void {
      markers.forEach((marker) => marker.remove());
      markers.clear();
      alertMarkers.forEach((marker) => marker.remove());
      alertMarkers.clear();
      map.remove();
    },
  };
}
