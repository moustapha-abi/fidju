/**
 * Types des zones (tag `tracking` de `docs/api/openapi.yaml`, L1-TRK-03), recopiés champ pour
 * champ : mêmes noms, mêmes champs obligatoires. Le contrat fait foi : toute évolution s'y fait
 * d'abord, puis ici.
 */
import { DateTimeUtc, PageInfo, Uuid } from './fleet.models';

/**
 * `components.schemas.ZoneType` : `SERVICE`, zone de service (géofence) ; `FORBIDDEN`, zone
 * interdite (modélisée, aucun traitement au lot 1). Pas de zone de tarif (ADR 0007).
 */
export type ZoneType = 'SERVICE' | 'FORBIDDEN';

export const ZONE_TYPES: readonly ZoneType[] = ['SERVICE', 'FORBIDDEN'];

/** Position GeoJSON : `[lng, lat]` en WGS84 (ordre GeoJSON, l'inverse de `GeoPoint`). */
export type Position = readonly [lng: number, lat: number];

/**
 * `components.schemas.GeoJsonPolygon` (RFC 7946) : un anneau extérieur puis, éventuellement, des
 * trous ; chaque anneau est fermé (premier point = dernier point) et compte au moins 4 positions.
 */
export interface GeoJsonPolygon {
  type: 'Polygon';
  coordinates: readonly (readonly Position[])[];
}

/** `components.schemas.Zone`. */
export interface Zone {
  id: Uuid;
  name: string;
  type: ZoneType;
  geometry: GeoJsonPolygon;
  updatedAt: DateTimeUtc;
}

/** `components.schemas.ZoneCreate` : nom de 1 à 100 caractères. */
export interface ZoneCreate {
  name: string;
  type: ZoneType;
  geometry: GeoJsonPolygon;
}

/** `components.schemas.ZoneUpdate` : le type d'une zone ne change pas. */
export interface ZoneUpdate {
  name: string;
  geometry: GeoJsonPolygon;
}

/** `components.schemas.ZonePage`. */
export interface ZonePage extends PageInfo {
  items: Zone[];
}

/** Longueur maximale du nom (`maxLength` de `ZoneCreate` et `ZoneUpdate`). */
export const ZONE_NAME_MAX_LENGTH = 100;
