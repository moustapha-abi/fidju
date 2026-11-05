/**
 * Géométrie du repère d'un tricycle sur la carte « Flotte en direct » (`.fj-fleet-marker`, feuille
 * de style globale). Le disque visible mesure 36 px, mais la zone cliquable du repère mesure au
 * moins 48 × 48 px (zone tactile minimale, CLAUDE.md) : marge transparente à gauche du disque et
 * hauteur minimale du conteneur, le disque restant centré verticalement.
 */

/** Diamètre du disque visible (`.fj-fleet-disc`). */
export const FLEET_DISC_SIZE = 36;

/** Côté minimal de la zone interactive du repère (`.fj-fleet-marker`). */
export const FLEET_MARKER_HIT_SIZE = 48;

/**
 * Marge transparente à gauche du disque (`padding-left` de `.fj-fleet-marker`) : la zone
 * cliquable déborde du disque de 6 px de chaque côté, comme en hauteur.
 */
export const FLEET_MARKER_HIT_PADDING = (FLEET_MARKER_HIT_SIZE - FLEET_DISC_SIZE) / 2;

/**
 * Décalage horizontal du `Marker` MapLibre, ancré à gauche (`anchor: 'left'`) : le centre du
 * disque, et non le bord du repère, tombe sur la position du tricycle. Verticalement, l'ancre
 * `left` place déjà le milieu du repère, donc le centre du disque, sur la position.
 */
export const FLEET_MARKER_OFFSET_X = -(FLEET_MARKER_HIT_PADDING + FLEET_DISC_SIZE / 2);
