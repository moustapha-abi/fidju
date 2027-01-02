/*
 * Fond de carte de Ziguinchor servi par FIDJU sous `/carte/`, à la même origine que la page
 * (ADR 0097), le même que celui du back-office (infra/recette/README.md, « Fond de carte ») :
 * tuiles PMTiles au schéma Protomaps, glyphes, sans `sprite`. Aucun service de carte tiers.
 */
import type { StyleSpecification } from 'maplibre-gl';

export const SOURCE = 'protomaps';

/** Zoom fixe, centré sur le tricycle. */
export const ZOOM = 15;

/** `--carte` de la charte. */
export const FOND = '#eef0e6';

export function adresseTuiles(origine: string): string {
  return `${origine}/carte/ziguinchor.pmtiles`;
}

export function styleCarte(
  origine: string,
  couches: StyleSpecification['layers'],
): StyleSpecification {
  return {
    version: 8,
    glyphs: `${origine}/carte/polices/{fontstack}/{range}.pbf`,
    sources: { [SOURCE]: { type: 'vector', url: `pmtiles://${adresseTuiles(origine)}` } },
    layers: couches,
  };
}
