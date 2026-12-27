import { InjectionToken } from '@angular/core';

import { Position, Zone } from '../../api/zone.models';

/** État d'un tricycle sur la carte : valeur de `DriverAvailability`, ou valeur inconnue. */
export type FleetMarkerState = 'ON_RIDE' | 'AVAILABLE' | 'OFF_DUTY' | 'UNKNOWN';

/**
 * Tricycle dessiné sur la carte. Les textes sont déjà traduits : l'état est toujours écrit en
 * clair à côté du disque, jamais porté par la seule couleur.
 */
export interface FleetMapMarker {
  /** Identifiant du véhicule. */
  readonly id: string;
  readonly position: Position;
  /**
   * Numéro du tricycle (`fleetNumber`), écrit dans le disque de 36 px. `null` quand le véhicule
   * n'en a pas : le disque reste vide et l'immatriculation passe dans l'étiquette.
   */
  readonly fleetNumber: string | null;
  /** Immatriculation, écrite dans l'étiquette au-dessus de l'état quand il n'y a pas de numéro. */
  readonly plateNumber: string;
  readonly state: FleetMarkerState;
  /** Libellé de l'état, écrit à côté du disque. */
  readonly stateText: string;
  /** Tablette silencieuse (alerte ouverte) : libellé ajouté sous l'état, sinon `null`. */
  readonly silentText: string | null;
  /**
   * Marqueur grisé (charte § 7) : position qui n'est plus suivie en direct (tricycle hors
   * service, dont la position est la dernière du service, ou tablette silencieuse).
   */
  readonly dimmed: boolean;
  /** Infobulle : immatriculation, état, heure de la position. */
  readonly title: string;
}

/**
 * Position d'une alerte sur la carte. Dernière position connue d'une tablette silencieuse (alerte `TABLET_SILENT`, L1-TRK-02) : cercle
 * en pointillé, distinct du repère du tricycle, avec une étiquette écrite en clair. Décor pour les
 * lecteurs d'écran : le panneau des tablettes silencieuses donne les mêmes informations en texte.
 */
export interface AlertMapMarker {
  /** Identifiant de l'alerte. */
  readonly id: string;
  /**
   * `safety` : position d'une alerte de sécurité (`SAFETY`), repère rouge au-dessus des tricycles ;
   * absent : dernière position connue d'une tablette silencieuse.
   */
  readonly kind?: 'safety' | 'zone';
  readonly position: Position;
  /** Étiquette écrite sous le cercle. */
  readonly label: string;
  /** Infobulle : immatriculation et heure de la dernière position connue. */
  readonly title: string;
}

/**
 * Carte de la flotte vue par l'écran : un petit adaptateur, pour que l'écran et ses tests ne
 * dépendent ni de MapLibre GL ni de WebGL (même principe que la carte des zones). L'implémentation
 * réelle (`maplibre-fleet-map.ts`) n'est chargée qu'à l'ouverture de la carte.
 */
export interface FleetMapView {
  /** Zones de service dessinées sous les tricycles. */
  showZones(zones: readonly Zone[]): void;
  /** Tricycles qui ont une position, le véhicule choisi mis en avant. */
  showVehicles(markers: readonly FleetMapMarker[], selectedId: string | null): void;
  /**
   * Dernières positions connues des tablettes silencieuses, sous les tricycles ; l'alerte choisie
   * mise en avant.
   */
  showAlerts(markers: readonly AlertMapMarker[], selectedId: string | null): void;
  /** Cadre la carte sur une emprise `[[ouest, sud], [est, nord]]`. */
  fitBounds(bounds: readonly [Position, Position]): void;
  /** Centre la carte sur une position (zoom rapproché si la carte est trop éloignée). */
  centerOn(position: Position): void;
  /** La position est-elle dans les limites visibles de la carte ? */
  contains(position: Position): boolean;
  /** Recentre la carte sur une position sans changer le zoom. */
  panTo(position: Position): void;
  /** Le cadre de la carte a changé de taille. */
  resize(): void;
  destroy(): void;
}

/** Ce que la carte signale à l'écran. */
export interface FleetMapEvents {
  /** Tricycle choisi à la souris ou au doigt sur la carte. */
  vehicleClicked(vehicleId: string): void;
  /** Le fond de carte (tuiles ou glyphes de `/carte/`) n'a pas pu être lu. */
  basemapFailed(): void;
}

/** Textes de la carte, déjà traduits (`fr.json`). */
export interface FleetMapTexts {
  /** Nom accessible du canevas de la carte. */
  readonly mapLabel: string;
  /** Attribution OpenStreetMap, obligatoire (ODbL). */
  readonly attribution: string;
  readonly zoomIn: string;
  readonly zoomOut: string;
  readonly resetBearing: string;
  readonly toggleAttribution: string;
}

export interface FleetMapOptions {
  readonly container: HTMLElement;
  /** Origine du back-office : le fond de carte est servi sous `/carte/` sur la même origine. */
  readonly origin: string;
  readonly texts: FleetMapTexts;
  readonly events: FleetMapEvents;
}

export type FleetMapFactory = (options: FleetMapOptions) => Promise<FleetMapView>;

/** Fabrique de la carte : MapLibre GL, chargé à la demande (paquet séparé du reste de l'écran). */
export const FLEET_MAP_FACTORY = new InjectionToken<FleetMapFactory>('FLEET_MAP_FACTORY', {
  providedIn: 'root',
  factory: () => (options) =>
    import('./maplibre-fleet-map').then((module) => module.createMapLibreFleetMap(options)),
});
