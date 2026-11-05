import {
  AttributionControl,
  GeoJSONSource,
  Map as MapLibreMap,
  Marker,
  NavigationControl,
} from 'maplibre-gl';

import { Zone } from '../../api/zone.models';
import { prepareMapLibre, watchBasemap } from '../pricing-zones/zones/maplibre-setup';
import {
  attributionHtml,
  MAP_VIEW,
  zoneFeatures,
  zoneMapStyle,
  ZONES_SOURCE,
} from '../pricing-zones/zones/zone-map-style';
import { FleetMapMarker, FleetMapOptions, FleetMapView } from './fleet-map-adapter';
import { FLEET_MARKER_OFFSET_X } from './fleet-marker-geometry';

/** Zoom minimal quand l'opérateur centre la carte sur un tricycle depuis la liste. */
const CENTER_MIN_ZOOM = 15;

/**
 * Carte MapLibre GL de « Flotte en direct » (L1-TRK-01), sur le fond de carte de Ziguinchor servi
 * sous `/carte/` : même style, même vue et mêmes calques de zones que la carte des zones. Non
 * couverte par les tests unitaires (WebGL) : l'écran passe par `FleetMapView`.
 */
export async function createMapLibreFleetMap(options: FleetMapOptions): Promise<FleetMapView> {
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

  await new Promise<void>((resolve) => map.once('load', () => resolve()));

  const markers = new Map<string, Marker>();

  /**
   * Tricycle : disque jaune cerclé de noir avec son numéro, pastille d'état, et l'état écrit en
   * clair à côté (charte § 7). Décor pour les lecteurs d'écran : la liste des véhicules donne les
   * mêmes informations en texte, et le clic sur la carte n'est qu'un raccourci de la souris.
   */
  function fill(element: HTMLElement, marker: FleetMapMarker, selected: boolean): void {
    // Les classes de MapLibre (`maplibregl-marker`…) placent le repère : seules les nôtres changent.
    Array.from(element.classList)
      .filter((name) => name.startsWith('fj-fleet-marker-'))
      .forEach((name) => element.classList.remove(name));
    element.classList.add('fj-fleet-marker', `fj-fleet-marker-${marker.state}`);
    element.classList.toggle('fj-fleet-marker-dimmed', marker.dimmed);
    element.classList.toggle('fj-fleet-marker-selected', selected);
    element.title = marker.title;
    const disc = document.createElement('span');
    disc.className = 'fj-fleet-disc';
    disc.textContent = marker.label;
    const dot = document.createElement('span');
    dot.className = 'fj-fleet-dot';
    disc.append(dot);
    const chip = document.createElement('span');
    chip.className = 'fj-fleet-chip';
    const state = document.createElement('span');
    state.className = 'fj-fleet-state';
    state.textContent = marker.stateText;
    chip.append(state);
    if (marker.silentText) {
      const silent = document.createElement('span');
      silent.className = 'fj-fleet-silent';
      silent.textContent = marker.silentText;
      chip.append(silent);
    }
    element.replaceChildren(disc, chip);
  }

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
        fill(marker.getElement(), item, item.id === selectedId);
        // Le tricycle choisi passe au-dessus des autres.
        marker.getElement().style.zIndex = item.id === selectedId ? '2' : '1';
      }
    },
    fitBounds(bounds): void {
      map.fitBounds([[...bounds[0]], [...bounds[1]]], { padding: 32, maxZoom: 16, duration: 0 });
    },
    centerOn(position): void {
      map.easeTo({ center: [...position], zoom: Math.max(map.getZoom(), CENTER_MIN_ZOOM) });
    },
    destroy(): void {
      markers.forEach((marker) => marker.remove());
      markers.clear();
      map.remove();
    },
  };
}
