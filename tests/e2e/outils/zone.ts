import { ClientApi, nouvelleCle, type Lieu, type Point } from './api';
import { lireConfig } from './config';

/** Polygone GeoJSON du contrat : anneaux fermés de couples `[lng, lat]`. */
export interface Polygone {
  type: 'Polygon';
  coordinates: number[][][];
}

export interface Zone {
  id: string;
  name: string;
  type: 'SERVICE' | 'FORBIDDEN';
  geometry: Polygone;
}

interface Repere {
  id: string;
  name: string;
  neighborhood?: string | null;
  point: Point;
}

/**
 * Vrai si le point est dans l'anneau extérieur du polygone (tir de rayon). Les trous éventuels sont ignorés : la zone
 * de service du lot 1 est un contour simple (L1-TRK-03, L1-TRK-04).
 */
export function pointDansPolygone(point: Point, polygone: Polygone): boolean {
  const anneau = polygone.coordinates[0];
  if (!anneau || anneau.length < 4) {
    return false;
  }
  let dedans = false;
  for (let i = 0, j = anneau.length - 1; i < anneau.length; j = i, i += 1) {
    const [xi, yi] = anneau[i] as [number, number];
    const [xj, yj] = anneau[j] as [number, number];
    const franchit = yi > point.lat !== yj > point.lat;
    if (franchit && point.lng < ((xj - xi) * (point.lat - yi)) / (yj - yi) + xi) {
      dedans = !dedans;
    }
  }
  return dedans;
}

/** Vrai si le point est dans au moins une des zones. */
export function pointDansUneZone(point: Point, zones: Zone[]): boolean {
  return zones.some((zone) => pointDansPolygone(point, zone.geometry));
}

/**
 * Deux points distincts à l'intérieur de la zone, calculés depuis son contour : le milieu de son emprise et un point à
 * un quart de l'emprise. Rendu `undefined` si aucun des deux n'est dans la zone (contour très concave).
 */
export function pointsDeSecoursDansZone(zone: Zone): [Point, Point] | undefined {
  const anneau = zone.geometry.coordinates[0] ?? [];
  const longitudes = anneau.map((couple) => couple[0] as number);
  const latitudes = anneau.map((couple) => couple[1] as number);
  const [minLng, maxLng] = [Math.min(...longitudes), Math.max(...longitudes)];
  const [minLat, maxLat] = [Math.min(...latitudes), Math.max(...latitudes)];
  const milieu: Point = { lat: (minLat + maxLat) / 2, lng: (minLng + maxLng) / 2 };
  const quart: Point = { lat: minLat + (maxLat - minLat) / 4, lng: minLng + (maxLng - minLng) / 4 };
  if (pointDansPolygone(milieu, zone.geometry) && pointDansPolygone(quart, zone.geometry)) {
    return [milieu, quart];
  }
  return undefined;
}

/**
 * Un lieu hors de toutes les zones données, calculé depuis leurs contours : un point à deux fois la hauteur de
 * l'emprise au-delà de son bord nord, puis au-delà de son bord sud, de son bord est et de son bord ouest, jusqu'au
 * premier qui n'est dans aucune zone. Rendu `undefined` si aucun candidat ne convient (zones qui couvrent tout).
 * Jamais de coordonnées écrites en dur : le point vient des zones lues au cœur (catalogue, préalable P4).
 */
export function lieuHorsZone(zones: Zone[]): Lieu | undefined {
  const couples = zones.flatMap((zone) => zone.geometry.coordinates[0] ?? []);
  if (couples.length === 0) {
    return undefined;
  }
  const longitudes = couples.map((couple) => couple[0] as number);
  const latitudes = couples.map((couple) => couple[1] as number);
  const [minLng, maxLng] = [Math.min(...longitudes), Math.max(...longitudes)];
  const [minLat, maxLat] = [Math.min(...latitudes), Math.max(...latitudes)];
  const hauteur = Math.max(maxLat - minLat, 0.01);
  const largeur = Math.max(maxLng - minLng, 0.01);
  const milieu: Point = { lat: (minLat + maxLat) / 2, lng: (minLng + maxLng) / 2 };
  const candidats: Point[] = [
    { lat: maxLat + 2 * hauteur, lng: milieu.lng },
    { lat: minLat - 2 * hauteur, lng: milieu.lng },
    { lat: milieu.lat, lng: maxLng + 2 * largeur },
    { lat: milieu.lat, lng: minLng - 2 * largeur },
  ].filter((point) => Math.abs(point.lat) <= 90 && Math.abs(point.lng) <= 180);
  const point = candidats.find((candidat) => !pointDansUneZone(candidat, zones));
  return point ? { point, label: "Point d essai hors zone" } : undefined;
}

/**
 * Zone d'essai créée quand la base de développement n'a aucune zone de service (le cœur refuse alors toute estimation
 * avec `422 OUTSIDE_SERVICE_AREA`, `backend/README.md`, « Estimation du prix »). Rectangle sur la ville de Ziguinchor,
 * qui contient le centre-ville.
 */
export const ZONE_D_ESSAI: { name: string; geometry: Polygone } = {
  name: "Zone d'essai e2e (pile de développement)",
  geometry: {
    type: 'Polygon',
    coordinates: [
      [
        // Anneau extérieur dans le sens inverse des aiguilles d'une montre (RFC 7946), fermé.
        [-16.3, 12.53],
        [-16.22, 12.53],
        [-16.22, 12.62],
        [-16.3, 12.62],
        [-16.3, 12.53],
      ],
    ],
  },
};

/** Départ et arrivée de la saisie opérateur, tous deux dans la zone de service lue au cœur. */
export interface DecorCourse {
  zones: Zone[];
  depart: Lieu;
  arrivee: Lieu;
  /** `true` si la zone a été créée par le scénario faute de zone existante. */
  zoneCreee: boolean;
}

/**
 * Destination de secours d'un nettoyage : la fin de course d'une course hélée sans destination est refusée
 * (`422 DROPOFF_REQUIRED`, contrat `completeRide`). Retourne l'arrivée du décor (un repère ou un point de la zone de
 * service lue au cœur) seulement si la course lue n'a pas de destination ; sinon `undefined`, et la course est
 * terminée sans rien ajouter.
 */
export function destinationDeSecours(course: { dropoff?: Lieu | null }, decor: DecorCourse): Lieu | undefined {
  return course.dropoff ? undefined : decor.arrivee;
}

/**
 * Prépare le décor : lit les zones `SERVICE` (`listZones`), en crée une d'essai si aucune n'existe et si la
 * configuration l'autorise (compte `gestionnaire-test`, `createZone`), puis choisit deux repères (`listLandmarks`) dans
 * la zone, ou à défaut deux points calculés depuis son contour. Les points « dans la zone » ne sont jamais écrits en
 * dur : ils viennent de la zone lue (catalogue, préalable P4).
 */
export async function preparerDecor(operateur: ClientApi): Promise<DecorCourse> {
  const config = lireConfig();
  let zones = await operateur.parcourirPages<Zone>('/api/v1/zones', { type: 'SERVICE' });
  let zoneCreee = false;
  if (zones.length === 0) {
    if (!config.createServiceAreaIfMissing) {
      throw new Error(
        'Aucune zone de service en base et FIDJU_E2E_CREATE_SERVICE_AREA désactivée : créer une zone SERVICE ' +
          '(createZone) avant de lancer les scénarios.',
      );
    }
    const gestionnaire = new ClientApi('gestionnaire-test', config);
    const creation = await gestionnaire.requete<Zone>('POST', '/api/v1/zones', {
      corps: { name: ZONE_D_ESSAI.name, type: 'SERVICE', geometry: ZONE_D_ESSAI.geometry },
      cle: nouvelleCle(),
    });
    if (creation.statut !== 201) {
      throw new Error(`createZone refusé : HTTP ${creation.statut} ${creation.code ?? ''}`);
    }
    zones = [creation.corps];
    zoneCreee = true;
  }

  const reperes = await operateur.parcourirPages<Repere>('/api/v1/places/landmarks');
  const dansLaZone = reperes.filter((repere) => pointDansUneZone(repere.point, zones));
  if (dansLaZone.length >= 2) {
    const premier = dansLaZone[0] as Repere;
    const dernier = dansLaZone[dansLaZone.length - 1] as Repere;
    return {
      zones,
      zoneCreee,
      depart: { point: premier.point, label: premier.name, landmarkId: premier.id },
      arrivee: { point: dernier.point, label: dernier.name, landmarkId: dernier.id },
    };
  }
  for (const zone of zones) {
    const points = pointsDeSecoursDansZone(zone);
    if (points) {
      return {
        zones,
        zoneCreee,
        depart: { point: points[0], label: 'Point d essai A' },
        arrivee: { point: points[1], label: 'Point d essai B' },
      };
    }
  }
  throw new Error('Impossible de trouver deux points dans la zone de service lue ; vérifier la zone et les repères.');
}
