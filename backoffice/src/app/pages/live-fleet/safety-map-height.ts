/** Plancher de la carte pendant une alerte de sécurité (proposition 67). */
export const SAFETY_MAP_MIN_HEIGHT = 240;
/** Plafond : celui de la carte sans bandeau. */
export const SAFETY_MAP_MAX_HEIGHT = 720;
/** Espace laissé sous la carte, au bas de la fenêtre. */
export const SAFETY_MAP_BOTTOM_MARGIN = 12;

/**
 * Hauteur de la carte tant que le bandeau des alertes de sécurité est affiché : ce qui reste de la
 * fenêtre sous le haut de la carte (`mapTop`, mesuré depuis le haut de la page), sans compter ce
 * qu'ajoute une ligne dépliée (`expandedExtra`) : déplier une alerte ne redimensionne pas la carte.
 */
export function safetyMapHeight(
  viewportHeight: number,
  mapTop: number,
  expandedExtra: number,
): number {
  const left = Math.floor(viewportHeight - (mapTop - expandedExtra) - SAFETY_MAP_BOTTOM_MARGIN);
  return Math.min(SAFETY_MAP_MAX_HEIGHT, Math.max(SAFETY_MAP_MIN_HEIGHT, left));
}
